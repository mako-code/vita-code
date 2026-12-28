package dev.mako.vita.code.ui.menu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.ui.unit.Dp
import dev.mako.vita.code.ui.kit.Fact

/**
 * Everything that can be done with one thing. [strip] holds the few things done most, with icons, and [second] a
 * further line of them. [hint] stands below both, in one quiet sentence. [content] stands under the head instead of
 * rows, for a menu that is one instrument.
 */
@Immutable
class Menu(
    val head: MenuHead, val strip: List<Entry> = emptyList(), val groups: List<List<Entry>> = emptyList(),
    val second: List<Entry> = emptyList(), val hint: String? = null,
    /** Optional section headings, keyed by the first action so omitted groups leave no gaps. */
    val headings: Map<Entry, Int> = emptyMap(),
    val content: (@Composable (close: () -> Unit) -> Unit)? = null,
)

/** What the menu is about. [tile] draws a picture of 36 dp, [aside] what stands at the far end, such as its age. */
@Immutable
class MenuHead(val title: String, val detail: CharSequence? = null, val facts: List<Fact> = emptyList(), /** The rows say it all, so it is only told to a screen reader. */ val silent: Boolean = false, val aside: (@Composable () -> Unit)? = null, val tile: (@Composable () -> Unit)? = null)

/**
 * One choice. Its [value] says how things are now, and its [note] what happens, or why it can't be chosen now. The
 * names of a page stand in one line, behind the [icon] of each.
 */
@Immutable
sealed interface Entry {
    val name: String
    val value: CharSequence?
    val icon: String?
    val note: String?
    val enabled: Boolean
}

/** Something to do. With [done] the menu shows that word for a moment before it closes, such as "Pinned". */
class Act(
    override val name: String,
    override val value: CharSequence? = null,
    override val icon: String? = null,
    val danger: Boolean = false,
    override val enabled: Boolean = true,
    val chosen: Boolean = false,
    val done: String? = null,
    override val note: String? = null,
    /** Draws the row in place of its name, value and note, which are then only said. */
    val drawn: Drawn? = null,
    val run: () -> Unit,
) : Entry

/** A row that is known by more than words, such as a chat by its tile. [inset] is where its words begin, and the line above it. */
@Immutable
class Drawn(val inset: Dp, val content: @Composable () -> Unit)

/** A deeper page of the same surface. */
class Page(
    override val name: String, override val value: CharSequence? = null, override val icon: String? = null, override val enabled: Boolean = true,
    override val note: String? = null, val groups: () -> List<List<Entry>>,
) : Entry

/** A page that is an instrument and no list. */
class Panel(
    override val name: String, override val value: CharSequence? = null, override val icon: String? = null, override val enabled: Boolean = true,
    override val note: String? = null,
    /** When the panel outlives the row that opened it, keep its visible and spoken title in sync. */
    val title: State<String>? = null,
    val content: @Composable (close: () -> Unit) -> Unit,
) : Entry

/**
 * Something that can't be taken back. The row asks [question] in its own place, and [yes] does it. [onAsk] hears
 * when the question stands there, and when it goes without a yes.
 */
class Ask(
    override val name: String, val question: String, val yes: String, val danger: Boolean = true, override val enabled: Boolean = true,
    override val icon: String? = null, override val note: String? = null, val onAsk: (Boolean) -> Unit = {}, val run: () -> Unit,
) : Entry {
    override val value: CharSequence? get() = null
}
