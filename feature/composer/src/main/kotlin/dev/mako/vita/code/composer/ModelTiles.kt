package dev.mako.vita.code.composer

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.glideKeys
import dev.mako.vita.code.ui.kit.glideOver
import dev.mako.vita.code.ui.kit.glideStop
import dev.mako.vita.code.ui.kit.glideTouch
import dev.mako.vita.code.ui.kit.rememberGlide
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.sign.AgentSign
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.CatalogModel
import dev.mako.vita.protocol.CatalogProvider
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.modelChipName
import kotlin.math.floor
import kotlin.math.roundToInt

/** From this share on little is left of a limit, as in the settings. */
internal const val LittleLeft = 0.3f

/** One model as it stands in the card. */
@Immutable
internal class ModelTile(
    val model: CatalogModel,
    val name: String,
    /** Which of several accounts of the same agent it is. */
    val account: String?,
    /** What is left of its limit, or null when none is reported. */
    val left: Float?,
    /** Why it can't be used now. */
    val problem: String?,
)

/** [name] on two lines that are as even as they can be. It breaks at a space, or after a hyphen that leads to a word. */
internal fun twoLines(name: String): String {
    val at = Regex(" |-(?=\\p{L})").findAll(name).map { it.range.last + 1 }.minByOrNull { maxOf(name.take(it).trim().length, name.length - it) } ?: return name
    return name.take(at).trim() + "\n" + name.drop(at)
}

/** What tells an account from the [others] of the same agent: its name, or whose it is where they are named alike. */
internal fun accountWord(provider: CatalogProvider, others: List<CatalogProvider>): String? {
    val same = others.filter { it.driver == provider.driver && it.instanceId != provider.instanceId }
    if (same.isEmpty()) return null
    if (same.none { it.name == provider.name }) return provider.name
    return provider.account?.takeIf { account -> same.none { it.account == account } } ?: provider.instanceId
}

internal fun tilesOf(models: List<CatalogModel>, catalog: ModelCatalog, now: Long): List<ModelTile> {
    val providers = models.mapNotNull { catalog.provider(it.instanceId) }.distinctBy { it.instanceId }
    return models.map { model ->
        val provider = catalog.provider(model.instanceId)
        ModelTile(model, modelChipName(model), provider?.let { accountWord(it, providers) }, provider?.left(model.slug, now)?.left, provider?.problem ?: model.unavailable)
    }
}

/** The agent's sign, with what is left of its limit as a ring around it. */
@Composable
internal fun LimitRing(driver: String?, left: Float?, faint: Boolean, modifier: Modifier = Modifier) {
    val colors = Vita.colors
    val ink = if (left != null && left <= LittleLeft) colors.amber else colors.ink
    Box(
        modifier.size(34.dp).drawBehind {
            if (left == null || faint) return@drawBehind
            val line = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
            val at = Offset(line.width / 2, line.width / 2)
            val round = Size(size.width - line.width, size.height - line.width)
            drawArc(colors.ink, 0f, 360f, false, at, round, alpha = 0.12f, style = line)
            if (left > 0f) drawArc(ink, -90f, 360f * left, false, at, round, style = line)
        },
        contentAlignment = Alignment.Center,
    ) { if (faint) Icon(AgentSign.of(driver).path, size = 19.dp, color = colors.faint) else ModelMark(driver, 19.dp) }
}

/**
 * The models to choose from, beside each other. One bar lies under the chosen one, glides to the next and follows a
 * finger that slides along. Up to four share the width. More of them, or longer names, go on to the side. A single
 * one is a row. What can't be used stays, faint, and says why when it is touched.
 */
@Composable
internal fun ModelTiles(tiles: List<ModelTile>, chosen: String?, modifier: Modifier = Modifier, onWhy: (String) -> Unit, accountsOnly: Boolean = false, onChoose: (CatalogModel) -> Unit) {
    val colors = Vita.colors
    val glide = rememberGlide()
    val scroll = rememberScrollState()
    var goesOn by remember { mutableStateOf(tiles.size > 4) }
    var step by remember { mutableIntStateOf(0) }
    val all by rememberUpdatedState(tiles)
    val pick by rememberUpdatedState(onChoose)
    val choose = remember { { key: Any -> all.find { it.model.key == key }?.let { pick(it.model) }; Unit } }

    val at = tiles.indexOfFirst { it.model.key == chosen }
    val moves = remember { booleanArrayOf(false) }
    LaunchedEffect(at, goesOn, step, scroll.maxValue) {
        if (!goesOn || step == 0 || at < 0 || scroll.maxValue == Int.MAX_VALUE) return@LaunchedEffect
        // As little as it takes, and always to where a tile begins.
        val first = scroll.value / step.toFloat()
        val fit = floor(scroll.viewportSize / step.toFloat()).toInt().coerceAtLeast(1)
        val aim = (if (at < first) at else if (at > first + fit - 1) at - fit + 1 else return@LaunchedEffect Unit.also { moves[0] = true }) * step
        if (moves[0]) scroll.animateScrollBy((aim.coerceAtMost(scroll.maxValue) - scroll.value).toFloat(), Springs.spatial()) else scroll.scrollTo(aim)
        moves[0] = true
    }

    val name = Vita.type.label.copy(textAlign = TextAlign.Center)
    val quiet = Vita.type.tiny.copy(fontWeight = FontWeight(400), fontFeatureSettings = "tnum", textAlign = TextAlign.Center)
    val said = tiles.map { tile -> tile.left?.takeIf { tile.problem == null }?.let { stringResource(R.string.composer_left, percent(it)) } }
    Layout(
        content = {
            tiles.forEachIndexed { index, tile ->
                val usable = tile.problem == null
                val ink = if (usable) colors.ink else colors.faint
                val muted = if (usable) colors.muted else colors.faint
                LimitRing(tile.model.driver, tile.left, !usable)
                val title = if (accountsOnly) "" else tile.name
                Text(title, name, Modifier.clearAndSetSemantics { }, color = ink, maxLines = 1)
                Text(remember(title) { twoLines(title) }, name, Modifier.clearAndSetSemantics { }, color = ink, maxLines = 2)
                Text(tile.account.orEmpty(), if (accountsOnly) name else quiet, Modifier.clearAndSetSemantics { }, color = if (accountsOnly) ink else muted)
                Text(said[index].orEmpty(), quiet, Modifier.clearAndSetSemantics { }, color = muted, maxLines = 1)
                fun touched() = if (usable) choose(tile.model.key) else onWhy(tile.problem.orEmpty())
                Box(
                    Modifier.glideStop(glide, tile.model.key, tile.model.key == chosen, usable).glideKeys(glide, tile.model.key, usable) { touched() }.clearAndSetSemantics {
                        contentDescription = listOfNotNull(tile.model.name, tile.account, said[index], tile.problem).joinToString(", ")
                        role = Role.RadioButton
                        selected = tile.model.key == chosen
                        onClick { touched(); true }
                    }.then(if (goesOn || !usable) Modifier.pointerInput(tile, choose) { detectTapGestures { touched() } } else Modifier),
                )
            }
        },
        modifier = modifier.fillMaxWidth()
            .then(if (goesOn) Modifier.softEnds(colors.sheet, scroll, across = true, size = 32.dp).horizontalScroll(scroll, flingBehavior = rememberSnap(scroll) { step }) else Modifier)
            .selectableGroup().glideOver(glide, 20.dp).then(if (goesOn) Modifier else Modifier.glideTouch(glide, inPage = true, onChoose = choose)),
    ) { parts, constraints ->
        val groups = parts.chunked(6)
        val side = 12.dp.roundToPx()
        val inside = 3.dp.roundToPx()
        val room = constraints.minWidth - side * 2
        val loose = Constraints()
        if (groups.isEmpty()) return@Layout layout(constraints.minWidth, 0) { }
        if (groups.size == 1) {
            goesOn = false
            val (sign, title, _, account, left) = groups.single()
            val stop = groups.single()[5]
            val gap = 12.dp.roundToPx()
            val ring = sign.measure(loose)
            val end = left.measure(Constraints(maxWidth = room / 2))
            val wide = (room - ring.width - end.width - gap * 4).coerceAtLeast(0)
            val words = title.measure(Constraints(maxWidth = wide))
            val whose = account.measure(Constraints(maxWidth = wide))
            val under = if (whose.width > 0) whose.height else 0
            val high = maxOf(58.dp.roundToPx(), words.height + under + 24.dp.roundToPx())
            val ground = stop.measure(Constraints.fixed(room, high))
            return@Layout layout(constraints.minWidth, high) {
                ground.placeRelative(side, 0)
                ring.placeRelative(side + gap, (high - ring.height) / 2)
                val top = (high - words.height - under) / 2
                words.placeRelative(side + gap * 2 + ring.width, top)
                if (under > 0) whose.placeRelative(side + gap * 2 + ring.width, top + words.height)
                end.placeRelative(side + room - gap - end.width, (high - end.height) / 2)
            }
        }
        // Two lines are enough for the longest name, and no word is ever cut.
        fun wants(part: Measurable) = part.maxIntrinsicWidth(Constraints.Infinity)
        val needs = groups.maxOf {
            val word = it[3].minIntrinsicWidth(Constraints.Infinity).coerceAtMost((room * 0.8f).roundToInt())
            maxOf(wants(it[2]), wants(it[4]), word)
        } + inside * 2
        val share = room / groups.size
        val long = groups.size > 4 || needs > share
        // The next one looks in at the edge, so that it is clear there are more.
        val across = constraints.minWidth - side
        val each = if (!long) share else (across / (floor(across / maxOf(needs, 100.dp.roundToPx()).toFloat()).coerceAtLeast(1f) + 0.4f)).roundToInt().coerceAtLeast(minOf(needs, across))
        goesOn = long
        step = each
        val column = Constraints(maxWidth = (each - inside * 2).coerceAtLeast(0))
        val placed: List<List<Placeable>> = groups.map { group -> listOf(group[0], if (wants(group[1]) <= column.maxWidth) group[1] else group[2], group[3], group[4]).map { it.measure(column) } }
        val top = (if (accountsOnly) 9.dp else 13.dp).roundToPx()
        val ring = placed[0][0].height
        val names = if (accountsOnly) 0 else placed.maxOf { it[1].height }
        val accounts = placed.maxOf { if (it[2].width > 0) it[2].height else 0 }
        val lefts = placed.maxOf { if (it[3].width > 0) it[3].height else 0 }
        val high = top * 2 + ring + 8.dp.roundToPx() + names + accounts + lefts
        val stops = groups.map { it[5].measure(Constraints.fixed(each, high)) }
        layout(maxOf(constraints.minWidth, each * groups.size + side * 2), high) {
            placed.forEachIndexed { index, (sign, title, account, left) ->
                val x = side + each * index
                var y = top
                fun next(part: Placeable, room: Int) {
                    part.placeRelative(x + (each - part.width) / 2, y + if (part === title) 0 else (room - part.height) / 2)
                    y += room
                }
                stops[index].placeRelative(x, 0)
                next(sign, ring)
                y += 8.dp.roundToPx()
                next(title, names)
                next(account, accounts)
                next(left, lefts)
            }
        }
    }
}

/** A row that was thrown comes to rest where one of its tiles begins. */
@Composable
private fun rememberSnap(scroll: ScrollState, step: () -> Int): FlingBehavior = remember(scroll) {
    val decay = exponentialDecay<Float>(frictionMultiplier = 1.4f)
    object : FlingBehavior {
        override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
            val each = step().coerceAtLeast(1)
            val far = decay.calculateTargetValue(scroll.value.toFloat(), initialVelocity)
            val aim = ((far / each).roundToInt() * each).coerceIn(0, scroll.maxValue)
            var last = scroll.value.toFloat()
            AnimationState(last, initialVelocity).animateTo(aim.toFloat(), Springs.settle()) {
                scrollBy(value - last)
                last = value
            }
            return 0f
        }
    }
}
