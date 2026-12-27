package dev.mako.vita.protocol

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** One turn of an agent and what went into it. Work of its helpers is in threads of their own. */
@Serializable
data class TurnUse(
    /** The account it ran with, as its computer calls it. */
    val instanceId: String,
    val model: String?,
    val startedAt: Long,
    val endedAt: Long? = null,
    /** Null when the agent did not say. */
    val tokens: TokenCounts? = null,
) {
    val lasted: Long? get() = endedAt?.let { it - startedAt }?.takeIf { it > 0 }
}

/** Reads the turns of a thread from a slice with `providerTurns` and `providerThreads`. */
fun readTurns(projection: JsonObject): List<TurnUse> {
    val accounts = projection["providerThreads"].arr().orEmpty().mapNotNull { it.obj() }.associate { it["id"].str() to it["providerInstanceId"].str() }
    return projection["providerTurns"].arr().orEmpty().mapNotNull { row ->
        val turn = row.obj() ?: return@mapNotNull null
        val started = instant(turn["startedAt"].str()) ?: return@mapNotNull null
        val said = turn["turnTokenUsage"].obj()
        // A command that ran on the computer itself is no work of a model.
        if (said?.get("localCommand").bool() == true) return@mapNotNull null
        val input = said?.get("inputTokens").long()
        val output = said?.get("outputTokens").long()
        val cached = said?.get("cachedInputTokens").long() ?: 0
        val written = said?.get("cacheCreationTokens").long() ?: 0
        TurnUse(
            accounts[turn["providerThreadId"].str()].orEmpty(), said?.get("models").arr()?.firstOrNull().str() ?: turn["model"].str(), started, instant(turn["completedAt"].str()),
            // The input a turn names already has what was read from and written to the cache in it.
            if (input == null && output == null) null else TokenCounts(((input ?: 0) - cached - written).coerceAtLeast(0), cached, written, output ?: 0, said?.get("reasoningTokens").long() ?: 0),
        )
    }
}

private fun instant(iso: String?): Long? = iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

/**
 * What a token of each kind is worth with one model, worked out from what a computer says the model's use is worth.
 * So a turn is priced by the same list as the total, also where somebody set prices of their own there.
 */
class TokenPrices private constructor(private val each: CostByType) {
    fun worth(tokens: TokenCounts): Double =
        tokens.uncachedInputTokens * each.input + tokens.cachedInputTokens * each.cacheRead + tokens.cacheCreationTokens * each.cacheWrite + tokens.outputTokens * each.output

    /** A missing category rate must not make part of a helper request look free. */
    fun coveredWorth(tokens: TokenCounts): Double? {
        if (tokens.uncachedInputTokens > 0 && each.input <= 0 ||
            tokens.cachedInputTokens > 0 && each.cacheRead <= 0 ||
            tokens.cacheCreationTokens > 0 && each.cacheWrite <= 0 ||
            tokens.outputTokens > 0 && each.output <= 0
        ) return null
        return worth(tokens).takeIf { it.isFinite() && it > 0 }
    }

    companion object {
        /** By model. One whose use has no price is not in it. */
        fun of(entries: List<UsageEntry>): Map<String, TokenPrices> = entries.groupBy { it.bucket.model }.mapNotNull { (model, all) ->
            val split = all.map { it.bucket }.filter { it.unpricedRecords == 0L && it.categoryCostUsd != null }
            if (split.isEmpty()) {
                // The agent named one sum for everything, so every token gets the same part of it.
                val whole = all.map { it.bucket }.filter { it.unpricedRecords == 0L && it.costUsd > 0 }
                val each = whole.sumOf { it.costUsd } / whole.sumOf { it.totals.total }.coerceAtLeast(1)
                return@mapNotNull if (each > 0) model to TokenPrices(CostByType(each, each, each, each)) else null
            }
            val tokens = split.fold(TokenCounts()) { sum, it -> sum + it.totals }
            val cost = split.fold(CostByType()) { sum, it -> sum + it.categoryCostUsd!! }
            fun each(cost: Double, count: Long) = if (count > 0) cost / count else 0.0
            model to TokenPrices(CostByType(each(cost.input, tokens.uncachedInputTokens), each(cost.cacheRead, tokens.cachedInputTokens), each(cost.cacheWrite, tokens.cacheCreationTokens), each(cost.output, tokens.outputTokens)))
        }.toMap()
    }
}
