package dev.mako.vita.protocol

/** How far a machine's clock runs ahead of the phone's, so a running timer is right when either is off. */
class ServerClock {
    /** Milliseconds to add to the phone's time. Null until the machine has told its time. */
    @Volatile var offset: Long? = null
        private set

    /**
     * The machine stamped [server] between the request and its answer, so the offset lies in that window.
     * The one nearest zero is kept: clocks that agree count as equal, whatever the network took.
     */
    @Synchronized
    fun record(server: Long?, asked: Long, received: Long) {
        offset = when {
            server == null -> null
            server > received -> server - received
            server < asked -> server - asked
            else -> 0
        }
    }

    /** A time the machine wrote is never in its own future, which corrects an offset that has become too low. */
    @Synchronized
    fun observe(server: Long, received: Long) {
        val current = offset ?: return
        if (received + current < server) offset = server - received
    }

    fun at(phone: Long): Long = phone + (offset ?: 0)
}
