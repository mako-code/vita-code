package dev.mako.vita.code.settings

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ReadAloudSettings
import dev.mako.vita.code.data.VoiceDestination
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import java.util.Locale
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowTextToSpeech

private fun voice(name: String) = Voice(name, Locale.US, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, emptySet())

/** A phone that also has a voice of its own choice, which the usual stand-in lacks. */
@Implements(TextToSpeech::class)
class SpeakingPhone : ShadowTextToSpeech() {
    @Implementation fun getDefaultVoice(): Voice = voice("usual")
}

/** Dictation and reading aloud, with a computer behind them that answers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-420dpi", shadows = [SpeakingPhone::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpeechPagesTest {
    private val tool = ToolMac()
    private val mac = tool.mac
    private lateinit var stage: ToolStage

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        tool.close()
        ShadowTextToSpeech.reset()
    }

    private fun answer(path: String, body: () -> String) { mac.pages[path] = { MockResponse.Builder().code(200).body(body()).build() } }

    @Test fun `signing in to OpenRouter goes on after the connection slept`() {
        answer("/api/voice/cloud/keys") { """{"openrouter":false}""" }
        answer("/api/voice/synthesis/openrouter/models") { """{"apiKeyProvider":"openrouter","models":[]}""" }
        answer("/api/voice/cloud/openrouter/sign-in") { """{"authorizationUrl":"https://openrouter.ai/auth","state":"s1"}""" }
        answer("/api/voice/cloud/openrouter/sign-in/code") { "{}" }
        stage = ToolStage("/${SettingsPages.ReadAloud}", tool, more = { prefs[DevicePrefs.readAloud] = ReadAloudSettings("openrouter", StandInMac.Id) })
        stage.until("the way to sign in") { stage.row("Sign in with OpenRouter") != null }
        stage.touch("Sign in with OpenRouter")
        stage.until("the field for the code") { stage.field("Code from OpenRouter") != null }
        val host = stage.page.graph.environments.connections.value!!.single()
        mac.away = true
        stage.until("it is gone") { host.link.value != Link.Online }
        stage.page.turn(30)
        assertNotNull("the field is still there", stage.field("Code from OpenRouter"))
        mac.away = false
        stage.until("it is back") { host.wake(); host.link.value == Link.Online }
        stage.page.turn(30)
        stage.type("Code from OpenRouter", "abc")
        stage.touch("Continue")
        stage.until("the code was sent") { mac.visits.any { it.url.encodedPath.endsWith("/sign-in/code") } }
        assertEquals("""{"state":"s1","code":"abc"}""", mac.visits.last { it.url.encodedPath.endsWith("/sign-in/code") }.body?.utf8())
    }

    @Test fun `a download begun in the list is seen on the page beneath it`() {
        var state = "downloadable"
        answer("/api/voice/status") { """{"supported":true,"state":"missing-model"}""" }
        answer("/api/voice/models") { """{"models":[{"id":"small","name":"Small","size":1000,"downloaded":500,"state":"$state","recommended":true,"languages":["en"]}]}""" }
        mac.pages["/api/voice/models/download"] = {
            state = "downloading"
            MockResponse.Builder().code(200).headersDelay(8, TimeUnit.SECONDS).body("{}").build()
        }
        stage = ToolStage("/${SettingsPages.Voice}", tool, more = { voice.choose(VoiceDestination(StandInMac.Id)) })
        stage.until("the model is offered") { stage.row("Download Small") != null }
        stage.touch("Model on the computer")
        stage.until("the list") { stage.row("Small") != null }
        stage.touch("Small")
        stage.touch("Download")
        assertNull("the list is closed", Nowhere.raised)
        stage.until("the page says how far it is") { stage.state("Model on the computer").orEmpty().startsWith("Downloading Small") }
        assertNull("and offers it no more", stage.row("Download Small"))
        assertEquals(1, mac.visits.count { it.url.encodedPath.endsWith("/download") })
    }

    @Test fun `the standard voice is heard again after another was tried`() {
        ShadowTextToSpeech.addVoice(voice("usual"))
        ShadowTextToSpeech.addVoice(voice("deep"))
        stage = ToolStage("/${SettingsPages.ReadAloud}", tool, more = { prefs[DevicePrefs.readAloud] = ReadAloudSettings("system", voice = "deep") })
        val engine = Shadow.extract<ShadowTextToSpeech>(ShadowTextToSpeech.getLastTextToSpeechInstance())
        engine.onInitListener.onInit(TextToSpeech.SUCCESS)
        stage.page.turn(10)
        stage.touch("Play a sample")
        assertEquals("deep", engine.currentVoice?.name)
        assertEquals(1, engine.spokenTextList.size)
        stage.touch("Voice")
        stage.touch("Standard")
        stage.touch("Play a sample")
        assertEquals(2, engine.spokenTextList.size)
        assertEquals("usual", engine.currentVoice?.name)
        assertTrue(Shadow.extract<ShadowTextToSpeech>(ShadowTextToSpeech.getLastTextToSpeechInstance()) === engine)
    }

    @Test fun `voice uses the configured vault only for a valid path and on request`() {
        answer("/api/voice/cloud/keys") { """{"openrouter":false}""" }
        answer("/api/voice/synthesis/openrouter/models") { """{"apiKeyProvider":"openrouter","models":[]}""" }
        val save = "/api/voice/cloud/openrouter/key"
        answer(save) { "{}" }
        mac.config = mac.config.withKeyAccount(true)
        val check = "server.checkSecretSource"
        mac.answers[check] = { json("""{"_tag":"Resolved"}""") }
        stage = ToolStage("/${SettingsPages.ReadAloud}", tool, more = { prefs[DevicePrefs.readAloud] = ReadAloudSettings("openrouter", StandInMac.Id) })
        with(stage) {
            until("the source") { row("Team vault") != null }
            touch("Team vault")
            val label = "Reference to the OpenRouter key"
            until("the path") { field(label) != null }
            type(label, "op://invalid")
            until("feedback") { says("op://vault/item/field") }
            assertTrue(mac.visits.none { it.url.encodedPath == save })
            type(label, "op://Team/Read/key")
            assertTrue(heard(check).isEmpty())
            touch("Check reference")
            until("the path resolves") { says("Reference found") }
            touch("Save")
            until("saved") { mac.visits.any { it.url.encodedPath == save } }
            val body = mac.visits.single { it.url.encodedPath == save }.body!!.utf8()
            assertEquals(json("""{"key":{"provider":"team","reference":"op://Team/Read/key"}}"""), json(body))
        }
    }
}
