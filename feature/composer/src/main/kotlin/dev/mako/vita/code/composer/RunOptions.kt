package dev.mako.vita.code.composer

import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ModelCatalog
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.dock.OverCard
import dev.mako.vita.code.ui.kit.BarRows
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.protocol.ModelOption
import dev.mako.vita.protocol.RuntimeModeChoice
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import kotlin.math.roundToInt
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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

/** One option on one line. Its choices grow out of the row. */
@Composable
internal fun OptionRow(option: ModelOption, ultrathink: Boolean, locked: Boolean, /** What it was changed from. */ was: String? = null, onChange: (JsonPrimitive) -> Unit) {
    if (option.isSwitch) return ToggleRow(option.label, option.on, note = option.description) { onChange(JsonPrimitive(it)) }
    val menus = LocalMenus.current
    val origin = rememberOrigin(16.dp, 8.dp)
    val byDefault = stringResource(R.string.composer_default_2)
    ValueRow(
        option.label, if (ultrathink) stringResource(R.string.composer_ultrathink) else option.chosen?.label ?: byDefault, Modifier.menuOrigin(origin), enabled = !locked,
        note = if (locked) stringResource(R.string.composer_your_message_says_ultrathink_take_the_word) else was,
    ) {
        val offered = option.choices.orEmpty().filter { it.id !in option.typedOnly }
        menus.open(
            Menu(MenuHead(option.label, option.description), groups = listOf(offered.map { choice ->
                Act(choice.label, choice.description ?: if (choice.default) byDefault else null, chosen = choice.id == option.chosen?.id && !ultrathink) { onChange(JsonPrimitive(choice.id)) }
            })),
            origin,
        )
    }
}

/** Why the agent of [instanceId] can't have some of the permissions in this folder. Asked once the [card] is there, so that nothing moves when they unfold. */
@Composable
internal fun rememberModeLimits(connection: EnvironmentConnection?, instanceId: String?, cwd: String?, card: Boolean): State<List<JsonObject>> =
    produceState(emptyList<JsonObject>(), connection, instanceId, cwd, card) {
        if (card && connection != null && instanceId != null && cwd != null) value = runCatching {
            connection.call("server.getProviderRuntimeModeLimits", buildJsonObject { put("instanceId", instanceId); put("cwd", cwd) }).obj()?.get("limits").arr().orEmpty().mapNotNull { it.obj() }
        }.getOrDefault(emptyList())
    }

/**
 * What the agent may do without asking. The row says it, and unfolds in its place into [choices] from careful to free,
 * each with its line. One that can't be had says why. The bar is seen to arrive before they fold up again.
 */
@Composable
internal fun AccessRows(choices: List<RuntimeModeChoice>, mode: String, open: Boolean, card: OverCard?, /** What it was changed from. */ was: String? = null, onOpen: (Boolean) -> Unit, onMode: (String) -> Unit) {
    val seen by animateFloatAsState(if (open) 0f else 1f, Springs.quick(), label = "access value")
    val place = remember { BringIntoViewRequester() }
    var chose by remember { mutableIntStateOf(0) }
    LaunchedEffect(chose) {
        if (chose == 0) return@LaunchedEffect
        delay(SeenMs)
        onOpen(false)
    }
    Column(Modifier.bringIntoViewRequester(place)) {
        val state = stringResource(if (open) R.string.composer_unfolded else R.string.composer_folded)
        val now = RuntimeModeChoice.of(mode).label
        ValueRow(
            stringResource(R.string.composer_what_the_agent_may_do), listOfNotNull(now, was).joinToString(" · "), Modifier.semantics { stateDescription = listOfNotNull(now, was, state).joinToString(", ") }, valueSeen = { seen },
        ) { chose = 0; onOpen(!open) }
        Fold(open, onMoving = { moving -> card?.leads = moving; if (!moving && open) place.bringIntoView() }) {
            BarRows(Modifier.padding(bottom = 6.dp).selectableGroup()) {
                CardRows {
                    choices.forEach { choice ->
                        ValueRow(choice.label, enabled = choice.blocked == null, chosen = choice.mode == mode, note = choice.blocked ?: choice.detail) {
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
private fun Fold(open: Boolean, onMoving: suspend (Boolean) -> Unit, content: @Composable () -> Unit) {
    val share = remember { Animatable(if (open) 1f else 0f) }
    var there by remember { mutableStateOf(open) }
    val moving by rememberUpdatedState(onMoving)
    LaunchedEffect(open) {
        val aim = if (open) 1f else 0f
        if (share.value == aim) return@LaunchedEffect
        there = true
        try {
            moving(true)
            share.animateTo(aim, Springs.settle())
        } finally {
            withContext(NonCancellable) { moving(false) }
        }
        there = open
    }
    if (!there) return
    Layout({ Box { content() } }, Modifier.fillMaxWidth().clipToBounds().then(if (open) Modifier else Modifier.clearAndSetSemantics { })) { (whole), constraints ->
        val placed = whole.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        layout(placed.width, (placed.height * share.value.coerceIn(0f, 1f)).roundToInt()) { placed.place(0, 0) }
    }
}
