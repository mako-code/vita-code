package dev.mako.vita.code.settings

import dev.mako.vita.protocol.WireJson
import kotlinx.serialization.Serializable

/** Something this app is built from. [file] is its license text among the app's assets. */
@Serializable
data class BundledPart(
    val name: String, val version: String? = null, val license: String, val file: String, val source: String, val notice: String? = null,
    /** The libraries this stands for, as `group:name:version`. */
    val modules: List<String> = emptyList(),
) {
    fun matches(query: String): Boolean = has(query, name, license, *modules.toTypedArray())

    /** Whether a link means this part, by its name, a library in it or its file. */
    fun isCalled(key: String): Boolean = (listOf(name, file.substringAfterLast('/').substringBeforeLast('.')) + modules + modules.map { it.substringBeforeLast(':') }).any { it.equals(key.trim(), ignoreCase = true) }

    companion object {
        /** Written by `tools/licenses.py` from what the release app is linked with. */
        const val ListFile = "libraries.json"

        fun read(text: String): List<BundledPart> = WireJson.decodeFromString(text)
    }
}

/** License files break their lines for a wide terminal. This joins them again, so they wrap to the screen. */
internal fun unwrapped(text: String): String = buildString {
    var before = ""
    for (line in text.lines()) {
        val words = line.trim()
        val joins = before.length >= 45 && words.isNotEmpty() && !Regex("""^([-*•=#]|\(?\w{1,3}[.)]\s|\d+\.|Copyright)""").containsMatchIn(words)
        if (isNotEmpty()) append(if (joins) " " else "\n")
        append(words)
        before = words
    }
}
