package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.Memory
import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What stays behind when the same thing is done again and again, as over an evening. A phone ran out of memory after
 * forty minutes. Whatever there is one more of each time is held by something that never lets go.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class Kept(private val name: String) {
    abstract fun Phone.once(mac: StandInMac, host: EnvironmentConnection, at: Int)
    /** In each of two halves. */
    private val times = 5

    /** What has one more for each chat up to a limit that is not reached here, a few hundred bytes each. */
    private val small = listOf("data.Drafts\$", "data.Draft", "data.SavedDraft", "data.SmartTask", "ui.PolishState", "composer.Help", "composer.CatchingUp", "thread.FeedGuard", "feed.FeedGuard", "data.ThreadKey", "data.ReadPlace", "data.ReadLine")

    /** What there is none of any more, once everything was left. */
    open val none = emptyList<String>()

    protected fun repeated() = workday().use { mac ->
        repeat(32) { mac.thread("k$it", """{"title":"Chat $it","status":"completed"}""", talk("k$it")) }
        withTestPhone {
            val host = join(mac)
            until("Home") { on("Home") }
            // The first ones fill what is meant to be filled.
            repeat(3) { once(mac, host, it) }
            fun rest() {
                elapsed(5_500) // Some things stay for a few seconds in case somebody comes right back.
                // Compose sorts what a node has to draw only when it draws, and until then the old order still names
                // the page that has just gone. A phone draws in the next frame, and nothing here would.
                val root = activity.window.decorView
                val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(bitmap)
                    root.draw(canvas)
                    // Flush state changes scheduled by the draw before taking the heap snapshot.
                    turn(32)
                    root.draw(canvas)
                } finally {
                    bitmap.recycle()
                }
            }
            rest()
            val (least, first) = Memory.sample()
            repeat(times) { once(mac, host, 3 + it) }
            rest()
            val half = Memory.living()
            // Include both previous histograms in the baseline and final byte counts.
            val middle = Memory.retained()
            repeat(times) { once(mac, host, 3 + times + it) }
            rest()
            val (most, last) = Memory.sample()
            // What grew only in one half was a list that is longer now, and not something that is never let go.
            val again = Memory.grown(first, half, times).mapTo(HashSet()) { it.substringAfterLast(' ') }
            val grown = Memory.grown(half, last, times).filter { it.substringAfterLast(' ') in again && ".testing." !in it }
            val report = StringBuilder()
            fun tell(line: String) { println(line); report.appendLine(line); System.getenv("VITA_PROFILE")?.let { java.io.File(it, "$name.report").writeText(report.toString()) } }
            tell("KEPT $name: ${least / 1_000} KB, ${middle / 1_000} KB after $times more, ${most / 1_000} KB after ${2 * times}\n" + grown.filter { "vita" in it }.take(60).joinToString("\n") { "KEPT ours $it" } + "\n" + grown.filter { "vita" !in it }.take(25).joinToString("\n") { "KEPT other $it" })
            tell("KEPT open: ${workspace.main.layers.map { "${it.screen} leaving ${it.leaving} at ${it.progress.value} running ${it.progress.isRunning}" }} on ${workspace.place}")
            val ours = grown.filter { "dev.mako.vita" in it || it.endsWith(" $LayoutNode") }.filterNot { line -> small.any { it in line } }
            fun checkSample(delta: Long, counts: Map<String, Pair<Long, Long>>) {
                val left = none.associateWith { counts[it]?.first ?: 0 }.filterValues { it > 0 }
                assertTrue("still there: $left", left.isEmpty())
                assertTrue("${delta / 1_000} KB stayed after $times times", delta < 3_000_000)
            }
            checkSample(most - middle, last)
            // Compose can keep an old Home snapshot alive for another draw. Both the board and
            // regular rows belong to that snapshot. Confirm growth in one more interval, still
            // checking for zero sessions/hosts and bounded retained memory at every sample.
            val suspect = if (none.isNotEmpty() && ours.any { it.substringAfterLast(' ') in homeRows }) {
                val before = Memory.retained()
                repeat(times) { once(mac, host, 3 + 2 * times + it) }
                rest()
                val (after, next) = Memory.sample()
                checkSample(after - before, next)
                val continuing = Memory.grown(last, next, times).mapTo(HashSet()) { it.substringAfterLast(' ') }
                val rows = "dev.mako.vita.code.home.ThreadRow"
                tell("KEPT Home rows: " + listOf(first, half, last, next).map { it[rows]?.first })
                ours.filter { line ->
                    val type = line.substringAfterLast(' ')
                    type !in homeRows || type in continuing
                }
            } else ours
            Memory.dump(name)
            assertTrue("One more each time:\n${suspect.take(40).joinToString("\n")}", suspect.isEmpty())
        }
    }

    private fun talk(id: String) = StandInMac.Finished.let { ended ->
        val at = StandInMac.Then
        val said = (1..12).joinToString(",") { """{"visibility":"local","sourceThreadId":"$id","sourceItemId":"$id-$it","item":{"id":"$id-$it","threadId":"$id","runId":"r1","ordinal":${it + 1},"status":"completed","updatedAt":"$at","type":"assistant_message","text":"Paragraph $it says **what was done**, with `code` and a [link](https://example.com/$it).\n\n```kotlin\nval a$it = $it\n```"}}""" }
        "{$ended,\"visibleTurnItems\":[$said]}"
    }
}

private fun Phone.visit(vararg links: String) = (links.toList() + "home").forEach { follow("vitacode://$it"); turn(150) }

class ListsKeptTest : Kept("lists") {
    override fun Phone.once(mac: StandInMac, host: EnvironmentConnection, at: Int) = visit("threads", "pull-requests", "issues", "settings/usage")
    @Test fun `the lists leave nothing behind`() = repeated()
}

class SettingsKeptTest : Kept("settings") {
    override fun Phone.once(mac: StandInMac, host: EnvironmentConnection, at: Int) = visit("settings", "settings/appearance", "settings/projects", "new")
    @Test fun `the settings and a new thread leave nothing behind`() = repeated()
}

class ChatsKeptTest : Kept("chats") {
    override val none = listOf("dev.mako.vita.code.data.ThreadSession", "dev.mako.vita.code.thread.ThreadHost")
    override fun Phone.once(mac: StandInMac, host: EnvironmentConnection, at: Int) {
        follow("vitacode://threads/${host.id}/k$at")
        until("chat $at") { sees("Paragraph 12 says") }
        turn(200)
        back(600)
    }
    @Test fun `a chat that was left is gone`() = repeated()
}

/** The same with somebody who has the screen read to them. Compose remembers every link it told the service of. */
class ReadChatsKeptTest : Kept("read") {
    override val none = listOf("dev.mako.vita.code.data.ThreadSession", "dev.mako.vita.code.thread.ThreadHost")
    override fun Phone.once(mac: StandInMac, host: EnvironmentConnection, at: Int) {
        // The same service follows the whole session. Re-enabling it on every visit
        // sends extra configuration events and rebuilds the Home semantics tree.
        if (at == 0) shadowOf(app.getSystemService(AccessibilityManager::class.java)).run { setEnabled(true); setTouchExplorationEnabled(true) }
        follow("vitacode://threads/${host.id}/k$at")
        until("chat $at") { sees("Paragraph 12 says") }
        turn(200)
        assertTrue("the links are told", told(activity.window.decorView).any { node -> (node.text as? Spanned)?.getSpans(0, node.text.length, ClickableSpan::class.java)?.isNotEmpty() == true })
        back(600)
        // Compose keeps what it last told a reader until that reader looks again, which it does on every new page.
        until("Home after reading chat $at") { workspace.main.layers.isEmpty() && on("Home") }
        told(activity.window.decorView)
    }
    @Test fun `a chat that was read aloud and left is gone`() = repeated()
}

/** Back closes a chat, and what was on it is taken apart as soon as nobody sees it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LeftChatTest {
    @Test fun `the page goes with its chat`() = workday().use { mac ->
        withTestPhone {
            val host = join(mac)
            until("Home") { on("Home") }
            follow("vitacode://threads/${host.id}/done")
            until("the chat") { app.watch.openThread != null && workspace.main.layers.singleOrNull()?.progress?.value == 1f }
            turn(500)
            fun leaveAndCheck(budgetMs: Int) {
                back(0)
                // A removed layer can still have work queued for the next frame. Stop as soon as
                // the session is collected, within the original time budget for this path.
                var sessions: Long? = null
                repeat(budgetMs / 200) {
                    turn(200)
                    if (workspace.main.layers.isEmpty() && on("Home")) {
                        sessions = Memory.count("dev.mako.vita.code.data.ThreadSession").values.single()
                        if (sessions == 0L) return
                    }
                }
                throw AssertionError("After Back: sessions=$sessions, layers=${workspace.main.layers.size}, Home=${on("Home")}")
            }
            leaveAndCheck(4_800)
            // Leave during the opening animation too.
            follow("vitacode://threads/${host.id}/done", wait = 0)
            until("chat opening") { workspace.main.layers.singleOrNull()?.progress?.value?.let { it > 0f && it < 1f } == true }
            leaveAndCheck(3_000)
        }
    }
}

/** Everything Android's own tree says, as a service walks through it. */
private fun told(view: View): List<AccessibilityNodeInfo> {
    fun owners(view: View): List<View> = (if (view.accessibilityNodeProvider != null) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { owners(view.getChildAt(it)) } else emptyList()
    val child = AccessibilityNodeInfo::class.java.getDeclaredMethod("getChildId", Int::class.java)
    return owners(view).flatMap { owner ->
        val all = ArrayList<AccessibilityNodeInfo>()
        fun walk(id: Int) {
            val node = owner.accessibilityNodeProvider.createAccessibilityNodeInfo(id) ?: return
            all += node
            for (index in 0 until node.childCount) walk((child.invoke(node, index) as Long shr 32).toInt())
        }
        walk(-1)
        all
    }
}

private val homeRows = setOf(
    "home.ThreadRow", "home.RowSwipe", "home.ProjectMark", "ui.TileThread",
    "home.HomeItem\$Row", "home.HomeCard", "home.HomeItem\$Label", "home.HomeItem\$Board",
    "home.ProjectChoice", "home.RowStatus",
).mapTo(mutableSetOf("dev.mako.vita.protocol.BoardEntry", "dev.mako.vita.protocol.BoardRow", "dev.mako.vita.protocol.SectionCount")) { "dev.mako.vita.code.$it" }

private const val LayoutNode = "androidx.compose.ui.node.LayoutNode"

/** The same chat, left in the ways one leaves it: to a list, to another chat, and by a link. */
class SameChatKeptTest : Kept("same") {
    override fun Phone.once(mac: StandInMac, host: EnvironmentConnection, at: Int) {
        follow("vitacode://threads/${host.id}/done"); turn(300)
        follow("vitacode://threads/${host.id}/k${at % 2}"); turn(300)
        follow("vitacode://home"); turn(300)
    }
    @Test fun `the same chats again and again leave nothing behind`() = repeated()
}

/** Comes back from the background, over a new connection each time, with a chat open. */
class AwayKeptTest : Kept("away") {
    override fun Phone.once(mac: StandInMac, host: EnvironmentConnection, at: Int) {
        if (app.watch.openThread == null) { follow("vitacode://threads/${host.id}/work"); turn(300) }
        leave()
        mac.away = true
        until("cut off") { host.link.value != Link.Online }
        mac.away = false
        come()
        // The simulated foreground transition needs the same wake signal as VitaApp.onStart.
        graph.environments.wakeAll()
        until("connected again") { host.link.value == Link.Online && host.shell.value.live }
        turn(200)
    }
    @Test fun `a phone that comes back leaves its old connections behind`() = repeated()
}
