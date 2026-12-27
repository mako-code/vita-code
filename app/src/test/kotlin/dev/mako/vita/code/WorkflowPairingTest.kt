package dev.mako.vita.code

import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.review.pull.WorkflowRuns
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.thread.linkedMachines
import dev.mako.vita.code.thread.workflows
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.ToastState
import dev.mako.vita.code.ui.Workspace
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.Scope
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun StandInMac.workflow(name: String) {
    pages["/api/auth/session"] = {
        val permissions = JsonArray(scopes.map(::JsonPrimitive))
        MockResponse(code = 200, body = """{"authenticated":true,"sessionId":"$name","permissions":$permissions}""")
    }
    answers["peerLinks.names"] = { json("""{"links":[{"environmentId":"office","label":"$name"}]}""") }
    streams += "workflows.subscribe"
    val run = """{"runId":"plan","workflow":"w","version":1,"title":"$name","status":"waiting","detail":null,
        "parentRunId":null,"startedAt":"2026-12-01T00:00:00Z","updatedAt":"2026-12-01T00:00:00Z","endedAt":null}"""
    answers["workflows.subscribe"] = { json("""{"runs":[$run],"questions":[]}""") }
    answers["workflows.about"] = answers.getValue("workflows.subscribe")
    val step = """{"name":"Inspect report","kind":"agent","status":"completed","threadId":"review",
        "startedAt":"2026-12-01T00:00:00Z","endedAt":"2026-12-01T00:00:12Z","said":"Notes for $name"}"""
    answers["workflows.get"] = { json("""{"run":$run,"steps":[$step]}""") }
}

private fun EnvironmentConnection.identity() = runBlocking {
    withTimeout(5_000) {
        val list = workflows().first { it.snapshot != null || it.error != null }
        listOf(list.snapshot?.runs?.singleOrNull()?.title, linkedMachines()["office"], chatAccess.value?.sessionId)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkflowPairingTest {
    @Test
    fun `a new pairing never opens the old workflow, machine name or answering session`() = StandInMac().use { mac ->
        withTestPhone {
            mac.workflow("A")
            val old = join(mac)
            assertEquals(listOf("A", "A", "A"), old.identity())
            runBlocking { graph.environments.remove(old.id) }
            mac.workflow("B")
            val replacement = join(mac)
            assertEquals(listOf("B", "B", "B"), replacement.identity())
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkflowAccessTest {
    @Test
    fun `a new grant or different session starts without the old computer's answers`() = StandInMac().use { mac ->
        withTestPhone {
            mac.workflow("First report")
            val host = join(mac)
            val all = mac.scopes
            fun connect(session: String, allowed: Boolean) {
                val previous = host.chatAccess.value
                mac.away = true
                until("disconnected") { host.link.value != Link.Online }
                mac.workflow(session)
                mac.scopes = if (allowed) all else all - Scope.OrchestrationRead.wire
                mac.away = false
                host.wake()
                until("the new session") {
                    host.link.value == Link.Online && host.chatAccess.value !== previous &&
                        host.chatAccess.value?.sessionId == session.takeIf { allowed }
                }
            }

            follow("vitacode://workflows/${mac.id}/plan")
            until("the original details") { hears("First report") && host.chatAccess.value?.runs?.containsKey("plan") == true }
            val first = host.chatAccess.value!!
            until("the first step") { hears("Inspect report") }
            tap("Inspect report")
            until("the first session's step sheet") { hears("Transcript") && hears("Notes for First report") }
            connect("Second report", true)
            until("the previous step sheet is gone") { !hears("Transcript") && !hears("Notes for First report") }
            until("the new run") { hears("Second report") && !hears("First report") }
            connect("Second report", false)
            until("the old screen is gone") { hears("can’t read workflows") && hears("Open connection") && !hears("Second report") }
            val asks = mac.asked("workflows.subscribe").size
            assertEquals(listOf(null, null, null), host.identity())
            assertEquals(asks, mac.asked("workflows.subscribe").size)
            shot("workflow-no-access")

            connect("Second report", true)
            until("details after a new grant") { hears("Second report") && host.chatAccess.value?.runs?.containsKey("plan") == true }
            // An answer already in flight at revocation can finish writing only to the old cache.
            first.workflows = null
            first.runs.clear()
            assertEquals("Second report", host.chatAccess.value?.runs?.get("plan")?.run?.title)
            shot("workflow-granted")

            tap("Cancel run")
            until("the confirmation") { hears("Cancel this run?") }
            mac.away = true
            until("disconnected") { host.link.value != Link.Online }
            mac.scopes = all - Scope.OrchestrationOperate.wire
            mac.away = false
            host.wake()
            until("the same session may read only") {
                host.link.value == Link.Online && host.scopes.value == mac.scopes.toSet()
            }
            tap("Cancel run")
            until("the answer to the old confirmation") {
                hears("may read runs") || mac.asked("workflows.cancel").isNotEmpty()
            }
            assertEquals(0, mac.asked("workflows.cancel").size)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkflowSubjectTest {
    @Test
    fun `a review keeps the other computer's runs when access changes`() = StandInMac().use { mac ->
        StandInMac(id = "office", label = "Office").use { other ->
            withTestPhone {
                fun StandInMac.enable(value: Boolean) {
                    config = json("""{"settings":{"workflowsEnabled":$value}}""")
                }
                mac.workflow("Local report")
                other.workflow("Remote report")
                val ready = CountDownLatch(1)
                val response = mac.answers.getValue("workflows.about")
                mac.answers["workflows.about"] = {
                    check(ready.await(20, TimeUnit.SECONDS))
                    response(it)
                }
                mac.enable(true)
                other.enable(true)
                join(mac)
                join(other)
                text(2f)
                activity.setContent {
                    val main = rememberStage<Route>()
                    val side = rememberStage<Route>()
                    val over = rememberStage<Route>()
                    val space = remember { Workspace(main, side, over, SheetStack(), ToastState()) }
                    CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides space.fromMain) {
                        VitaTheme(true) {
                            Column(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                                WorkflowRuns(url = "https://example.org/shop/pulls/4")
                            }
                        }
                    }
                }
                try {
                    until("the fast computer does not wait", 10_000) { hears("Remote report") && !hears("Local report") }
                } finally {
                    ready.countDown()
                }
                until("both reports") { hears("Local report") && hears("Remote report") }
                turn(500)
                shot("workflow-reviews-small")
                mac.enable(false)
                until("only the other report") { !hears("Local report") && hears("Remote report") }
                mac.workflow("New report")
                mac.enable(true)
                until("the latest report") { hears("New report") && !hears("Local report") && hears("Remote report") }
                assertEquals("only the changed computer needs to be asked again", 1, other.asked("workflows.about").size)
                runBlocking { graph.environments.remove(other.id) }
                until("the disconnected account is gone") { hears("New report") && !hears("Remote report") }
            }
        }
    }
}
