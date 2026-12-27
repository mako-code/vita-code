package dev.mako.vita.code.composer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.CatalogProvider

/** From here on the memory is worth its place also where there is little room. */
private const val CompactHeaderThreshold = 0.7f

/**
 * How full the agent's memory is, as a ring that closes. It stands in the header of the chat. Where that is not [roomy],
 * the name comes first and the ring waits until the memory fills up. The card behind the plus always has it.
 */
@Composable
fun ContextMeter(now: NowState, roomy: Boolean, modifier: Modifier = Modifier) {
    val preferModel by LocalGraph.current.prefs.state(DevicePrefs.modelUsageRing)
    val model = now.modelUsed != null && (preferModel || now.memory?.fraction == null)
    val fraction = (if (model) now.modelUsed else now.memory?.fraction) ?: return
    if (!roomy && fraction < CompactHeaderThreshold) return
    val colors = Vita.colors
    val turn by animateFloatAsState(fraction, Springs.settle(), label = "context")
    val spoken = if (model) stringResource(R.string.composer_ring_used, percent(fraction))
    else stringResource(if (now.compacts) R.string.composer_context_full_opens_a_way_to_make else R.string.composer_context_full_2, percent(fraction))
    Box(
        modifier.size(48.dp).menuOrigin(now.memoryOrigin).namedPress(spoken) { now.openMemory() }.drawBehind {
            val side = 18.dp.toPx()
            val at = Offset((size.width - side) / 2, (size.height - side) / 2)
            drawArc(colors.line, 0f, 360f, false, at, Size(side, side), style = Stroke(2.4.dp.toPx()))
            drawArc(if (turn > 0.85f) colors.rose else if (model) colors.teal else colors.muted, -90f, 360f * turn, false, at, Size(side, side), style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round))
        },
    )
}

/** One allowance for the selected model (including pooled accounts), separate from this chat's memory. */
@Composable
internal fun ContextUsage(
    now: NowState, provider: CatalogProvider?, model: String?, machine: String,
    close: () -> Unit, compact: () -> Unit,
) {
    val context = now.memory
    val left = now.allowance
    val colors = Vita.colors
    Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        context?.fraction?.let { share ->
            Text(stringResource(R.string.composer_context_full, percent(share)), Vita.type.row)
            UsageBar(share)
            Text(stringResource(R.string.composer_of_tokens_are_used_when_they_run, tokens(context.used), tokens(context.max ?: 0)), Vita.type.small, color = colors.muted)
        }
        Text(listOfNotNull(provider?.name, model).distinct().joinToString(" · ").ifEmpty { machine }, Vita.type.label)
        if (left != null) {
            Text(stringResource(R.string.composer_used, percent(1f - left.left)) + " · " +
                stringResource(R.string.composer_left, percent(left.left)), Vita.type.row)
            UsageBar(1f - left.left)
            moment(left.resetsAt)?.let { Text(stringResource(R.string.composer_next_reset, it), Vita.type.small, color = colors.muted) }
        } else {
            val report = provider?.usage
            val why = report?.unavailable?.message ?: if (report?.needsUsageAccess == true)
                stringResource(R.string.composer_allow_usage_access_for_this_account_on, machine)
            else stringResource(R.string.composer_this_account_reports_no_limits)
            Text(why, Vita.type.small, color = colors.muted)
        }
        if (context?.fraction != null && left != null) {
            val prefs = LocalGraph.current.prefs
            val preferModel by prefs.state(DevicePrefs.modelUsageRing)
            Text(stringResource(R.string.composer_ring), Vita.type.small, color = colors.muted)
            Segments(listOf(stringResource(R.string.composer_memory), stringResource(R.string.composer_ring_model)), if (preferModel) 1 else 0) {
                prefs[DevicePrefs.modelUsageRing] = it == 1
            }
        }
        if (now.compacts) Button(stringResource(R.string.composer_summarize_now), Modifier.fillMaxWidth(), Tone.Quiet) {
            close()
            compact()
        }
    }
}

@Composable
private fun UsageBar(share: Float) {
    val colors = Vita.colors
    val ratio by animateFloatAsState(share.coerceIn(0f, 1f), Springs.settle(), label = "usage")
    Box(Modifier.fillMaxWidth().height(6.dp).drawBehind {
        val corner = CornerRadius(size.height / 2)
        drawRoundRect(colors.line, cornerRadius = corner)
        val width = size.width * ratio
        drawRoundRect(if (ratio >= 0.9f) colors.rose else colors.teal,
            topLeft = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f, 0f),
            size = Size(width, size.height), cornerRadius = corner)
    })
}
