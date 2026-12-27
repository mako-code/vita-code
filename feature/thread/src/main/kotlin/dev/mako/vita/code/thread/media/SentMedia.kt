package dev.mako.vita.code.thread

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.FileIcons
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.MdMediaKind
import dev.mako.vita.protocol.PlaylistTypes
import dev.mako.vita.protocol.markdownMediaKind
import dev.mako.vita.protocol.resolveUserMessageFileCards
import dev.mako.vita.protocol.voiceMessageDuration
import kotlinx.serialization.json.JsonObject

private val GenericTypes = setOf("", "application/octet-stream", "binary/octet-stream", "application/unknown")

private fun Attachment.kind(): MdMediaKind? {
    val type = mimeType.substringBefore(';').trim().lowercase()
    return when {
        this.type == "image" -> MdMediaKind.Image
        type == "image/svg+xml" -> null
        type.startsWith("image/") -> MdMediaKind.Image
        type.startsWith("video/") -> MdMediaKind.Video
        type.startsWith("audio/") -> MdMediaKind.Audio.takeIf { type !in PlaylistTypes }
        type in GenericTypes -> markdownMediaKind(name)
        else -> null
    }
}

internal fun isPicture(attachment: Attachment): Boolean = attachment.kind() == MdMediaKind.Image

private fun ThreadHost.target(attachment: Attachment, copy: java.io.File?): MediaTarget {
    val id = mediaParts.sent.uploadedId(attachment) ?: attachment.id
    return MediaTarget(attachment.name, attachment.mimeType.ifEmpty { mimeTypeOf(attachment.name) }, asset = attachmentRef(environmentId, id, attachment.name, attachment.mimeType).takeIf { copy == null }, file = copy)
}

/**
 * Everything that was sent with a message, at the end of the line. Files this phone sent itself are
 * shown from its own copy, so nothing changes on screen when the message arrives.
 */
@Composable
fun SentMedia(host: ThreadHost, attachments: List<Attachment>, context: JsonObject?, modifier: Modifier, messageId: String? = null) {
    if (attachments.isEmpty()) return
    val sent = host.mediaParts.sent
    val unsent by host.graph.outbox.entries.collectAsStateWithLifecycle()
    val targets = remember(sent, attachments, messageId, unsent) {
        attachments.mapIndexed { index, attachment -> host.target(attachment, sent.of(attachment, messageId, index)) }
    }
    val pictures = attachments.indices.filter { isPicture(attachments[it]) }
    val others = attachments.indices.filter { it !in pictures }
    // Files that are the whole message can be kept from right here. Beside words they open first.
    val alone = remember(attachments, context) {
        val text = host.states.value.rows.lastOrNull { it.item.attachments == attachments }?.item?.text
        text != null && resolveUserMessageFileCards(text, attachments, context) != null
    }
    fun open(index: Int, origin: Rect) = host.openGallery(pictures.map { GalleryImage(targets[it]) }, pictures.indexOf(index), origin)
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (pictures.isNotEmpty()) Pictures(
            host, pictures.map { (if (pictures.size == 1) say(R.string.thread_image_2, targets[it].name) else targets[it].name) to targets[it] }, Modifier, alignment = Alignment.End, limit = 360.dp, tallest = if (pictures.size == 1) 400.dp else 440.dp,
        ) { at, origin -> open(pictures[at], origin) }
        others.forEach { index ->
            val attachment = attachments[index]
            val target = targets[index]
            val clip = remember(target) { Clip("sent:${host.environmentId}:${host.threadId}:${attachment.id}", target, attachment.kind() == MdMediaKind.Video) }
            val seconds = remember(attachment) { voiceMessageDuration(attachment.name, attachment.mimeType, attachment.sizeBytes) }
            val origin = rememberOrigin(24.dp, 0.dp)
            val held = Modifier.menuOrigin(origin)
            fun menu() = host.openMediaMenu(target, origin, sizeBytes = attachment.sizeBytes)
            fun openFile(origin: Rect?) {
                if (sent.waiting(attachment) && sent.uploadedId(attachment) == null) host.navigator.toast(say(R.string.thread_opens_once_it_has_reached, attachment.name, host.machine))
                else host.navigator.open(Route.Attachment(host.environmentId, sent.uploadedId(attachment) ?: attachment.id, attachment.name, attachment.mimeType, attachment.fullSizeBytes ?: attachment.sizeBytes, host.threadId), origin, 60f)
            }
            when {
                seconds != null -> VoicePill(host, clip, seconds, attachment.sizeBytes, held, onLongPress = { menu() })
                attachment.kind() == MdMediaKind.Video -> VideoTile(host, clip, rememberThreadAsset(host, target.asset), held, room = 320.dp, onLongPress = { menu() })
                attachment.kind() == MdMediaKind.Audio -> SoundCard(host, clip, say(R.string.thread_sound_size, sizeText(attachment.sizeBytes)), held, onLongPress = { menu() }, onOpen = { openFile(null) })
                else -> FileCard(attachment, alone, held, onOpen = { openFile(it) }, onLongPress = { menu() }, onSave = { host.save(target) })
            }
        }
    }
}

/** What a file is, in a word: its ending, or simply that it is a file. */
internal fun fileTypeText(name: String, mimeType: String): String {
    if (mimeType.equals("application/pdf", ignoreCase = true)) return "PDF"
    val ending = name.substringAfterLast('.', "")
    return if (ending.length in 1..8 && ending.all { it.isLetterOrDigit() && it.code < 128 }) ending.uppercase() else say(R.string.thread_file)
}

internal fun sizeText(bytes: Long): String = Formatter.formatShortFileSize(Language.context, bytes)

@Composable
private fun FileCard(attachment: Attachment, alone: Boolean, modifier: Modifier, onOpen: (Rect) -> Unit, onLongPress: () -> Unit, onSave: () -> Unit) {
    val colors = Vita.colors
    val bounds = remember { arrayOf(Rect.Zero) }
    val facts = "${fileTypeText(attachment.name, attachment.mimeType)} · ${sizeText(attachment.sizeBytes)}"
    Row(
        modifier.widthIn(max = 320.dp).background(colors.raised, Shapes.card).clip(Shapes.cut).onGloballyPositioned { bounds[0] = it.boundsInRoot() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f, fill = false).semantics(mergeDescendants = true) { contentDescription = "${attachment.name}, $facts" }
                .touchRow(label = say(R.string.thread_open), inset = 0.dp, onLongPress = onLongPress) { onOpen(bounds[0]) }
                .heightIn(min = 64.dp).padding(start = 16.dp, end = if (alone) 4.dp else 18.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(FileIcons.of(attachment.name), size = 24.dp, color = colors.muted)
            Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(attachment.name, Vita.type.label, maxLines = 2)
                Text(facts, Vita.type.small, color = colors.muted, maxLines = 1)
            }
        }
        if (alone) IconButton(MediaIcons.Save, say(R.string.thread_save_2, attachment.name), Modifier.padding(end = 8.dp), tint = colors.muted, onClick = onSave)
    }
}
