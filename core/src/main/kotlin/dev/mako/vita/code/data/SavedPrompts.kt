package dev.mako.vita.code.data

import dev.mako.vita.protocol.letterEnd
import dev.mako.vita.protocol.nameModels
import dev.mako.vita.protocol.replaceReferences
import java.util.UUID
import kotlinx.serialization.Serializable

/** Words the user keeps to send again. */
@Serializable
data class SavedPrompt(val id: String, val name: String, val text: String, val pinned: Boolean = false) {
    /** What the name does not say, on one line. */
    val rest: String get() = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ").removePrefix(name.removeSuffix("…")).trimStart(' ', '.', ',', ':', ';', '。', '：')

    /** The same as it is read, with the names of the [models] it mentions. */
    fun readable(models: Map<String, String>): SavedPrompt {
        val words = nameModels(text, models)
        return if (words == text) this else copy(name = if (name == SavedPrompts.nameOf(text)) SavedPrompts.nameOf(words) else nameModels(name, models), text = words)
    }
}

/** The user's own prompts, newest first. They stay on this phone. */
object SavedPrompts {
    val all = pref("savedPrompts", emptyList<SavedPrompt>())

    /** Keeps [message]. A chip becomes its name, since what it stands for belongs to that one message. False when it was there already. */
    fun save(prefs: Prefs, message: String): Boolean {
        val text = replaceReferences(message) { it.label }.trim()
        if (text.isEmpty() || prefs[all].any { it.text == text }) return false
        prefs[all] = listOf(SavedPrompt(UUID.randomUUID().toString(), nameOf(text), text)) + prefs[all]
        return true
    }

    /** An empty [name] is made from the words again. */
    fun change(prefs: Prefs, id: String, name: String, text: String) {
        if (text.isBlank()) return
        prefs[all] = prefs[all].map { if (it.id == id) it.copy(name = name.trim().ifEmpty { nameOf(text) }, text = text.trim()) else it }
    }

    fun pin(prefs: Prefs, id: String, pinned: Boolean) {
        prefs[all] = prefs[all].map { if (it.id == id) it.copy(pinned = pinned) else it }
    }

    fun remove(prefs: Prefs, id: String) { prefs[all] = prefs[all].filter { it.id != id } }

    /** The first line, up to a whole word. */
    internal fun nameOf(text: String): String {
        val line = text.trim().lineSequence().first().trim().trimEnd('.', ':', '。', '：')
        if (line.length <= NameLength) return line
        val cut = line.take(letterEnd(line, NameLength))
        val space = cut.lastIndexOf(' ')
        return (if (space > NameLength / 2) cut.take(space) else cut).trimEnd(' ', ',', ';', '.', ':', '。') + "…"
    }

    private const val NameLength = 40
}
