package dev.mako.vita.code.settings

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.ToolCalls
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.WordRhythm
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.delay

/** A step that went well only shows where every step does. */
internal fun ToolCalls.showsFinished(): Boolean = this == ToolCalls.ShowAll

/** How far a reply that arrives has come, and what the hand feels with it. */
internal class ArrivingWord(val end: Int, val at: Long, val strength: Float)

/** The words of [text] in the rhythm in which a chat brings them. */
internal fun arrivingWords(text: String): List<ArrivingWord> {
    val rhythm = WordRhythm()
    val words = ArrayList<ArrivingWord>()
    var now = 0L
    for (end in 1..text.length) {
        rhythm.take(text.substring(0, end), now, done = end == text.length).forEach { words += ArrivingWord(end, it.at, it.strength); now = it.at }
    }
    return words
}

/** A question, one step and its reply, drawn as the settings of this page would have them in a chat. */
@Composable
internal fun ChatSample(
    prompt: String = stringResource(R.string.settings_sample_prompt),
    reply: String = stringResource(R.string.settings_sample_reply),
    step: String? = stringResource(R.string.settings_sample_step),
) {
    val prefs = LocalGraph.current.prefs
    val colors = Vita.colors
    val view = LocalView.current
    val bubble by prefs.state(DevicePrefs.chatBubbles)
    val quiet by prefs.state(DevicePrefs.quietBubbles)
    val close by prefs.state(DevicePrefs.closeReplies)
    val large by prefs.state(DevicePrefs.largeReplies)
    val calls by prefs.state(DevicePrefs.toolCalls)
    val felt by rememberUpdatedState(prefs.state(DevicePrefs.streamingHaptics).value)
    var plays by remember { mutableIntStateOf(0) }
    var shown by remember(reply) { mutableIntStateOf(reply.length) }
    LaunchedEffect(plays, reply) {
        shown = reply.length
        if (plays == 0) return@LaunchedEffect
        shown = 0
        val begun = SystemClock.uptimeMillis()
        for (word in arrivingWords(reply)) {
            delay((begun + word.at - SystemClock.uptimeMillis()).coerceAtLeast(0))
            shown = word.end
            if (felt) Haptics.word(view, word.strength)
        }
        shown = reply.length
    }
    val top = if (close) 6.dp else 12.dp
    // It lies on the ground of a chat, or its bubbles would have other colors than there.
    Column(Modifier.cardRow(RowEdge).fillMaxWidth().padding(horizontal = 12.dp).padding(top = 6.dp, bottom = 12.dp).background(colors.ground, Shapes.action).padding(12.dp)) {
        Text(
            prompt, Vita.type.body,
            Modifier.align(Alignment.End).widthIn(max = 300.dp).background(colors.lifted, Shapes.card).padding(horizontal = 16.dp, vertical = 11.dp),
        )
        if (step != null) Reveal(calls.showsFinished()) {
            Row(Modifier.padding(start = 8.dp, top = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Icons.Terminal, size = 16.dp, color = colors.muted)
                Text(step, Vita.type.small, color = colors.muted)
            }
        }
        if (step != null) Reveal(!calls.showsFinished()) {
            Text(stringResource(R.string.settings_sample_hidden), Vita.type.small, Modifier.padding(start = 8.dp, top = 12.dp), color = colors.faint)
        }
        val density = LocalDensity.current
        val ground = if (quiet) colors.raised else colors.mint.copy(alpha = 0.095f).compositeOver(colors.ground)
        CompositionLocalProvider(LocalDensity provides if (large) Density(density.density, density.fontScale * 1.12f) else density) {
            Box(Modifier.padding(top = if (close) 6.dp else 12.dp).then(if (bubble) Modifier.background(ground, Shapes.card).padding(horizontal = 14.dp, vertical = top) else Modifier.padding(horizontal = 8.dp))) {
                // What has not arrived keeps its room, so nothing on the page moves meanwhile.
                val words = remember(reply, shown) {
                    buildAnnotatedString {
                        append(reply)
                        if (shown < reply.length) addStyle(SpanStyle(color = Color.Transparent), shown, reply.length)
                    }
                }
                BasicText(words, style = Vita.type.body.copy(color = colors.ink))
            }
        }
    }
    ValueRow(stringResource(R.string.settings_sample_play), modifier = Modifier.spot(Spot.ChatSample), note = stringResource(R.string.settings_sample_play_detail)) { plays++ }
}
