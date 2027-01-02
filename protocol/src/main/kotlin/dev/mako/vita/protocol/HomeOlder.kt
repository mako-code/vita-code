package dev.mako.vita.protocol

/** Where a page of older settled threads starts. The time is the server's own text. */
data class SettledCursor(val settledAt: String, val threadId: String? = null) {
    val millis: Long = java.time.Instant.parse(settledAt).toEpochMilli()
}

/** The older settled threads read from one machine so far. [frontier] is null once there are no more. */
data class OlderPages(val rows: List<ThreadShell> = emptyList(), val frontier: SettledCursor?, val state: State = State.Ready) {
    enum class State { Ready, Loading, Failed }
}

fun ThreadShell.isOlderSettled(before: Long): Boolean =
    lineage.listed && delegatedFrom == null && settledOverride == "settled" && settledAt != null && settledAt < before

/**
 * Where a shelf over several machines must stop: the highest place from which one of them could
 * still send older threads. Below it, rows not loaded yet might belong in between. A machine that
 * failed holds nobody back.
 */
fun settledFrontier(pages: Collection<OlderPages>): SettledCursor? = pages.filter { it.state != OlderPages.State.Failed }.mapNotNull { it.frontier }
    // On a tie a cursor with an id stops above one without, and a smaller id stops higher.
    .maxWithOrNull(compareBy<SettledCursor> { it.millis }.thenBy { it.threadId != null }.thenByDescending { it.threadId.orEmpty() })

fun ThreadShell.isAbove(frontier: SettledCursor?): Boolean {
    if (frontier == null) return true
    val at = settledAt ?: return true
    return !(at < frontier.millis || (frontier.threadId != null && at == frontier.millis && id > frontier.threadId))
}

/** How many settled threads the servers still hold back: their counts minus the rows already here. */
fun unloadedSettled(older: Map<String, OlderSettled?>, threads: List<HomeThread>, inScope: (String, String) -> Boolean): Int {
    var count = 0
    for ((environmentId, cut) in older) {
        if (cut == null) continue
        val total = cut.counts.filterKeys { inScope(environmentId, it) }.values.sum()
        val loaded = threads.count { it.environmentId == environmentId && inScope(environmentId, it.shell.projectId) && it.shell.isOlderSettled(cut.beforeMillis) }
        count += maxOf(0, total - loaded)
    }
    return count
}

/** The machines to ask for one more page while the shelf shows fewer than [wanted] rows. */
fun machinesToPage(pages: Map<String, OlderPages>, listed: Int, wanted: Int): List<String> {
    if (listed >= wanted) return emptyList()
    val frontier = settledFrontier(pages.values) ?: return emptyList()
    return pages.filterValues { it.state == OlderPages.State.Ready && it.frontier == frontier }.keys.toList()
}
