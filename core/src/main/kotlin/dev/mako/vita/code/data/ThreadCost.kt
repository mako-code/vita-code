package dev.mako.vita.code.data

import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TokenPrices
import dev.mako.vita.protocol.UsageReport
import dev.mako.vita.protocol.usageBook

/** What went into something, and how much of it has a price. */
data class Costs(val tokens: Long = 0, /** Null while nothing of it has a known price. */ val worth: Double? = null, val unpriced: Boolean = false) {
    operator fun plus(other: Costs) = Costs(tokens + other.tokens, if (worth == null && other.worth == null) null else (worth ?: 0.0) + (other.worth ?: 0.0), unpriced || other.unpriced)
}

/** What one thread has used so far, with the work of its helpers. The same turns and prices make the sum on the page about usage. */
data class ThreadCost(val turns: Int, val all: Costs, val helpers: Costs?, /** By the id of the model, what cost most first. */ val models: List<Pair<String, Costs>>)

/** Adds up [threads], as they were read for the thread [root], at the [prices] of their computer. */
fun threadCost(root: String, threads: Map<String, ThreadTurns>, prices: Map<String, TokenPrices>): ThreadCost {
    class Use(val thread: String, val model: String?, val costs: Costs)
    val uses = threads.flatMap { (id, thread) ->
        thread.turns.map { turn ->
            // Some agents add to the name how much a model can remember, which its price does not depend on.
            val model = turn.model?.let { if (it in prices) it else it.substringBefore('[') }
            val worth = turn.tokens?.let { prices[model]?.worth(it) }
            Use(id, model, Costs(turn.tokens?.total ?: 0, worth, unpriced = worth == null && (turn.tokens?.total ?: 0) > 0))
        }
    }
    fun List<Use>.sum() = fold(Costs()) { sum, it -> sum + it.costs }
    val (own, helping) = uses.partition { it.thread == root }
    return ThreadCost(
        own.size, uses.sum(), if (helping.isEmpty()) null else helping.sum(),
        uses.filter { it.model != null && it.costs.tokens > 0 }.groupBy { it.model!! }.mapValues { it.value.sum() }.toList()
            .sortedWith(compareByDescending<Pair<String, Costs>> { it.second.worth ?: -1.0 }.thenByDescending { it.second.tokens }),
    )
}

/**
 * Reads what [threadId] has used. Prices need a right of their own, and without it only tokens are known. A model that was
 * not used lately has its price further back, and that takes the computer longer to read.
 */
suspend fun UsageStore.costOf(connection: EnvironmentConnection, threadId: String, onPart: (ThreadCost) -> Unit): ThreadCost {
    val threads = loadThread(connection, threadId)
    fun sum(prices: Map<String, TokenPrices>) = threadCost(threadId, threads, prices)
    var cost = sum(emptyMap())
    if (connection.scopes.value?.contains(Scope.DiagnosticsRead.wire) == false) return cost
    for (ask in listOf(UsageAsk.Recent, UsageAsk.Ever)) {
        if (!cost.all.unpriced) break
        onPart(cost)
        load(connection, ask)
        val summary = answers.value[connection.id to ask]?.summary ?: continue
        val next = sum(TokenPrices.of(usageBook(listOf(UsageReport(connection.id, "", summary))).entries))
        if (next.all.worth != null) cost = next
    }
    return cost
}
