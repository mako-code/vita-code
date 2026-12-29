package dev.mako.vita.code.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdFold
import dev.mako.vita.protocol.MdLink
import dev.mako.vita.protocol.classifyLink
import dev.mako.vita.protocol.folds

/** A link shown as a small labelled shape inside a line. [icon] is a path from [Icons] or [FileIcons]. */
@Immutable
data class MdChip(val label: String, val icon: String? = null, val tint: Color = Color.Unspecified)

enum class MdMarkKind {
    Found,
    FoundActive,

    /** The word being read aloud. */
    Word,

    /** The block being read aloud. Its range does not matter. */
    Reading,
}

/** Marks characters [start] until [end] of a block's plain text. */
@Immutable
data class MdMark(val start: Int, val end: Int, val kind: MdMarkKind)

/**
 * What the screen around a text adds to it. Without one, web links open in the browser and links to
 * files and threads are plain words.
 */
@Stable
interface MarkdownHost {
    /**
     * The chip to show for a link, a file path in inline code, or a word that [mentions] found. [text]
     * is what the link says. Called while composing, so a title kept in snapshot state updates its chips.
     */
    fun chip(link: String, text: String): MdChip? = null

    /** Finds words that are links though nobody wrote them as one. The words found are the link. */
    val mentions: Regex? get() = null

    /** Whether a tap on [link] would do anything. A link that does nothing does not look like one. */
    fun opens(link: String): Boolean = classifyLink(link).let { it is MdLink.Web || it is MdLink.Contact }

    /** True when the host has opened [link] itself. */
    fun onLink(link: String): Boolean = false

    /** True when the host has shown its own menu. */
    fun onLinkLongPress(link: String): Boolean = false

    /** A tap on an image that this module draws itself. */
    fun onImage(media: MdBlock.Media) {}

    /** The size of an image in pixels, known before it loads. */
    fun mediaSize(source: String): IntSize? = null

    /** Draws images, videos and sounds. Null leaves web images to this module and shows others as unavailable. */
    val media: (@Composable (media: MdBlock.Media, modifier: Modifier) -> Unit)? get() = null
}

private object NoHost : MarkdownHost

val LocalMarkdown = staticCompositionLocalOf<MarkdownHost> { NoHost }

/** Which `<details>` sections are open, for as long as the app runs. */
object MarkdownFolds {
    private val changed = mutableStateMapOf<MdFold, Boolean>()

    fun isOpen(fold: MdFold): Boolean = changed[fold] ?: fold.openAtFirst

    fun toggle(fold: MdFold) {
        changed[fold] = !isOpen(fold)
    }

    /** True when scrolling to [block] needs to wait for the expanded rows. */
    fun reveal(block: MdBlock): Boolean {
        var expanded = false
        for (fold in block.folds) if (!isOpen(fold)) {
            changed[fold] = true
            expanded = true
        }
        if (block is MdBlock.Code) {
            val shared = CodeShared.of(block)
            if (shared.long && !shared.open) {
                shared.open = true
                expanded = true
            }
        }
        return expanded
    }

    private val MdBlock.Code.interior get() = !first && !last

    fun canHide(block: MdBlock): Boolean =
        block is MdBlock.Fold || block.folds.isNotEmpty() || block is MdBlock.Code && block.interior

    /** Keep the first slice for the preview and the last to report the line count as
     * the code streams in. Otherwise a single collapsed file can make a lazy list
     * compose hundreds of empty rows just to fill the screen. */
    fun listed(block: MdBlock): Boolean = shows(block) &&
        (block !is MdBlock.Code || !block.interior || CodeShared.of(block).open)

    /** Whether [block] is on screen. Hidden blocks draw nothing, but a list does better without them. */
    fun shows(block: MdBlock): Boolean = block.folds.all(::isOpen)
}

internal class LinkActions(val open: (String) -> Unit, val menu: (String) -> Unit)

@Composable
internal fun rememberLinkActions(): LinkActions {
    val host = rememberUpdatedState(LocalMarkdown.current)
    val navigator = rememberUpdatedState(LocalNavigator.current)
    val context = LocalContext.current
    val menus = LocalMenus.current
    return remember(context, menus) {
        fun open(link: String) {
            if (link.isEmpty() || host.value.onLink(link)) return
            val url = when (val target = classifyLink(link)) {
                is MdLink.Web -> target.url
                is MdLink.Contact -> target.url
                else -> return
            }
            try {
                context.openLink(url)
            } catch (_: ActivityNotFoundException) {
                navigator.value.toast(say(R.string.core_text_no_app_on_this_phone_opens))
            }
        }
        LinkActions({ open(it) }) { link ->
            if (link.isNotEmpty() && !host.value.onLinkLongPress(link)) {
                menus.open(
                    Menu(
                        MenuHead(link),
                        groups = listOf(
                            listOfNotNull(
                                if (host.value.opens(link)) Act(say(R.string.core_text_open_link), icon = Icons.Globe) { open(link) } else null,
                                Act(say(R.string.core_text_copy_link), icon = Icons.Link) { copyText(context, link) },
                            ),
                        ),
                    ),
                )
            }
        }
    }
}

/** Puts text on the clipboard. Android itself shows what was copied. */
internal fun copyText(context: Context, text: String) =
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
