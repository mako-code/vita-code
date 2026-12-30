package dev.mako.vita.code.watch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What an agent asked while its thread was on screen. Whoever leaves the app for [leftMs] without an answer is told of it by [tell],
 * which runs in [scope]. Leaving and holding exclude each other, so nothing is held that no timer will ever look at.
 */
internal class HeldAlerts<T : Any>(
    private val scope: CoroutineScope,
    private val leftMs: Long,
    private val wait: suspend (Long) -> Unit = { delay(it) },
    private val tell: suspend (T) -> Unit,
) {
    // All of these are only touched under the lock of this object.
    private val held = LinkedHashMap<Pair<String, String>, T>()
    private var there = false
    private var leaving: Job? = null

    /** The app is in front, or was left. Coming back ends the wait, and the next time somebody leaves it starts anew. */
    @Synchronized
    fun inFront(now: Boolean) {
        if (there == now) return
        there = now
        leaving?.cancel()
        leaving = if (now || held.isEmpty()) null else scope.launch {
            wait(leftMs)
            while (true) {
                val next = next() ?: break
                // Taken is taken: whoever comes back now must not leave it half told.
                withContext(NonCancellable) { tell(next) }
            }
        }
    }

    /** False when the app is not in front any more. Then nobody sees the question, and it has to be told at once. */
    @Synchronized
    fun hold(thread: Pair<String, String>, alert: T): Boolean {
        if (there) held[thread] = alert
        return there
    }

    @Synchronized
    fun remove(thread: Pair<String, String>): T? = held.remove(thread)

    /** Lets go of all that a computer asked which is the user's no more. */
    @Synchronized
    fun forget(environmentId: String) { held.keys.removeAll { it.first == environmentId } }

    /** One at a time, so what is answered while another is told is still let go. A wait that was ended gets nothing, however late it notices. */
    private fun CoroutineScope.next(): T? = synchronized(this@HeldAlerts) {
        if (!isActive) return null
        val thread = held.keys.firstOrNull() ?: return null
        held.remove(thread)
    }
}
