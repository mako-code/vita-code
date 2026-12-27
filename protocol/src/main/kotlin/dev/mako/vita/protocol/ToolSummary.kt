package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class T3ToolCallsSummary(val label: String, val failedCount: Int)

internal class ToolSummaryItem(val input: JsonObject?, val output: JsonObject?, val outcome: String) {
    fun id(key: String): String? = output?.get(key).toolId() ?: input?.get(key).toolId()
}

internal fun JsonElement?.toolId(): String? = str()?.takeIf { it.toolText() != null }

/** Calls that name the same thing count once. Each call that names nothing counts by itself. */
internal fun countToolEntities(ids: List<String?>): Int = ids.filterNotNull().toSet().size + ids.count { it == null }

/**
 * One line for several calls of the same [action], such as "Sent 2 messages to 1 thread". Only the
 * completed ones count, unless none completed.
 */
fun summarizeT3ToolCalls(action: String, calls: List<T3ToolSummaryCall>): T3ToolCallsSummary {
    val items = calls.map { call ->
        val result = readToolResult(call.output)
        ToolSummaryItem(readToolInput(call.input), result.data, if (result.failed) "failed" else call.outcome)
    }
    val completed = items.filter { it.outcome == "completed" }
    val failed = items.count { it.outcome == "failed" }
    val done = completed.isNotEmpty()
    val selected = completed.ifEmpty { items }
    val label = when (action) {
        "thread-read" -> readThreads(selected, done)
        "thread-wait" -> waitedOnThreads(selected, done)
        "thread-send" -> sentMessages(selected, done)
        "thread-create" -> createdThreads(selected, done)
        "attachment-send" -> sentAttachments(selected, done)
        "link-pr" -> linkedPullRequests(selected, done)
        "unlink-pr" -> unlinkedPullRequests(selected, done)
        "create-pr" -> openedPullRequests(selected, done)
        "merge-pr" -> mergedPullRequests(selected, done)
        "write-pr-guides" -> return startedGuides(selected, done, failed)
        "ci-rerun" -> return rerunChecks(selected, done, failed)
        else -> threadWords.toolCalls(action, done, ToolSummaryRows[action]?.count(selected) ?: selected.size)
    }
    return T3ToolCallsSummary(label, failed)
}

/** How many threads the calls name, or null when one of them names none. */
private fun threadCount(calls: List<ToolSummaryItem>): Int? = calls.map(ToolThreads).takeIf { null !in it }?.toSet()?.size

private fun readThreads(calls: List<ToolSummaryItem>, done: Boolean): String {
    val threads = threadCount(calls)
    return when {
        threads == null -> if (done) threadWords.readThreadsTimes(calls.size) else threadWords.triedReadThreadsTimes(calls.size)
        done -> threadWords.readThreads(threads)
        else -> threadWords.triedReadThreads(threads)
    }
}

private fun waitedOnThreads(calls: List<ToolSummaryItem>, done: Boolean): String {
    val threads = threadCount(calls)
    return when {
        threads == null -> if (done) threadWords.waitedOnThreadsTimes(calls.size) else threadWords.triedWaitOnThreadsTimes(calls.size)
        done -> threadWords.waitedOnThreads(threads)
        else -> threadWords.triedWaitOnThreads(threads)
    }
}

private fun sentMessages(calls: List<ToolSummaryItem>, done: Boolean): String {
    val messages = countToolEntities(calls.map { it.output?.get("messageId").toolId() })
    val threads = threadCount(calls)
    if (messages == threads && messages > 1) return if (done) threadWords.sentMessageToEach(threads) else threadWords.triedMessageToEach(threads)
    val sent = if (done) threadWords.sentMessages(messages) else threadWords.triedMessages(messages)
    return if (threads == null) sent else threadWords.sentMessagesTo(sent, threadWords.threadCount(threads))
}

private fun createdThreads(calls: List<ToolSummaryItem>, done: Boolean): String {
    val created = HashSet<String>()
    val known = done && calls.all { call ->
        (call.output?.get("threads").arr() ?: listOf(call.output)).all { thread ->
            val fields = thread.obj()
            fields?.get("status").str() == "rolled_back" || fields?.get("threadId").toolId()?.also(created::add) != null
        }
    }
    return if (known) {
        threadWords.createdThreads(created.size)
    } else {
        threadWords.requestedThreads(calls.size)
    }
}

private fun sentAttachments(calls: List<ToolSummaryItem>, done: Boolean): String {
    val byMessage = LinkedHashMap<String, Int>()
    calls.forEachIndexed { index, call ->
        byMessage[call.output?.get("messageId").toolId() ?: "call-$index"] = call.input?.get("attachments").arr()?.size ?: 0
    }
    val threads = threadCount(calls)?.let(threadWords::threadCount)
    if (0 in byMessage.values) return when {
        threads == null -> if (done) threadWords.sentAttachmentsTimes(calls.size) else threadWords.triedAttachmentsTimes(calls.size)
        done -> threadWords.sentAttachmentsToTimes(calls.size, threads)
        else -> threadWords.triedAttachmentsToTimes(calls.size, threads)
    }
    val files = byMessage.values.sum()
    val sent = if (done) threadWords.sentAttachments(files) else threadWords.triedAttachments(files)
    return if (threads == null) sent else threadWords.sentMessagesTo(sent, threads)
}

/** A single call acts on one pull request. A batch says how many, unless its result was too large to keep. */
private fun changedPullRequests(calls: List<ToolSummaryItem>, countKey: String): Int? {
    val counts = calls.map { call ->
        call.output?.get(countKey).number()?.toInt()
            ?: if (call.input != null && ("url" in call.input || "number" in call.input)) 1 else null
    }
    return if (null in counts) null else counts.sumOf { it ?: 0 }
}

private fun linkedPullRequests(calls: List<ToolSummaryItem>, done: Boolean): String {
    val count = changedPullRequests(calls, "linkedCount")
    return when {
        count == null -> if (done) threadWords.linkedSomePulls() else threadWords.triedLinkSomePulls()
        done -> threadWords.linkedPulls(count)
        else -> threadWords.triedLinkPulls(count)
    }
}

private fun unlinkedPullRequests(calls: List<ToolSummaryItem>, done: Boolean): String {
    val count = changedPullRequests(calls, "unlinkedCount")
    return when {
        count == null -> if (done) threadWords.unlinkedSomePulls() else threadWords.triedUnlinkSomePulls()
        done -> threadWords.unlinkedPulls(count)
        else -> threadWords.triedUnlinkPulls(count)
    }
}

private fun openedPullRequests(calls: List<ToolSummaryItem>, done: Boolean): String {
    // An open pull request for the branch is returned rather than duplicated.
    val existing = calls.count { it.output?.get("created").toolIsFalse() }
    val opened = calls.size - existing
    return when {
        !done -> threadWords.triedOpenPulls(calls.size)
        opened == 0 -> threadWords.foundOpenPulls(existing)
        existing == 0 -> threadWords.openedPulls(opened)
        else -> threadWords.openedPullsFound(opened, existing)
    }
}

private fun mergedPullRequests(calls: List<ToolSummaryItem>, done: Boolean): String {
    val queued = calls.count { toolMergeIsQueued(it.input, it.output) }
    val merged = calls.size - queued
    return when {
        !done -> threadWords.triedMergePulls(calls.size)
        merged == 0 -> threadWords.queuedPulls(queued)
        queued == 0 -> threadWords.mergedPulls(merged)
        else -> threadWords.mergedPullsQueued(merged, queued)
    }
}

private fun wroteGuides(times: Int, done: Boolean): String = when {
    done -> if (times == 1) threadWords.startedWritingGuidesOnce() else threadWords.startedWritingGuides(times)
    else -> if (times == 1) threadWords.triedWritingGuidesOnce() else threadWords.triedWritingGuides(times)
}

/** One call starts many guides, and reports a refusal per guide rather than failing. */
private fun startedGuides(calls: List<ToolSummaryItem>, done: Boolean, failedCalls: Int): T3ToolCallsSummary {
    val guides = calls.flatMap { it.output?.get("guides").arr().orEmpty() }
    val refused = guides.count { it.obj()?.get("outcome").str() == "failed" }
    val started = guides.size - refused
    val label = when {
        guides.isEmpty() -> wroteGuides(calls.size, done)
        started == 0 -> threadWords.guidesNotStarted(refused)
        refused > 0 -> if (done) threadWords.startedGuidesFailed(started, refused) else threadWords.triedGuidesFailed(started, refused)
        done -> threadWords.startedGuides(started)
        else -> threadWords.triedGuides(started)
    }
    return T3ToolCallsSummary(label, failedCalls + refused)
}

/** A host can refuse to run a check again, such as one outside its CI. */
private fun rerunChecks(calls: List<ToolSummaryItem>, done: Boolean, failedCalls: Int): T3ToolCallsSummary {
    val lists = calls.mapNotNull { it.output?.get("checks").arr() }
    val checks = lists.flatten()
    val rerun = checks.count { it.obj()?.get("rerun").toolIsTrue() }
    val refused = checks.size - rerun
    val label = when {
        !done -> threadWords.triedRerunCi(calls.size)
        // An empty list means no check had failed, so nothing was asked of the host.
        checks.isEmpty() && lists.isNotEmpty() -> threadWords.noFailedChecks()
        checks.isEmpty() -> threadWords.reranCi(calls.size)
        rerun == 0 -> threadWords.checksNotRerun(refused)
        refused > 0 -> threadWords.reranChecksRefused(rerun, refused)
        else -> threadWords.reranChecks(rerun)
    }
    return T3ToolCallsSummary(label, failedCalls + refused)
}
