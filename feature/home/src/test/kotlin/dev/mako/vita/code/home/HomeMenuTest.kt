package dev.mako.vita.code.home

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.testing.SoftKeyStore
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.str
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The menu of a real thread on Home and in Threads, from the held row to what the computer is told. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeMenuTest {
    private val clock = BroadcastFrameClock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sheets = SheetStack()
    private val opened = mutableListOf<Route>()
    private lateinit var root: View
    private var nanos = 0L

    private val navigator = object : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) { opened += route }
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private fun turn(ms: Int = 32) = repeat((ms / 16).coerceAtLeast(1)) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        nanos += 16_666_667
        clock.sendFrame(nanos)
        shadowOf(Looper.getMainLooper()).idle()
        owner(root)?.measureAndLayoutForTest()
        Thread.sleep(2)
    }

    private fun until(what: String, ready: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!ready()) {
            if (System.nanoTime() > end) throw AssertionError("Never happened: $what\nOn screen: ${words()}")
            turn()
        }
    }

    private fun owner(view: View): RootForTest? = if (view is RootForTest) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { owner(group.getChildAt(it)) } }
    private fun nodes(): List<SemanticsNode> = owner(root)?.semanticsOwner?.getAllSemanticsNodes(mergingEnabled = true).orEmpty()
    private fun said(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun unmerged() = owner(root)?.semanticsOwner?.getAllSemanticsNodes(mergingEnabled = false).orEmpty().flatMap(::said)
    private fun words() = nodes().flatMap(::said).filter { it.isNotBlank() }
    private fun state(name: String) = nodes().last { name in said(it) }.config.getOrNull(SemanticsProperties.StateDescription)
    private fun tap(name: String) {
        nodes().lastOrNull { name in said(it) && SemanticsActions.OnClick in it.config }?.config?.get(SemanticsActions.OnClick)?.action?.invoke() ?: throw AssertionError("No $name in ${words()}")
        turn(700)
    }

    /** By the action that TalkBack offers on every row. */
    private fun menu(title: String) {
        val row = nodes().first { node -> said(node).any { it.startsWith(title) } && node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == "More actions" } }
        row.config[SemanticsActions.CustomActions].first { it.label == "More actions" }.action()
        turn(700)
        assertTrue("the menu of $title", nodes().any { it.config.getOrNull(SemanticsProperties.PaneTitle) == title })
    }

    private fun shot(name: String) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        folder.mkdirs()
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(picture))
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun join(graph: Graph, mac: StandInMac): EnvironmentConnection {
        fun part(name: String) = graph.environments.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(graph.environments)
        until("the saved computers are read") { graph.environments.connections.value != null }
        val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).build()
        val yes: () -> Boolean = { true }
        val saved: () -> Unit = {}
        val host = EnvironmentConnection::class.java.declaredConstructors.first { it.parameterCount == 10 }.apply { isAccessible = true }.newInstance(
            SavedEnvironment(mac.id, StandInMac.Label, listOf(SavedRoute.paired(mac.url.toHttpUrl(), Credential.Bearer("stand-in")))), http,
            http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(), SoftwareDpopKey.generate(), ClientIdentity("Vita test", "0.0.1", false), graph.connect, yes, part("cache"), scope, saved,
        ) as EnvironmentConnection
        @Suppress("UNCHECKED_CAST")
        val all = part("_connections") as MutableStateFlow<List<EnvironmentConnection>?>
        all.value = all.value.orEmpty() + host
        host.start()
        until("the computer") { host.link.value == Link.Online && host.shell.value.live && host.config.value != null && host.scopes.value != null }
        return host
    }

    @Test
    fun `everything a thread can do is in its menu, and reaches its computer`() {
        SoftKeyStore.install()
        fun ago(minutes: Long) = Instant.now().minusSeconds(minutes * 60).toString()
        val mac = StandInMac("""{"threadSettlement":true,"threadSnooze":true,"threadPinReorder":true,"threadActiveReorder":true,"threadWorkspaceMoves":true,"threadTitleRegeneration":true,"threadAutoSettleOptOut":true,"peerLinks":true}""")
        mac.config = dev.mako.vita.code.testing.json("""{"settings":{"threadGroupsEnabled":true},"providers":[${StandInMac.provider("codex", "codex", "Codex")}]}""")
        mac.projects = listOf("p" to "Shop", "q" to "Website").map { (id, name) -> """{"id":"$id","title":"$name","workspaceRoot":"/Users/sam/${name.lowercase()}","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""" }
        fun done(id: String, title: String, minutes: Long, more: String = "") = mac.thread(id, """{"title":"$title","status":"completed","branch":"fix/double","latestRunCompletedAt":"${ago(minutes)}","updatedAt":"${ago(minutes)}"$more}""")
        done(
            "a", "Fix the double charge", 25,
            ""","latestVisibleMessage":{"id":"m","role":"assistant","text":"Fixed. A second tap no longer sends a second payment, and all 42 tests pass.","updatedAt":"${ago(25)}"},"pullRequests":[{"projectId":"p","repository":"sam/shop","number":218,"url":"https://github.com/sam/shop/pull/218","snapshot":{"state":"open","title":"Fix the double charge","additions":84,"deletions":12,"changedFiles":5}}]""",
        )
        done("b", "Round prices the same way everywhere", 180, ""","group":{"id":"g","name":"Checkout"}""")
        done("c", "Write tests for refunds", 300)
        done("d", "Move the search to the edge", 400)

        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().actionBar?.hide()
        root = controller.get().window.decorView
        val graph = Graph(controller.get(), scope)
        join(graph, mac)
        var dark by mutableStateOf(true)
        val frames = CoroutineScope(Dispatchers.Main + clock)
        val recomposer = Recomposer(Dispatchers.Main + clock)
        frames.launch { recomposer.runRecomposeAndApplyChanges() }
        val page = ComposeView(controller.get())
        page.setParentCompositionContext(recomposer)
        controller.get().setContentView(page)
        page.setContent {
            VitaTheme(dark) {
                CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides navigator, LocalHomeFrame provides remember { HomeFrame() }) {
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) { SheetHost(sheets) { HomePane(PaddingValues()) } }
                }
            }
        }
        until("the threads") { words().any { it.startsWith("Write tests for refunds") } }
        turn(1_500)
        fun told(type: String, id: String) = until("$type for $id") { mac.asked(type).any { it["threadId"].str() == id } }

        // The first page, with how things are now.
        menu("Fix the double charge"); shot("home-menu")
        val first = words()
        for (name in listOf("Settle", "Snooze", "Pin", "Rename", "Pull request 218", "Select", "Organize", "Share", "More", "Delete")) assertTrue("$name in $first", name in first)
        assertEquals("+84 −12", state("Pull request 218"))
        assertEquals("Shop", state("Organize"))
        assertTrue("what the two words mean, until they were used", words().any { it.startsWith("Settle puts a finished thread aside.") })
        dark = false; turn(200); shot("home-menu-light"); dark = true
        tap("Pull request 218")
        assertEquals(218, (opened.single() as Route.PullRequest).number)

        menu("Fix the double charge"); tap("More"); shot("home-menu-more")
        for (name in listOf("Generate a new title", "New thread on fix/double", "Move to another computer", "Settle automatically", "Project sign", "Archive")) assertTrue("$name in ${words()}", name in words())
        assertEquals("As in Settings", state("Settle automatically"))
        tap("Settle automatically"); tap("Never"); told("thread.auto-settle.set", "a")

        // Where it belongs.
        menu("Fix the double charge"); tap("Organize"); shot("home-menu-organize")
        assertTrue("Arrange threads" in words())
        tap("Project"); assertTrue(nodes().any { "Shop" in said(it) && it.config.getOrNull(SemanticsProperties.Selected) == true }); shot("home-menu-project")
        tap("Website"); until("it moves") { mac.asked("threads.moveWorkspace").isNotEmpty() }
        menu("Fix the double charge"); tap("Organize"); tap("Group"); tap("Checkout"); told("thread.group.set", "a")

        // Several at once join a group that is there, without typing its name.
        menu("Write tests for refunds"); tap("Select"); tap("More actions"); shot("home-selection")
        for (name in listOf("Pin", "Generate a new title", "Group", "Archive", "Delete")) assertTrue("$name in ${words()}", name in words())
        tap("Group"); assertTrue("the groups there are: ${words()}", "Checkout" in words() && "New group…" in words())
        tap("Checkout"); told("thread.group.set", "c"); turn(700)

        // Snoozed from the quick times, then woken by nobody: the row leaves.
        menu("Write tests for refunds"); tap("Snooze"); shot("home-menu-snooze")
        tap("Tomorrow")
        nodes().last { "Snooze" in said(it) && SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action!!(); turn(700)
        told("thread.snooze", "c")
        val wake = Instant.parse(mac.asked("thread.snooze").single()["snoozedUntil"].str()).atZone(java.time.ZoneId.systemDefault())
        assertEquals("tomorrow at nine", java.time.LocalDate.now().plusDays(1).atTime(9, 0), wake.toLocalDateTime())

        // Deleting asks in the menu, not in a sheet.
        menu("Move the search to the edge"); tap("Delete"); shot("home-menu-delete")
        assertTrue("Delete for good?" in words()); assertFalse(sheets.open); assertTrue(mac.asked("thread.delete").isEmpty())
        tap("Delete"); told("thread.delete", "d")

        // What the list shows, from the button beside the search.
        tap("Filter and more"); shot("home-filter")
        for (name in listOf("Select threads", "Arrange threads", "Archive", "Project")) assertTrue("$name in ${words()}", name in words())
        assertEquals("All projects", state("Project"))
        tap("Project"); shot("home-filter-project"); tap("Website")
        until("the list is narrowed") { "Filter and more, on" in words() && "Search in Website" in nodes().flatMap(::said) + unmerged() }
        shot("home-filtered")
        assertTrue("the page says so itself", "Only Website" in unmerged())
        tap("Filter and more, on"); tap("Reset filters"); until("all of them again") { "Filter and more" in words() }

        // The same menu grows out of a card on Home.
        until("Home") { words().any { "all 42 tests pass" in it } }; turn(1_200)
        menu("Fix the double charge"); shot("home-menu-board")
        tap("Settle"); told("thread.settle", "a")
        recomposer.cancel(); frames.cancel(); scope.cancel(); mac.close()
        controller.pause().stop().destroy()
    }
}
