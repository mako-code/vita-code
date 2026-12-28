package dev.mako.vita.code.thread

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.WorkflowSubject
import dev.mako.vita.protocol.line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HandoffRowTest {
    @Test fun `a narrow phone can open both accounts and the workflow subject`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val item = TurnItem("id", "handoff", "t", ordinal = 1, status = "completed", updatedAt = 1,
                fromModelSelections = listOf(ModelSelection("a", "Alpha")), toProviderInstanceId = "b", toModel = "Beta")
            val subject = WorkflowSubject("thread", title = "Review",
                address = WireJson.parseToJsonElement("""{"threadId":"child"}"""))
            stage.over = {
                Column {
                    Handoff(stage.host, item, Modifier)
                    WorkflowAbout(subject, stage.host.connection)
                }
            }
            stage.turn(500)
            stage.serverConfig(ServerConfig(providers = listOf(
                ServerProvider("a", displayName = "Work"), ServerProvider("b", displayName = "Personal"),
            )))
            stage.turn(500)
            assertEquals(2, stage.wordPlaces(listOf("Work", "Personal")).size)
            stage.tap("Alpha")
            stage.tap("Beta")
            assertEquals(listOf("Work", "Personal"), stage.toasts.takeLast(2))
            val shared = item.copy(fromModelSelections = listOf(ModelSelection("a", "astra")), toModel = "astra")
            val accounts = listOf("ChatGPT - Development", "Development CLI")
            stage.serverConfig(ServerConfig(providers = listOf(
                ServerProvider("a", driver = "codex", displayName = accounts.first()),
                ServerProvider("b", driver = "codex", displayName = accounts.last()),
            )))
            stage.over = {
                Column {
                    Handoff(stage.host, shared, Modifier)
                    WorkflowAbout(subject, stage.host.connection)
                }
            }
            stage.turn(500)
            val (from, to) = stage.wordPlaces(accounts)
            assertTrue("long names stack in task order", from.bottom <= to.top)
            assertEquals("the two names line up", from.left, to.left, 1f)
            accounts.forEach { stage.tap(it) }
            assertEquals(accounts, stage.toasts.takeLast(2))
            stage.tap(subject.line)
            assertTrue(stage.opened.last() is Route.Thread)
        } finally {
            stage.end()
        }
    }
}
