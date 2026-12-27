package dev.mako.vita.code.data

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.pairingTarget
import dev.mako.vita.protocol.str
import java.security.Security
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What an agent may do in a task that nobody said it for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TaskRightsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mac = StandInMac().apply {
        config = json("""{"settings":{"defaultRuntimeMode":"approval-required","projectSettingsOverrides":{"careful":{"defaultRuntimeMode":"auto-accept-edits"}}},"providers":[${StandInMac.provider("codex", "codex", "Codex")}]}""")
        pages["/oauth/token"] = { MockResponse(body = """{"access_token":"token","token_type":"DPoP","expires_in":3600}""") }
        for (use in listOf("rpc", "media")) pages["/api/auth/websocket-ticket/$use"] = { MockResponse(body = """{"ticket":"ticket-$use"}""") }
        answers["orchestration.launchThread"] = { json("{}") }
    }
    private lateinit var graph: Graph
    private lateinit var host: EnvironmentConnection

    @Before
    fun begin() {
        Security.addProvider(PhoneKeys)
        graph = Graph(RuntimeEnvironment.getApplication(), scope)
        host = runBlocking { graph.environments.connections.first { it != null }; graph.environments.pair(pairingTarget(mac.url, "ABCDEFGHJKLM")) }
        runBlocking { withTimeout(15_000) { host.link.first { it == Link.Online }; host.scopes.first { it != null } } }
    }

    @After
    fun end() {
        scope.cancel()
        mac.close()
    }

    /** The rights the computer was asked to start a task with, written with [chosen] ones or with none. */
    private suspend fun started(project: String, chosen: String?): String? {
        val task = graph.outbox.send(host.id, UUID.randomUUID().toString(), OutgoingMessage(text = "Go", model = ModelSelection("codex", "m"), runtimeMode = chosen, place = TaskPlace(host.id, project)))
        withTimeout(15_000) { graph.outbox.entries.first { list -> list.none { it.id == task.id } } }
        return mac.asked("orchestration.launchThread").last()["runtimeMode"].str()
    }

    @Test
    fun `a task nobody chose the rights for starts with what its computer gives new tasks`() = runBlocking {
        assertEquals("approval-required", started("p", null))
        assertEquals("a project's own setting wins", "auto-accept-edits", started("careful", null))
        assertEquals("what somebody chose stands", "full-access", started("careful", "full-access"))
    }
}
