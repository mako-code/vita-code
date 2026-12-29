package dev.mako.vita.code.thread

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.MarkdownFolds
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.motion.Pulse
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.AloudAction
import dev.mako.vita.protocol.AloudAway
import dev.mako.vita.protocol.AloudSpan
import dev.mako.vita.protocol.AloudStatus
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.action
import dev.mako.vita.protocol.aloudAway
import dev.mako.vita.protocol.aloudFollow
import dev.mako.vita.protocol.folds
import java.text.NumberFormat
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val SpeakerIcon = Icons.ReadAloud
private const val PauseIcon = Icons.Pause
private const val PlayIcon = Icons.Play
private val Speeds = listOf(0.75f, 1f, 1.25f, 1.5f)

private fun speedWord(speed: Float) = NumberFormat.getNumberInstance().format(speed.toDouble()) + "×"

/** Reads a finished reply, and stops or goes on once it is read. Not there while no voice is chosen in settings. */
@Composable
fun ReadAloudButton(host: ThreadHost, messageId: String, text: () -> String, modifier: Modifier = Modifier) {
    val settings by host.graph.prefs.state(DevicePrefs.readAloud)
    if (settings.provider == "off") return
    val aloud = host.graph.aloud
    val state by aloud.state.collectAsStateWithLifecycle()
    val action = state.action(messageId)
    LaunchedEffect(settings) { aloud.warm(settings) }
    val label = when (action) {
        AloudAction.Read -> say(R.string.thread_read_aloud)
        AloudAction.Cancel -> say(R.string.thread_cancel_reading)
        AloudAction.Stop -> say(R.string.thread_stop_reading)
        AloudAction.Resume -> say(R.string.thread_go_on_reading)
    }
    IconButton(SpeakerIcon, label, modifier, tint = if (action == AloudAction.Read) Vita.colors.muted else Vita.colors.ink) { aloud.toggle(host, messageId, text()) }
}

/** The player above the composer, there while a reply of this conversation is read. */
@Composable
fun ReadAloudBar(host: ThreadHost, modifier: Modifier = Modifier) {
    val aloud = host.graph.aloud
    val state by aloud.state.collectAsStateWithLifecycle()
    DisposableEffect(host) {
        aloud.attach(host)
        onDispose { aloud.detach(host) }
    }
    AnimatedVisibility(
        state.active && aloud.isFrom(host), modifier,
        enter = expandVertically(Springs.spatial()) + fadeIn(Springs.settle()), exit = shrinkVertically(Springs.spatial()) + fadeOut(Springs.quick()), label = "read aloud",
    ) { Player(host, aloud, state.status) }
}

@Composable
private fun Player(host: ThreadHost, aloud: ReadAloud, status: AloudStatus) {
    val colors = Vita.colors
    val type = Vita.type
    val settings by host.graph.prefs.state(DevicePrefs.readAloud)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).background(colors.raised, Shapes.field).heightIn(min = 52.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (status) {
            AloudStatus.Preparing -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Pulse(ThreadStatus.Working) }
            AloudStatus.Paused -> IconButton(PlayIcon, say(R.string.thread_go_on_reading), onClick = aloud::resume)
            else -> IconButton(PauseIcon, say(R.string.thread_pause_reading), onClick = aloud::pause)
        }
        if (aloud.away != null) {
            Row(Modifier.weight(1f).press { aloud.jumpBack() }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(say(R.string.thread_jump_to_current), type.label, maxLines = 2)
            }
        } else {
            val words = when (status) {
                AloudStatus.Preparing -> say(R.string.thread_preparing_to_read)
                AloudStatus.Paused -> say(R.string.thread_paused)
                else -> say(R.string.thread_reading_aloud)
            }
            Text(words, type.label, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 2)
        }
        Loudness(aloud, status == AloudStatus.Playing)
        Box(
            Modifier.press(label = say(R.string.thread_change_the_speed)) {
                host.menus.open(Menu(MenuHead(say(R.string.thread_reading_speed)), groups = listOf(Speeds.map { speed ->
                    Act(speedWord(speed), chosen = speed == settings.speed) { if (speed != settings.speed) aloud.setSpeed(speed) }
                })))
            }.semantics { contentDescription = say(R.string.thread_speed, speedWord(settings.speed)) }.widthIn(min = 60.dp).heightIn(min = 48.dp),
            contentAlignment = Alignment.Center,
        ) { Text(speedWord(settings.speed), type.label.copy(fontFeatureSettings = "tnum"), color = colors.muted, maxLines = 1) }
        IconButton(Icons.Stop, say(R.string.thread_stop_reading), onClick = aloud::stop)
    }
}

private const val Bars = 20

/** The voice's loudness, newest on the right. Moves only while drawing. */
@Composable
private fun Loudness(aloud: ReadAloud, playing: Boolean) {
    val color = Vita.colors.muted
    val levels = remember { FloatArray(Bars) }
    var beat by remember { mutableIntStateOf(0) }
    LaunchedEffect(aloud, playing) {
        if (!playing || !ValueAnimator.areAnimatorsEnabled()) {
            levels.fill(0f)
            beat++
            return@LaunchedEffect
        }
        aloud.level.collect { level ->
            levels.copyInto(levels, 0, 1)
            levels[Bars - 1] = level
            beat++
        }
    }
    Spacer(
        Modifier.padding(horizontal = 8.dp).size(64.dp, 18.dp).drawBehind {
            beat
            val width = 1.6.dp.toPx()
            val step = (size.width - width) / (Bars - 1)
            for (index in 0 until Bars) {
                val level = levels[if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) Bars - 1 - index else index]
                val height = size.height * maxOf(0.16f, level)
                drawRoundRect(color, Offset(index * step, (size.height - height) / 2), Size(width, height), CornerRadius(width / 2), alpha = 0.35f + level * 0.55f)
            }
        },
    )
}

private class Seen(val index: Int?, val span: AloudSpan?, val view: Float, val away: AloudAway?)

/**
 * Keeps the word being read in view. The user's own scrolling pauses that, and the bar then offers the way back.
 */
@Composable
internal fun FollowReadAloud(host: ThreadHost, scroll: FeedScroll, page: State<FeedView>) {
    val aloud = host.graph.aloud
    val list = scroll.list
    val scope = rememberCoroutineScope()
    val touched = remember(host) { longArrayOf(0) }

    // Speech parses the answer separately. Open the copy the feed actually
    // displays, then let its list publish the new indices before following it.
    fun row(id: String, block: MdBlock) = page.value.lines.find {
        it is Line.Block && it.messageId == id && it.block.source == block.source && it.block.javaClass == block.javaClass
    } as? Line.Block

    suspend fun revealSpoken() {
        val block = aloud.block ?: return
        if (block !is MdBlock.Code && block.folds.isEmpty()) return
        val target = row(aloud.messageId ?: return, block) ?: return
        if (MarkdownFolds.reveal(target.block)) repeat(2) { withFrameNanos { } }
    }

    fun look(): Seen {
        val nothing = Seen(null, null, 0f, null)
        val id = aloud.messageId ?: return nothing
        val block = aloud.block ?: return nothing
        val index = row(id, block)?.let { scroll.indexOf(it.key) } ?: return nothing
        val info = list.layoutInfo
        val view = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
        val item = info.visibleItemsInfo.find { it.index == index }
        if (item == null) {
            val first = info.visibleItemsInfo.firstOrNull()?.index ?: return Seen(index, null, view, null)
            return Seen(index, null, view, if ((index < first) != info.reverseLayout) AloudAway.Above else AloudAway.Below)
        }
        // Close enough to the word's line without measuring it.
        val length = block.plainText.length
        val down = if (length == 0) 0f else item.size * (aloud.word.first.coerceIn(0, length).toFloat() / length)
        val start = (item.offset - info.viewportStartOffset).toFloat()
        val span = AloudSpan((if (info.reverseLayout) view - start - item.size else start) + down, 1f)
        return Seen(index, span, view, aloudAway(span, view))
    }

    suspend fun show(seen: Seen) {
        val index = seen.index ?: return
        val delta = seen.span?.let { it.top - seen.view * 0.4f }
        if (delta == null) list.animateScrollToItem(index, -(seen.view * 0.4f).toInt())
        else list.animateScrollBy(if (list.layoutInfo.reverseLayout) -delta else delta, Springs.settle())
    }

    LaunchedEffect(list, host) {
        list.interactionSource.interactions.collect { if (it is DragInteraction) touched[0] = System.currentTimeMillis() }
    }
    LaunchedEffect(aloud.messageId) { touched[0] = 0 }
    LaunchedEffect(list, host, aloud) {
        snapshotFlow { if (aloud.isFrom(host)) look().away else null }.collect { aloud.away = it }
    }
    LaunchedEffect(list, host, aloud) {
        snapshotFlow { aloud.block to aloud.word }.collectLatest { (block, _) ->
            if (block == null || !aloud.isFrom(host)) return@collectLatest
            val since = if (touched[0] == 0L) null else System.currentTimeMillis() - touched[0]
            if (since == null) revealSpoken()
            val seen = look()
            if (seen.span == null) {
                if (since == null) show(seen)
                return@collectLatest
            }
            val delta = aloudFollow(seen.span, seen.view, since) ?: return@collectLatest
            touched[0] = 0
            if (delta != 0f) show(seen)
        }
    }
    DisposableEffect(list, host, aloud) {
        val back = {
            touched[0] = 0
            scope.launch { revealSpoken(); show(look()) }
            Unit
        }
        aloud.jumpBack = back
        onDispose { if (aloud.jumpBack === back) { aloud.jumpBack = {}; aloud.away = null } }
    }
}
