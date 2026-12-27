package dev.mako.vita.code.data

import dev.mako.vita.protocol.RouteKind
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** What became of one try. [soon] says that trying again may help. */
internal sealed interface Tried<out T> {
    class Connected<T>(val live: T) : Tried<T>
    class Failed(val soon: Boolean) : Tried<Nothing>
}

/** The order for one attempt, and the route that was put first because it worked last. */
internal class RoutePlan(val routes: List<SavedRoute>, val first: String?)

/**
 * The route that worked last leads, whatever the saved order: a home address the phone has left would hold up
 * every reconnect. The better ones follow it and take over beside the open connection once they answer. A relay
 * can't be asked beforehand, so one that was saved above stays above.
 */
internal fun List<SavedRoute>.leadingWith(id: String?, cooling: Set<String> = emptySet()): RoutePlan {
    val at = indexOfFirst { it.id == id }
    if (at < 0 || id in cooling || take(at).any { it.isRelay }) return RoutePlan(this, null)
    return RoutePlan(listOf(this[at]) + take(at) + drop(at + 1), id)
}

/**
 * Finds the first route that connects. All are asked at once for a public sign of life, and one that is silent
 * holds up nobody for longer than [headStartMs]. Once a farther direct route has answered, a near one that is
 * still silent gets [graceMs] more, since it would have been quicker if it were there.
 */
internal class RouteRace<D : Any, T : Any>(
    private val check: suspend (SavedRoute) -> D?,
    private val connect: suspend (SavedRoute, D?) -> Tried<T>,
    private val headStartMs: Long = 500,
    private val graceMs: Long = 100,
) {
    private class Asked<D>(val route: SavedRoute, val answer: Deferred<D?>)

    /** [turn] counts the attempts, so that among silent routes another one comes first each time. */
    suspend fun run(plan: RoutePlan, cooling: Set<String> = emptySet(), turn: Int = 0): T? {
        val (cold, warm) = plan.routes.partition { it.id in cooling }
        return tier(warm, plan.first, turn) ?: tier(cold, null, turn)
    }

    private suspend fun tier(routes: List<SavedRoute>, first: String?, turn: Int): T? {
        if (routes.isEmpty()) return null
        if (routes.size == 1) return (connect(routes.single(), null) as? Tried.Connected)?.live
        return coroutineScope { race(routes, first, turn).also { coroutineContext.cancelChildren() } }
    }

    private val SavedRoute.near get() = kind == RouteKind.Loopback || kind == RouteKind.Lan

    private suspend fun CoroutineScope.race(routes: List<SavedRoute>, first: String?, turn: Int): T? {
        val asked = routes.map { route -> Asked(route, async { if (route.isRelay) null else check(route) }) }
        var soon = false
        suspend fun attempt(route: SavedRoute, answer: D?): T? = when (val tried = connect(route, answer)) {
            is Tried.Connected -> tried.live
            is Tried.Failed -> null.also { if (tried.soon) soon = true }
        }

        val farAnswered = CompletableDeferred<Unit>()
        asked.filter { !it.route.near && !it.route.isRelay }.forEach { far -> launch { if (far.answer.await() != null) farAnswered.complete(Unit) } }
        val patience = async { delay(headStartMs) }
        val nearPatience = async { withTimeoutOrNull(headStartMs) { farAnswered.await(); delay(graceMs) } }

        val late = ArrayList<Asked<D>>()
        val silent = ArrayList<Asked<D>>()
        var start = 0
        while (start < asked.size) {
            var end = start + 1
            // Two home networks are as good as each other, so whichever answers first is taken.
            if (asked[start].route.id != first) while (end < asked.size && asked[end].route.kind == asked[start].route.kind) end++
            val group = asked.subList(start, end).toMutableList()
            val limit: Deferred<*> = if (asked[start].route.near) nearPatience else patience
            while (group.isNotEmpty()) {
                val ready = select<Asked<D>?> {
                    group.forEach { one -> one.answer.onAwait { one } }
                    limit.onAwait { null }
                }
                if (ready == null) {
                    late += group
                    break
                }
                group -= ready
                val answer = ready.answer.await()
                if (answer == null && !ready.route.isRelay) silent += ready else attempt(ready.route, answer)?.let { return it }
            }
            start = end
        }
        while (late.isNotEmpty()) {
            val ready = select<Asked<D>> { late.forEach { one -> one.answer.onAwait { one } } }
            late -= ready
            val answer = ready.answer.await()
            if (answer == null) silent += ready else attempt(ready.route, answer)?.let { return it }
        }
        // They were given their time. A closer look at each is only worth it when nothing else can be repeated.
        val order = asked.filter { it in silent }.map { it.route }
        val shift = if (order.size > 1) turn % order.size else 0
        for (route in order.drop(shift) + order.take(shift)) {
            if (soon) break
            attempt(route, null)?.let { return it }
        }
        return null
    }
}
