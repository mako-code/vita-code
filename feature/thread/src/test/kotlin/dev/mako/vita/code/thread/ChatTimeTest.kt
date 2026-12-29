package dev.mako.vita.code.thread

import android.app.Application
import android.provider.Settings
import android.text.format.DateUtils
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.protocol.FoldTurns
import dev.mako.vita.protocol.formatWorkDuration
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatTimeTest {
    private val began = LocalDate.of(2025, 6, 12).atTime(10, 14).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun `one time per message even when reply controls are hidden or the text has several blocks`() {
        val stage = ThreadStage()
        try {
            stage.graph.prefs[DevicePrefs.foldTurns] = FoldTurns.Never
            val chat = Script(began).apply {
                turn("Where is the setting?")
                later(60_000)
                say("Open Settings.\n\nChoose Chat.")
                done()
                later(60_000)
                turn("What can I change?")
                later(60_000)
                say("Colors, text size and vibration.")
                done()
            }
            stage.show(Script.shell(), chat.state())
            assertTrue(stage.sees("Colors, text size and vibration."))
            fun times() {
                val words = stage.words()
                repeat(4) { minute ->
                    val expected = timeLabel(began + minute * 60_000)
                    assertEquals("$expected in $words", 1, words.count { it == expected })
                }
            }
            stage.shot("message-times")
            times()
            stage.tap("Open Settings.")
            assertEquals(2, stage.words().count { it == "More about this answer" })
            times()
        } finally {
            stage.end()
        }
    }

    @Test
    fun `consecutive prompts and the reply keep their own clocks as the reply finishes`() {
        val stage = ThreadStage()
        try {
            stage.graph.prefs[DevicePrefs.foldTurns] = FoldTurns.Never
            fun chat(streaming: Boolean) = Script(began).apply {
                turn("Read the test.")
                done()
                later(60_000)
                turn("And the failure log.")
                later(60_000)
                say(if (streaming) "I found" else "I found the cause.", streaming)
                if (!streaming) done()
            }.state()
            stage.show(Script.shell(), chat(true))
            assertTrue(stage.sees("I found"))
            fun checkTimes() {
                val words = stage.words()
                for (minute in 0..2) assertEquals(words.toString(), 1, words.count { it == timeLabel(began + minute * 60_000) })
            }
            checkTimes()
            stage.shot("message-times-streaming")
            stage.state(chat(false).copy(sequence = 2))
            assertTrue(stage.sees("I found the cause."))
            assertTrue(stage.sees("More about this answer"))
            checkTimes()
        } finally {
            stage.end()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h980dp-mdpi")
    fun `a narrow group shows the first call time then its individual clocks without crowding the commands`() {
        val stage = ThreadStage(dark = false, font = 1.65f)
        try {
            val chat = Script(began).apply {
                turn("Check the files")
                later(67_000)
                ran("git status --short", ms = 65_000)
                ran("git diff", ms = 1_000)
                say("No changes.")
                done()
            }
            stage.graph.prefs[DevicePrefs.foldTurns] = FoldTurns.Never
            stage.show(Script.shell(), chat.state())
            assertTrue(stage.sees("No changes."))
            stage.shot("tool-times-closed")
            val folded = stage.words().single { it.startsWith("Worked for") }
            assertEquals(1, stage.places(timeLabel(began + 60_000, clockOnly = true)).size)
            stage.tap(folded)
            assertTrue(stage.words().toString(), stage.sees { "2 commands" in it })
            val group = stage.words().single { "2 commands" in it }
            val first = timeLabel(began + 60_000, clockOnly = true)
            val second = timeLabel(began + 125_000, clockOnly = true)
            assertEquals(1, stage.places(first).size)
            assertTrue(stage.places(second).isEmpty())
            stage.shot("tool-times-narrow")
            stage.tap(group, wait = 1_200)
            assertTrue(stage.sees(second))
            stage.shot("tool-times-expanded")
            val command = stage.places("git status --short").single()
            val took = stage.places(formatWorkDuration(65_000)).single()
            val stamp = stage.places(first).single()
            assertTrue("command $command, duration $took, time $stamp", command.width > 0 && command.bottom <= minOf(took.top, stamp.top) && !stamp.overlaps(took))
            assertTrue(stage.places(second).single().top >= stamp.bottom)
            stage.tap("git status --short", long = true)
            assertTrue(stage.words().toString(), stage.sees { "10:15:07" in it && "2025" in it })
            stage.shot("tool-time-precise")
        } finally {
            stage.end()
        }
    }

    @Test
    fun `a live tool keeps its start time next to its duration and its message`() {
        val stage = ThreadStage()
        val settings = stage.graph.context.contentResolver
        val previous = Settings.System.getString(settings, Settings.System.TIME_12_24)
        try {
            Settings.System.putString(settings, Settings.System.TIME_12_24, "24")
            val start = (System.currentTimeMillis() / 60_000 - 5) * 60_000
            val chat = Script(start).apply {
                turn("Check the build")
                later(60_000)
                say("I’ll run the tests.")
                later(60_000)
                ran("./gradlew test", ms = 65_000)
                later(60_000)
                ran("./gradlew assembleDebug", ms = 0, status = "running")
            }
            stage.show(Script.shell(), chat.state())
            assertTrue(stage.sees("I’ll run the tests."))
            stage.shot("tool-times")
            val words = stage.words()
            assertTrue(words.toString(), timeLabel(start + 60_000) in words)
            for (minute in listOf(2, 4)) {
                val expected = DateUtils.formatDateTime(stage.graph.context, start + minute * 60_000, DateUtils.FORMAT_SHOW_TIME)
                assertEquals("$expected in $words", 1, words.count { it == expected })
            }
            assertTrue(words.toString(), formatWorkDuration(65_000) in words)
        } finally {
            Settings.System.putString(settings, Settings.System.TIME_12_24, previous)
            stage.end()
        }
    }
}
