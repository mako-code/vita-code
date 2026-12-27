package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.kit.NameAndValue
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.care.saw
import dev.mako.vita.code.ui.play.grow.GrowthLight
import dev.mako.vita.code.ui.play.grow.about
import dev.mako.vita.code.ui.play.grow.growthInk
import dev.mako.vita.code.ui.play.grow.title
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.play.Badge
import dev.mako.vita.protocol.play.BadgeState
import dev.mako.vita.protocol.play.Badges
import dev.mako.vita.protocol.play.Family
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.News
import dev.mako.vita.protocol.play.badge
import dev.mako.vita.protocol.play.latest
import dev.mako.vita.protocol.play.nearest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** So many of the nearest and of the latest stand above the families. */
private const val Few = 3

private fun Growth.earned(badges: List<Badge>) = badges.sumOf { badge(it.id).step }

private fun Family.sign() = when (this) {
    Family.Messages -> Icons.Threads
    Family.Answers -> Icons.Reply
    Family.Reading -> Icons.Read
    Family.Settling -> Icons.Settle
    Family.Merged -> Icons.Merged
    Family.Days -> Icons.Wake
    Family.Care -> Icons.Care
    Family.Pets -> Icons.Paw
    Family.Finds -> Icons.Shell
    Family.Wishes -> Icons.Wish
    Family.Seasons -> Icons.Sprout
    Family.Odd -> Icons.EyeOff
}

/** Keep punctuation with the words when the phone reads from the other side. */
@Composable
internal fun description(id: Int): String {
    val words = stringResource(id)
    return if (LocalLayoutDirection.current == LayoutDirection.Rtl) "\u2068$words\u2069" else words
}

internal fun fraction(have: Int, outOf: Int) = "\u2066$have / $outOf\u2069"

/** A day since 1970 as the phone writes it. */
@Composable
internal fun dateOf(day: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(day, locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(LocalDate.ofEpochDay(day)) }
}

internal fun LazyListScope.album(growth: Growth, pet: Pet) {
    section("album") {
        val open = openSettings()
        val album = remember(growth.earned) { Badges.album(growth) }
        val earned = remember(growth.earned) { growth.earned(album) }
        val latest = remember(growth.earned) { growth.latest(1).firstOrNull() }
        OpenRow(stringResource(CoreR.string.room_achievements), fraction(earned, album.sumOf { it.steps.size }), note = latest?.let { stringResource(it.title) }) {
            open(SettingsPages.Achievements, null, it)
        }
        FindsRow(growth)
        OutfitsRow(growth, pet)
    }
}

@Composable
internal fun Achievements(onBack: (() -> Unit)?) {
    val growth = petGrowth()
    val families = remember(growth.earned) { Badges.album(growth).groupBy { it.family } }
    val nearest = remember(growth.counts, growth.earned, growth.finds, growth.pets) { growth.nearest(Few) }
    val latest = remember(growth.earned) { growth.latest(Few) }
    val prefs = LocalGraph.current.prefs
    val front = LocalOnTop.current
    LaunchedEffect(growth.earned, front) { if (front) prefs.saw(growth.earned.map { (badge, days) -> News.Earned(badge, days.size) }) }
    val next = stringResource(R.string.room_next)
    val last = stringResource(R.string.room_latest)
    val all = stringResource(R.string.room_all)
    SettingPage(stringResource(CoreR.string.room_achievements), onBack) {
        if (nearest.isNotEmpty()) section("nearest", next) { nearest.forEach { Nearest(it, growth.badge(it.id)) } }
        if (latest.isNotEmpty()) section("latest", last) { latest.forEach { Latest(it, growth.badge(it.id)) } }
        section("families", all) { families.forEach { (family, badges) -> FamilyRow(family, badges, growth) } }
    }
}

/** An achievement with what it is for, and [below] how far it is. */
@Composable
private fun BadgeRow(badge: Badge, value: @Composable () -> Unit, below: @Composable () -> Unit = {}) =
    Column(Modifier.cardRow(RowEdge).fillMaxWidth().padding(horizontal = RowEdge, vertical = 12.dp).semantics(mergeDescendants = true) { }) {
        NameAndValue(name = { Text(stringResource(badge.title), Vita.type.row) }, value = value)
        Text(description(badge.about), Vita.type.value, Modifier.padding(top = 3.dp), color = Vita.colors.muted)
        below()
    }

@Composable
private fun Nearest(badge: Badge, state: BadgeState) = BadgeRow(badge, { Counted(state) }) { GrowthLight(Modifier.padding(top = 8.dp)) { state.share } }

/** The step that was reached and when. */
@Composable
private fun Latest(badge: Badge, state: BadgeState) = BadgeRow(badge, {
    Text(dateOf(state.days.last()), Vita.type.value, color = Vita.colors.muted)
}) { if (badge.steps.size > 1) Steps(badge.steps.take(state.step), state) }

@Composable
private fun Counted(state: BadgeState) {
    val next = state.next
    val done = stringResource(R.string.room_done)
    if (next == null) Icon(Icons.Check, Modifier.semantics { contentDescription = done }, color = growthInk)
    else Text(fraction(state.have, next), Vita.type.value, color = Vita.colors.muted)
}

/** The steps of an achievement side by side, each with what it needs. */
@Composable
private fun Steps(targets: List<Int>, state: BadgeState) {
    val beside = if (largeText()) 2 else 4
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = beside,
    ) {
        targets.forEachIndexed { index, target ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                GrowthLight { if (index < state.step) 1f else if (index == state.step) state.share else 0f }
                Text(target.toString(), Vita.type.label, color = if (index < state.step) growthInk else Vita.colors.muted)
            }
        }
        // The last line keeps the width of those above it.
        if (targets.size > beside) repeat((beside - targets.size % beside) % beside) { Spacer(Modifier.weight(1f)) }
    }
}

/** One family with its count. A touch opens it in its place. */
@Composable
private fun FamilyRow(family: Family, badges: List<Badge>, growth: Growth) {
    var open by rememberSaveable(family) { mutableStateOf(false) }
    val earned = growth.earned(badges)
    val count = fraction(earned, badges.sumOf { it.steps.size })
    val state = stringResource(if (open) R.string.settings_unfolded else R.string.settings_folded)
    Column {
        ValueRow(
            stringResource(family.title), count, Modifier.semantics { stateDescription = "$count, $state" },
            lead = { Icon(family.sign(), size = 24.dp, color = if (earned > 0) growthInk else Vita.colors.muted) },
        ) { open = !open }
        Reveal(open) {
            CardRows(Modifier.padding(bottom = 12.dp)) {
                for (badge in badges) {
                    val at = growth.badge(badge.id)
                    if (badge.hidden && at.step == 0) continue
                    BadgeRow(badge, { Counted(at) }) { if (badge.steps.size > 1) Steps(badge.steps, at) }
                }
                val secrets = badges.count { it.hidden && growth.badge(it.id).step == 0 }
                if (secrets > 0) ValueRow(stringResource(R.string.room_secret), secrets.toString())
            }
        }
    }
}
