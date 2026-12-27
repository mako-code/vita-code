package dev.mako.vita.code.thread

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.FeedActivity
import dev.mako.vita.protocol.resolveViewedImageAsset
import dev.mako.vita.protocol.rowLabel

private enum class ResultKind { Files, Commands, Captures }

/** Keep the row light. Only the chosen panel builds its diff, requests output, or decodes an image. */
@Composable
internal fun ResultRow(host: ThreadHost, run: String, result: TurnResults) {
    var open by rememberSaveable(run) { mutableStateOf<ResultKind?>(null) }
    val colors = Vita.colors
    val captures = remember(host, result.captures, host.cwd) {
        result.captures?.let { pair ->
            listOf(pair.first, pair.second).mapNotNull { path ->
                resolveViewedImageAsset(path, host.threadId, host.cwd)?.let {
                    MediaTarget(it.alt, mimeTypeOf(path), AssetRef.media(host.environmentId, it.threadId, it.path), path = it.path)
                }
            }.takeIf { it.size == 2 }
        }
    }
    // A one-file checkpoint can differ from earlier edits in the same run (for example
    // when the agent later reverted a different file). Its name must open that file.
    val file = result.checkpoint?.let { point ->
        point.files.singleOrNull()?.path?.takeIf { (point.filesTotal?.count ?: 1) == 1 }
    }
    val edits = remember(file, result.edits, host.cwd) {
        if (file == null) result.edits else result.edits.filter { change ->
            val path = change.item.fileName
            path == file || host.cwd?.let { path == "${it.trimEnd('/')}/$file" } == true
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (result.hasFiles || result.edits.isNotEmpty()) {
                val point = result.checkpoint
                val count = point?.filesTotal?.count ?: point?.files?.size ?: 0
                val title = when {
                    count == 1 -> point?.files?.singleOrNull()?.path?.substringAfterLast('/')
                    count > 1 -> many(R.plurals.thread_changed_files, count)
                    else -> result.edits.singleOrNull()?.item?.fileName?.substringAfterLast('/')
                } ?: say(R.string.thread_changes)
                ResultChip(Icons.Code, title, colors.ink, open == ResultKind.Files) {
                    if (edits.isEmpty()) host.navigator.open(Route.Review(host.environmentId, host.threadId, file, run))
                    else open = if (open == ResultKind.Files) null else ResultKind.Files
                }
            }
            if (result.commands.isNotEmpty()) {
                val failed = result.failures > 0
                val title = when {
                    failed -> many(R.plurals.thread_failed_commands, result.failures)
                    result.recovered -> say(R.string.thread_checks_retry)
                    else -> say(R.string.thread_checks_passed)
                }
                ResultChip(if (failed) Icons.Warning else Icons.Check, title, if (failed) colors.rose else colors.teal, open == ResultKind.Commands) {
                    open = if (open == ResultKind.Commands) null else ResultKind.Commands
                }
            }
            if (captures != null) ResultChip(Icons.Compare, say(R.string.thread_compare_images), colors.ink, open == ResultKind.Captures) {
                open = if (open == ResultKind.Captures) null else ResultKind.Captures
            }
        }
        AnimatedContent(open, transitionSpec = {
            (fadeIn(Springs.settle()) togetherWith fadeOut(Springs.quick())).using(SizeTransform { _, _ -> Springs.settle() })
        }, label = "Turn result") { panel ->
            when (panel) {
                ResultKind.Captures -> if (captures != null) CapturePair(host, captures)
                ResultKind.Files -> Details(host, edits, run.takeIf { result.hasFiles })
                ResultKind.Commands -> Details(host, result.commands, unresolved = result.unresolved)
                null -> Unit
            }
        }
    }
}

@Composable
private fun ResultChip(icon: String, title: String, tint: Color, active: Boolean, click: () -> Unit) {
    Row(
        Modifier.semantics { selected = active }.press(onClick = click).padding(vertical = 7.dp)
            .background(tint.copy(alpha = if (active) 0.15f else 0.07f), CircleShape)
            .heightIn(min = 34.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, size = 16.dp, color = tint)
        Text(title, Vita.type.small, color = tint, maxLines = 2)
    }
}

@Composable
private fun Details(host: ThreadHost, steps: List<FeedActivity>, run: String? = null, unresolved: Set<String> = emptySet()) {
    if (steps.isEmpty()) return
    var choice by rememberSaveable { mutableStateOf<String?>(null) }
    val current = steps.find { it.id == choice } ?: steps.lastOrNull { it.id in unresolved } ?: steps.last()
    Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (steps.size > 1) {
            val names = remember(steps) {
                val labels = steps.map { host.shortened(rowLabel(it, false)).take(80) }
                if (labels.distinct().size == labels.size) labels else labels.mapIndexed { index, text -> "${index + 1} · $text" }
            }
            Segments(names, steps.indexOf(current), scrolls = true) { choice = steps[it].id }
        }
        AnimatedContent(current, contentKey = { it.id }, transitionSpec = {
            (fadeIn(Springs.settle()) togetherWith fadeOut(Springs.quick())).using(SizeTransform { _, _ -> Springs.settle() })
        }, label = "Tool output") { step -> StepDetail(host, step, Modifier) }
        if (run != null) Text(say(R.string.thread_see_changes), Vita.type.label, Modifier.press {
            host.navigator.open(Route.Review(host.environmentId, host.threadId, runId = run))
        }.padding(horizontal = 8.dp, vertical = 12.dp))
    }
}

/** Fixed bounds let the eye stay on the same pixel when switching versions. */
@Composable
internal fun CapturePair(host: ThreadHost, pair: List<MediaTarget>, modifier: Modifier = Modifier) {
    var page by rememberSaveable(pair[0].key, pair[1].key) { mutableIntStateOf(1) }
    val tabs = listOf(say(R.string.thread_before_view), say(R.string.thread_after_view))
    Column(modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Segments(tabs, page, Modifier.widthIn(max = 360.dp)) { page = it }
        key(pair[page].key) {
            Thumbnail(host, pair[page], tabs[page] + " · " + pair[page].name, Modifier.fillMaxWidth().height(290.dp), scale = ContentScale.Fit) { bounds ->
                host.openGallery(pair.map(::GalleryImage), page, bounds)
            }
        }
    }
}
