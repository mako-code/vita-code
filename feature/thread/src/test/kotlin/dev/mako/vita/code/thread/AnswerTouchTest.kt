package dev.mako.vita.code.thread

import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.Feel
import dev.mako.vita.code.ui.Haptics
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** An answer that streams in is felt by someone who sees it, and by nobody else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AnswerTouchTest {
    private val controller = run {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }

    private fun pass(ms: Int) = repeat(ms / 10) { Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }

    /** All windows without a recomposer of their own share one dispatcher in a process. What still waits in it here would hold up the next test. */
    @After fun close() {
        Haptics.listener = null
        controller.stop().destroy()
        pass(50)
    }

    @Test fun `words are felt only by someone who sees the end of the chat`() {
        val prefs = Prefs(File.createTempFile("prefs", ".json").also { it.delete() }, CoroutineScope(Dispatchers.Unconfined))
        val felt = mutableListOf<Long>()
        Haptics.listener = { feel, _ -> assertEquals(Feel.Word, feel); felt += SystemClock.uptimeMillis() }
        var text by mutableStateOf("This was there before anybody looked. ")
        var done by mutableStateOf(false)
        var id by mutableStateOf<String?>("a")
        var end by mutableStateOf(true)
        val hand = Handler(Looper.getMainLooper())
        controller.get().setContent { AnswerTouch(prefs, id?.let { IncomingReply(it, text, done) }, end, wait = { ms -> suspendCancellableCoroutine { next -> hand.postDelayed({ next.resume(Unit) }, ms.coerceAtLeast(0)) } }) }
        /** Four seconds in which an answer comes in. Returns how often it was felt. */
        fun stream(): Int { felt.clear(); repeat(40) { text += listOf("rounds ", "a ", "difference, ", "the ", "once. ", "Then ", "everything ")[it % 7]; pass(100) }; return felt.size }

        assertTrue("on from the beginning", prefs[DevicePrefs.streamingHaptics])
        pass(1_000); assertEquals("what was there is not told", 0, felt.size)
        val count = stream(); assertTrue("$count in four seconds", count in 12..32)
        for (start in felt) assertTrue(felt.count { it in start until start + 1_000 } <= 8)
        val gaps = felt.zipWithNext { a, b -> b - a }; assertTrue("uneven: $gaps", gaps.toSet().size > 3)
        pass(1_000); felt.clear(); pass(2_000); assertEquals("the text pauses", 0, felt.size)

        end = false; pass(50); assertEquals("reading further up", 0, stream())
        end = true; pass(700); assertEquals("what came meanwhile is not told", 0, felt.size); assertTrue(stream() > 0)
        controller.pause(); pass(50); assertEquals("another app in front", 0, stream()); controller.resume(); pass(700); assertTrue(stream() > 0)
        prefs[DevicePrefs.streamingHaptics] = false; pass(50); assertEquals("switched off", 0, stream()); prefs[DevicePrefs.streamingHaptics] = true
        id = null; pass(50); assertEquals("complete", 0, stream())
        id = "b"; text = "Now the next answer begins. "; felt.clear(); pass(900); assertTrue("a new one from its first word", felt.size >= 2)
        felt.clear()
        text = "Done"; id = "c"; done = true
        pass(650)
        assertEquals("a whole answer without a streaming sample", 1, felt.size)
        felt.clear()
        id = "d"; text = "Unfinished"; done = false; pass(100)
        assertTrue(felt.isEmpty())
        done = true; pass(650)
        assertEquals("final word without a space", 1, felt.size)
        felt.clear()
        id = "c"; text = "Done, as it was said before this one."; pass(900)
        assertEquals("an older answer that is the newest again", 0, felt.size)
    }
}
