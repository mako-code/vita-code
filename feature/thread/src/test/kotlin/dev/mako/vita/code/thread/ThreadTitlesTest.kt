package dev.mako.vita.code.thread

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
class ThreadTitlesTest {
    @Test
    fun `a name asked for while others are on their way arrives too`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val line = PlayedLine(stage.host.connection)
            val titles = ThreadTitles(stage.host)
            val here = stage.host.environmentId
            fun asked() = line.asked("orchestration.getThreadTitles")
            titles.of(here, "one")
            stage.turn(300)
            assertEquals(1, asked().size)
            titles.of(here, "two")
            stage.turn(300)
            line.answer(asked()[0], json("""{"one":"First of them"}"""))
            stage.turn(300)
            assertEquals("First of them", titles.of(here, "one"))
            assertEquals("the second is asked for as well", 2, asked().size)
            line.answer(asked()[1], json("""{"two":"Second of them"}"""))
            stage.turn(300)
            assertEquals("Second of them", titles.of(here, "two"))
        } finally {
            stage.end()
        }
    }
}
