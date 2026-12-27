package dev.mako.vita.protocol

/** What an open thread is doing, as far as someone who listens needs to know. */
data class ThreadActivity(val status: Status, val requestId: String?, val runId: String?, val runStatus: String?) {
    enum class Status { Working, Approval, Input, Idle }
}

/** What the open thread shows, from its conversation and from the thread list. */
data class ActivityInput(
    val approvalId: String?,
    val inputId: String?,
    /** Secret and link cards are known to the thread list alone. */
    val listedRequestId: String?,
    val listedInput: Boolean,
    val working: Boolean,
    val runId: String?,
    val runStatus: String?,
)

/**
 * Decides what a screen reader says when the open thread's turn changes. The first state is a
 * silent starting point, so opening a thread never repeats what already happened.
 */
class StatusAnnouncer {
    private val cards = HashSet<String>()
    private var before: ThreadActivity? = null

    /** The run of the turn under way, "" until it is known, or null between turns. */
    private var turn: String? = null
    private var settled: String? = null
    private var idleRun: String? = null

    fun next(input: ActivityInput): String? {
        val card = input.approvalId ?: input.inputId
        // A card leaves before the list hears of the answer, so a listed request it showed is that same one.
        val request = card ?: if (input.listedRequestId in cards) before?.requestId else input.listedRequestId
        if (card != null) cards += card
        val status = when {
            input.approvalId != null -> ThreadActivity.Status.Approval
            input.inputId != null || input.listedInput -> ThreadActivity.Status.Input
            input.working -> ThreadActivity.Status.Working
            else -> ThreadActivity.Status.Idle
        }
        return next(ThreadActivity(status, request, input.runId, input.runStatus))
    }

    fun next(now: ThreadActivity): String? {
        val previous = before
        before = now
        val idle = now.status == ThreadActivity.Status.Idle
        val idleBefore = idleRun
        if (idle && now.runStatus !in starting) idleRun = now.runId
        val newRun = now.runId.takeIf { !idle && now.runStatus in active && now.runId != idleRun }
        val outcome = outcome(now.runStatus)
        if (previous == null) {
            turn = if (idle) null else newRun ?: ""
            settled = now.runId.takeIf { outcome != null }
            return null
        }
        if (!idle) {
            val began = turn == null || (newRun != null && turn != "" && newRun != turn)
            if (began || turn == "") turn = newRun ?: ""
            val repeats = previous.status == now.status && previous.requestId == now.requestId
            return when (now.status) {
                ThreadActivity.Status.Approval -> threadWords.sayNeedsApproval().takeUnless { repeats }
                ThreadActivity.Status.Input -> threadWords.sayNeedsInput().takeUnless { repeats }
                else -> threadWords.sayWorking().takeIf { began }
            }
        }
        if (turn == null) {
            // A run that ended unheard is history, or the next failed message would claim it.
            if (outcome != null) settled = now.runId
            return null
        }
        if (now.runStatus == "rolled_back") {
            turn = null
            settled = now.runId
            return null
        }
        // Work can stop a moment before its run settles.
        if (outcome == null) return null
        if (now.runId == settled) {
            turn = null
            return null
        }
        // The last turn's run settling late is not how this turn ends.
        if (turn == "" && now.runId == idleBefore) {
            settled = now.runId
            return null
        }
        turn = null
        settled = now.runId
        return outcome
    }

    private companion object {
        val active = setOf("preparing", "starting", "running", "waiting")
        val starting = setOf("queued", "preparing", "starting")

        fun outcome(status: String?): String? = when (status) {
            "completed" -> threadWords.sayDone()
            "failed" -> threadWords.sayFailed()
            "interrupted", "cancelled" -> threadWords.sayStopped()
            else -> null
        }
    }
}
