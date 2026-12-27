package dev.mako.vita.code.composer

import android.Manifest
import android.os.Bundle
import android.speech.SpeechRecognizer
import dev.mako.vita.code.data.DevicePrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowSpeechRecognizer

/** Dictation with a pretended microphone and Android's recogniser played by the test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceStageTest {
    private val stage = Stage()

    @After fun end() = stage.end()

    private fun said(vararg text: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(*text)) }

    @Test
    fun `speech becomes text on the phone`() = with(stage) {
        undrawn()
        val recorded = microphone()
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val draft = graph.drafts.scratch("Please ")
        show { androidx.compose.foundation.layout.Column { DictationStatus(draft); DictationButton(draft) } }
        until("the microphone") { sees("Dictate") }
        fun recognizer() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

        // The language is asked for first. Without an answer in time listening begins all the same.
        tap("Dictate")
        until("it listens", 15_000) { ShadowSpeechRecognizer.getLatestSpeechRecognizer() != null && recognizer().lastRecognizerIntent != null }
        until("it shows") { sees("Recording") }
        recognizer().triggerOnPartialResults(said("fix the lo"))
        until("the words so far") { sees("fix the lo") }
        assertEquals("not in the message yet", "Please ", draft.string)
        until("the wave follows the voice") { Dictation.of(graph).level.floatValue > 0.2f }
        recognizer().triggerOnSegmentResults(said("fix the login"))
        // A long pause ends the session. The next one goes on.
        val first = recognizer().lastRecognizerIntent
        recognizer().triggerOnEndOfSegmentedSession()
        until("another session") { recognizer().lastRecognizerIntent !== first }
        recognizer().triggerOnPartialResults(said("and test it"))
        until("both") { sees("fix the login and test it") }
        until("enough speech to finish") { recorded.get() >= SampleRate * 2 }
        draft.text.edit { append("now: ") }
        tap("Finish recording")
        turn(300)
        recognizer().triggerOnSegmentResults(said("and test it")); recognizer().triggerOnEndOfSegmentedSession()
        until("the text", 20_000) { "fix the login and test it" in draft.string }
        assertTrue("what was typed meanwhile stays", "now:" in draft.string)

        // Silence is a quiet note that goes away by itself.
        tap("Dictate"); until("it listens", 15_000) { sees("Recording") }
        turn(400); tap("Finish recording"); turn(200)
        recognizer().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        until("nothing heard", 20_000) { sees("No speech was detected.") }
        until("it goes") { !sees("No speech was detected.") }

        // A language that is missing leads to a computer.
        tap("Dictate"); until("it listens", 15_000) { sees("Recording") }
        recognizer().triggerOnError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        until("it says so", 20_000) { sees("This phone can’t transcribe English.") }
        tap("Use a computer")
        assertEquals("voice", (opened.last() as dev.mako.vita.code.ui.Route.Settings).page)

        // Discarding leaves the message alone, and so does switching dictation off.
        val before = draft.string
        tap("Dictate"); until("it listens", 15_000) { sees("Recording") }; tap("Discard recording")
        until("the microphone") { sees("Dictate") }
        assertEquals(before, draft.string)
        graph.prefs[DevicePrefs.dictation] = false; turn(300)
        assertFalse(sees("Dictate"))
    }
}

/** A microphone that hears one steady tone, for as long as it is asked. */
internal fun microphone(): java.util.concurrent.atomic.AtomicInteger {
    val bytes = java.util.concurrent.atomic.AtomicInteger()
    shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
    shadowOf(RuntimeEnvironment.getApplication().packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_MICROPHONE, true)
    ShadowAudioRecord.setSource(object : ShadowAudioRecord.AudioRecordSource {
        override fun readInByteArray(audio: ByteArray, offset: Int, size: Int, blocking: Boolean): Int {
            Thread.sleep(20)
            for (i in 0 until size step 2) { val v = (6000 * kotlin.math.sin(i * 0.2)).toInt(); audio[offset + i] = v.toByte(); audio[offset + i + 1] = (v shr 8).toByte() }
            bytes.addAndGet(size)
            return size
        }
    })
    return bytes
}
