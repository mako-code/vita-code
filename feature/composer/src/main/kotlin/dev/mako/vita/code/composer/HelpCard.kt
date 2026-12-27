package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.OverCardHost
import dev.mako.vita.code.ui.hyphenated
import dev.mako.vita.code.ui.kit.cardGround
import dev.mako.vita.code.ui.kit.glideKeys
import dev.mako.vita.code.ui.kit.glideOver
import dev.mako.vita.code.ui.kit.glideStop
import dev.mako.vita.code.ui.kit.glideTouch
import dev.mako.vita.code.ui.kit.rememberGlide
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita

/** What the app can write for an empty message box. Each says what it does, on a tile as large as a thumb likes it. */
@Composable
internal fun HelpCardHost(helps: PlusCard, title: String, items: List<PlusItem>) =
    OverCardHost(helps.card, title, 180.dp) { Helps(helps, items) }

@Composable
private fun Helps(helps: PlusCard, items: List<PlusItem>) {
    val glide = rememberGlide()
    val all by rememberUpdatedState(items)
    val choose = remember(helps) {
        { key: Any ->
            all.find { it.name == key && it.blocked == null }?.let {
                helps.close()
                it.run()
            }
            Unit
        }
    }
    SideEffect {
        helps.glides = listOf(glide)
        helps.choose = choose
    }

    @Composable
    fun Tile(item: PlusItem, modifier: Modifier) = Column(
        modifier.cardGround(Vita.colors.lifted, 22.dp, glide).glideKeys(glide, item.name, item.blocked == null) { choose(item.name) }.clearAndSetSemantics {
            contentDescription = listOfNotNull(item.name, item.blocked ?: item.detail).joinToString(". ")
            role = Role.Button
            if (item.blocked != null) disabled() else onClick { choose(item.name); true }
        }.then(if (item.blocked == null) Modifier.glideStop(glide, item.name) else Modifier).padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        val ink = if (item.blocked == null) Vita.colors.ink else Vita.colors.faint
        Icon(item.icon, size = 24.dp, color = ink)
        Text(item.name, Vita.type.row, Modifier.padding(top = 14.dp), color = ink)
        (item.blocked ?: item.detail)?.let { Text(it, Vita.type.small.hyphenated(), Modifier.padding(top = 3.dp), color = Vita.colors.muted) }
    }
    val scroll = rememberScrollState()
    val scrolls = scroll.maxValue in 1 until Int.MAX_VALUE
    val around = Modifier.fillMaxWidth().softEnds(Vita.colors.sheet, scroll).verticalScroll(scroll).glideOver(glide, 22.dp).glideTouch(glide, inPage = scrolls, onChoose = choose).padding(8.dp)
    // Large words need the whole width.
    if (LocalDensity.current.fontScale > 1.35f) Column(around, verticalArrangement = Arrangement.spacedBy(8.dp)) { items.forEach { Tile(it, Modifier.fillMaxWidth()) } }
    else Row(around.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) { items.forEach { Tile(it, Modifier.weight(1f).fillMaxHeight().heightIn(min = 128.dp)) } }
}
