package dev.mako.vita.code.data

import kotlinx.serialization.Serializable

/** What is kept of a marked message, for while the conversation is not loaded that far back. [turn] and [asked] say where it belongs. */
@Serializable
data class MarkWords(val words: String, val turn: String? = null, val asked: String? = null)

/** One pairing with a computer. The same computer paired anew is another one. */
val SavedEnvironment.pairing: String get() = "$id/$mediaKey"

/**
 * The excerpts of marked messages, by the pairing they were read through and then by chat and message. They are words
 * of a conversation, so they go with their pairing. [paired] says whether one still stands.
 */
class MarkExcerpts(private val prefs: Prefs, private val paired: (String) -> Boolean) {
    /** Takes over [changed], where null forgets one. Nothing new is kept without the right to read chats ([reads]), or for a pairing that is gone. */
    @Synchronized
    fun keep(pairing: String, changed: Map<String, MarkWords?>, reads: Boolean) {
        val before = prefs[All]
        val own = LinkedHashMap(before[pairing].orEmpty())
        // An open chat can still tell of its marks after its computer was removed.
        val adds = reads && paired(pairing)
        for ((key, words) in changed) if (words == null) own.remove(key) else if (adds) own[key] = words
        val next = if (own.isEmpty()) before - pairing else before + (pairing to own)
        if (next != before) prefs[All] = next
    }

    /** For a computer that was removed. */
    fun forget(environmentId: String) = drop { it.substringBeforeLast('/') == environmentId }

    /** Only what was read through one of the [living] pairings. Ask for this only when all saved computers are known. */
    fun retain(living: Set<String>) = drop { it !in living }

    @Synchronized
    private fun drop(gone: (String) -> Boolean) {
        val before = prefs[All]
        if (before.keys.any(gone)) prefs[All] = before.filterKeys { !gone(it) }
    }

    companion object {
        val All = pref("markWords", emptyMap<String, Map<String, MarkWords>>())
    }
}
