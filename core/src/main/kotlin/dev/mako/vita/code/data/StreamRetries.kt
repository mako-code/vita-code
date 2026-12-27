package dev.mako.vita.code.data

private const val FirstPauseMs = 250L
private const val MostDoublings = 6

private fun nowMs() = System.nanoTime() / 1_000_000

/** How long to wait before a stream that ended without an error is asked for again. One that lasted begins anew. */
internal class StreamPauses(private val clock: () -> Long = ::nowMs) {
    private var began = clock()
    private var short = 0

    fun began() { began = clock() }

    fun next(): Long {
        if (clock() - began >= LastedMs) short = 0
        return FirstPauseMs shl (short++).coerceAtMost(MostDoublings)
    }

    companion object {
        const val LastedMs = 30_000L
    }
}

/**
 * Counts how often streamed text did not line up. After a few times in short order whole texts are asked for, which
 * can't miss a part. Belongs to one connection: the next one begins with text by its parts again.
 */
internal class TextGaps(private val clock: () -> Long = ::nowMs) {
    private var recent = 0
    private var last = 0L

    /** Whether to ask for text by its parts. */
    val deltas: Boolean get() = recent < Most || clock() - last >= ForgottenMs

    /** Takes note of a gap. Returns how long to wait before the text is read again. */
    fun missed(): Long {
        val now = clock()
        if (now - last >= ForgottenMs) recent = 0
        last = now
        recent++
        // A server that sends parts nobody asked for must not be asked in a tight loop.
        return if (recent <= Most) 0 else FirstPauseMs shl (recent - Most - 1).coerceAtMost(MostDoublings)
    }

    companion object {
        const val Most = 2
        const val ForgottenMs = 60_000L
    }
}
