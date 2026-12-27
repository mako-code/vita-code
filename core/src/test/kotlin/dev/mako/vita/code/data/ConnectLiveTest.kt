package dev.mako.vita.code.data

import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.TerminalLaunch
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Runs the real connection against a real server when VITA_TEST_URL and VITA_TEST_CODES are set. The four tests spend five codes, two of them for re-pairing. */
class ConnectLiveTest {
    private val url = System.getenv("VITA_TEST_URL")
    // The list cache writes through an Android class that does not exist here. Nothing in these tests reads it back.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> if ("not mocked" !in error.message.orEmpty()) error.printStackTrace() })
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val sockets = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()
    private val key = SoftwareDpopKey.generate()
    private val client = ClientIdentity("Vita connection test", "0.0.1", false)
    private val folder = Files.createTempDirectory("vita").toFile()
    private val gates = ArrayList<Gate>()

    @Before fun needsServer() = assumeTrue(url != null && codes.isNotEmpty())

    @After fun stop() {
        gates.forEach { it.shut() }
        scope.cancel()
        folder.deleteRecursively()
    }

    /** A way to the server that can be cut and opened again. */
    private inner class Gate(private val port: Int = ServerSocket(0).use { it.localPort }) {
        private var door: ServerSocket? = null
        private val open = CopyOnWriteArrayList<Socket>()
        val address: HttpUrl = "http://127.0.0.1:$port/".toHttpUrl()

        init {
            gates += this
            open()
        }

        fun open() {
            val target = url!!.toHttpUrl()
            val listening = ServerSocket(port).also { door = it }
            thread(isDaemon = true) {
                while (true) {
                    val near = runCatching { listening.accept() }.getOrNull() ?: break
                    val far = Socket(target.host, target.port)
                    open += listOf(near, far)
                    listOf(near to far, far to near).forEach { (from, to) ->
                        thread(isDaemon = true) { runCatching { from.getInputStream().copyTo(to.getOutputStream()) }; runCatching { to.close() } }
                    }
                }
            }
        }

        fun cut() = open.forEach { runCatching { it.close() } }.also { open.clear() }

        fun shut() {
            door?.close()
            cut()
        }
    }

    private suspend fun paired(address: HttpUrl): Pair<String, Credential.Dpop> {
        val api = EnvironmentApi(http, address, key)
        val descriptor = api.descriptor()
        return descriptor.environmentId to api.redeem(codes.removeAt(0), client, bindToKey = true) as Credential.Dpop
    }

    private var saves = 0

    private fun connection(saved: SavedEnvironment): EnvironmentConnection {
        val connect = Connect(ConnectConfig(), Vault(folder), http, { key }, client, scope)
        return EnvironmentConnection(saved, http, sockets, key, client, connect, { true }, ShellCache(folder, scope), scope) { saves++ }.also { it.startOnJvm() }
    }

    private suspend fun EnvironmentConnection.online() = withTimeout(30_000) { link.first { it == Link.Online } }
    private suspend fun EnvironmentConnection.uses(route: String) = withTimeout(30_000) { this@uses.route.first { it?.id == route } }

    @Test
    fun `an old save connects, and comes back after the line is cut`() = runBlocking {
        val gate = Gate()
        val (id, credential) = paired(gate.address)
        val old = buildJsonObject {
            put("id", id)
            put("label", "Old name")
            put("baseUrl", gate.address.toString())
            put("credential", WireJson.encodeToJsonElement(Credential.serializer(), credential))
        }
        val connection = connection(WireJson.decodeFromString(SavedEnvironmentReader, old.toString()))
        connection.online()
        assertTrue("threads arrive", connection.shell.value.live)
        assertNotEquals("the machine names itself", "Old name", connection.saved.label)
        withTimeout(10_000) { connection.scopes.first { it != null } }
        repeat(2) {
            gate.cut()
            withTimeout(10_000) { connection.link.first { it != Link.Online } }
            connection.online()
        }
        gate.shut()
        withTimeout(30_000) { connection.link.first { it is Link.Retrying && it.attempt >= 2 } }
        gate.open()
        connection.wake()
        connection.online()
        connection.stop()
    }

    @Test
    fun `routes are tried in order, and a better one is taken back`() = runBlocking {
        val first = Gate()
        val second = Gate()
        val (id, credential) = paired(first.address)
        val dead = SavedRoute.paired("http://127.0.0.1:9/".toHttpUrl(), credential)
        val a = SavedRoute.paired(first.address, credential)
        val b = SavedRoute.paired(second.address, credential)
        val connection = connection(SavedEnvironment(id, "x", listOf(dead, a, b)))
        connection.online()
        // Both gates are probed at once. The second can answer first on a busy machine.
        assertNotEquals("the dead one is passed over", dead.id, connection.route.value?.id)
        connection.wake()
        connection.uses(a.id)
        assertEquals(Link.Online, connection.link.value)
        first.shut()
        connection.uses(b.id)
        connection.online()
        first.open()
        connection.wake()
        connection.uses(a.id)
        assertEquals("the switch never shows as a loss", Link.Online, connection.link.value)
        connection.call("server.getConfig")
        connection.setRoutes(listOf(b, a, dead))
        connection.uses(b.id)
        connection.stop()
    }

    @Test
    fun `a credential about to end is renewed and saved`() = runBlocking {
        val gate = Gate()
        val (id, credential) = paired(gate.address)
        val ending = credential.copy(expiresAtMs = System.currentTimeMillis() + 1_000)
        val connection = connection(SavedEnvironment(id, "x", listOf(SavedRoute.paired(gate.address, ending))))
        connection.online()
        val renewed = connection.saved.routes.single().credential as Credential.Dpop
        assertTrue("lasts longer", renewed.expiresAtMs > ending.expiresAtMs + 60_000)
        assertTrue("written down", saves > 0)
        gate.cut()
        withTimeout(10_000) { connection.link.first { it != Link.Online } }
        connection.online()
        connection.stop()
    }

    @Test
    fun `pairing the same address again moves to the new session`() = runBlocking {
        val gate = Gate()
        val (id, first) = paired(gate.address)
        val connection = connection(SavedEnvironment(id, "x", listOf(SavedRoute.paired(gate.address, first))))
        connection.online()
        suspend fun session() = connection.get("/api/auth/session").obj()?.get("sessionId").str()
        val before = session()
        val previous = connection.terminalAccess.value
        previous.put("t", "next", TerminalLaunch("/tmp", null, input = "echo example"))
        val (_, second) = paired(gate.address)
        connection.setRoutes(listOf(SavedRoute.paired(gate.address, second)))
        withTimeout(10_000) { connection.link.first { it != Link.Online } }
        connection.online()
        assertNotEquals("the server knows it as another session", before, session())
        assertNotEquals("the new session has its own terminals", previous, connection.terminalAccess.value)
        assertEquals(null, previous.take("t", "next"))
        connection.stop()
    }

    private companion object {
        val codes = System.getenv("VITA_TEST_CODES").orEmpty().split(',').filter { it.isNotBlank() }.toMutableList()
    }
}
