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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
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
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.settings.PhonePreferences
import dev.mako.vita.code.settings.PhoneSection
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.light.sceneRoom
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.takesTouches
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.Vita

private val PermissionTransition = Handover()

/** The first step needs explicit Android consent. All following edits use the same local preferences as Settings. */
@Composable
internal fun SetupSteps(
    light: FirstLight, position: SetupPosition, replay: Boolean, active: Boolean, change: (SetupPosition?) -> Unit, finish: () -> Unit,
) {
    val navigator = LocalNavigator.current
    val hasBack = replay || position.section != null || position.editing
    fun back() { if (active && hasBack) change(position.back()) }
    BackHandler(enabled = active && hasBack) { back() }
    AnimatedContent(
        position, contentKey = { it.section == null }, label = "notification consent",
        transitionSpec = { PermissionTransition.come.togetherWith(PermissionTransition.leave) },
    ) { page ->
        val shown = active && page == position
        @Composable fun controls() = StepHeader(
            page, back = if (hasBack) ({ if (shown) back() }) else null,
            review = { if (shown) change(page.review()) },
            close = if (replay) ({ if (shown) navigator.back() }) else null,
        )
        Box {
            if (page.section == null) {
                val existing = LocalGraph.current.prefs[AlertPrefs.alerts]
                NoticesPage(light, replay || page.editing || existing, header = { controls() }) {
                    if (shown) change(page.next())
                }
            } else PhoneSetup(page, page.section, replay, shown, { controls() }, change, finish)
            if (!shown) Box(Modifier.matchParentSize().takesTouches().clearAndSetSemantics { })
        }
    }
}

@Composable
private fun PhoneSetup(
    position: SetupPosition, section: PhoneSection, replay: Boolean, active: Boolean, controls: @Composable () -> Unit,
    change: (SetupPosition) -> Unit, finish: () -> Unit,
) {
    val action = when {
        position.reviewing -> if (replay) SettingsR.string.settings_done else R.string.first_finish
        position.editing -> SettingsR.string.settings_done
        section == PhoneSection.Helpers -> if (replay) SettingsR.string.settings_done else R.string.first_finish
        section == Personal.last() -> R.string.first_review_short
        else -> CoreR.string.core_tour_next
    }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 720.dp && maxWidth > maxHeight
        val short = maxHeight < 320.dp + with(LocalDensity.current) { Vita.type.label.lineHeight.toDp() }
        val room = if (short && !wide) 0.dp else sceneRoom
        val frame = Modifier.widthIn(max = if (wide) 960.dp else 560.dp).fillMaxSize().padding(top = room)
        val last = section == PhoneSection.Helpers && !position.editing
        @Composable fun next() = Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = if (short) 8.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(stringResource(action), Modifier.fillMaxWidth(), enabled = active) { if (position.reviewing || last) finish() else change(position.next()) }
            if (last) Button(stringResource(R.string.first_personalize), Modifier.fillMaxWidth(), Tone.Quiet, enabled = active) { change(position.next()) }
        }
        @Composable fun choices(modifier: Modifier) = StepChoices(section, wide, short && !wide, modifier) {
            if (active && position.reviewing) change(position.edit(it))
        }
        // Keep the entire height available for the controls on a phone turned sideways.
        if (wide) {
            Row(frame.padding(horizontal = 12.dp)) {
                Column(Modifier.weight(0.39f)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        controls()
                        AnimatedContent(
                            section, transitionSpec = { fadeIn(Springs.settle()).togetherWith(fadeOut(Springs.quick())) },
                            label = "preference title",
                        ) { page -> StepTitle(page) }
                    }
                    next()
                }
                choices(Modifier.weight(0.61f))
            }
        } else {
            // In a split window the buttons scroll too, so no combination of text size and insets traps the user.
            val scroll = rememberScrollState()
            LaunchedEffect(section) { scroll.scrollTo(0) }
            Column(if (short) frame.background(Vita.colors.ground).verticalScroll(scroll) else frame) {
                controls()
                choices(if (short) Modifier else Modifier.weight(1f))
                next()
            }
        }
    }
}

@Composable
private fun StepHeader(position: SetupPosition, back: (() -> Unit)?, review: () -> Unit, close: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) IconButton(Icons.Back, stringResource(CoreR.string.core_back), onClick = back) else Spacer(Modifier.width(10.dp))
        if (!position.reviewing) {
            val at = Personal.indexOf(position.section)
            if (at >= 0) Progress(at + 1, Personal.size, Modifier.weight(1f)) else Progress(if (position.section == null) 1 else 2, 2, Modifier.weight(1f))
            if (at in 0 until Personal.lastIndex && !position.editing) {
                Box(
                    Modifier.heightIn(min = 48.dp).widthIn(max = 144.dp).press { review() }.padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(R.string.first_review_short), Vita.type.label) }
            }
        } else Spacer(Modifier.weight(1f))
        if (close != null) IconButton(Icons.Close, stringResource(CoreR.string.core_close), onClick = close)
    }
}

@Composable
private fun StepTitle(section: PhoneSection) =
    Text(stringResource(section.title), Vita.type.headline.copy(lineBreak = Phrases), Modifier.padding(horizontal = 24.dp).semantics { heading() })

@Composable
private fun StepChoices(
    section: PhoneSection, wide: Boolean, scrollsTogether: Boolean, modifier: Modifier, edit: (PhoneSection?) -> Unit,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    AnimatedContent(
        section, modifier = modifier.fillMaxWidth().clipToBounds(), label = "preferences",
        transitionSpec = {
            val direction = if ((targetState.turn > initialState.turn) != rtl) 1 else -1
            (fadeIn(Springs.settle()) + slideInHorizontally(Springs.passage()) { direction * it / 7 })
                .togetherWith(fadeOut(Springs.quick()) + slideOutHorizontally(Springs.spatial()) { -direction * it / 9 })
                .using(null)
        },
    ) { page ->
        val scroll = rememberScrollState()
        val inner = if (scrollsTogether) Modifier else Modifier.fillMaxSize().softEnds(Vita.colors.ground, scroll).verticalScroll(scroll)
        val title = stringResource(page.title)
        val shown = if (page == section) Modifier.semantics { paneTitle = title } else Modifier.clearAndSetSemantics { }
        Box {
            Column(inner.then(shown).padding(top = 6.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!wide) StepTitle(page)
                PhonePreferences(page, navigation = { NavigationPreview() }, edit = edit)
            }
            if (page != section) Box(Modifier.matchParentSize().takesTouches())
        }
    }
}

/** Where a page lies on the way through setup, for the side it comes in from. */
private val PhoneSection.turn: Int get() = if (this == PhoneSection.Helpers) -1 else ordinal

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
private fun Progress(position: Int, total: Int, modifier: Modifier) {
    val colors = Vita.colors
    val accent = Vita.light.body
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
                if (fraction > 0f) drawLine(accent, from, end(fraction), size.height, StrokeCap.Round)
            }
        }
    }
}
