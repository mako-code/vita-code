package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.protocol.Scope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pages that run on the computer. One test, since Compose keeps one dispatcher for each process. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalPagesTest {
    @Test fun `what this chat has started comes first, and other addresses can be typed`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val line = PlayedLine(stage.host.connection, """{"localServerStop":true}""")
            val opened = ArrayList<String>()
            stage.sheet { LocalPages(stage.host.connection, "t") { opened += it } }
            fun asked() = line.asked("subscribeDiscoveredLocalServers").lastOrNull()
            assertTrue("the computer is asked", stage.waitFor { asked() != null })
            line.tell(asked()!!, json("""{"servers":[],"scannedAt":"2026-01-01T00:00:00.000Z"}"""))
            val none = say(R.string.thread_local_none)
            assertTrue("it says that nothing runs", stage.sees(none))
            line.tell(asked()!!, json("""{"scannedAt":"2026-01-01T00:00:01.000Z","servers":[
                {"host":"localhost","port":3000,"url":"http://localhost:3000","processName":"node","pid":1,"terminal":null,"agent":null},
                {"host":"localhost","port":5173,"url":"http://localhost:5173","processName":"vite","pid":2,"terminal":{"threadId":"t","terminalId":"one"},"agent":null}]}"""))
            assertTrue(stage.sees("localhost:5173") && stage.sees("localhost:3000"))
            assertTrue("this chat's own is first", stage.places("localhost:5173").first().top < stage.places("localhost:3000").first().top)
            assertTrue(stage.sees { "vite" in it && say(R.string.thread_local_this_chat) in it })
            assertFalse(stage.words().contains(none))
            stage.turn(500)
            stage.shot("running-pages")
            val stop = say(R.string.thread_stop_2, "localhost:5173")
            val confirm = say(R.string.thread_stop)
            val method = "preview.stopLocalServer"
            assertFalse("a page outside a chat cannot be stopped", say(R.string.thread_stop_2, "localhost:3000") in stage.words())
            stage.tap(stop)
            assertTrue("confirmation comes first", line.asked(method).isEmpty())
            stage.permissions(setOf(Scope.OrchestrationRead.wire))
            stage.turn(150)
            stage.tap(confirm)
            assertTrue("access was lost while the question was open", line.asked(method).isEmpty())
            assertFalse(stop in stage.words())
            stage.permissions(Scope.entries.mapTo(HashSet()) { it.wire })
            assertTrue(stage.sees(stop))
            stage.tap(stop)
            line.tell(asked()!!, json("""{"servers":[{"port":5173,"url":"http://localhost:5173","processName":"vite","pid":77,"agent":{"threadId":"t"}}]}"""))
            assertTrue(stage.waitFor { "localhost:3000" !in stage.words() })
            stage.tap(confirm)
            assertTrue("the port changed hands", line.asked(method).isEmpty())
            stage.tap(stop)
            stage.tap(confirm)
            assertTrue(stage.waitFor { line.asked(method).size == 1 })
            val request = line.asked(method).single()
            assertEquals(json("""{"port":5173,"pid":77}"""), request.payload)
            line.refuse(request, "Unavailable")
            assertTrue(stage.waitFor { say(R.string.thread_local_stop_failed) in stage.toasts })
            stage.tap("localhost:5173")
            assertEquals(1, opened.size)
            assertTrue(opened.single().startsWith("http://localhost:5173"))
            stage.tap(stop)
            stage.tap(confirm)
            assertTrue(stage.waitFor { line.asked(method).size == 2 })
            line.answer(line.asked(method).last(), json("{}"))
            line.tell(asked()!!, json("""{"servers":[]}"""))
            assertTrue(stage.sees(none))
            assertTrue(stage.waitFor { say(R.string.thread_local_stopped, "localhost:5173") in stage.toasts })
        } finally {
            stage.end()
        }
    }
}
