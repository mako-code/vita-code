package dev.mako.vita.code.ui.sign

import androidx.compose.runtime.Immutable
import dev.mako.vita.code.ui.theme.WaveSet

/** The stream that stands for a project. The [seed] gives its shape and [set] its colors. */
@Immutable
data class Sign(val set: WaveSet, val seed: Int)

/** How many shapes one name can have. The first one is the name's own. */
const val SignShapes = 6

/** The same for the same words on every computer and after every start, which `hashCode` does not promise. */
internal fun nameHash(words: String): Int = words.fold(-2128831035) { hash, letter -> (hash xor letter.code) * 16777619 }

/** The seed of one of the [SignShapes] of a [name]. */
fun signSeed(name: String, shape: Int = 0): Int = nameHash(if (shape == 0) name else "$name/$shape")

/** Sets that look much the same from afar. */
private enum class Family { Green, Blue, Pale, Violet, Red, Earth, Two }

/** Every set a sign can have, in an order where neighbors look different. */
private val Families: Map<WaveSet, Family> = linkedMapOf(
    WaveSet.Aurora to Family.Two, WaveSet.Coral to Family.Red, WaveSet.Lagoon to Family.Blue, WaveSet.Lavender to Family.Violet, WaveSet.Gold to Family.Earth, WaveSet.Jade to Family.Green,
    WaveSet.Ice to Family.Pale, WaveSet.Rose to Family.Red, WaveSet.Midnight to Family.Blue, WaveSet.Fern to Family.Green, WaveSet.Orchid to Family.Violet, WaveSet.Copper to Family.Earth,
    WaveSet.Prism to Family.Two, WaveSet.Tide to Family.Blue, WaveSet.Ember to Family.Red, WaveSet.Pearl to Family.Pale, WaveSet.Moss to Family.Green, WaveSet.Nebula to Family.Violet,
    WaveSet.Clay to Family.Earth, WaveSet.Console to Family.Blue, WaveSet.Blush to Family.Red, WaveSet.Mako to Family.Green, WaveSet.Dusk to Family.Violet, WaveSet.Silver to Family.Pale,
)

val SignSets: List<WaveSet> = Families.keys.toList()

/**
 * The colors for a new [name] beside those that are [taken]: its own ones if they are free and nothing like them is
 * there, or else the next that are. Once every set is in use, one that is used least comes again.
 */
internal fun freeSet(name: String, taken: Collection<WaveSet>): WaveSet {
    // The low bits make the shape. These are for the colors alone.
    val from = ((nameHash(name) * -1640531527) ushr 16) % SignSets.size
    val uses = taken.groupingBy { it }.eachCount()
    val alike = taken.mapNotNull { Families[it] }.groupingBy { it }.eachCount()
    return List(SignSets.size) { SignSets[(from + it) % SignSets.size] }.minBy { (uses[it] ?: 0) * 1_000 + (alike[Families[it]] ?: 0) }
}

/** What an emoji tile shows for a project nobody chose one for. Two projects with different colors have different ones. */
internal fun emojiOf(name: String, set: WaveSet): String = SignEmoji[SignSets.indexOf(set).coerceAtLeast(0) * 2 + (nameHash(name) ushr 30 and 1)]

/** Two for each set. Quiet things, none of which says good or bad. */
val SignEmoji = listOf(
    "🐦", "🌙", "🎛️", "🗝️", "🛡️", "🌴", "🧭", "🍋", "🐙", "🪐", "🎈", "🧩",
    "🌊", "🔭", "🍄", "🦊", "🧵", "🎧", "🍪", "🐝", "📦", "🍇", "🏔️", "🪁",
    "🌵", "🐳", "🥝", "🎨", "🧊", "🦉", "🍑", "⚓", "🌻", "🐢", "🎲", "🧶",
    "☕", "🦋", "🚲", "🍀", "🔧", "🐚", "🥨", "📻", "🌶️", "🦔", "🧲", "🏮",
)
