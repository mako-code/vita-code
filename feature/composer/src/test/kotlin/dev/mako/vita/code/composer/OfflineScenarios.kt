package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import android.Manifest
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionSupport
import android.speech.SpeechRecognizer
import androidx.compose.foundation.layout.Column
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.MicrophoneEntry
import dev.mako.vita.code.data.MicrophoneKind
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.data.Upload
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ModelSelection
import java.io.File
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
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowSpeechRecognizer

/** What can go wrong with a recording apart from the words. C-254, C-255, C-257 to C-260. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceEdgesTest {
    private val stage = Stage()

    @After fun end() = stage.end()

    @Test
    fun `recordings outlive their screen and end with the app`() = with(stage) {
        undrawn(); microphone()
        val app = RuntimeEnvironment.getApplication()
        val audio = app.getSystemService(AudioManager::class.java)
        fun device(type: Int) = AudioDeviceInfoBuilder.newBuilder().setType(type).build()
        shadowOf(audio).setInputDevices(listOf(device(AudioDeviceInfo.TYPE_USB_HEADSET), device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)))
        // Robolectric has no way to make a built-in one.
        fun chosen() = chooseMicrophone(audio, graph.prefs)?.type
        chosen()
        for ((kind, type) in listOf(MicrophoneKind.Wired to AudioDeviceInfo.TYPE_USB_HEADSET, MicrophoneKind.Bluetooth to AudioDeviceInfo.TYPE_BLUETOOTH_SCO)) {
            graph.prefs[DevicePrefs.microphones] = listOf(MicrophoneEntry(kind)); assertEquals(type, chosen())
        }
        assertEquals("new ones are remembered", 3, graph.prefs[DevicePrefs.microphones].size)
        shadowOf(audio).setInputDevices(listOf(device(AudioDeviceInfo.TYPE_USB_HEADSET)))
        graph.prefs[DevicePrefs.microphones] = listOf(MicrophoneEntry(MicrophoneKind.Bluetooth), MicrophoneEntry(MicrophoneKind.Wired))
        assertEquals("the next in line when the first is gone", AudioDeviceInfo.TYPE_USB_HEADSET, chosen())

        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        fun recognizer() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        val draft = graph.drafts.open(Drafts.thread("m", "t"))
        val returned = ArrayList<String>()
        show { Column { DictationStatus(draft); DictationButton(draft) } }
        tap("Dictate"); until("it listens", 15_000) { sees("Recording") }

        // Elsewhere a pill stays, leads back and can finish.
        show { DictationPill("another", { returned += it }) }
        until("the pill") { sees("Go back to the message being dictated") }
        tap("Go back to the message being dictated"); assertEquals(listOf(draft.key), returned)
        recognizer().triggerOnSegmentResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("from afar")) })
        turn(600); tap("Finish recording"); recognizer().triggerOnEndOfSegmentedSession()
        until("the words arrive", 20_000) { "from afar" in draft.string }

        // The app goes to the background: the recording stops and says so.
        show { Column { DictationStatus(draft); DictationButton(draft) } }
        val before = draft.string
        tap("Dictate"); until("it listens", 15_000) { sees("Recording") }
        away(); until("it says so") { sees("Recording stopped because the app went to the background.") }
        assertEquals(before, draft.string); turn(3_000); assertTrue("it stays until read", sees("Recording stopped")); tap("Dismiss")

        // What the phone's recogniser may lack.
        fun support(build: RecognitionSupport.Builder.() -> Unit) = RecognitionSupport.Builder().apply(build).build()
        fun ask(answer: RecognitionSupport) { val old = ShadowSpeechRecognizer.getLatestSpeechRecognizer(); tap("Dictate"); until("it asks") { ShadowSpeechRecognizer.getLatestSpeechRecognizer() !== old }; turn(200); recognizer().triggerSupportResult(answer) }
        val previous = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        tap("Dictate")
        until("preparing on device") { ShadowSpeechRecognizer.getLatestSpeechRecognizer() !== previous }
        Dictation.of(graph).cancel()
        until("cancel releases the pending recognizer") { recognizer().isDestroyed }
        assertEquals(before, draft.string)
        ask(support { addPendingOnDeviceLanguage("en-US") })
        until("it comes") { sees("Android is downloading English for speech. Try again when it is done.") }
        assertTrue("release the recognizer when setup fails", recognizer().isDestroyed)
        tap("Dismiss")
        ask(support { addSupportedOnDeviceLanguage("de-DE") })
        until("not this one") { sees("This phone can’t transcribe English.") }
        assertTrue("release the recognizer when setup fails", recognizer().isDestroyed)
        tap("Dismiss")
        for ((error, words) in listOf(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS to "may not use the microphone", SpeechRecognizer.ERROR_TOO_MANY_REQUESTS to "busy", SpeechRecognizer.ERROR_SERVER to "could not transcribe that")) {
            ask(support { addInstalledOnDeviceLanguage("en-US") }); until("it listens") { sees("Recording") }
            recognizer().triggerOnError(error); until(words) { sees(words) }; tap("Dismiss")
        }

        // Not allowed for good: the way to Android's settings.
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        tap("Dictate"); turn(300)
    }
}

/** Files and pasted text in a draft, and what goes when a computer goes. C-71, C-86, C-89 to C-93, C-248. */
internal class DraftFilesTest : StandInTest(make = { StandInMac("""{"attachmentUploads":true,"fileAttachments":{"maxUploadBytes":50000000},"peerLinks":true}""") }) {
    private fun picture(side: Int, format: android.graphics.Bitmap.CompressFormat = android.graphics.Bitmap.CompressFormat.PNG) =
        java.io.ByteArrayOutputStream().also { android.graphics.Bitmap.createBitmap(side, side / 2, android.graphics.Bitmap.Config.ARGB_8888).compress(format, 90, it) }.toByteArray()

    @Test
    fun `what goes into a draft and out again`() = with(stage) {
        mac.answers["peerLinks.names"] = { json("""{"links":[{"environmentId":"far","label":"Office Mac"}]}""") }
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }
        type("@Off"); until("the other computer") { sees("Office Mac") }; tap("Office Mac", first = true)
        assertTrue(draft().string, "Office Mac" in draft().string)
        draft().clear(); turn(200)

        // Large pictures are made smaller, unless the user wants them as they are.
        fun size(name: String) = android.graphics.BitmapFactory.decodeFile(graph.drafts.files.of(draft().files.last { it.name.startsWith(name) }).path).width
        attach("big.png", bytes = picture(3_000)); assertEquals(2_000, size("big")); assertEquals("alone it needs no chip", "", draft().string.trim())
        attach("small.png", bytes = picture(300)); assertEquals(300, size("small"))
        graph.prefs[DevicePrefs.resizeImages] = false; attach("whole.png", bytes = picture(2_600)); assertEquals(2_600, size("whole"))
        graph.prefs[DevicePrefs.resizeImages] = true
        attach("odd.webp", bytes = picture(200, @Suppress("DEPRECATION") android.graphics.Bitmap.CompressFormat.WEBP))
        val count = draft().files.size
        attach("small.png", bytes = picture(300)); assertEquals("the same one twice is one", count, draft().files.size)
        draft().clear(); turn(200)

        // More than fits is said and left out.
        val many = (1..103).map { index -> Uri.fromFile(File(folder, "n$index.txt").also { it.writeText("file $index") }) }
        val said = wait { importShared(graph, draft(), host.id, many) }
        assertEquals(100, draft().files.size); assertTrue("3" in said.orEmpty())
        draft().files.toList().forEach { graph.uploads.drop(host.id, it) }; draft().clear(); turn(200)

        // A long paste becomes a file, the next one another.
        repeat(2) { round ->
            activityClip("line $round ".repeat(5_000)); paste()
            until("it is folded") { draft().files.size == round + 1 }
        }
        assertEquals(listOf("pasted-text.txt", "pasted-text-2.txt"), draft().files.map { it.name })
        assertTrue(draft().files.all { it.pasted })

        // The computer is removed: drafts, files and waiting messages go with it.
        val file = graph.drafts.files.of(draft().files.first()); assertTrue(file.exists())
        until("up") { draft().files.all { state(it) is Upload.Done } }
        val key = Drafts.thread(host.id, "t")
        val attached = draft().files.map { it.id }
        awaitSaved(key) { saved -> saved.files.map { it.id } == attached }
        host.stop(); turn(300)
        wait { graph.outbox.send(host.id, "t", OutgoingMessage(text = "Later", model = ModelSelection("codex", "m"))) }
        assertEquals(1, graph.outbox.entries.value.size)
        wait { graph.outbox.forget(host.id) }
        assertTrue(graph.outbox.entries.value.isEmpty())
        until("the draft is gone") { draft().files.isEmpty() && draft().string.isEmpty() }
        val again = dev.mako.vita.code.data.Graph(RuntimeEnvironment.getApplication(), scope)
        wait { again.drafts.awaitLoaded() }
        assertTrue("the vault was readable", again.drafts.whole)
        val restored = again.drafts.open(key)
        assertEquals("", restored.string)
        assertTrue("no attachments come back", restored.files.isEmpty())
    }

    private fun activityClip(text: String) = stage.clip(android.content.ClipData.newPlainText("text", text))
}
