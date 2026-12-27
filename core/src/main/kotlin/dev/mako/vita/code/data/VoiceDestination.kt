package dev.mako.vita.code.data

import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/** Where recordings are turned into text when it is not this phone. */
@Serializable
data class VoiceDestination(
    val environmentId: String,
    /** openai, xai, openrouter or elevenlabs, through that machine's key. Null is a model on the machine itself. */
    val provider: String? = null,
    val model: String? = null,
    val id: String = UUID.randomUUID().toString(),
)

/**
 * The user's permission to send their voice somewhere. It lives in the vault and is only valid
 * together with a mark in the settings, so half of a restored backup never turns it back on.
 */
class VoiceChoice(private val vault: Vault, private val prefs: Prefs) {
    private val _destination = MutableStateFlow<VoiceDestination?>(null)

    /** Null means on this phone. */
    val destination: StateFlow<VoiceDestination?> = _destination.asStateFlow()

    /** Reads the saved choice. Touches the disk. */
    fun load() {
        val saved = vault.read(FileName, VoiceDestination.serializer())
        _destination.value = saved?.takeIf { it.id == prefs[mark] }
    }

    /** Call off the main thread, after the user agreed to send recordings there. */
    fun choose(next: VoiceDestination?) {
        _destination.value = null
        prefs[mark] = ""
        if (next == null) {
            vault.delete(FileName)
            return
        }
        // The user decides anew here, so an older choice that cannot be read does not stand in the way.
        vault.write(FileName, VoiceDestination.serializer(), next, over = true)
        prefs[mark] = next.id
        _destination.value = next
    }

    private companion object {
        const val FileName = "voice-destination"
        val mark = pref("voiceDestinationMark", "")
    }
}
