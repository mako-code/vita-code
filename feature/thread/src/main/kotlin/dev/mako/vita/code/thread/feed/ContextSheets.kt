package dev.mako.vita.code.thread

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ReviewSourceButton
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Quote
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonObject

/** Puts text on the clipboard. Android itself shows what was copied. */
internal fun ThreadHost.copy(text: String, html: String? = null) = graph.copy(text, html)

internal fun Graph.copy(text: String, html: String? = null) {
    val clip = if (html == null) ClipData.newPlainText(null, text) else ClipData.newHtmlText(null, text, html)
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

/** What a piece of context says, for reading and copying. */
internal fun contextText(record: JsonObject): String {
    val pull = record["pullRequest"].obj()
    return listOfNotNull(
        record["comment"].str() ?: record["text"].str() ?: record["content"].str() ?: record["excerpt"].str(),
        record["filePath"].str()?.let { path -> listOfNotNull(path, record["rangeLabel"].str()).joinToString(" ") },
        record["diff"].str(),
        pull?.let { "${it["title"].str().orEmpty()}\n${it["url"].str().orEmpty()}" },
        record["pageUrl"].str() ?: record["url"].str(),
    ).filter { it.isNotBlank() }.joinToString("\n\n").ifEmpty { record["label"].str().orEmpty() }
}

/** Opens what a chip in a message stands for: the file, the thread, or the words it carries. */
internal fun ThreadHost.openContext(record: JsonObject) {
    val label = record["label"].str().orEmpty()
    val attachment = record["attachmentId"].str()
    val threadId = record["threadId"].str()
    val path = record["path"].str()
    when (record["kind"].str()) {
        "file", "image" -> if (attachment != null) return navigator.open(Route.Attachment(environmentId, attachment, record["name"].str() ?: label, record["mimeType"].str().orEmpty(), record["sizeBytes"].long(), this.threadId))
        "thread" -> if (threadId != null) return navigator.open(Route.Thread(record["environmentId"].str() ?: environmentId, threadId, label))
        "mention", "skill" -> if (path != null) return navigator.open(Route.File(environmentId, cwd ?: "/", path, this.threadId, record["line"].long()?.toInt()))
    }
    val text = contextText(record)
    val code = record["kind"].str() == "terminal" || record["kind"].str() == "element"
    navigator.sheet { close ->
        Panel(label.ifEmpty { say(R.string.thread_context) }) {
            val words = Modifier.padding(horizontal = 24.dp)
            val comment = record["comment"].str() ?: record["text"].str()
            val diff = record["diff"].str()
            if (!diff.isNullOrBlank()) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (!comment.isNullOrBlank()) SelectionContainer { BasicText(comment, words.padding(bottom = 12.dp), style = Vita.type.body.copy(color = Vita.colors.ink)) }
                    record["filePath"].str()?.let { dev.mako.vita.code.ui.Text(it, Vita.type.small, words.padding(bottom = 8.dp), color = Vita.colors.muted) }
                    CodeTile(diff, "diff", Modifier.padding(horizontal = 12.dp))
                }
            } else if (code) {
                CodeTile(text, null, Modifier.padding(horizontal = 12.dp))
            } else {
                SelectionContainer(words.fillMaxWidth().weight(1f, fill = false).heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    BasicText(text, style = Vita.type.body.copy(color = Vita.colors.ink))
                }
            }
            ReviewSourceButton(connection, shell?.projectId, record, close, words.padding(top = 16.dp))
            Button(say(R.string.thread_copy), Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 20.dp), Tone.Quiet) { copy(text); close() }
        }
    }
}

/** A quoted passage with the words around it. */
internal fun ThreadHost.openQuote(quote: Quote, onShow: () -> Unit) = navigator.sheet { close ->
    val colors = Vita.colors
    Panel(say(R.string.thread_quote)) {
        SelectionContainer {
            BasicText(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = colors.faint)) { append(quote.prefix) }
                    append(quote.text)
                    withStyle(SpanStyle(color = colors.faint)) { append(quote.suffix) }
                },
                Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState()), style = Vita.type.body.copy(color = colors.ink),
            )
        }
        quote.comment?.let { dev.mako.vita.code.ui.Text(it, Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = colors.muted) }
        Button(say(R.string.thread_show_in_conversation), Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 16.dp)) { close(); onShow() }
        Button(say(R.string.thread_copy_quote), Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 10.dp), Tone.Quiet) { copy(quote.text); close() }
    }
}
