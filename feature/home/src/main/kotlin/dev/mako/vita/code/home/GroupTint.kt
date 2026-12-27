package dev.mako.vita.code.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import dev.mako.vita.code.ui.theme.Vita

/** The colored lines of a list by key. A group takes the color of its icon, and an emoji has none. */
internal fun groupTints(items: List<HomeItem>): Map<String, String> = buildMap {
    var color: String? = null
    items.forEach { item ->
        if (item is HomeItem.Heading) color = item.row.group.icon?.takeIf { it.kind != "emoji" }?.color else if (item !is HomeItem.Row || item.row.group == null) color = null
        color?.let { put(item.key, it) }
    }
}

/** Lays a group's color over its part of the card, which ends where the card does. */
@Composable
internal fun Modifier.groupTint(color: String?): Modifier {
    val ink = chosenColor(color) ?: return this
    val strength = if (Vita.colors.dark) 0.1f else 0.08f
    return drawBehind { drawRect(ink, alpha = strength) }
}
