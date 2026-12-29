package dev.mako.vita.code.live

import dev.mako.vita.code.data.Connect
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.MediaHttp
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.code.data.ShellCache
import dev.mako.vita.code.data.Vault
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.code.data.ConnectConfig
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.SoftwareDpopKey
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue

/** Tests with a local stream hub need only a paired stand-in. Real server tests still require a one-time code. */
internal class LiveMachine : AutoCloseable {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> println("background: $error") })
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val folder = Files.createTempDirectory("vita").toFile()
    lateinit var connection: EnvironmentConnection
        private set
    val media = MediaHttp(http)
    private var local: StandInMac? = null

    /** The connection's own module makes these for the app, so here they are made by hand. */
    private inline fun <reified T> make(vararg parts: Any): T =
        T::class.java.declaredConstructors.first { it.parameterCount == parts.size }.also { it.isAccessible = true }.newInstance(*parts) as T

    suspend fun connect(localHub: Boolean = false): EnvironmentConnection {
        val key = SoftwareDpopKey.generate()
        val client = ClientIdentity("Vita live test", "0.0.1", false)
        val url = System.getenv("VITA_TEST_URL")
        val id: String
        val route: SavedRoute
        if (localHub && url == null) {
            val mac = StandInMac().also { local = it }
            val tickets = java.util.concurrent.atomic.AtomicInteger()
            mac.pages["/api/auth/websocket-ticket/media"] = {
                MockResponse(body = """{"ticket":"stream-${tickets.incrementAndGet()}"}""")
            }
            id = mac.id
            route = SavedRoute.paired(mac.url.toHttpUrl(), Credential.Bearer("stand-in"))
        } else {
            val code = codes.poll()
            assumeTrue(url != null && code != null)
            val api = EnvironmentApi(http, url.toHttpUrl(), key)
            id = api.descriptor().environmentId
            route = SavedRoute.paired(url.toHttpUrl(), api.redeem(code, client, bindToKey = true))
        }
        val connect = make<Connect>(ConnectConfig(), Vault(folder), http, { key }, client, scope)
        connection = make(SavedEnvironment(id, "Test", listOf(route)), http, media.sockets, key, client, connect, { true }, ShellCache(folder, scope), scope, { })
        connection.start()
        withTimeout(30_000) {
            connection.link.first { it == Link.Online }
            connection.scopes.first { it != null }
            connection.shell.first { it.live }
        }
        return connection
    }

    /** Clients that find [instead] wherever the app asks the machine for [path]. */
    fun media(path: String, instead: MockWebServer): MediaHttp = MediaHttp(
        http.newBuilder().addInterceptor { chain ->
            val url = chain.request().url
            if (!url.encodedPath.startsWith(path)) return@addInterceptor chain.proceed(chain.request())
            chain.proceed(chain.request().newBuilder().url(url.newBuilder().scheme("http").host(instead.hostName).port(instead.port).build()).build())
        }.build(),
    )

    override fun close() {
        if (::connection.isInitialized) connection.stop()
        scope.cancel()
        local?.close()
        folder.deleteRecursively()
    }

    private companion object {
        val codes = ConcurrentLinkedQueue(System.getenv("VITA_TEST_CODES").orEmpty().split(',').filter { it.isNotEmpty() })
    }
}
