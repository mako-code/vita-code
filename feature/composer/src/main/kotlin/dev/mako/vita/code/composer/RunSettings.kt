package dev.mako.vita.code.composer

import androidx.compose.runtime.rememberUpdatedState
import dev.mako.vita.code.core.R as CoreR
import androidx.compose.runtime.key
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import dev.mako.vita.code.ui.Haptics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.OverCard
import dev.mako.vita.code.ui.dock.OverCardHost
import dev.mako.vita.code.ui.effort.EffortLevel
import dev.mako.vita.code.ui.effort.EffortPanel
import dev.mako.vita.code.ui.effort.EffortSlider
import dev.mako.vita.code.ui.effort.EffortState
import dev.mako.vita.code.ui.effort.rememberEffortState
import dev.mako.vita.code.ui.kit.BarRows
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.CatalogModel
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelOption
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.modelChipName
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.RuntimeModeChoice
import dev.mako.vita.protocol.favoriteChanges
import dev.mako.vita.protocol.isUltrathink
import dev.mako.vita.protocol.modelFavorites
import dev.mako.vita.protocol.ultrathinkInBody
import dev.mako.vita.protocol.withoutUltrathink
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The card with the model, its effort and what it may do, and all models behind it. It grows out of the [chip]. */
@Stable
internal class RunSettings {
    val card = OverCard()
    val shown: Boolean get() = card.shown

    /** Where the model stands in the box, in the window. */
    var chip = Rect.Zero

    /** Favorites that were given or taken and are not confirmed yet, by the key of their model. */
    val starred = mutableStateMapOf<String, Boolean>()

    /** Models left for another one on this page, with their options, by [CatalogModel.key]. */
    val tried = HashMap<String, ModelSelection>()

    /** What the agent may do is unfolded. */
    var access by mutableStateOf(false)

    /** Opens it, with [all] at the level that has every model, or with what the agent may do unfolded. */
    fun open(all: Boolean = false, access: Boolean = false) {
        this.access = access
        card.open(if (all) 1 else 0) { chip }
    }
    fun close() = card.close()
}

/** The effort scene and the models below it. */
private val EnoughRoom = 332.dp

/** Shows [settings] over the message box while they are open. Everything in it counts at once, and the card stays. */
@Composable
internal fun RunSettingsHost(
    settings: RunSettings,
    place: ComposerPlace,
    catalog: ModelCatalog,
    selection: ModelSelection?,
    boundTo: String?,
    effort: Effort,
    mode: String,
    plan: Boolean,
    defaults: RunDefaults?,
    onModel: (ModelSelection) -> Unit,
    onMode: (String) -> Unit,
    onPlan: (Boolean) -> Unit,
) {
    val prefs = LocalGraph.current.prefs
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(catalog) {
        // What the computer says itself need not be remembered here.
        settings.starred.toMap().forEach { (key, on) -> if (catalog.providers.any { provider -> provider.models.any { it.key == key && it.favorite == on } }) settings.starred.remove(key) }
    }
    if (!settings.card.there) return
    fun choose(model: CatalogModel) {
        val now = catalog.model(selection)?.key
        if (model.key == now) return
        // Whoever looks at another model and comes back finds what they had set, sent or not.
        if (now != null && selection != null) settings.tried[now] = selection
        onModel(catalog.normalize(settings.tried[model.key] ?: ComposerPrefs.recall(prefs, model.instanceId, model.slug)))
    }
    fun star(model: CatalogModel) {
        val connection = place.connection ?: return
        val on = !(settings.starred[model.key] ?: model.favorite)
        settings.starred[model.key] = on
        scope.launch {
            val problem = try {
                val config = connection.config.value
                val favorites = modelFavorites(config?.providers.orEmpty(), config?.settings)
                connection.call("server.updateSettings", buildJsonObject {
                    putJsonObject("patch") { put("setModelFavorites", favorites.favoriteChanges(model.instanceId, model.slug, on)) }
                })
                return@launch
            } catch (_: IOException) {
                Language.resources.getString(R.string.composer_isnt_connected, connection.saved.label)
            } catch (error: RpcException) {
                error.message ?: Language.resources.getString(R.string.composer_refused_this, connection.saved.label)
            }
            if (settings.starred[model.key] == on) settings.starred.remove(model.key)
            navigator.toast(problem)
        }
    }
    val used by prefs.state(ComposerPrefs.modelUse)
    // The order holds while the card is open, so that no tile moves under the finger. Only a model that is not among them comes in.
    val lead = remember { arrayOf(selection) }
    val models = remember(catalog, boundTo, selection, settings.starred.toMap()) {
        val now = catalog.model(selection)?.key
        catalog.shortlist(lead[0], boundTo, used, settings.starred).takeIf { list -> now == null || list.any { it.key == now } }
            ?: catalog.shortlist(selection, boundTo, used, settings.starred).also { lead[0] = selection }
    }
    val limits = rememberModeLimits(place.connection, selection?.instanceId, place.cwd, settings.card.there)
    // The bar builds the card and can do so before this is through. What it was handed it would keep, so it reads all of it here.
    val now by rememberUpdatedState(CardNow(catalog, selection, models, effort, mode, plan, place.connection?.saved?.label, defaults))
    val pick by rememberUpdatedState { model: CatalogModel -> choose(model) }
    val change by rememberUpdatedState(onModel)
    val access by rememberUpdatedState(onMode)
    val planning by rememberUpdatedState(onPlan)
    OverCardHost(
        settings.card, stringResource(R.string.composer_model_3), EnoughRoom,
        second = {
            AllModels(catalog, place.connection, place.cwd, selection, boundTo, settings.starred, onStar = { star(it) }, onBack = settings.card::back) { choose(it); settings.card.back() }
        },
    ) {
        val shown = now
        val modes = remember(shown.catalog, shown.selection?.instanceId, limits.value) { shown.catalog.modes(shown.selection?.instanceId, limits.value) }
        RunSettingsCard(
            shown.catalog, shown.selection, shown.models, shown.effort, settings.shown, modes, shown.mode, shown.plan, settings,
            onModel = { pick(it) },
            onOption = { option, value -> now.selection?.let { change(now.catalog.change(it, option.id, value)) } },
            onAll = settings.card::deeper, onMode = { access(it) }, onPlan = { planning(it) }, machine = shown.machine, defaults = shown.defaults,
            onReset = { ids, usual ->
                now.selection?.takeIf { ids.isNotEmpty() }?.let { change(now.catalog.withUsual(it, ids, usual)) }
                now.defaults?.onReset?.invoke()
            },
        )
    }
}

/** What the card shows at this moment. */
private class CardNow(
    val catalog: ModelCatalog, val selection: ModelSelection?, val models: List<CatalogModel>, val effort: Effort,
    val mode: String, val plan: Boolean, val machine: String?, val defaults: RunDefaults?,
)

/** The option that says how hard a model thinks, as the slider knows it. */
internal class Effort(val option: ModelOption?, val state: EffortState, val typed: Boolean, val locked: Boolean)

@Composable
internal fun rememberEffort(catalog: ModelCatalog, selection: ModelSelection?, message: String, onMessage: (String) -> Unit, onModel: (ModelSelection) -> Unit): Effort {
    val option = remember(catalog, selection) { catalog.options(selection).firstOrNull { !it.isSwitch && it.reasoning } }
    val levels = remember(option?.choices, option?.typedOnly) {
        option?.choices.orEmpty().filter { it.id !in option?.typedOnly.orEmpty() }.map { EffortLevel(it.id, it.label, endless = it.id == "ultracode") }
    }
    val typed = option != null && option.typedOnly.isNotEmpty() && isUltrathink(message)
    val state = rememberEffortState(levels, option?.chosen?.id) { id ->
        if (typed) onMessage(withoutUltrathink(message))
        if (selection != null && option != null) onModel(catalog.change(selection, option.id, JsonPrimitive(id)))
    }
    return Effort(option, state, typed, typed && ultrathinkInBody(message))
}

/** Holding and sliding changes the effort without opening anything. */
@Composable
internal fun Modifier.slidesEffort(effort: Effort, onSliding: (Boolean) -> Unit): Modifier {
    val state = effort.state
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val view = LocalView.current
    if (state.levels.size < 2 || effort.locked) return this
    return pointerInput(state, mirrored) {
        var share = 0f
        detectDragGesturesAfterLongPress(
            onDragStart = { Haptics.lift(view); share = state.levels.indexOf(state.level).coerceAtLeast(0) / state.levels.lastIndex.toFloat(); onSliding(true); state.hold(share) },
            onDrag = { change, by ->
                change.consume()
                share = (share + (if (mirrored) -by.x else by.x) / 190.dp.toPx()).coerceIn(-0.08f, 1.08f)
                state.hold(share)
            },
            onDragEnd = { state.letGo(); onSliding(false) }, onDragCancel = { state.letGo(); onSliding(false) },
        )
    }
}

/** The effort, the models to choose from, and what the agent may do. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun RunSettingsCard(
    catalog: ModelCatalog,
    selection: ModelSelection?,
    models: List<CatalogModel>,
    effort: Effort,
    awake: Boolean,
    modes: List<RuntimeModeChoice>,
    mode: String,
    plan: Boolean,
    settings: RunSettings,
    onModel: (CatalogModel) -> Unit,
    onOption: (ModelOption, JsonPrimitive) -> Unit,
    onAll: () -> Unit,
    onMode: (String) -> Unit,
    onPlan: (Boolean) -> Unit,
    machine: String? = null,
    defaults: RunDefaults? = null,
    /** Takes back the options with these ids to what they usually are, and everything else that was changed. */
    onReset: (ids: List<String>, usual: Map<String, ModelOption>) -> Unit = { _, _ -> },
) {
    val colors = Vita.colors
    // Start with the account rows in view. A swipe to the other end pins that edge instead,
    // so the keyboard doesn't push the controls someone is using off screen.
    var pinBottom by rememberSaveable { mutableStateOf(false) }
    var scroll by rememberSaveable(stateSaver = ScrollState.Saver) { mutableStateOf(ScrollState(0)) }
    val fromBottom = settings.access || pinBottom
    LaunchedEffect(scroll) {
        snapshotFlow {
            !settings.access && !scroll.isScrollInProgress && scroll.value > 0 && scroll.value == scroll.maxValue
        }.first { it }
        pinBottom = !pinBottom
        scroll = ScrollState(0)
    }
    fun showAccess(open: Boolean) {
        if (settings.access == open) return
        // Permissions unfold upwards. Count from the bottom without moving the tapped row.
        if (!pinBottom) {
            val range = scroll.maxValue
            scroll = ScrollState(if (range == Int.MAX_VALUE) 0 else range - scroll.value)
        }
        settings.access = open
    }
    var why by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(why) {
        delay(6_000)
        why = null
    }
    val edges = if (fromBottom) {
        Modifier.softEnds(
            colors.sheet,
            before = { if (scroll.maxValue == Int.MAX_VALUE) 0f else (scroll.maxValue - scroll.value).toFloat() },
            after = { scroll.value.toFloat() },
        )
    } else Modifier.softEnds(colors.sheet, scroll)
    Column(Modifier.fillMaxWidth().then(edges).verticalScroll(scroll, reverseScrolling = fromBottom)) {
        val tiles = remember(catalog, models) { tilesOf(models, catalog, System.currentTimeMillis()) }
        val chooseAccount = tiles.any { it.account != null }
        val singleModel = chooseAccount && models.all { it.slug == models.first().slug && it.driver == models.first().driver }
        val inHeader = singleModel && LocalDensity.current.fontScale <= 1.2f
        if (!chooseAccount) EffortControls(effort, awake)
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = if (chooseAccount) 2.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
            // Why a model can't be used is said where it was touched.
            AnimatedContent(why, Modifier.weight(1f).padding(end = 8.dp), { HandedOver.come.togetherWith(HandedOver.leave).using(null) }, Alignment.CenterStart, label = "why") { reason ->
                when {
                    reason != null -> Text(reason, Vita.type.small, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.muted, maxLines = 3)
                    inHeader -> Text(modelChipName(models.first()), Vita.type.label, Modifier.semantics { heading() }, maxLines = 1)
                    chooseAccount -> Text(stringResource(R.string.composer_model_3), Vita.type.small, Modifier.semantics { heading() }, color = colors.muted, maxLines = 1)
                    else -> {
                        val provider = catalog.provider(selection?.instanceId)
                        ModelSource(provider?.name ?: stringResource(R.string.composer_model_3), runsOn(provider, machine))
                    }
                }
            }
            Text(stringResource(R.string.composer_all_models), Vita.type.label, Modifier.semantics { role = Role.Button }.press(onClick = onAll).heightIn(min = 48.dp).wrapContentHeight(), maxLines = 1)
        }
        ModelTiles(tiles, catalog.model(selection)?.key, Modifier.padding(bottom = if (chooseAccount) 8.dp else 12.dp),
            onWhy = { why = it }, accountsOnly = inHeader) { why = null; onModel(it) }
        Hairline()
        if (chooseAccount) {
            val ime = WindowInsets.imeAnimationTarget
            val density = LocalDensity.current
            val typing by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
            EffortControls(effort, awake, compact = typing)
        }
        val others = remember(catalog, selection) { catalog.options(selection).filter { it.id != effort.option?.id } }
        val usual = remember(catalog, selection, defaults?.options) { if (defaults == null) emptyMap() else catalog.usualOptions(selection, defaults.options) }
        val changed = others.filter { it.differs(usual[it.id]) }.map { it.id }
        val modeWas = defaults?.mode?.takeIf { it != mode }?.let { stringResource(R.string.composer_changed_from, RuntimeModeChoice.of(it).label) }
        val planWas = if (defaults != null && defaults.plan != plan) switchedFrom(defaults.plan) else null
        if (defaults != null) AppliesLine(stringResource(defaults.applies.words), if (changed.isEmpty() && modeWas == null && planWas == null) null else ({ onReset(changed, usual) }))
        // What was changed stands first. The order is that of the moment the card was opened, so that no row leaves the finger that changes it.
        val order = remember(catalog.model(selection)?.key) {
            val all = others.map { it.id } + listOf(AccessRow, PlanRow)
            val set = changed + listOfNotNull(AccessRow.takeIf { modeWas != null }, PlanRow.takeIf { planWas != null })
            all.sortedBy { it !in set }
        }
        BarRows(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp)) { CardRows {
            order.forEach { id -> key(id) {
                val other = others.find { it.id == id }
                when {
                    id == AccessRow -> AccessRows(modes, mode, settings.access, settings.card, modeWas, { showAccess(it) }, onMode)
                    id == PlanRow -> ToggleRow(stringResource(R.string.composer_plan_first), plan, note = listOfNotNull(stringResource(R.string.composer_the_agent_proposes_a_plan_and_waits), planWas).joinToString("\n")) { onPlan(it) }
                    other == null -> Unit
                    other.isSwitch -> ToggleRow(other.label, other.on, note = if (id in changed) switchedFrom(usual[id]?.on == true) else null) { onOption(other, JsonPrimitive(it)) }
                    else -> OptionRow(other, false, locked = false, was = usual[id]?.chosen?.label?.takeIf { id in changed }?.let { stringResource(R.string.composer_changed_from, it) }) { onOption(other, it) }
                }
            } }
        } }
    }
}

/** Leave off the computer and account details if the full label would clip. */
@Composable
private fun ModelSource(name: String, full: String?) {
    Layout(content = {
        if (full != null && full != name) Text(full, Vita.type.small, color = Vita.colors.muted, maxLines = 1)
        BasicText(name, style = Vita.type.small.copy(color = Vita.colors.muted), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    }, modifier = Modifier.semantics { heading() }) { labels, bounds ->
        val label = labels.first().takeIf { it.maxIntrinsicWidth(Constraints.Infinity) <= bounds.maxWidth } ?: labels.last()
        val content = label.measure(bounds)
        layout(content.width, content.height) { content.place(0, 0) }
    }
}

private const val AccessRow = "access row"
private const val PlanRow = "plan row"

@Composable
private fun switchedFrom(on: Boolean): String = stringResource(R.string.composer_changed_from, stringResource(if (on) CoreR.string.core_on else CoreR.string.core_off))

/** What a change counts for, said before it is made, and the way back from all of them. It has its room also while there is none. */
@Composable
private fun AppliesLine(words: String, onReset: (() -> Unit)?) = Beside(Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 48.dp)) {
    Text(words, Vita.type.small, Modifier.padding(vertical = 10.dp), color = Vita.colors.muted)
    if (onReset != null) Text(stringResource(R.string.composer_reset_overrides), Vita.type.label, Modifier.semantics { role = Role.Button }.press(onClick = onReset).heightIn(min = 48.dp).padding(start = 12.dp).wrapContentHeight(), maxLines = 1)
}

@Composable
private fun EffortControls(effort: Effort, awake: Boolean, compact: Boolean = false) {
    EffortOf(effort, awake, compact)
    if (effort.locked) Text(stringResource(R.string.composer_your_message_says_ultrathink_take_the_word), Vita.type.small, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp), color = Vita.colors.muted)
    if (effort.option != null) Hairline()
}

/** The effort scene. It goes on from one model to the next, and comes and goes only where one has no effort. The edge of the card goes after it. */
@Composable
private fun EffortOf(effort: Effort, awake: Boolean, compact: Boolean) {
    val next = effort.takeIf { it.option != null }
    val last = remember { arrayOf(next) }
    if (next != null) last[0] = next
    var here by remember { mutableStateOf(next != null) }
    val seen = remember { Animatable(if (next != null) 1f else 0f) }
    LaunchedEffect(next != null) {
        if (next != null) {
            here = true
            seen.animateTo(1f, Springs.settle())
        } else if (here) {
            // It gives its room free as soon as nothing of it is seen, so the card never stands there empty.
            seen.animateTo(0f, Springs.quick()) { if (value < 0.08f) here = false }
            here = false
        }
    }
    val shown = next ?: last[0]?.takeIf { here } ?: return
    val label = shown.option?.label.orEmpty()
    val enabled = next != null && !effort.locked
    Box(Modifier.graphicsLayer { alpha = seen.value.coerceIn(0f, 1f) }) {
        if (compact && shown.state.levels.size > 1) {
            // With the keyboard open, keep the slider and its current value next to the accounts.
            Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Vita.type.small, Modifier.weight(1f).padding(end = 8.dp), color = Vita.colors.muted, maxLines = 2)
                    AnimatedContent(shown.state.level?.name.orEmpty(), transitionSpec = {
                        HandedOver.come.togetherWith(HandedOver.leave).using(null)
                    }, label = "effort") { Text(it, Vita.type.label, maxLines = 2) }
                }
                EffortSlider(shown.state, label, enabled = enabled)
            }
        } else EffortPanel(shown.state, label, awake = awake, enabled = enabled)
    }
}

@Composable
private fun Hairline() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(Vita.colors.ink.copy(alpha = 0.07f)))
