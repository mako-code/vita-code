package dev.mako.vita.code.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.dock.pagePadding
import dev.mako.vita.code.ui.kit.NumberedText
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita

@Composable
fun Chip(label: String, modifier: Modifier = Modifier, selected: Boolean = false, icon: String? = null, onClick: () -> Unit) {
    val colors = Vita.colors
    val fill by animateColorAsState(if (selected) colors.ink else colors.lifted, label = "chip")
    val ink by animateColorAsState(if (selected) colors.ground else colors.ink, label = "chip ink")
    Row(
        modifier.heightIn(min = 40.dp).press(onClick = onClick).clip(RoundedCornerShape(20.dp)).background(fill).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (icon != null) Icon(icon, size = 17.dp, color = ink)
        Text(label, Vita.type.label, color = ink, maxLines = 1)
    }
}

@Composable
fun TextBox(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    style: TextStyle = Vita.type.body,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    fill: Color = Vita.colors.lifted,
    leading: String? = null,
    onDone: (() -> Unit)? = null,
) {
    BasicTextField(
        value, onChange,
        modifier.fillMaxWidth().semantics { contentDescription = label },
        keyboardActions = if (onDone == null) KeyboardActions.Default else KeyboardActions(
            onDone = { defaultKeyboardAction(ImeAction.Done); onDone() },
            onGo = { onDone() },
        ),
        textStyle = style.copy(color = Vita.colors.ink),
        cursorBrush = SolidColor(Vita.colors.accent),
        singleLine = singleLine,
        keyboardOptions = keyboard,
        decorationBox = { field ->
            Row(
                Modifier.heightIn(min = 52.dp).background(fill, Shapes.field).padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (leading != null) Icon(leading, size = 19.dp, color = Vita.colors.faint)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(label, style, color = Vita.colors.faint, maxLines = if (singleLine) 1 else 3)
                    field()
                }
            }
        },
    )
}

private val WidestPage = 680.dp

/**
 * Keep a floating action bar outside both the drawn and accessible viewport. Content
 * padding alone only clears the last row after the list has scrolled to its end.
 */
@Composable
fun Modifier.aboveDock(list: LazyListState, space: PaddingValues = pagePadding(extra = 0.dp)): Modifier =
    padding(space).softEnds(Vita.colors.ground, list, size = 16.dp)

/**
 * A pushed screen: a back button, a title that shrinks into the bar as the list scrolls, and rows. A page about
 * one thing can show it in a [picture] above its title and say in a [headline] how it is.
 */
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    actions: @Composable RowScope.() -> Unit = {},
    footer: (@Composable () -> Unit)? = null,
    headline: String = title,
    /** The number in the headline rolls when it changes. */
    rolls: Boolean = false,
    picture: (@Composable () -> Unit)? = null,
    widest: Dp = WidestPage,
    /** For rows that move and lie on cards. */
    cards: ListCards? = null,
    content: LazyListScope.() -> Unit,
) {
    val above = remember { mutableIntStateOf(0) }
    // So far the words of the headline have gone below the bar.
    val gone = with(LocalDensity.current) { 34.dp.toPx() }
    val collapsed by remember(state, gone) { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > gone + above.intValue } }
    val small by animateFloatAsState(if (collapsed) 1f else 0f, Springs.settle(), label = "title")
    // In a wide window it keeps the width that reads well, in the middle.
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = widest).fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 8.dp, top = 4.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) IconButton(Icons.Back, stringResource(R.string.core_back), onClick = onBack) else Spacer(Modifier.size(14.dp))
                Text(title, Vita.type.title, Modifier.weight(1f).semantics { heading() }.graphicsLayer { alpha = small; translationY = (1f - small) * 14.dp.toPx() }, maxLines = 1)
                actions()
            }
            // A footer measures its own space, including any page action in the dock.
            val viewport = if (footer == null) Modifier.aboveDock(state) else Modifier
            val bottom = if (footer == null) 0.dp else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().then(viewport).then(if (cards == null) Modifier else Modifier.cardGround(cards)),
                state = state,
                contentPadding = PaddingValues(bottom = 24.dp + bottom),
            ) {
                item(key = "page-title", contentType = "page-title") {
                    Column {
                        if (picture != null) Box(Modifier.onSizeChanged { above.intValue = it.height }) { picture() }
                        val place = Modifier.semantics(mergeDescendants = rolls) { heading() }.padding(start = 24.dp, end = 24.dp, top = 6.dp, bottom = if (picture == null) 16.dp else 6.dp).graphicsLayer { alpha = 1f - small }
                        if (rolls) NumberedText(headline, Vita.type.headline, place) else Text(headline, Vita.type.headline, place)
                    }
                }
                content()
            }
            footer?.invoke()
        }
    }
}

/**
 * Two buttons side by side, each with half the width. When a word does not fit its half, as after a
 * translation or with large text, they stand one above the other, the one that goes ahead on top.
 */
@Composable
fun ButtonPair(modifier: Modifier = Modifier, back: @Composable (Modifier) -> Unit, ahead: @Composable (Modifier) -> Unit) {
    Layout({ back(Modifier); ahead(Modifier) }, modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        if (!constraints.hasBoundedWidth) {
            // Asked for its natural size: side by side, each as wide as its words.
            val free = measurables.map { it.measure(Constraints()) }
            val each = free.maxOf { it.width }
            return@Layout layout(each * free.size + gap * (free.size - 1), free.maxOf { it.height }) { free.forEachIndexed { index, one -> one.placeRelative((each + gap) * index, 0) } }
        }
        val half = (constraints.maxWidth - gap) / 2
        val stacked = measurables.any { it.maxIntrinsicWidth(Constraints.Infinity) > half }
        val placed = measurables.map { it.measure(Constraints.fixedWidth(if (stacked) constraints.maxWidth else half)) }
        if (!stacked) layout(constraints.maxWidth, placed.maxOf { it.height }) {
            placed[0].placeRelative(0, 0)
            placed[1].placeRelative(half + gap, 0)
        } else layout(constraints.maxWidth, placed.sumOf { it.height } + gap) {
            placed[1].placeRelative(0, 0)
            placed[0].placeRelative(0, placed[1].height + gap)
        }
    }
}

/** What a list says when it has nothing, and what to do about it. */
@Composable
fun Empty(title: String, message: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Vita.type.title.copy(textAlign = TextAlign.Center))
        Text(message, Vita.type.body.copy(textAlign = TextAlign.Center), color = Vita.colors.muted)
        if (action != null) Button(action, Modifier.padding(top = 12.dp), tone = Tone.Quiet, onClick = onAction)
    }
}

/** A placeholder the size of what is loading, so nothing jumps when it arrives. */
@Composable
fun Skeleton(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(12.dp)) {
    Box(modifier.clip(shape).background(Vita.colors.lifted))
}

@Composable
fun Dot(color: Color, modifier: Modifier = Modifier) = Box(modifier.size(8.dp).clip(CircleShape).background(color))
