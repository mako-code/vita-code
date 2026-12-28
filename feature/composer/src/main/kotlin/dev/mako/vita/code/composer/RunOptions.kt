package dev.mako.vita.code.composer

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.dock.OverCard
import dev.mako.vita.code.ui.kit.BarRows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelOption
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.RuntimeModeChoice
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What a change in the card of the model counts for. */
internal enum class Applies(@StringRes val words: Int) {
    Task(R.string.composer_applies_task),
    Next(R.string.composer_applies_next),
    /** A queued message has a model of its own. What the agent may do belongs to the chat. */
    Queued(R.string.composer_applies_queued),
}

/** What a run goes by unless somebody says otherwise. [options] are those of the usual model, or null for what each model begins with. */
internal class RunDefaults(val mode: String?, val plan: Boolean, val options: ModelSelection?, val applies: Applies, /** Gives back what the agent may do and whether it plans. */ val onReset: () -> Unit)

/** The options of the model in [selection] as they are without a choice, by their id. */
internal fun ModelCatalog.usualOptions(selection: ModelSelection?, from: ModelSelection?): Map<String, ModelOption> {
    val key = model(selection)?.key ?: return emptyMap()
    return options(from?.takeIf { model(it)?.key == key } ?: selection?.copy(options = null)).associateBy { it.id }
}

/** Whether somebody has set this to something else than the [usual]. */
internal fun ModelOption.differs(usual: ModelOption?): Boolean = usual != null && if (isSwitch) on != usual.on else chosen?.id != usual.chosen?.id

/** [selection] with the options in [ids] as they are without a choice. All others stay. */
internal fun ModelCatalog.withUsual(selection: ModelSelection, ids: Collection<String>, usual: Map<String, ModelOption>): ModelSelection = ids.fold(selection) { now, id ->
    val option = usual[id]
    val value = option?.let { if (it.isSwitch) JsonPrimitive(it.on) else it.chosen?.let { choice -> JsonPrimitive(choice.id) } }
    if (value == null) now else change(now, id, value)
}

/** Why the agent of [instanceId] can't have some of the permissions in this folder. Asked once the [card] is there, so that nothing moves when they unfold. */
@Composable
internal fun rememberModeLimits(connection: EnvironmentConnection?, instanceId: String?, cwd: String?, card: Boolean): State<List<JsonObject>> =
    produceState(emptyList<JsonObject>(), connection, instanceId, cwd, card) {
        if (card && connection != null && instanceId != null && cwd != null) value = runCatching {
            connection.call("server.getProviderRuntimeModeLimits", buildJsonObject { put("instanceId", instanceId); put("cwd", cwd) }).obj()?.get("limits").arr().orEmpty().mapNotNull { it.obj() }
        }.getOrDefault(emptyList())
    }

/** Permissions open in place. Keep the chosen row visible briefly before folding. */
@Composable
internal fun AccessRows(
    choices: List<RuntimeModeChoice>,
    mode: String,
    open: Boolean,
    card: OverCard,
    scroll: ScrollState,
    onOpen: (Boolean) -> Unit,
    onMode: (String) -> Unit,
    buttons: @Composable (toggle: () -> Unit) -> Unit,
) {
    var chose by remember { mutableIntStateOf(0) }
    LaunchedEffect(chose) {
        if (chose == 0) return@LaunchedEffect
        delay(SeenMs)
        onOpen(false)
    }
    Column {
        buttons { chose = 0; onOpen(!open) }
        Fold(open, card) {
            var height by remember { mutableIntStateOf(0) }
            var selectedTop by remember { mutableIntStateOf(0) }
            val inset = with(LocalDensity.current) { 12.dp.roundToPx() }
            LaunchedEffect(open) {
                val target = if (open) {
                    snapshotFlow { height }.first { it > 0 }
                    // Show every choice if possible. With very large text, keep the current
                    // permission in view as the list unfolds, even when it's taller than the card.
                    val overflow = height - scroll.viewportSize
                    if (overflow > 0) (overflow - selectedTop + inset).coerceAtLeast(0) else 0
                } else 0
                if (scroll.value != target) scroll.animateScrollTo(target, Springs.settle())
            }
            BarRows(Modifier.onSizeChanged { height = it.height }.padding(bottom = 6.dp).selectableGroup()) {
                CardRows {
                    choices.forEach { choice ->
                        val selected = choice.mode == mode
                        ValueRow(
                            choice.label,
                            modifier = if (selected) Modifier.onPlaced { selectedTop = it.positionInParent().y.roundToInt() } else Modifier,
                            enabled = choice.blocked == null, chosen = selected, note = choice.blocked ?: choice.detail,
                        ) {
                            if (choice.mode != mode) onMode(choice.mode)
                            chose++
                        }
                    }
                }
            }
        }
    }
}

/** So long the bar is seen on what was chosen. */
private const val SeenMs = 420L

/** Uncovers [content] from its upper edge, and covers it again. What stands above and below makes room on the same spring. */
@Composable
private fun Fold(open: Boolean, card: OverCard, content: @Composable () -> Unit) {
    val share = remember { Animatable(if (open) 1f else 0f) }
    var there by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        val aim = if (open) 1f else 0f
        if (share.value == aim) {
            there = open
            return@LaunchedEffect
        }
        there = true
        try {
            card.leads = true
            // A 1% jump at the end of a tall list is visible against the scrolling card.
            share.animateTo(aim, Springs.settle(visibilityThreshold = 0.0005f))
        } finally {
            card.leads = false
        }
        there = open
    }
    if (!there) return
    Layout({ Box { content() } }, Modifier.fillMaxWidth().clipToBounds().then(if (open) Modifier else Modifier.clearAndSetSemantics { })) { (whole), constraints ->
        val placed = whole.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        layout(placed.width, (placed.height * share.value.coerceIn(0f, 1f)).roundToInt()) { placed.place(0, 0) }
    }
}
