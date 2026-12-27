package dev.mako.vita.code.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwipeArchiveTest {
    @Test
    fun `archiving offers Undo, which brings the thread back, and says why it cannot be done while the agent works`() = StandInMac("""{"threadSettlement":true,"threadSnooze":true}""").use { mac ->
        mac.thread("over", """{"title":"All done"}""")
        mac.thread("works", """{"title":"At work","status":"running","activityRunStatus":"running","activeRunId":"r","latestRunId":"r","activityRunStartedAt":"${StandInMac.Then}"}""")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            var undo: (() -> Unit)? = null
            val said = ArrayList<String>()
            val navigator = object : Navigator {
                override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
                override fun back() = Unit
                override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
                override fun toast(message: String, action: String?, onAction: () -> Unit) { said += "$message|$action"; undo = onAction.takeIf { action != null } }
            }
            val store = HomeStore.of(stage.graph)
            val actions = HomeActions(store, HomeUi(), navigator, HomeFrame(), stage.root, CoroutineScope(Dispatchers.Main))
            val over = "${mac.id}:over"
            val works = "${mac.id}:works"
            stage.until("both threads") { over in store.snapshot.threads && works in store.snapshot.threads }

            actions.archive(listOf(over))
            stage.until("Undo") { undo != null }
            assertEquals(listOf("Archived|Undo"), said)
            assertEquals("over", mac.asked("thread.archive").single()["threadId"].str())
            undo!!()
            stage.until("it is brought back") { mac.asked("thread.unarchive").isNotEmpty() }
            assertEquals("over", mac.asked("thread.unarchive").single()["threadId"].str())

            said.clear()
            actions.archive(listOf(works))
            stage.watch(200)
            assertTrue("$said", said.single().contains("The thread is working"))
            assertEquals(1, mac.asked("thread.archive").size)

            // Of several, those at work stay, and that is said as well.
            said.clear()
            actions.archive(listOf(over, works))
            stage.until("Undo again") { said.isNotEmpty() }
            assertEquals("Archived. 1 still working|Undo", said.single())
        }
    }

    @Test
    fun `on Home a pull to the right archives, a pull to the left still settles, and a thread at work stays`() = StandInMac("""{"threadSettlement":true,"threadSnooze":true}""").use { mac ->
        mac.thread("over", """{"title":"All done"}""")
        mac.thread("next", """{"title":"Next one"}""")
        mac.thread("works", """{"title":"At work","status":"running","activityRunStatus":"running","activeRunId":"r","latestRunId":"r","activityRunStartedAt":"${StandInMac.Then}"}""")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("the threads") { stage.sees("All done") && stage.sees("At work") }
            stage.watch(600)
            assertEquals(listOf("Settle", "Snooze", "Archive"), stage.offers("All done").take(3))
            assertTrue("${stage.offers("At work")}", "Archive" !in stage.offers("At work"))

            stage.pull("At work", 40f, 390f)
            stage.watch(900)
            assertEquals(0, mac.asked("thread.archive").size)
            assertTrue("it is still there", stage.sees("At work"))

            stage.press("Working")
            stage.watch(650)
            assertTrue(!stage.sees("At work"))
            stage.pull("All done", 40f, 390f)
            stage.until("it is archived") { mac.asked("thread.archive").isNotEmpty() }
            assertEquals("over", mac.asked("thread.archive").single()["threadId"].str())
            stage.until("it is gone") { !stage.sees("All done") }
            stage.watch(600)

            stage.pull("Next one", 385f, 35f)
            stage.until("it is settled") { mac.asked("thread.settle").isNotEmpty() }
            assertEquals("next", mac.asked("thread.settle").single()["threadId"].str())
        }
    }
}
