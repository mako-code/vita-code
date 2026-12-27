package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put

/**
 * How far this phone has read a computer's log of events. A computer restored from a backup gives the same numbers out
 * again for other events, so [sequence] is only good together with [log], the name it came with. Servers up to
 * 22 December 2026 name no log.
 */
data class LogPlace(val sequence: Long, val log: String?) {
    /**
     * Whether an answer that goes on from here, without a snapshot, is about the log this place is in. The computer
     * names its log in [said], and leaves it out when it is the one it was asked with. That is never so after it
     * started again, since each start is a log of its own that knows where the ones before ended. So a computer that
     * [startedAgain] and says nothing knows no logs at all, and the number may mean anything to it.
     */
    fun goesOn(said: String?, startedAgain: Boolean): Boolean = when {
        log == null -> said == null
        said == null -> !startedAgain
        else -> true
    }
}

/** From where the thread can be asked for on, by a computer that names its log [now]. Null when it has to be read anew. */
fun ThreadState.placeIn(now: String?): LogPlace? =
    if (sequence < 0 || !resumes || (eventLogId == null) != (now == null)) null else LogPlace(sequence, eventLogId)

/** Whether the list has come to [sequence], which the computer gave while its log was [log]. In a new log everything from the one before was said. */
fun Shell.reached(sequence: Long, log: String?): Boolean = this.sequence >= sequence || live && eventLogId != log

/** Asks for what came after [place]. The number never goes out without the name of its log, when it has one. */
fun JsonObjectBuilder.putPlace(place: LogPlace?) {
    if (place == null) return
    put("afterSequence", place.sequence)
    if (place.log != null) put("eventLogId", place.log)
}
