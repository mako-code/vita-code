package dev.mako.vita.code.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.care.saw
import dev.mako.vita.code.ui.play.care.toldLevel
import dev.mako.vita.code.ui.play.grow.Climb
import dev.mako.vita.code.ui.play.grow.SeenTotals
import dev.mako.vita.code.ui.play.grow.key
import dev.mako.vita.code.ui.play.grow.of
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.Kept
import dev.mako.vita.protocol.play.News
import dev.mako.vita.protocol.play.PetGrowth
import dev.mako.vita.protocol.play.experienceOf
import dev.mako.vita.protocol.play.levelOf
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** What a room shows of how far its pet is. It comes after what is true, and gets there in one movement. */
@Stable
internal class Ascent(level: PetGrowth, today: Int, light: PetGrowth = level) {
    val climb = Climb(light.part)

    /** What the figures say: the level the light is in, and what today has brought. */
    var level by mutableStateOf(level)
        private set
    var today by mutableIntStateOf(today)
        private set

    /** The page has stood in front for a moment. */
    var open by mutableStateOf(false)

    fun says(level: PetGrowth, today: Int) { this.level = level; this.today = today }

    fun show(level: PetGrowth, today: Int) {
        climb.show(level.part)
        says(level, today)
    }

    /** The figures of a new level come when the light has reached its end, and then [onTop]. */
    suspend fun goes(level: PetGrowth, today: Int, onTop: () -> Unit) {
        climb.goes(level.part, climbs = level.level > this.level.level)
        if (!climb.rises) says(level, today)
        climb.run { says(level, today); onTop() }
    }
}

private val PetGrowth.part: Float get() = if (needs == 0) 1f else into.toFloat() / needs

private fun Growth.at(pet: Pet, total: Long): PetGrowth = copy(pets = pets + (pet.key to (pets[pet.key] ?: Kept()).copy(total = total))).of(pet)

/** So long the page has to open before something moves in the room. */
internal const val OpenMs = 600L

/**
 * Where the room of [pet] begins for somebody who opens it now, or null if that is where the pet is. A level has one
 * moment, here or on the message box. One that was told there is not shown again: the light goes on from where it stood
 * when the room was last seen, or from the start of the level if that was in one before it.
 */
private fun Prefs.begins(pet: Pet, now: PetGrowth): Long? {
    val seen = this[SeenTotals][pet.key]
    val known = min(maxOf(toldLevel(pet) ?: 0, seen?.let(::levelOf) ?: 0), now.level)
    if (known == 0 || seen == null && known == now.level) return null
    return maxOf(seen ?: 0, experienceOf(known)).takeIf { it < now.total }
}

/** What came since the room of [pet] was seen last is shown once, and so is whatever comes while it is open. */
@Composable
internal fun rememberAscent(pet: Pet, growth: Growth, today: Int): Ascent {
    val prefs = LocalGraph.current.prefs
    val still = rememberStill()
    val front = LocalOnTop.current
    val now = growth.of(pet)
    // Until the growth is read it is a beginning, and nobody has gained what comes then.
    val read = growth.from != null
    fun before(total: Long) = (today - (now.total - total).toInt()).coerceAtLeast(0)
    val ascent = remember(pet) {
        val from = if (still) null else prefs.begins(pet, now)?.let { growth.at(pet, it) }
        // The figures only have something to tell with a level that nobody knows of.
        if (from == null || from.level == now.level) Ascent(now, today, from ?: now) else Ascent(from, before(from.total))
    }
    LaunchedEffect(ascent, front) {
        ascent.open = false
        if (!front) return@LaunchedEffect
        delay(OpenMs)
        ascent.open = true
    }
    LaunchedEffect(ascent, now, today, read, front, still) {
        fun saw() = prefs.saw(listOf(News.Level(pet.key, now.level), News.Form(pet.key, now.stage)))
        val from = prefs.begins(pet, now)
        if (!read || still || from == null) {
            ascent.show(now, today)
            if (!read || !front) return@LaunchedEffect
            saw()
        } else {
            if (ascent.level.total < from) ascent.show(growth.at(pet, from), before(from))
            if (!ascent.open && ascent.level.level == now.level) ascent.says(now, today)
            if (!front) return@LaunchedEffect
            snapshotFlow { ascent.open }.first { it }
            ascent.goes(now, today) { saw() }
        }
        if (prefs[SeenTotals][pet.key] != now.total) prefs[SeenTotals] += pet.key to now.total
    }
    return ascent
}
