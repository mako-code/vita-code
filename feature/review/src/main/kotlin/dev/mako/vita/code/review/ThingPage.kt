package dev.mako.vita.code.review

import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.SheetGrowsFrom
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.dock.dockPadding
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita

/** The name of the thing a page is about, on top of it. */
internal val thingTitle: TextStyle @Composable get() = Vita.type.unit.copy(fontWeight = FontWeight(600))

/**
 * A page about one thing: its name, and everything there is to read. What can be done with it is in the bar,
 * which the page declares itself, and in [menu], which grows out of the line on top.
 */
@Composable
internal fun ThingPage(title: String, onBack: (() -> Unit)?, state: LazyListState = rememberLazyListState(), menu: (() -> Menu)? = null, content: LazyListScope.() -> Unit) {
    val menus = LocalMenus.current
    val ground = rememberOrigin(26.dp, 12.dp)
    val collapsed by remember(state) { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 90 } }
    val small = animateFloatAsState(if (collapsed) 1f else 0f, Springs.settle(), label = "title")
    Column(Modifier.fillMaxSize().statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = Widest).fillMaxWidth().menuOrigin(ground).padding(start = 4.dp, end = 4.dp, top = 4.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(Icons.Back, say(R.string.review_back), onClick = onBack) else Spacer(Modifier.size(20.dp))
            Text(
                title, Vita.type.row.copy(fontWeight = FontWeight(600)),
                Modifier.weight(1f).then(if (collapsed) Modifier.menuPart(ground, OriginPart.Title) else Modifier).clearAndSetSemantics { }.graphicsLayer { alpha = small.value; translationY = (1f - small.value) * 14.dp.toPx() }, maxLines = 1,
            )
            if (menu != null) IconButton(Icons.More, say(R.string.review_more)) { menus.open(menu(), ground) }
        }
        LazyColumn(Modifier.weight(1f).widthIn(max = Widest).fillMaxWidth(), state, dockPadding(24.dp)) {
            item(key = "page-title", contentType = "page-title") {
                Text(title, thingTitle, Modifier.semantics { heading() }.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 8.dp).graphicsLayer { alpha = 1f - small.value })
            }
            content()
        }
    }
}

/** How many entries of a [ThingPage]'s list stand before its content. */
internal const val ThingHead = 1

/** Reading gets no better on longer lines. */
private val Widest = 720.dp

/** Where a button in the bar leads: [menus] grow out of the button and hold choices, and a sheet grows out of the bar and is written in. */
@Stable
internal class FromBar(private val navigator: Navigator, private val view: View, val menus: Menus, private val height: () -> Int) {
    fun open(content: @Composable (close: () -> Unit) -> Unit) {
        val root = view.rootView
        val bar = Rect(0f, (root.height - height()).toFloat(), root.width.toFloat(), root.height.toFloat())
        navigator.sheet { close ->
            SheetGrowsFrom(bar)
            content(close)
        }
    }
}

@Composable
internal fun rememberFromBar(): FromBar {
    val navigator = LocalNavigator.current
    val view = LocalView.current
    val density = LocalDensity.current
    val height = LocalDockHeight.current
    val menus = LocalMenus.current
    return remember(navigator, view, density, height, menus) { FromBar(navigator, view, menus) { height.px(density) } }
}
