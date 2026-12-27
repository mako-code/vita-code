package dev.mako.vita.code.data

import kotlinx.coroutines.CompletableDeferred

/** How soon a text is wanted. What the user touched something for comes first. */
private val SmartFeature.rank: Int
    get() = when (this) {
        SmartFeature.Polish, SmartFeature.Reply, SmartFeature.CatchUp -> 0
        SmartFeature.Summary -> 1
        SmartFeature.Recap -> 2
        SmartFeature.Progress -> 3
    }

/** Whether it is only written when the user touches something for it. The rest the app writes by itself. */
internal val SmartFeature.asked: Boolean get() = rank == 0

/** No place was free for something that is not worth waiting for. */
internal class SmartBusy : Exception()

/**
 * The places at one computer, where every text is a process of its own. Two are written at a time. What the app does
 * by itself takes one at most, so whoever asks for something finds the other one free. A line of live progress never
 * waits: by then it would be old.
 */
internal class SmartTurns {
    private class Waiting(val rank: Int, val turn: CompletableDeferred<Unit>)

    private var asked = 0
    private var byItself = 0
    private val line = ArrayList<Waiting>()

    private fun fits(rank: Int) = asked + byItself < Most && (rank == 0 || byItself == 0)

    /** Whether something the app does by itself could begin now. */
    @Synchronized
    fun free(): Boolean = fits(1) && line.isEmpty()

    @Synchronized
    private fun enter(rank: Int): CompletableDeferred<Unit>? {
        if (fits(rank) && line.none { it.rank <= rank }) {
            take(rank)
            return null
        }
        if (rank == SmartFeature.Progress.rank) throw SmartBusy()
        return CompletableDeferred<Unit>().also { turn -> line.add(line.count { it.rank <= rank }, Waiting(rank, turn)) }
    }

    private fun take(rank: Int) { if (rank == 0) asked++ else byItself++ }

    @Synchronized
    private fun leave(rank: Int) {
        if (rank == 0) asked-- else byItself--
        while (true) {
            val next = line.firstOrNull { fits(it.rank) } ?: return
            line -= next
            take(next.rank)
            next.turn.complete(Unit)
        }
    }

    /** Gives a place in the line up. False when its turn had come already, and then it has to be given back. */
    @Synchronized
    private fun giveUp(turn: CompletableDeferred<Unit>): Boolean = line.removeAll { it.turn === turn }

    suspend fun <T> take(feature: SmartFeature, block: suspend () -> T): T {
        val rank = feature.rank
        enter(rank)?.let { turn ->
            try {
                turn.await()
            } catch (gone: Throwable) {
                if (!giveUp(turn)) leave(rank)
                throw gone
            }
        }
        try {
            return block()
        } finally {
            leave(rank)
        }
    }

    private companion object { const val Most = 2 }
}
