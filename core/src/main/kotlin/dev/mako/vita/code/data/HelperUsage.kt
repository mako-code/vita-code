package dev.mako.vita.code.data

import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TokenCounts
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray

/** Aggregate only. Never persist prompts, answers, thread ids or account names. */
@Serializable
data class HelperUsage(
    val machine: String,
    val model: String,
    val tokens: TokenCounts,
    val estimated: Boolean,
    val requests: Int = 1,
)

// Only for routes without turn accounting. Count UTF-8 bytes without allocating an encoded prompt.
internal fun textTokens(text: String): Long {
    var bytes = 0L
    var i = 0
    while (i < text.length) {
        val point = text.codePointAt(i)
        bytes += when {
            point < 128 -> 1
            point < 2048 -> 2
            point < 65536 -> 3
            else -> 4
        }
        i += Character.charCount(point)
    }
    return (bytes + 3) / 4
}

/** A reused progress thread contains older turns. Never use cumulative context-window figures. */
internal fun ThreadState.helperUsage(machine: String, model: String, before: Set<String>): HelperUsage? {
    val current = runs.filter { it.id !in before }.map { it.id }.toSet()
    val mine = attempts.filter { it.runId in current }
    val turns = providerTurns.filter { row ->
        before.isEmpty() || mine.any { it.id == row["runAttemptId"].str() || it.providerTurnId != null && it.providerTurnId == row["id"].str() }
    }
    if (turns.isEmpty()) return null
    var sum = TokenCounts()
    val models = mutableSetOf<String>()
    for (row in turns) {
        val use = row["turnTokenUsage"].obj() ?: return null
        val input = use["inputTokens"].long() ?: return null
        val output = use["outputTokens"].long() ?: return null
        val read = use["cachedInputTokens"].long() ?: 0
        val written = use["cacheCreationTokens"].long() ?: 0
        if (read < 0 || written < 0 || input < read || input - read < written || output < 0) return null
        sum += TokenCounts(input - read - written, read, written, output)
        val reported = (use["models"] as? JsonArray)?.mapNotNull { it.str() }.orEmpty()
        models += reported.ifEmpty { listOf(row["model"].str() ?: model) }
    }
    return HelperUsage(machine, models.singleOrNull().orEmpty(), sum, estimated = false)
}
