package dev.mako.vita.protocol

/**
 * Keeps a list still while machines report back after a reconnect. The rows of all of them change
 * once, together, instead of jumping for each machine.
 */
class SteadyRows {
    class Machine(val shell: Shell, val answering: Boolean)
    class Shown(val shells: Map<String, Shell>, /** When to look again without news. */ val nextAt: Long?, val holding: Set<String>)

    private var shown: Map<String, Shell> = emptyMap()
    private var since: Long? = null
    private var releasedAt: Long? = null

    /** [answering] is a machine whose connection is up or being made. [force] shows everything now. */
    fun step(machines: Map<String, Machine>, now: Long, force: Boolean = false): Shown {
        val syncing = machines.filter { (id, machine) ->
            val before = shown[id]
            // A first list has nothing to hold still, and one that is not live but has not moved is only waiting.
            machine.answering && !machine.shell.live && before != null && before.sequence >= 0
        }.keys
        val moved = syncing.any { shown[it]?.threads !== machines.getValue(it).shell.threads } ||
            (since != null && machines.any { (id, machine) -> shown[id]?.threads !== machine.shell.threads })
        if (syncing.isEmpty() || force) {
            since = null
            releasedAt = null
            return show(machines, emptySet(), null)
        }
        if (since == null) {
            if (!moved) return show(machines, emptySet(), null)
            since = now
        }
        val start = since ?: now
        if (now < start + HoldMs && releasedAt == null) return Shown(keep(machines), start + HoldMs, machines.keys)
        // The others go ahead. Machines still catching up keep their old rows a little longer.
        val released = releasedAt ?: now.also { releasedAt = it }
        if (now < released + LateMs) return show(machines, syncing, released + LateMs)
        return show(machines, emptySet(), null)
    }

    private fun keep(machines: Map<String, Machine>) = machines.mapValues { (id, machine) -> shown[id] ?: machine.shell }

    private fun show(machines: Map<String, Machine>, held: Set<String>, nextAt: Long?): Shown {
        shown = machines.mapValues { (id, machine) -> if (id in held) shown[id] ?: machine.shell else machine.shell }
        return Shown(shown, nextAt, held)
    }

    private companion object {
        const val HoldMs = 3_000L
        const val LateMs = 5_000L
    }
}

/**
 * Lets the rows of a long list change places at a pace a person can follow. A row always says what is true, but it
 * stays where it is while a hand is near, and all who have to go then go together.
 */
class ListPacer<T>(private val keyOf: (T) -> String) {
    /** [nextAt] is when to look again without any news. */
    class Step<T>(val items: List<T>, val nextAt: Long?)

    private var shown: List<T>? = null
    private var turn: Int? = null
    private var movedAt = 0L

    /** [turn] changes with everything the user does to the list, which shows at once. So does a row that [crosses] to or from another list. */
    fun step(items: List<T>, turn: Int, now: Long, held: Boolean, crosses: Boolean = false): Step<T> {
        val before = shown.orEmpty()
        val same = before.map(keyOf) == items.map(keyOf)
        val asked = shown == null || turn != this.turn || crosses
        if (same || asked || !held && now - movedAt >= Between) {
            if (!same && !asked) movedAt = now
            this.turn = turn
            shown = items
            return Step(items, null)
        }
        val fresh = items.associateBy(keyOf)
        val still = before.map { fresh[keyOf(it)] ?: it }
        shown = still
        return Step(still, if (held) null else movedAt + Between)
    }

    /** Starts over, for a list that was out of sight. */
    fun forget() {
        shown = null
        movedAt = 0
    }

    private companion object {
        const val Between = 2_500L
    }
}
