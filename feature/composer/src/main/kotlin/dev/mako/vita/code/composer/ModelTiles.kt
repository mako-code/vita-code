package dev.mako.vita.code.composer

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.Glide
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

/** Both layouts expose the same choices to touch, TalkBack and the keyboard. */
@Composable
private fun Modifier.modelTarget(
    glide: Glide, tile: ModelTile, checked: Boolean, left: String?, direct: Boolean, choose: (Any) -> Unit,
): Modifier {
    val key = tile.model.key
    val enabled = tile.problem == null
    return glideStop(glide, key, checked, enabled)
        .glideKeys(glide, key, enabled) { choose(key) }
        .clearAndSetSemantics {
            contentDescription = listOfNotNull(tile.model.name, tile.account, left, tile.problem).joinToString(", ")
            role = Role.RadioButton
            selected = checked
            onClick { choose(key); true }
        }
        .then(if (direct || !enabled) Modifier.pointerInput(key, choose) { detectTapGestures { choose(key) } } else Modifier)
}

@Composable
internal fun ModelTiles(
    tiles: List<ModelTile>, chosen: String?, modifier: Modifier = Modifier,
    onWhy: (String) -> Unit, accountsOnly: Boolean = false, compact: Boolean = false, onChoose: (CatalogModel) -> Unit,
) {
    val glide = rememberGlide()
    val current by rememberUpdatedState(tiles)
    val pick by rememberUpdatedState(onChoose)
    val explain by rememberUpdatedState(onWhy)
    val choose = remember {
        { key: Any ->
            current.find { it.model.key == key }?.let { tile ->
                if (tile.problem != null) explain(tile.problem) else pick(tile.model)
            }
            Unit
        }
    }
    val said = tiles.map { tile -> tile.left?.takeIf { tile.problem == null }?.let { stringResource(R.string.composer_left, percent(it)) } }
    if (tiles.any { it.account != null }) {
        AccountRows(tiles, chosen, modifier, accountsOnly, compact, glide, said, choose)
        return
    }

    val colors = Vita.colors
    val scroll = rememberScrollState()
    var goesOn by remember { mutableStateOf(tiles.size > 4) }
    var step by remember { mutableIntStateOf(0) }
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
    Layout(
        content = {
            tiles.forEachIndexed { index, tile ->
                val usable = tile.problem == null
                val ink = if (usable) colors.ink else colors.faint
                val muted = if (usable) colors.muted else colors.faint
                LimitRing(tile.model.driver, tile.left, !usable)
                Text(tile.name, name, Modifier.clearAndSetSemantics { }, color = ink, maxLines = 1)
                Text(said[index].orEmpty(), quiet, Modifier.clearAndSetSemantics { }, color = muted, maxLines = 1)
                Box(Modifier.modelTarget(glide, tile, tile.model.key == chosen, said[index], goesOn, choose))
            }
        },
        modifier = modifier.fillMaxWidth()
            .then(if (goesOn) Modifier.softEnds(colors.sheet, scroll, across = true, size = 32.dp).horizontalScroll(scroll, flingBehavior = rememberSnap(scroll) { step }) else Modifier)
            .selectableGroup().glideOver(glide, 20.dp).then(if (goesOn) Modifier else Modifier.glideTouch(glide, inPage = true, onChoose = choose)),
    ) { parts, constraints ->
        val groups = parts.chunked(4)
        val side = 12.dp.roundToPx()
        val inside = if (groups.size == 4) 4.dp.roundToPx() else 6.dp.roundToPx()
        val room = (constraints.minWidth - side * 2).coerceAtLeast(0)
        val loose = Constraints()
        if (groups.isEmpty()) return@Layout layout(constraints.minWidth, 0) { }
        if (groups.size == 1) {
            goesOn = false
            val (sign, title, left, stop) = groups.single()
            val gap = 12.dp.roundToPx()
            val ring = sign.measure(loose)
            val end = left.measure(Constraints(maxWidth = room / 2))
            val wide = (room - ring.width - end.width - gap * 4).coerceAtLeast(0)
            val words = title.measure(Constraints(maxWidth = wide))
            val high = maxOf(58.dp.roundToPx(), words.height + 24.dp.roundToPx())
            val ground = stop.measure(Constraints.fixed(room, high))
            return@Layout layout(constraints.minWidth, high) {
                ground.placeRelative(side, 0)
                ring.placeRelative(side + gap, (high - ring.height) / 2)
                words.placeRelative(side + gap * 2 + ring.width, (high - words.height) / 2)
                end.placeRelative(side + room - gap - end.width, (high - end.height) / 2)
            }
        }
        // Short names lend room to long ones before the strip needs to scroll.
        fun wants(part: Measurable) = part.maxIntrinsicWidth(Constraints.Infinity)
        val widths = IntArray(groups.size) { i ->
            maxOf(48.dp.roundToPx(), wants(groups[i][1]), wants(groups[i][2])) + inside * 2
        }
        val spare = room - widths.sum()
        val long = groups.size > 4 || spare < 0
        goesOn = long
        if (long) {
            // Fixed spacing for snapping. Leave a glimpse of the next model at the edge.
            val needs = widths.max()
            val across = (constraints.minWidth - side).coerceAtLeast(1)
            val count = floor(across / maxOf(needs, 100.dp.roundToPx()).toFloat()).coerceAtLeast(1f)
            step = (across / (count + 0.4f)).roundToInt().coerceAtLeast(minOf(needs, across))
            widths.fill(step)
        } else if (widths.max() <= room / widths.size) {
            widths.fill(room / widths.size)
        } else {
            for (i in widths.indices) widths[i] += spare / widths.size
        }
        val placed = groups.mapIndexed { i, group ->
            val column = Constraints(maxWidth = (widths[i] - inside * 2).coerceAtLeast(0))
            group.take(3).map { it.measure(column) }
        }
        val top = 13.dp.roundToPx()
        val ring = placed[0][0].height
        val names = placed.maxOf { it[1].height }
        val lefts = placed.maxOf { if (it[2].width > 0) it[2].height else 0 }
        val high = top * 2 + ring + 8.dp.roundToPx() + names + lefts
        val stops = groups.mapIndexed { i, group -> group[3].measure(Constraints.fixed(widths[i], high)) }
        layout(maxOf(constraints.minWidth, widths.sum() + side * 2), high) {
            var x = side
            placed.forEachIndexed { index, (sign, title, left) ->
                val each = widths[index]
                var y = top
                fun next(part: Placeable, room: Int) {
                    part.placeRelative(x + (each - part.width) / 2, y + if (part === title) 0 else (room - part.height) / 2)
                    y += room
                }
                stops[index].placeRelative(x, 0)
                next(sign, ring)
                y += 8.dp.roundToPx()
                next(title, names)
                next(left, lefts)
                x += each
            }
        }
    }
}

/** Keep every account directly selectable. Share the model label instead of repeating it in narrow columns. */
@Composable
private fun AccountRows(
    tiles: List<ModelTile>, chosen: String?, modifier: Modifier, inHeader: Boolean, compact: Boolean,
    glide: Glide, said: List<String?>, choose: (Any) -> Unit,
) {
    val groups = remember(tiles) { tiles.indices.groupBy { tiles[it].model.run { driver to slug } }.values.toList() }
    val colors = Vita.colors
    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp)
            .selectableGroup().glideOver(glide, 16.dp).glideTouch(glide, inPage = true, onChoose = choose),
    ) {
        for ((at, group) in groups.withIndex()) {
            val shared = group.size > 1
            if (!shared && at > 0 && groups[at - 1].size > 1) {
                Spacer(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).height(1.dp).background(colors.ink.copy(alpha = 0.08f)))
            }
            if (shared && !inHeader) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (compact) 2.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tiles[group.first()].name, Vita.type.small, Modifier.semantics { heading() }, color = colors.muted, maxLines = 1)
                    Spacer(Modifier.weight(1f).padding(start = 12.dp).height(1.dp).background(colors.ink.copy(alpha = 0.08f)))
                }
            }
            for (index in group) {
                val tile = tiles[index]
                val usable = tile.problem == null
                val left = said[index]
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .modelTarget(glide, tile, tile.model.key == chosen, left, false, choose)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LimitRing(tile.model.driver, tile.left, !usable)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        val title = if (shared) tile.account ?: tile.name else tile.name
                        val ink = if (usable) colors.ink else colors.faint
                        BasicText(title, style = Vita.type.label.copy(color = ink), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
                        if (!shared && tile.account != null) {
                            BasicText(tile.account, style = Vita.type.tiny.copy(color = colors.muted), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
                        }
                    }
                    if (left != null) Text(left, Vita.type.small.copy(fontFeatureSettings = "tnum"), color = colors.muted, maxLines = 1)
                }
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
