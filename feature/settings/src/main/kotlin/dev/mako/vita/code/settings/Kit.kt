package dev.mako.vita.code.settings

import androidx.compose.ui.layout.layout
import androidx.compose.runtime.rememberUpdatedState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.hyphenated
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.kit.BarRows
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.flow.first

/** Where the words of a row begin, from the edge of its card. */
internal val RowEdge = 20.dp

/** Remembers in which order the parts of a page come, so that one that is far down can be scrolled to. */
private class Ordered(private val to: LazyListScope, private val keys: MutableList<Any?>) : LazyListScope by to {
    override fun item(key: Any?, contentType: Any?, content: @Composable androidx.compose.foundation.lazy.LazyItemScope.() -> Unit) {
        keys += key
        to.item(key, contentType, content)
    }
}

/** A page of settings. Opened for one [Spot] it comes to rest with that row in sight. */
@Composable
internal fun SettingPage(
    title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}, footer: (@Composable () -> Unit)? = null, /** What stands in the bar once the headline has gone. */ bar: String = title, content: LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    Page(bar, onBack, modifier, list, actions, footer, headline = title, content = aimed(list, above = 1, content))
}

/** [content] for a [list], which comes to rest with the row the page was opened for in sight. [above] items stand before the first part. */
@Composable
internal fun aimed(list: LazyListState, above: Int, content: LazyListScope.() -> Unit): LazyListScope.() -> Unit {
    val aim = LocalAim.current ?: return content
    val keys = remember(aim) { ArrayList<Any?>() }
    LaunchedEffect(aim) {
        // A setting can appear much later, after a switch or a reply from a computer.
        // Wait for a layout that contains it without requesting frames in the meantime.
        val section = aim.spot.section
        val at = snapshotFlow {
            if (list.layoutInfo.totalItemsCount == 0) -1 else keys.indexOfFirst {
                it == section || it is String && it.startsWith("$section:")
            }
        }.first { it >= 0 }
        // The first part is in sight with what stands above it.
        if (at > 0) list.requestScrollToItem(at + above)
    }
    return {
        keys.clear()
        Ordered(this, keys).content()
    }
}

/** Rows that belong together. [note] is for what the rows cannot say themselves. */
fun LazyListScope.section(key: String, title: String? = null, note: String? = null, content: @Composable () -> Unit) {
    item(key = key, contentType = "section") { Section(title, note, Modifier.animateItem(), content) }
}

@Composable
internal fun Section(title: String? = null, note: String? = null, modifier: Modifier = Modifier, content: @Composable () -> Unit) = Column(modifier.padding(bottom = 12.dp)) {
    Rows(title = title, content = content)
    if (note != null) Note(note)
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier) =
    Text(text, Vita.type.small, modifier.padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 6.dp), color = Vita.colors.muted)

/** Words that explain the row above them, inside its card. They stand as near to its name as a value would. */
@Composable
internal fun Explain(text: String, modifier: Modifier = Modifier, near: Boolean = true) = Text(
    text, Vita.type.small.hyphenated(),
    modifier.layout { measurable, constraints ->
        val words = measurable.measure(constraints)
        // The white bar of a chosen row needs its whole height.
        val up = if (near) 9.dp.roundToPx() else (-2).dp.roundToPx()
        layout(words.width, (words.height - up).coerceAtLeast(0)) { words.place(0, -up) }
    }.padding(horizontal = RowEdge).padding(bottom = 13.dp),
    color = Vita.colors.muted,
)

/** A row with a sentence below it. The two are one thing, wherever they are put. */
@Composable
internal fun Explained(words: String?, near: Boolean = true, row: @Composable () -> Unit) = Column {
    row()
    if (words != null) Explain(words, near = near)
}

/** A sentence is no value. It goes below the name. */
internal fun isShort(words: String) = words.length <= 26 && '\n' !in words && words.last() !in ".。"

/** Keeps a button of 48 dp from making its row any taller. */
internal fun Modifier.slim(): Modifier = layout { measurable, constraints ->
    val button = measurable.measure(constraints.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
    val high = 24.dp.roundToPx()
    layout(button.width, high) { button.place(0, (high - button.height) / 2) }
}

/** As [ToggleRow], for several computers at once. [on] is null when they disagree, and then a touch turns it on for all. */
@Composable
fun SwitchRow(title: String, on: Boolean?, detail: String? = null, enabled: Boolean = true, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    if (on != null) return ToggleRow(title, on, modifier, enabled, detail, onChange)
    val view = LocalView.current
    Explained(detail) { ValueRow(title, stringResource(R.string.settings_mixed), modifier.semantics { role = Role.Switch }, enabled) { Haptics.tick(view); onChange(true) } }
}

/** On or off by a touch, with three dots for everything else about it. */
@Composable
internal fun ToggleMore(title: String, on: Boolean, more: String, modifier: Modifier = Modifier, enabled: Boolean = true, onMore: (() -> Unit)?, onChange: (Boolean) -> Unit) {
    val state = stringResource(if (on) R.string.settings_on else R.string.settings_off)
    val view = LocalView.current
    ValueRow(
        title, null, modifier.semantics { role = Role.Switch; stateDescription = state }, enabled,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Figures(state, Vita.type.value, Modifier.clearAndSetSemantics { }, up = on, color = if (on && enabled) Vita.colors.ink else Vita.colors.muted)
                if (onMore != null) IconButton(Icons.More, more, Modifier.padding(start = 4.dp).slim(), tint = Vita.colors.muted, onClick = onMore)
            }
        },
    ) { Haptics.tick(view); onChange(!on) }
}

/** One of several, for lists that are chosen from. The white bar stands on the chosen one, and under what explains it. */
@Composable
fun ChoiceRow(title: String, chosen: Boolean, detail: String? = null, enabled: Boolean = true, onChoose: () -> Unit) =
    ValueRow(title, null, Modifier.semantics { role = Role.RadioButton }, enabled, chosen = chosen, note = detail?.ifEmpty { null }, onClick = onChoose)

/** For text in a place that cannot grow, such as a letter in a circle. */
@Composable
internal fun AtMostScale(scale: Float, content: @Composable () -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, density.fontScale.coerceAtMost(scale)), content = content)
}

@Composable
internal fun largeText(): Boolean = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f

/** MainActivity supplies the link policy. Report missing pages and missing handlers in the current screen. */
@Composable
internal fun rememberOpenPage(): (String) -> Unit {
    val handler = LocalUriHandler.current
    val navigator = LocalNavigator.current
    val failed = stringResource(R.string.settings_open_failed)
    return remember(handler, navigator, failed) {
        { address ->
            if (address.isBlank() || runCatching { handler.openUri(address) }.isFailure) navigator.toast(failed)
        }
    }
}

/** A name with its value, and what it means below when that takes a sentence. */
@Composable
fun LinkRow(title: String, value: String? = null, detail: String? = null, enabled: Boolean = true, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val beside = value ?: detail?.takeIf { it.isNotEmpty() && isShort(it) }
    Explained(detail.takeIf { beside != it }) { ValueRow(title, beside, modifier, enabled, onClick = onOpen) }
}

/** A name with what is known about it, and something at the end. */
@Composable
fun RowBody(title: String, detail: String?, enabled: Boolean, modifier: Modifier = Modifier, end: @Composable () -> Unit = {}) = ValueRow(title, detail?.ifEmpty { null }, modifier, enabled, trailing = end)

/** What opens grows out of the row that was touched. [onOpen] gets the place of that row. */
@Composable
internal fun OpenRow(name: String, value: String? = null, modifier: Modifier = Modifier, enabled: Boolean = true, chosen: Boolean = false, note: String? = null, trailing: (@Composable () -> Unit)? = null, onOpen: (Rect?) -> Unit) {
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    ValueRow(name, value, modifier.onPlaced { place[0] = it }, enabled, chosen = chosen, note = note, trailing = trailing) { onOpen(place[0]?.takeIf { it.isAttached }?.boundsInRoot()) }
}

data class Choice<T>(val value: T, val title: String, val detail: String? = null, val refusal: String? = null)

internal const val MostSegments = 4
private const val MostInMenu = 11

/**
 * One of several values. What explains itself stands side by side in the row, up to four of them. Choices that
 * need a sentence unfold below the row, each with its own, so that nobody has to choose one to learn what it does.
 * More of them open out of the row as a menu, and a long list as a page that can be searched. [note] takes the
 * place of the sentence about what is chosen, such as the name of whoever decides this.
 */
@Composable
fun <T> PickRow(name: String, choices: List<Choice<T>>, chosen: T?, mixed: Boolean = false, note: String? = null, enabled: Boolean = true, modifier: Modifier = Modifier, open: Boolean = choices.size <= MostSegments, unfolded: Boolean = false, onPick: (T) -> Unit) {
    val current = choices.find { !mixed && it.value == chosen }
    val offered = choices.filter { it.refusal == null || it == current }
    val value = if (mixed) stringResource(R.string.settings_mixed) else current?.title
    if (!enabled || offered.size < 2) {
        // A limit that leaves only one choice says whose it is, unless the whole row is locked for another reason.
        val refusal = if (enabled) choices.firstNotNullOfOrNull { it.refusal } else null
        val why = listOfNotNull(note, refusal).joinToString(" ").ifEmpty { current?.detail }
        return ValueRow(name, value, modifier.semantics { disabled() }, enabled = false, note = why)
    }
    if (open && choices.any { it.detail != null }) return Unfolding(name, value, note ?: current?.detail, modifier, unfolded) {
        choices.forEach { choice -> ChoiceRow(choice.title, choice == current, choice.refusal ?: choice.detail, choice.refusal == null) { if (choice != current) onPick(choice.value) } }
    }
    if (open) {
        val about = listOfNotNull(if (mixed) value else null, note, choices.firstNotNullOfOrNull { it.refusal }).joinToString(" ")
        Column(modifier.cardRow(RowEdge).fillMaxWidth().padding(top = 13.dp, bottom = 12.dp)) {
            Text(name, Vita.type.row.hyphenated(), Modifier.padding(horizontal = RowEdge))
            if (about.isNotEmpty()) Text(about, Vita.type.small.hyphenated(), Modifier.padding(horizontal = RowEdge).padding(top = 2.dp).animateContentSize(Springs.spatial()), color = Vita.colors.muted)
            Segments(offered.map { it.title }, offered.indexOf(current), Modifier.padding(horizontal = 12.dp).padding(top = 10.dp)) { at -> if (offered[at] != current) onPick(offered[at].value) }
        }
        return
    }
    val navigator = LocalNavigator.current
    if (choices.size > MostInMenu) ValueRow(name, value, modifier, note = note) { navigator.pick(name, choices, current, onPick) }
    else MenuRow(name, value, modifier, note = note) {
        Menu(MenuHead(name, note), groups = listOf(choices.map { choice -> Act(choice.title, choice.refusal ?: choice.detail, chosen = choice == current, enabled = choice.refusal == null) { if (choice != current) onPick(choice.value) } }))
    }
}

/** A row that says how something is, and unfolds the [rows] to change it right below. */
@Composable
internal fun Unfolding(name: String, value: String?, note: String?, modifier: Modifier = Modifier, unfolded: Boolean = false, rows: @Composable () -> Unit) {
    var open by rememberSaveable(unfolded) { mutableStateOf(unfolded) }
    val state = stringResource(if (open) R.string.settings_unfolded else R.string.settings_folded)
    Column(modifier) {
        // What is chosen is said once: by the row while it is folded, and by the white bar below it then.
        ValueRow(name, value.takeIf { !open }, Modifier.animateContentSize(Springs.spatial()).semantics { stateDescription = listOfNotNull(value, state).joinToString(", ") }, note = note.takeIf { !open }, noteBelow = true) { open = !open }
        Reveal(open) { BarRows(Modifier.padding(bottom = 6.dp)) { Column { rows() } } }
    }
}

/** What few people need, last on its page. It unfolds in place, and by itself for a [Spot] in it. */
internal fun LazyListScope.advanced(content: @Composable () -> Unit) = item(key = Advanced, contentType = "advanced") {
    val aimed = LocalAim.current?.spot?.section == Advanced
    var open by rememberSaveable { mutableStateOf(aimed) }
    val name = stringResource(R.string.settings_advanced)
    val act = stringResource(if (open) R.string.settings_hide_item else R.string.settings_show)
    Column {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }.press { open = !open }.heightIn(min = 48.dp).padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(name, Vita.type.label, color = Vita.colors.muted)
            Text(act, Vita.type.label)
        }
        Reveal(open) { content() }
    }
}

/** The part of a page that [advanced] draws. */
internal const val Advanced = "advanced"

/** A row whose [menu] grows out of it. */
@Composable
internal fun MenuRow(
    name: String, value: String? = null, modifier: Modifier = Modifier, enabled: Boolean = true,
    note: String? = null, trailing: (@Composable () -> Unit)? = null, lead: (@Composable () -> Unit)? = null,
    menu: () -> Menu,
) {
    val menus = LocalMenus.current
    val origin = rememberOrigin(16.dp, 0.dp)
    ValueRow(name, value, modifier.menuOrigin(origin), enabled, note = note, noteBelow = true, trailing = trailing, lead = lead) { menus.open(menu(), origin) }
}

fun <T> Navigator.pick(title: String, choices: List<Choice<T>>, chosen: Choice<T>?, onPick: (T) -> Unit) = sheet { close ->
    SheetChoices(title, choices, chosen) {
        if (it != chosen) onPick(it.value)
        close()
    }
}

@Composable
internal fun <T> SheetChoices(title: String, choices: List<Choice<T>>, chosen: Choice<T>?, pick: (Choice<T>) -> Unit) {
    if (choices.size > MostInMenu) SearchPicker(title, choices.mapIndexed { index, it -> Choice("$index", it.title, it.detail) }, choices.indexOf(chosen).toString()) { pick(choices[it.toInt()]) }
    else SettingSheet(title) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Rows { choices.forEach { choice -> ChoiceRow(choice.title, choice == chosen, choice.refusal ?: choice.detail, choice.refusal == null) { pick(choice) } } }
        }
    }
}

/**
 * Something that can't be taken back. The row asks [question] in its own place and [yes] does it.
 * [detail] says in full what is lost. [onAsk] hears when the question stands there, and when it goes.
 */
@Composable
internal fun AskRow(name: String, question: String, yes: String, modifier: Modifier = Modifier, value: String? = null, detail: String? = null, enabled: Boolean = true, danger: Boolean = true, onAsk: (Boolean) -> Unit = {}, onYes: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    fun ask(now: Boolean) {
        onAsk(now)
        asking = now
    }
    if (!enabled) asking = false
    BackHandler(asking) { ask(false) }
    Box(modifier.cardRow(RowEdge).fillMaxWidth().animateContentSize(Springs.spatial())) {
        if (!asking) return@Box ValueRow(name, value, enabled = enabled, danger = danger) { ask(true) }
        Column(Modifier.fillMaxWidth().padding(top = 13.dp, bottom = 12.dp)) {
            Text(question, Vita.type.row, Modifier.padding(horizontal = RowEdge).semantics { liveRegion = LiveRegionMode.Polite })
            if (detail != null) Text(detail, Vita.type.small, Modifier.padding(horizontal = RowEdge).padding(top = 2.dp), color = Vita.colors.muted)
            ButtonPair(
                Modifier.padding(horizontal = 12.dp).padding(top = 12.dp),
                back = { Button(stringResource(R.string.settings_cancel), it, Tone.Quiet) { ask(false) } },
                ahead = { Button(yes, it, if (danger) Tone.Danger else Tone.Primary) { onYes(); ask(false) } },
            )
        }
    }
}

/** A page of its own that rises over the settings: a form, or a long list. */
@Composable
internal fun SettingSheet(title: String?, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp)) {
    if (title != null) Text(title, Vita.type.title, Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp).semantics { heading() })
    content()
}

/** Keep inline controls below the row that opens them, even if a tap reverses the animation. */
@Composable
fun Reveal(shown: Boolean, content: @Composable () -> Unit) = AnimatedVisibility(
    shown,
    enter = expandVertically(Springs.spatial(), expandFrom = Alignment.Top) + fadeIn(),
    exit = shrinkVertically(Springs.spatial(), shrinkTowards = Alignment.Top) + fadeOut(),
) { Column { content() } }

/**
 * A field that lies directly on its group, so what is typed starts on the same line as every other row.
 * Its name moves above the text once there is some, unless [nameless] says the text explains itself.
 */
@Composable
fun FormField(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, singleLine: Boolean = true, nameless: Boolean = false,
    style: androidx.compose.ui.text.TextStyle = Vita.type.body, keyboard: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    enabled: Boolean = true, secret: Boolean = false,
) = androidx.compose.foundation.text.BasicTextField(
    value, onChange, modifier.cardRow(RowEdge).fillMaxWidth().semantics { contentDescription = label }, enabled, textStyle = style.copy(color = if (enabled) Vita.colors.ink else Vita.colors.muted),
    visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    cursorBrush = androidx.compose.ui.graphics.SolidColor(Vita.colors.teal), singleLine = singleLine, keyboardOptions = keyboard,
    decorationBox = { field ->
        Column(Modifier.heightIn(min = 48.dp).padding(horizontal = RowEdge, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
            if (value.isNotEmpty() && !nameless) Text(label, Vita.type.small, color = Vita.colors.muted)
            Box {
                if (value.isEmpty()) Text(label, style, color = Vita.colors.faint)
                field()
            }
        }
    },
)

/** Whoever leads away from a page asks here first. A form on it may want to be asked. */
class Leaving {
    var ask: ((go: () -> Unit) -> Unit)? = null
    fun pass(go: () -> Unit) = ask?.invoke(go) ?: go()
}

/** Beside a list there is no way back to a page, only another row that takes its place. */
internal val LocalLeaving = staticCompositionLocalOf { Leaving() }

/** The ways out of a form: [back] asks when something would be lost, [done] never does. */
internal class Ways(val back: () -> Unit, val done: () -> Unit)

/** Nothing leads away from a form that is [busy], and nothing without a question from one that is [changed]. */
@Composable
internal fun rememberWays(
    changed: Boolean, busy: Boolean, leave: () -> Unit,
    onDiscard: () -> Unit = {}, discardDetail: String? = null,
): Ways {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val leaving = LocalLeaving.current
    val ask by rememberUpdatedState<(() -> Unit) -> Unit> { go ->
        if (busy) Unit else if (!changed) go()
        else navigator.confirm(resources.getString(R.string.settings_discard_title), discardDetail ?: resources.getString(R.string.settings_discard_detail), resources.getString(R.string.settings_discard)) {
            onDiscard()
            go()
        }
    }
    val out by rememberUpdatedState(leave)
    DisposableEffect(leaving) {
        val mine: (() -> Unit) -> Unit = { go -> ask { leaving.ask = null; go() } }
        leaving.ask = mine
        onDispose { if (leaving.ask === mine) leaving.ask = null }
    }
    val ways = remember(leaving) { Ways({ ask { leaving.ask = null; out() } }, { leaving.ask = null; out() }) }
    BackHandler(onBack = ways.back)
    return ways
}

/**
 * Runs [save] once the page closes or turns from these [places] to others, as it was for these. With rememberUpdatedState
 * it would be the one for the next places by then.
 */
@Composable
internal fun SaveOnLeaving(places: Any, save: () -> Unit) {
    val last = remember(places) { arrayOf(save) }
    SideEffect { last[0] = save }
    DisposableEffect(places) { onDispose { last[0]() } }
}

/** What went wrong, next to the thing it happened to. */
@Composable
fun Problem(text: String?, modifier: Modifier = Modifier) = Reveal(text != null) {
    val shown = remember { mutableStateOf(text) }
    if (text != null) shown.value = text
    Text(shown.value.orEmpty(), Vita.type.small, modifier.padding(horizontal = RowEdge, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.rose)
}

/** Placeholder rows, held back a moment so a fast answer shows nothing in between. */
@Composable
fun LoadingRows(count: Int = 3) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        shown = true
    }
    if (!shown) {
        Spacer(Modifier.fillMaxWidth().height((48 * count).dp))
        return
    }
    repeat(count) { index ->
        Row(Modifier.cardRow(RowEdge).height(48.dp).fillMaxWidth().padding(horizontal = RowEdge), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Skeleton(Modifier.size((150 - index * 22).coerceAtLeast(60).dp, 14.dp))
            Skeleton(Modifier.size((70 - index * 8).coerceAtLeast(30).dp, 12.dp))
        }
    }
}

/** Why there is nothing to set here, and the way out when there is one. */
@Composable
internal fun NoMachine(state: ScopeState) {
    val navigator = LocalNavigator.current
    when {
        state.machines.isEmpty() -> {
            Empty(stringResource(R.string.settings_scope_none_title), stringResource(R.string.settings_scope_none))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Button(stringResource(R.string.settings_add_machine)) { navigator.open(Route.Pair()) } }
        }
        state.pending -> Rows { LoadingRows() }
        state.available.isEmpty() -> Empty(
            stringResource(R.string.settings_scope_offline_title), stringResource(R.string.settings_scope_offline), action = stringResource(R.string.settings_pair_retry),
        ) { state.machines.forEach { it.connection.wake() } }
        state.projectSelected -> Empty(stringResource(R.string.settings_scope_no_checkout_title), stringResource(R.string.settings_scope_no_checkout))
        else -> Empty(stringResource(R.string.settings_scope_no_machine_title), stringResource(R.string.settings_scope_no_machine))
    }
}

/**
 * The part of a page about settings that live on computers. It begins with what a change applies to, says when
 * there is nothing to show, and [content] draws only what is there. A project can have its own values for [keys].
 * [onReset] gives them up, for a page that has to ask first.
 */
internal fun LazyListScope.onComputers(state: ScopeState, scope: SettingsScope, keys: Set<String>, onReset: () -> Unit = { scope.reset(keys) }, content: LazyListScope.() -> Unit) {
    if (state.machines.isNotEmpty()) item(key = Applies, contentType = "applies") { AppliesTo(state, scope, keys, onReset) }
    if (state.targets.isEmpty()) return item(key = "none") { NoMachine(state) }
    val told = state.targets.all { target -> state.selected.find { it.id == target.environmentId }?.granted != null }
    if (told && !state.mayWrite()) item(key = "read-only") { Note(stringResource(R.string.settings_read_only)) }
    content()
}

/** The part of a page that begins with what a change applies to. */
internal const val Applies = "applies"

/** A page with settings on computers. It reports refused changes. */
@Composable
internal fun ServerPage(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.(ScopeState) -> Unit = {}, /** All rows change what is chosen under "Applies to". */ scoped: Boolean = false, content: LazyListScope.(ScopeState, SettingsScope) -> Unit) {
    val scope = rememberSettingsScope()
    val state by scope.observe()
    SaveFailures(scope)
    // The choice scrolls away with the page, but what a touch changes has to stay in sight.
    val bar = if (scoped && state.machines.size > 1 && state.targets.isNotEmpty()) "$title · ${state.where()}" else title
    SettingPage(title, onBack, actions = { actions(state) }, bar = bar) { content(state, scope) }
}

/** A page about what each connected computer has of its own, one after the other. */
@Composable
internal fun EachComputerPage(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.(ScopeState) -> Unit = {}, content: LazyListScope.(ScopeState) -> Unit) = ServerPage(title, onBack, actions) { state, _ ->
    val every = state.everywhere()
    if (every.available.isEmpty()) item(key = "none") { if (every.pending) Rows { LoadingRows(5) } else NoMachine(every) }
    else content(every)
}

@Composable
internal fun FieldFill(): Modifier = Modifier.background(Vita.colors.lifted, Shapes.field)

internal fun SecretLabel(label: String): Modifier = Modifier.semantics { contentDescription = label }
