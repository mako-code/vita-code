package dev.mako.vita.code.first

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.R
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.settings.PhonePreferences
import dev.mako.vita.code.settings.PhoneSection
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.light.sceneRoom
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita

/** Edits use the same local preferences as Settings. Only the current section needs saving. */
@Composable
internal fun PhoneSetup(
    position: SetupPosition, replay: Boolean, active: Boolean, change: (SetupPosition?) -> Unit, finish: (Rect) -> Unit,
) {
    val section = position.section
    val rect = remember { arrayOf(Rect.Zero) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun back() { if (active) change(position.back()) }
    BackHandler(enabled = active) { back() }

    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        val short = maxHeight < 320.dp + with(LocalDensity.current) { Vita.type.label.lineHeight.toDp() }
        val roomy = maxHeight >= 520.dp
        val title = stringResource(section.title)
        val outer = rememberScrollState()
        val frame = Modifier.widthIn(max = 560.dp).fillMaxSize()
        Column(if (short) frame.verticalScroll(outer) else frame) {
            Row(
                Modifier.fillMaxWidth().padding(top = if (roomy) sceneRoom else 0.dp)
                    .background(Vita.colors.ground).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(Icons.Back, stringResource(CoreR.string.core_back), onClick = { back() })
                if (!position.reviewing) {
                    Progress(section.ordinal + 1, Modifier.weight(1f))
                    if (!position.editing && section != PhoneSection.Helpers) Box(
                        Modifier.heightIn(min = 48.dp).widthIn(max = 156.dp).press { if (active) change(position.review()) }.padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(R.string.first_review_short), Vita.type.label) }
                }
            }
            val space = if (short) Modifier else Modifier.weight(1f)
            AnimatedContent(
                section, modifier = space.fillMaxWidth().clipToBounds(), label = "preferences",
                transitionSpec = {
                    val direction = if ((targetState.ordinal > initialState.ordinal) != rtl) 1 else -1
                    (fadeIn(Springs.settle()) + slideInHorizontally(Springs.passage()) { direction * it / 7 })
                        .togetherWith(fadeOut(Springs.quick()) + slideOutHorizontally(Springs.spatial()) { -direction * it / 9 })
                        .using(null)
                },
            ) { page ->
                val scroll = rememberScrollState()
                val inner = if (short) Modifier else Modifier.fillMaxSize().softEnds(Vita.colors.ground, scroll).verticalScroll(scroll)
                val shown = if (page == section) Modifier.semantics { paneTitle = title } else Modifier.clearAndSetSemantics { }
                Column(inner.then(shown).padding(top = 6.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(page.title), Vita.type.headline.copy(lineBreak = Phrases), Modifier.padding(horizontal = 24.dp).semantics { heading() })
                    PhonePreferences(page, navigation = { NavigationPreview() }) { edit ->
                        if (active && position.reviewing) change(position.edit(edit))
                    }
                }
            }
            val action = when {
                position.reviewing -> if (replay) R.string.first_review_notifications else R.string.first_connect
                position.editing -> SettingsR.string.settings_done
                section == PhoneSection.Helpers -> R.string.first_review_short
                else -> CoreR.string.core_tour_next
            }
            Button(
                stringResource(action),
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = if (roomy) 20.dp else 8.dp)
                    .onGloballyPositioned { rect[0] = it.boundsInRoot() },
                enabled = active,
            ) {
                if (position.reviewing) finish(rect[0]) else change(position.next())
            }
        }
    }
}

@Composable
private fun NavigationPreview() {
    val hidden by LocalGraph.current.prefs.state(DevicePrefs.hiddenTabs)
    Box(Modifier.fillMaxWidth().padding(12.dp).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 332.dp).background(Vita.colors.ground, Shapes.action)
                .animateContentSize(Springs.spatial()).padding(horizontal = 12.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
        ) {
            Place.entries.forEach { place ->
                if (place.setting == null || place.setting !in hidden) {
                    Box(Modifier.weight(1f, fill = false).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                        Icon(place.icon, size = 22.dp, color = if (place == Place.Home) Vita.colors.ink else Vita.colors.muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun Progress(position: Int, modifier: Modifier) {
    val total = PhoneSection.Review.ordinal
    val colors = Vita.colors
    val at by animateFloatAsState(position.toFloat(), Springs.settle(), label = "setup progress")
    Row(modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(CoreR.string.core_tour_count, position, total), Vita.type.small, color = colors.muted)
        Canvas(Modifier.weight(1f).height(4.dp)) {
            val gap = 6.dp.toPx()
            val track = (size.width - gap * (total - 1)) / total
            if (track <= size.height) return@Canvas
            fun x(v: Float) = if (layoutDirection == LayoutDirection.Rtl) size.width - v else v
            repeat(total) { index ->
                val start = index * (track + gap) + size.height / 2
                val from = Offset(x(start), center.y)
                fun end(part: Float) = Offset(x(start + part * (track - size.height)), center.y)
                drawLine(colors.lifted, from, end(1f), size.height, StrokeCap.Round)
                val fraction = (at - index).coerceIn(0f, 1f)
                if (fraction > 0f) drawLine(colors.mint, from, end(fraction), size.height, StrokeCap.Round)
            }
        }
    }
}
