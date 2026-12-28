package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkPart
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.testing.SoftKeyStore
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.EnvironmentDescriptor
import dev.mako.vita.protocol.SavedRoute
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Computers that are too old for the app: looking for a new version, and the update. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MachineUpdatesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mac = StandInMac()

    @Before fun begin() = SoftKeyStore.install()

    @After fun end() {
        scope.cancel()
        mac.close()
    }

    private val old = EnvironmentDescriptor("far", "Far Mac", serverVersion = "1.0.0", capabilities = json("""{"serverSelfUpdate":"boot-service"}"""))

    /** Everything on the web answers with [body], as T3's releases would. */
    private fun Graph.web(body: String) {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        environments.javaClass.getDeclaredField("http").apply { isAccessible = true }.set(environments, http)
    }

    private fun Graph.far(): EnvironmentConnection {
        val make = environments.javaClass.declaredMethods.first { it.name == "connection" && it.parameterCount == 1 }.apply { isAccessible = true }
        val far = make.invoke(environments, SavedEnvironment("far", "Far Mac", listOf(SavedRoute.Relay), enabled = false)) as EnvironmentConnection
        far.set("_descriptor", old)
        far.set("_link", Link.Blocked(LinkProblem({ "Too old" }, LinkPart.Machine, LinkTrouble.MachineOutdated)))
        return far
    }

    private fun check(body: String): Pair<StrandPage, () -> List<String>> {
        lateinit var far: EnvironmentConnection
        val page = StrandPage(prepare = { web(body); far = far() }) { Column { VersionRows(Machine(far, far.link.value, null, null, emptyMap()), outdated = true) } }
        page.ready()
        fun words() = page.semantics.semanticsOwner.getAllSemanticsNodes(true).flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
        val name = RuntimeEnvironment.getApplication().getString(R.string.settings_check_version)
        page.semantics.semanticsOwner.getAllSemanticsNodes(true).first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == name } }.config[SemanticsActions.OnClick].action!!()
        page.ready()
        return page to { words() }
    }

    @Test fun `a computer reached only over T3 Connect is told what is newer`() {
        val (page, words) = check("""{"tag_name":"v1.2.0"}""")
        page.await("the newer version") { "1.2.0 is available" in words() }
        assertTrue("nothing here could send it the update", "Update and restart T3 Code on that computer." in words())
        assertFalse("Update to 1.2.0" in words())
        page.end()
    }

    @Test fun `an answer that is none is said as such`() {
        val (page, words) = check("<html>Welcome to our Wi-Fi</html>")
        page.await("that it could not look") { words().any { it.startsWith("Couldn’t look for updates") } }
        page.end()
    }

    @Test fun `an update whose line never opens fails, and can be tried again`() {
        val graph = Graph(RuntimeEnvironment.getApplication(), scope)
        val host = graph.follows(mac)
        val updates = MachineUpdates.of(graph).apply { openMs = 300 }
        mac.descriptor = JsonObject(mac.descriptor + json("""{"orchestrationProtocolVersion":1,"capabilities":{"serverSelfUpdate":"boot-service"}}"""))
        var asked = 0
        mac.pages["/ws"] = { asked++; MockResponse.Builder().code(200).headersDelay(2, TimeUnit.SECONDS).build() }
        for (time in 1..2) {
            updates.start(host, "1.2.0", outdated = true)
            until("the update has failed") { updates.states.value[host.id] == UpdateState.Failed(null, "1.2.0") }
            assertEquals(time, asked)
        }
    }

    @Test fun `a failed update is over once the computer runs that version, and not before`() {
        var version by mutableStateOf("1.0.0")
        lateinit var host: EnvironmentConnection
        val page = StrandPage(prepare = {
            host = studioMac()
            MachineUpdates.of(this).set("_states", mapOf<String, UpdateState>(host.id to UpdateState.Failed(null, "1.2.0")))
        }) { Column { VersionRows(Machine(host, host.link.value, host.config.value!!.copy(serverVersion = version), host.scopes.value, emptyMap()), outdated = false) } }
        try {
            page.ready()
            val lost = page.root.resources.getString(R.string.settings_update_lost, "Tower Mac")
            assertTrue("${page.spoken()}", page.says(lost))
            version = "1.1.0"; page.turn(10)
            assertTrue("another version is not the one it was to get", page.says(lost))
            for (there in listOf("1.2.0", "1.3.0")) {
                version = there
                // Problem keeps the old message until its exit animation finishes.
                page.turn(60)
                assertFalse("$there: ${page.spoken()}", page.says(lost))
            }
        } finally {
            page.end()
        }
    }

    @Test fun `an address where something else answers now does not hide the computer`() {
        val router = StandInMac().apply { pages["/.well-known/t3/environment"] = { MockResponse.Builder().code(200).body("<html>Router</html>").build() } }
        val graph = Graph(RuntimeEnvironment.getApplication(), scope)
        val host = graph.follows(mac)
        host.set("_record", host.saved.copy(routes = listOf(host.saved.routes.single().copy(id = "gone", address = "${router.url}/")) + host.saved.routes))
        MachineUpdates.of(graph).start(host, "1.2.0", outdated = true)
        until("it was up to date") { MachineUpdates.of(graph).states.value[host.id]?.running == false }
        assertEquals(UpdateState.Done("1.0.0"), MachineUpdates.of(graph).states.value[host.id])
        router.close()
    }
}
