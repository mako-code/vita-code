package dev.mako.vita.code.ui.menu

import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.Icons

/** One thing about a file that can be copied. The [name] is a page's own, and [alone] says it without that page. */
class Copying(val name: Int, val alone: Int, val value: String? = null, val note: Int? = null, val run: () -> Unit) {
    companion object {
        fun path(path: String, run: () -> Unit) = Copying(R.string.core_menu_path, R.string.core_menu_copy_path, path, run = run)
        fun fullPath(run: () -> Unit) = Copying(R.string.core_menu_path_full, R.string.core_menu_copy_full, run = run)
        fun contents(whole: Boolean = true, run: () -> Unit) = Copying(if (whole) R.string.core_menu_contents else R.string.core_menu_contents_shown, R.string.core_menu_copy_contents, run = run)
        fun link(run: () -> Unit) = Copying(R.string.core_menu_link, R.string.core_menu_copy_link, note = R.string.core_menu_link_expires, run = run)
    }
}

/**
 * What can be done with a file, wherever it is: in a folder, on its page, named in a chat, attached or changed. Each
 * place gives what it can do, and leaves out the rest.
 */
/** How a change to a file can be taken back: by the app itself, which asks first, or by the agent. */
class FileUndoing(val run: (() -> Unit)?, val ask: (() -> Unit)?)

class FileActs(
    val add: (() -> Unit)? = null, val save: (() -> Unit)? = null, val share: (() -> Unit)? = null,
    val changes: (() -> Unit)? = null, val changed: CharSequence? = null,
    val read: Boolean = false, val onRead: ((Boolean) -> Unit)? = null,
    val copies: List<Copying> = emptyList(),
    val openWith: (() -> Unit)? = null, val browser: (() -> Unit)? = null,
    val wraps: Boolean = false, val onWrap: ((Boolean) -> Unit)? = null,
    val find: (() -> Unit)? = null, val select: (() -> Unit)? = null, val reload: (() -> Unit)? = null, val remove: (() -> Unit)? = null,
    val undo: FileUndoing? = null,
)

fun fileMenu(head: MenuHead, acts: FileActs): Menu {
    fun say(id: Int) = Language.resources.getString(id)
    fun act(name: Int, icon: String, run: (() -> Unit)?) = run?.let { Act(say(name), icon = icon, run = it) }
    fun copy(one: Copying, alone: Boolean) = Act(say(if (alone) one.alone else one.name), one.value, icon = if (alone) Icons.Copy else null, note = one.note?.let(::say), run = one.run)
    val strip = listOfNotNull(act(R.string.core_menu_add, Icons.AddToMessage, acts.add), act(R.string.core_menu_save, Icons.Save, acts.save), act(R.string.core_menu_share, Icons.Share, acts.share))
    fun word(on: Boolean) = say(if (on) R.string.core_on else R.string.core_off)
    val before = listOfNotNull(
        acts.changes?.let { Act(say(R.string.core_menu_show_changes), acts.changed, Icons.Changes, run = it) },
        acts.onRead?.let { on -> Act(say(if (acts.read) R.string.core_menu_unread_file else R.string.core_menu_read), icon = if (acts.read) Icons.EyeOff else Icons.Eye) { on(!acts.read) } },
    )
    val after = listOfNotNull(
        act(R.string.core_menu_find, Icons.Search, acts.find),
        act(R.string.core_menu_open_with, Icons.OpenIn, acts.openWith),
        act(R.string.core_menu_browser, Icons.Globe, acts.browser),
        acts.onWrap?.let { on -> Act(say(R.string.core_menu_wrap), word(acts.wraps), Icons.Wrap, done = word(!acts.wraps)) { on(!acts.wraps) } },
        act(R.string.core_menu_select_text, Icons.SelectText, acts.select),
        act(R.string.core_menu_reload, Icons.Refresh, acts.reload),
    )
    // Where copying is all there is, it needs no page of its own.
    val copies = if (acts.copies.size > 1 && (strip + before + after).isNotEmpty()) listOf(Page(say(R.string.core_menu_copy), icon = Icons.Copy) { listOf(acts.copies.map { copy(it, alone = false) }) }) else acts.copies.map { copy(it, alone = true) }
    val undo = acts.undo?.run?.let { run ->
        Ask(say(R.string.core_menu_undo_file), say(R.string.core_menu_undo_file_ask), say(R.string.core_menu_undo_file_yes), icon = Icons.Revert, note = say(R.string.core_menu_undo_file_note), run = run)
    } ?: act(R.string.core_menu_undo_file_agent, Icons.Revert, acts.undo?.ask)
    return Menu(head, strip, listOf(before + copies + after, listOfNotNull(undo), listOfNotNull(acts.remove?.let { Act(say(R.string.core_menu_out_of_message), icon = Icons.Remove, danger = true, run = it) })))
}
