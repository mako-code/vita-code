package dev.mako.vita.code.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** What a thread asked when somebody last saw its card, so that the card is whole at the next start. The [item] and its [request] are as the feature wrote them. */
@Serializable
data class AskedCard(val environmentId: String, val threadId: String, val item: JsonObject, val request: JsonObject? = null, val approvals: Int = 1)

/** The cards that ask something, one for each thread. Nothing of a computer that was removed stays. */
class AskedCards(private val prefs: Prefs) {
    fun of(environmentId: String, threadId: String): AskedCard? = prefs[Cards].find { it.environmentId == environmentId && it.threadId == threadId }

    /** Null once nothing is asked there. */
    @Synchronized
    fun keep(environmentId: String, threadId: String, card: AskedCard?) {
        val before = prefs[Cards]
        val next = listOfNotNull(card) + before.filterNot { it.environmentId == environmentId && it.threadId == threadId }
        if (next.toSet() != before.toSet()) prefs[Cards] = next.take(Most)
    }

    fun forget(environmentId: String) = retain(environmentId, emptySet())

    /** Only what the [threads] ask that are still there. */
    @Synchronized
    fun retain(environmentId: String, threads: Set<String>) {
        val before = prefs[Cards]
        fun gone(card: AskedCard) = card.environmentId == environmentId && card.threadId !in threads
        if (before.any(::gone)) prefs[Cards] = before.filterNot(::gone)
    }

    private companion object {
        val Cards = pref("askedCards", emptyList<AskedCard>())

        /** More than anybody sees at once. */
        const val Most = 12
    }
}
