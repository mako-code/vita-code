package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuData
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import dev.mako.vita.code.ui.rememberWordsClipboard

/** The app's own entries belong right after Copy. What is added to a menu otherwise comes last, behind its dots. */
internal fun afterCopy(all: List<TextContextMenuComponent>, own: List<Any>): List<TextContextMenuComponent> {
    val (ours, others) = all.partition { it.key in own }
    val copy = others.indexOfFirst { it.key == TextContextMenuKeys.CopyKey }
    return others.subList(0, copy + 1) + ours + others.subList(copy + 1, others.size)
}

private class OwnFirst(private val own: List<Any>) : TextContextMenuProvider {
    var usual: TextContextMenuProvider? = null

    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        usual?.showTextContextMenu(object : TextContextMenuDataProvider by dataProvider {
            override fun data() = TextContextMenuData(afterCopy(dataProvider.data().components, own))
        })
    }
}

/** Puts the entries with the keys [own] right after Copy in the menu of a selection inside [content], and copies only its words. */
@Composable
internal fun BoxScope.MenuWithOwnFirst(own: List<Any>, content: @Composable () -> Unit) {
    val menu = remember { OwnFirst(own) }
    // The system's menu can only be had from inside a selection container that has no other.
    SelectionContainer(Modifier.matchParentSize()) {
        val usual = LocalTextContextMenuToolbarProvider.current
        SideEffect { menu.usual = usual }
    }
    CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides menu, LocalClipboard provides rememberWordsClipboard(), content = content)
}
