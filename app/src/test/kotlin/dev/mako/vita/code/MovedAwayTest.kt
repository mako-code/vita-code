package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A thread that was moved to another computer leads there, for as long as it is there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MovedAwayTest {
    private fun StandInMac.left(thread: String, copy: String) = thread(
        thread, """{"title":"Task $thread","status":"completed","handoff":{"state":"departed","handoffId":"h-$thread","environmentId":"stand-in-2","label":"Office","threadId":"$copy"}}""",
        """{"visibleTurnItems":[{"visibility":"local","sourceThreadId":"$thread","sourceItemId":"m","item":{"id":"m","threadId":"$thread","ordinal":1,"type":"assistant_message","status":"completed","updatedAt":"${StandInMac.Then}","text":"What was said in $thread."}}]}""",
    )

    @Test
    fun `it opens the copy, and stays itself when that was deleted`() = StandInMac().use { mac ->
        StandInMac(id = "stand-in-2", label = "Office").use { office ->
            with(Phone()) {
                mac.left("one", "there"); mac.left("two", "lost")
                office.thread("there", """{"title":"Task one","status":"completed"}""")
                office.pages["/api/orchestration/threads/lost/bounded"] = { MockResponse(code = 404, body = """{"_tag":"EnvironmentResourceNotFoundError"}""") }
                join(mac); join(office)

                follow("vitacode://threads/${mac.id}/one"); until("the copy") { app.watch.openThread == office.id to "there" }
                follow("vitacode://threads/${mac.id}/two"); until("it says what became of it") { sees("This thread moved to Office and was deleted there") }
                turn(1_500); shot("moved-and-deleted")
                assertEquals("it stays open", mac.id to "two", app.watch.openThread)
                assertEquals("and can be read: ${words()}", true, sees("What was said in two."))
                assertFalse("there is nothing to open", sees("Open on Office"))
                end()
            }
        }
    }
}
