package dev.mako.vita.code.review.pull

import androidx.compose.ui.text.TextRange
import dev.mako.vita.code.data.Draft
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.review.Forge
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.agentPrompt
import dev.mako.vita.protocol.review.pullRequestRecord
import dev.mako.vita.protocol.str
import java.util.UUID
import kotlinx.serialization.json.JsonObject

private val Tasks = listOf("explain", "feedback", "conflicts", "watch")

/**
 * Writes a task about a pull request into a message, next to what the user has written. The pull
 * request is attached once, and a task chosen before gives way. False when the message is full.
 */
internal fun Draft.takeTask(task: String, pull: PullDetail, forge: Forge, path: String?, onAttach: (JsonObject) -> Unit = {}): Boolean {
    val record = pullRequestRecord(pull, UUID.randomUUID().toString(), path)
    val attached = liveRecords().any { it["pullRequest"].obj()?.get("url").str() == pull.url && it["filePath"] == record["filePath"] }
    text.edit { selection = TextRange(length) }
    if (!attached) {
        if (!mention(record)) return false
        onAttach(record)
    }
    val prompt = agentPrompt(task, forge)
    val own = Tasks.map { agentPrompt(it, forge) }.filter { it.isNotEmpty() }.fold(string) { text, old -> text.replace(old, "") }.trim()
    val next = listOf(own, prompt).filter { it.isNotEmpty() }.joinToString("\n\n")
    if (next != string.trimEnd()) setText(next)
    return true
}
