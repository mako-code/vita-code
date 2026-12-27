package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.VoiceDestination
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.SpeechFormat
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.speechRequest
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.widenPcm16
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/** Something went wrong with a recording. The message is for the user. */
internal class VoiceException(message: String, val quiet: Boolean = false, /** A computer could do it instead, if the user chooses one. */ val elsewhere: Boolean = false) : Exception(message)

internal val nothingHeard get() = VoiceException(Language.resources.getString(R.string.composer_no_speech_was_detected), quiet = true)

/** Turns sound into text while it is still being spoken, or once it is all there. */
internal interface VoiceEngine : AutoCloseable {
    val language: String

    /** True when it opens the microphone itself and must not be handed any sound. */
    val listens: Boolean get() = false

    /** True once it has given up or finished by itself, so that recording can stop too. */
    val over: Boolean get() = false

    /** Gets ready to listen. [say] tells the user about anything that takes a while. */
    suspend fun prepare(say: (String) -> Unit)

    /** Takes sound as it comes. Called on the recording thread. */
    fun hear(buffer: ByteArray, count: Int) = Unit

    suspend fun finish(whole: ByteArray): String
}

/** A model on a paired computer, or a cloud service through that computer's key. */
internal class MachineEngine(private val connection: EnvironmentConnection, private val destination: VoiceDestination) : VoiceEngine {
    override val language = "auto"

    override suspend fun prepare(say: (String) -> Unit) = guard {
        val provider = destination.provider
        if (provider != null) {
            val keys = connection.get("/api/voice/cloud/keys").obj()
            if (keys?.get(provider).bool() != true) throw VoiceException(Language.resources.getString(R.string.composer_has_no_key_add_one_in_voice, connection.saved.label, label(provider)))
        } else {
            val status = connection.get("/api/voice/status").obj()
            if (status?.get("supported").bool() == false) throw VoiceException(Language.resources.getString(R.string.composer_cant_transcribe_speech, connection.saved.label))
            if (status?.get("state").str() == "missing-model") throw VoiceException(Language.resources.getString(R.string.composer_has_no_speech_model_yet_download_one, connection.saved.label))
        }
    }

    override suspend fun finish(whole: ByteArray): String = guard {
        val narrow = connection.descriptor.value?.has("voicePcm16") == true
        val body = withContext(Dispatchers.Default) { if (narrow) speechRequest(whole, SpeechFormat.Pcm16) else speechRequest(widenPcm16(whole), SpeechFormat.Float32) }
            .toRequestBody("application/octet-stream".toMediaType())
        val provider = destination.provider
        val answer = if (provider == null) connection.post("/api/voice/transcribe", body, timeoutMs = 10 * 60_000L)
        else connection.post("/api/voice/cloud/$provider/transcribe", body, destination.model?.let { mapOf("model" to it) }.orEmpty(), 130_000)
        val text = (answer as? JsonObject)?.get("text").str() ?: (answer as? JsonObject)?.get("transcript").str()
        text?.trim()?.ifEmpty { null } ?: throw nothingHeard
    }

    override fun close() = Unit

    private suspend fun <T> guard(block: suspend () -> T): T = try {
        block()
    } catch (error: HttpStatusException) {
        throw VoiceException(error.message?.takeIf { error.saysWhy } ?: Language.resources.getString(R.string.composer_could_not_transcribe_that, connection.saved.label))
    } catch (_: IOException) {
        throw VoiceException(Language.resources.getString(R.string.composer_isnt_connected_nothing_was_sent_anywhere_else, connection.saved.label))
    }

    private fun label(provider: String) = when (provider) {
        "openai" -> "OpenAI"
        "xai" -> "xAI"
        "openrouter" -> "OpenRouter"
        "elevenlabs" -> "ElevenLabs"
        else -> provider
    }
}
