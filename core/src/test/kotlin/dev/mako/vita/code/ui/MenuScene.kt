package dev.mako.vita.code.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.TimeDial
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.LocalOrigin
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita

/** A list whose rows can be held, on a phone that the test touches. */
internal class MenuScene(still: Boolean = false, private val rows: Int = 6, private val whole: Boolean = false) {
    var dark by mutableStateOf(true)
    var rtl by mutableStateOf(false)
    var refreshOpenMenu by mutableStateOf(false)
    var font by mutableStateOf(1f)
    val done = mutableListOf<String>()
    val menus = Menus()
    val room = Showroom(still) {
        Stand(dark) {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr, LocalDensity provides Density(LocalDensity.current.density, font)) {
                MenuHost(menus) {
                    Column {
                        Text("Two agents working", Vita.type.headline, Modifier.padding(start = 24.dp, top = 90.dp, bottom = 24.dp))
                        repeat(this@MenuScene.rows) { Held(it) }
                    }
                }
            }
        }
    }

    @Composable
    private fun Held(index: Int) {
        val origin = rememberOrigin()
        val menus = LocalMenus.current
        val menu = if (whole) whole(index) else menu(index)
        if (refreshOpenMenu) menus.Follow(origin, confirmationKey = index) { menu }
        CompositionLocalProvider(LocalOrigin provides origin) {
            Row(
                Modifier.listCard(CardPlace(index == 0, index == rows - 1), 56.dp).fillMaxWidth().touchRow(onLongPress = { menus.open(menu, origin) }) { done += "opened $index" }.menuOrigin(origin).padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Box(Modifier.width(32.dp)) { GlyphTile("P", 20.dp, Modifier.menuPart(OriginPart.Tile)) }
                Column(Modifier.weight(1f)) {
                    Text(title(index), Vita.type.row, Modifier.menuPart(OriginPart.Title, Vita.colors.ink))
                    Text("Editing ThreadList.kt", Vita.type.small, color = Vita.colors.muted)
                }
                Text("2m", Vita.type.small, Modifier.menuPart(OriginPart.Aside), color = Vita.colors.muted)
            }
        }
    }

    private fun title(index: Int) = listOf("Smooth chats list", "Terminal colors", "Release notes")[index % 3]

    @Composable
    private fun menu(index: Int): Menu {
        val diff = buildAnnotatedString { withStyle(SpanStyle(Vita.colors.mint)) { append("+182 ") }; withStyle(SpanStyle(Vita.colors.rose)) { append("−40") } }
        return Menu(
            MenuHead(title(index), "Pocket", aside = { Text("2m", Vita.type.small, color = Vita.colors.muted) }) { GlyphTile("P", 36.dp) },
            listOf(
                Act("Settle", icon = Icons.Check) { done += "settle" },
                Panel("Snooze", icon = Icons.Clock) { close -> Snooze { done += "snooze"; close() } },
                Act("Pin", icon = Icons.Pin, done = "Pinned") { done += "pin" },
                Act("Reply", icon = "M9 14L4 9l5-5M4 9h9a7 7 0 0 1 7 7v3") { done += "reply" },
            ),
            listOf(
                listOf(
                    Act("Pull request 27", diff) { done += "pull" }, Act("Rename") { done += "rename" },
                    Page("Move", "Pocket") { listOf(listOf(Act("Pocket", chosen = true) { done += "pocket" }, Act("Ember") { done += "ember" }, Act("Lantern") { done += "lantern" })) },
                    Act("Continue on", "Studio, MacBook", enabled = false) { done += "continue" }, Act("Copy link") { done += "copy" },
                ),
                listOf(Ask("Delete", "Delete this thread?", "Delete") { done += "delete" }),
            ),
        )
    }

    /** Everything the part can show: two lines of tiles, a reason, signs, notes, values and pages. */
    @Composable
    private fun whole(index: Int): Menu {
        fun act(name: String, icon: String) = Act(name, icon = icon) { done += name.lowercase() }
        val diff = buildAnnotatedString { withStyle(SpanStyle(Vita.colors.mint)) { append("+182 ") }; withStyle(SpanStyle(Vita.colors.rose)) { append("−40") } }
        return Menu(
            MenuHead(title(index), "Pocket", aside = { Text("2m", Vita.type.small, color = Vita.colors.muted) }) { GlyphTile("P", 36.dp) },
            listOf(act("Settle", Icons.Check), Panel("Snooze", icon = Icons.Clock, enabled = false, note = "This thread is waiting for you. Answer it before snoozing it.") { }, act("Pin", Icons.Pin), act("Rename", Icons.Pencil)),
            listOf(
                listOf(Act("Pull request 27", diff, Icons.PullRequest) { }, act("Select", Icons.Check)),
                listOf(
                    Page("Organize", "Pocket", Icons.Folder) { listOf(listOf(Act("Move up", icon = Icons.Send) { }, Act("Move down", note = "It is the last one", enabled = false) { })) },
                    Page("More", icon = Icons.More) {
                        listOf(
                            listOf(
                                Act("New title", icon = Icons.Pencil, note = "Written from the conversation") { },
                                Panel("Move to another computer", icon = Icons.Machine, note = "With its conversation and code. Here it can only be read then") { },
                                Page("Settle automatically", "As in Settings", Icons.Check) { emptyList() },
                            ),
                            listOf(Act("Archive", icon = Icons.Archive, enabled = false, note = "Stop the agent first") { }),
                        )
                    },
                ),
                listOf(Ask("Delete", "Delete for good?", "Delete", icon = Icons.Trash) { done += "delete" }),
            ),
            second = listOf(act("Find", Icons.Search), act("Files", Icons.File), act("Changes", Icons.Branch), act("Terminal", Icons.Terminal)),
        )
    }

    @Composable
    private fun Snooze(done: () -> Unit) = Column(Modifier.padding(bottom = 10.dp)) {
        var at by androidx.compose.runtime.remember { mutableStateOf(System.currentTimeMillis() + 3_600_000) }
        var quick by androidx.compose.runtime.remember { mutableStateOf(0) }
        TimeDial(at) { at = it; quick = -1 }
        Segments(listOf("1 hour", "Tonight", "Tomorrow", "Monday"), quick, Modifier.padding(horizontal = 8.dp)) { quick = it }
        Button("Snooze", Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp).fillMaxWidth(), onClick = done)
    }

    val nodes: List<SemanticsNode> get() = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
    fun words(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    fun find(words: String) = nodes.lastOrNull { words in words(it) }
    fun sees(words: String) = find(words) != null
    val page: String? get() = nodes.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.PaneTitle) }
    fun click(words: String) { find(words)!!.config[SemanticsActions.OnClick].action!!(); room.millis(900) }

    private var down = 0L
    var x = 0f
    var y = 0f
    fun send(action: Int, x: Float = this.x, y: Float = this.y) {
        this.x = x
        this.y = y
        if (action == MotionEvent.ACTION_DOWN) down = SystemClock.uptimeMillis()
        MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).let { (room.root as View).dispatchTouchEvent(it); it.recycle() }
        room.frames()
    }
    fun place(words: String) = find(words)!!.boundsInRoot.center
    fun press(words: String) = place(words).let { send(MotionEvent.ACTION_DOWN, it.x, it.y) }
    fun lift() = send(MotionEvent.ACTION_UP)

    /** Moves the finger in steps, as a hand does. */
    fun slide(toX: Float, toY: Float, steps: Int = 12) {
        val (fromX, fromY) = x to y
        repeat(steps) { send(MotionEvent.ACTION_MOVE, fromX + (toX - fromX) * (it + 1) / steps, fromY + (toY - fromY) * (it + 1) / steps) }
    }
    fun slide(words: String) = place(words).let { slide(it.x, it.y) }

    /** Holds a row until its menu stands. The finger stays down. */
    fun hold(title: String, settle: Int = 700) {
        press(title)
        // The long press waits on the phone's own clock.
        repeat(400) { if (!menus.isOpen) room.frames() }
        check(menus.isOpen) { "nothing opened" }
        room.millis(settle)
    }
}
