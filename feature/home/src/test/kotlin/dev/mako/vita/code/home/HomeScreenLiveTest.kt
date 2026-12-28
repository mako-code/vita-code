package dev.mako.vita.code.home

import android.content.ClipboardManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import dev.mako.vita.code.ServerOnRequest
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.SoftKeyStore
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.thread.groupPage
import dev.mako.vita.protocol.PairingTarget
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.decodeClipHtml
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.canArchive
import dev.mako.vita.code.data.settings
import dev.mako.vita.protocol.str
import java.io.File
import java.time.Duration
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The thread list as a person uses it, against a real server when VITA_TEST_URL and VITA_TEST_CODE are
 * set. It touches only threads it made, and puts the one setting it needs back.
 */
@RunWith(ServerOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenLiveTest {
    private class Watcher(val sheets: SheetStack) : Navigator {
        val opened = mutableListOf<Route>()
        val toasts = mutableListOf<Triple<String, String?, () -> Unit>>()
        override fun open(route: Route, origin: Rect?, originRadius: Float) { opened += route }
        override fun back() = Unit
        var close: (() -> Unit)? = null
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show { done ->
            close = done
            content(done)
        }
        override fun toast(message: String, action: String?, onAction: () -> Unit) { toasts += Triple(message, action, onAction) }
    }

    private val looper by lazy { shadowOf(Looper.getMainLooper()) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> error.printStackTrace() })
    private val sheets = SheetStack()
    private val navigator = Watcher(sheets)
    private lateinit var root: View
    private lateinit var graph: Graph
    private lateinit var phone: EnvironmentConnection
    private lateinit var store: HomeStore
    private lateinit var actions: HomeActions
    private val made = mutableListOf<String>()
    private val madeProjects = mutableSetOf<String>()
    private val word = UUID.randomUUID().toString().take(6)

    /** The test's own frames, since the ones of the system leave moving rows where they are here. */
    private val clock = BroadcastFrameClock()
    private var time = 0L

    private fun owners(): List<RootForTest> = buildList {
        fun find(view: View) {
            (view as? RootForTest)?.let(::add)
            (view as? ViewGroup)?.let { group -> repeat(group.childCount) { find(group.getChildAt(it)) } }
        }
        find(root)
    }

    private fun pump() {
        Snapshot.sendApplyNotifications()
        looper.idleFor(Duration.ofMillis(16))
        time += 16_000_000
        clock.sendFrame(time)
        looper.idle()
        if (::root.isInitialized) owners().forEach { it.measureAndLayoutForTest() }
        Thread.sleep(4)
    }

    private fun <T : Any> wait(what: String, seconds: Int = 30, value: () -> T?): T {
        val until = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < until) {
            value()?.let { return it }
            pump()
        }
        throw AssertionError("$what did not happen. Said: ${navigator.toasts.map { it.first }}")
    }

    private fun until(what: String, seconds: Int = 30, value: () -> Boolean) { wait(what, seconds) { true.takeIf { value() } } }
    private fun rest(frames: Int = 40) = repeat(frames) { pump() }

    private fun <T> run(block: suspend () -> T): T {
        val job = scope.async { block() }
        until("a request", 60) { job.isCompleted }
        job.getCompletionExceptionOrNull()?.let { throw it }
        return job.getCompleted()
    }

    private fun call(method: String, payload: JsonObject = JsonObject(emptyMap())): JsonElement = run { phone.call(method, payload) }
    private fun row(id: String): ThreadShell? = phone.shell.value.threads[id]
    private fun key(id: String) = "${phone.id}:$id"

    private fun nodes(): List<SemanticsNode> = buildList {
        fun visit(node: SemanticsNode) {
            add(node)
            node.children.forEach(::visit)
        }
        owners().forEach { visit(it.semanticsOwner.unmergedRootSemanticsNode) }
    }

    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()

    private fun press(words: String) {
        val node = wait("\"$words\" on screen") { nodes().lastOrNull { it.words() == words } }
        val target = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
        target.config[SemanticsActions.OnClick].action!!.invoke()
        rest(10)
    }

    /** Types into the field in front, and makes sure that it took the words. */
    private fun type(words: String) {
        rest(40)
        wait("typing \"$words\"") {
            val field = nodes().lastOrNull { SemanticsActions.SetText in it.config } ?: return@wait null
            field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(words))
            rest(10)
            true.takeIf { nodes().any { node -> SemanticsActions.SetText in node.config && generateSequence(listOf(node)) { all -> all.flatMap { it.children }.ifEmpty { null } }.flatten().any { words in it.config.toString() } } }
        }
    }

    private fun launch(title: String, model: String = "multi-turn", project: String, settle: Boolean = true): String {
        val id = UUID.randomUUID().toString()
        made += id
        call("orchestration.launchThread", buildJsonObject {
            put("commandId", UUID.randomUUID().toString())
            put("creationSource", "mobile")
            put("threadId", id)
            put("projectId", project)
            put("title", "$title $word")
            putJsonObject("modelSelection") { put("instanceId", "devReplay"); put("model", model) }
            put("runtimeMode", "full-access")
            put("interactionMode", "default")
            putJsonObject("workspaceStrategy") { put("type", "root") }
            putJsonObject("initialMessage") { put("text", "Say something about $word"); put("attachments", JsonArray(emptyList())) }
        })
        if (settle) until("the end of $title", 60) { row(id)?.let { it.canArchive && it.latestRunCompletedAt != null } == true }
        return id
    }

    private fun dispatch(type: String, fields: JsonObject) =
        call("orchestration.dispatchCommand", JsonObject(buildJsonObject { put("type", type); put("commandId", UUID.randomUUID().toString()) } + fields))

    private val archive = mutableStateOf(false)
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    private fun shoot(name: String) {
        if (folder == null) return
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        File(folder.apply { mkdirs() }, "live-$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private val report = mutableListOf<String>()
    private val failures = mutableListOf<String>()

    /** One part after another, so that one failing does not hide the others. */
    private fun part(name: String, check: () -> Unit) {
        if (System.getenv("VITA_PART")?.let { it !in name } == true) return
        navigator.toasts.clear()
        navigator.opened.clear()
        runCatching(check).onSuccess { report += "ok      $name" }.onFailure { report += "FAILED  $name: ${it.message}"; failures += "$name: $it" }
        if (sheets.open) navigator.close?.invoke()
        runCatching { until("the sheet closing", 5) { !sheets.open } }.onFailure { failures += "$name left a sheet open: $it"; report += "        sheet: $it at ${it.stackTrace.take(12)}" }
    }

    @Test
    fun `the list works against a server`() {
        val url = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_TEST_CODE")
        assumeTrue(url != null && code != null)
        SoftKeyStore.install()
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        graph = Graph(controller.get(), scope)
        store = HomeStore.of(graph)
        root = controller.get().window.decorView
        val frame = HomeFrame()
        until("reading what is saved") { graph.environments.connections.value != null }
        phone = run { graph.environments.pair(PairingTarget(url!!.toHttpUrl(), code!!)) }
        until("the connection") { phone.link.value == Link.Online && phone.shell.value.live && phone.config.value != null && phone.scopes.value != null }
        graph.prefs[DevicePrefs.workingSection] = false
        val recomposer = Recomposer(Dispatchers.Main + clock)
        val frames = CoroutineScope(Dispatchers.Main + clock)
        frames.launch { recomposer.runRecomposeAndApplyChanges() }
        val page = ComposeView(controller.get())
        page.setParentCompositionContext(recomposer)
        controller.get().setContentView(page)
        page.setContent {
            VitaTheme(true) {
                CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides navigator, LocalHomeFrame provides frame) {
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                        SheetHost(sheets) { if (archive.value) ArchiveScreen(Route.Archive()) else HomePane(PaddingValues()) }
                    }
                }
            }
        }
        actions = HomeActions(store, HomeUi(), navigator, frame, root, CoroutineScope(scope.coroutineContext + Dispatchers.Main))
        until("the list") { store.state.value.loaded }
        val groupsBefore = phone.config.value.settings()["threadGroupsEnabled"].bool() == true
        val shell = phone.shell.value
        val project = shell.projects.values.first { it.title.contains("demo", ignoreCase = true) && it.archivedAt == null }
        val other = shell.projects.values.firstOrNull { it.id != project.id && !it.isScratch && it.title != "No project" && it.archivedAt == null && File(it.workspaceRoot).isDirectory }
        try {
            scenes(project.id, other?.id, groupsBefore)
        } finally {
            runCatching { if (!groupsBefore) call("server.updateSettings", buildJsonObject { putJsonObject("patch") { put("threadGroupsEnabled", false) } }) }
            // Only records created during this invocation belong to the test. A name is not an ID.
            made.filter { row(it) != null }.forEach { id ->
                runCatching { dispatch("thread.delete", buildJsonObject { put("threadId", id) }) }
            }
            rest(60)
            madeProjects.filter { it in phone.shell.value.projects }.forEach { id ->
                runCatching { call("projects.mutate", buildJsonObject { put("type", "project.delete"); put("commandId", UUID.randomUUID().toString()); put("projectId", id) }) }
            }
            rest(60)
            println(report.joinToString("\n"))
            recomposer.cancel()
            frames.cancel()
            scope.cancel()
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun scenes(project: String, other: String?, groupsBefore: Boolean) {
        val a = launch("Home check A", project = project)
        val b = launch("Home check B", project = project)
        val c = launch("Home check C", project = project)
        until("the new threads in the list") { listOf(a, b, c).all { key(it) in store.snapshot.threads } }

        part("clock of the computer (H-89)") {
            assertTrue("${phone.serverNow() - System.currentTimeMillis()} ms off", abs(phone.serverNow() - System.currentTimeMillis()) < 2_000)
        }

        part("groups (H-77, H-134, H-135)") {
            if (!groupsBefore) call("server.updateSettings", buildJsonObject { putJsonObject("patch") { put("threadGroupsEnabled", true) } })
            until("groups being on") { actions.machine(phone.id)?.groups == true }
            fun newGroup(keys: List<String>) = (groupPage(store.graph, navigator, null, false) { actions.setGroup(keys, it) } as Page).groups().last().first().let { (it as Act).run() }
            newGroup(listOf(key(a), key(b)))
            type("Check $word")
            press("Create")
            until("two threads in a group") { row(a)?.group != null && row(a)?.group == row(b)?.group }
            until("the heading") { store.state.value.items.any { it is HomeItem.Heading && it.row.group.name == "Check $word" && it.row.threads.size == 2 } }
            // The name of a group that is there joins it.
            until("the first sheet gone") { !sheets.open }
            newGroup(listOf(key(c)))
            type("check $word")
            press("Create")
            until("the third joining by name") { row(c)?.group?.id == row(a)?.group?.id }
            actions.setGroup(listOf(key(c)), null)
            until("one leaving") { row(c)?.group == null }
            val heading = wait("the group's row") { store.state.value.items.filterIsInstance<HomeItem.Heading>().find { it.row.group.name == "Check $word" }?.row }
            actions.saveGroup(heading.group, heading.group.copy(name = "Checked $word"))
            until("the new name on both") { row(a)?.group?.name == "Checked $word" && row(b)?.group?.name == "Checked $word" }
            actions.snoozeGroup(heading, System.currentTimeMillis() + 3_600_000)
            until("the group asleep") { row(a)?.snoozedUntil != null && row(b)?.snoozedUntil != null }
            actions.wake(heading.threads)
            until("the group awake") { row(a)?.snoozedUntil == null && row(b)?.snoozedUntil == null }
            actions.ungroup(row(a)!!.group!!)
            until("no group left") { row(a)?.group == null && row(b)?.group == null }
        }

        part("selecting, settling and undoing (H-148 to H-155)") {
            press("Filter and more")
            press("Select threads")
            // The title can sit inside the selectable card, as it does for a recent result.
            for (id in listOf(a, b)) {
                val card = wait("row $id") {
                    nodes().firstNotNullOfOrNull { node ->
                        if (node.words()?.startsWith(row(id)!!.title) != true) null
                        else generateSequence(node) { it.parent }.firstOrNull {
                            SemanticsActions.OnClick in it.config && SemanticsProperties.Selected in it.config
                        }
                    }
                }
                card.config[SemanticsActions.OnClick].action!!.invoke()
            }
            wait("two chosen") { nodes().find { it.words() == "2 selected" } }
            press("Settle")
            until("both settled") { row(a)?.settledOverride == "settled" && row(b)?.settledOverride == "settled" }
            val undo = wait("the offer to undo") { navigator.toasts.find { it.second == "Undo" } }
            assertEquals("2 threads settled", undo.first)
            undo.third()
            until("both back") { row(a)?.settledOverride != "settled" && row(b)?.settledOverride != "settled" }
        }

        part("dragging within Pinned, away, and while someone else moves (H-157, H-158, H-160)") {
            actions.pin(listOf(key(a), key(b)))
            until("both pinned") { row(a)?.pinnedAt != null && row(b)?.pinnedAt != null }
            until("both on top") { store.snapshot.sections[dev.mako.vita.protocol.ThreadSection.Pinned].orEmpty().take(2).map { it.id } == listOf(a, b) }
            navigator.arrange(actions)
            rest(240)
            drag(b, to = a, past = -0.4f) { assertNotNull("the card names its action", nodes().find { it.words() == "Move" }) }
            until("the new order") { row(b)!!.pinOrderKey!! < row(a)!!.pinOrderKey!! }
            rest(60)
            // Another device moves a thread while a card is in the air, so the card falls back.
            drag(b, to = a, past = 0.4f) {
                dispatch("thread.unpin", buildJsonObject { put("threadId", a) })
                until("the card being let go") { nodes().none { it.words() == "Move" } }
            }
            val order = row(b)!!.pinOrderKey
            rest(60)
            assertEquals("the cancelled drag wrote nothing", order, row(b)!!.pinOrderKey)
            // A fresh test computer can have only the recent results and no older rows.
            val results = wait("finished results") { nodes().lastOrNull { it.words() == "Finished recently" } }
            dragTo(b, results.positionInRoot.y + 200f) { assertNotNull("the card says Unpin, screen: ${nodes().mapNotNull { n -> n.words()?.let { "$it@${n.positionInRoot.y.toInt()}" } }.takeLast(40)}", nodes().find { it.words() == "Unpin" }) }
            until("b unpinned") { row(b)?.pinnedAt == null }
        }

        part("a link that pastes as a chip (H-133)") {
            actions.copyLink(key(a))
            val clip = root.context.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0)
            assertEquals("https://app.t3.codes/threads/${phone.id}/$a", clip.text.toString())
            val record = decodeClipHtml(clip.htmlText)!!.records.single()
            assertEquals(listOf("thread", a, phone.id), listOf(record["kind"].str(), record["threadId"].str(), record["environmentId"].str()))
        }

        part("a found message opens at that message (H-29)") {
            // Recent results and pinned chats can put Search below the viewport.
            val index = requireNotNull(HomePage.of(store.state.value).placeOf(Tools))
            val scroll = wait("the Home list") {
                nodes().firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.ScrollToIndex)?.action }
            }
            assertTrue("scroll to Search", scroll(index))
            press("Search threads")
            type("something about $word")
            rest(60)
            report += "        search: ${store.messages.results.value.let { "q=${it.query} matches=${it.matches.size} loading=${it.loading} missing=${it.missing.size}" }} state=${store.search.value.query} items=${store.search.value.items.size}"
            val hit = wait("a message found", 5) { store.search.value.items.filterIsInstance<HomeItem.Row>().find { it.row.messageId != null }?.row }
            shoot("search")
            actions.open(hit, null, 0f)
            val route = navigator.opened.filterIsInstance<Route.Thread>().last()
            assertEquals(hit.messageId, route.itemId)
            val said = call("orchestration.searchThreads", buildJsonObject { put("query", "something about $word") }).toString()
            assertTrue("the id is the server's message id", route.itemId!! in said)
            press("Cancel")
        }

        part("the archive, and back (H-176 to H-182)") {
            actions.archive(listOf(key(a), key(b)))
            until("both archived") { row(a) == null && row(b) == null }
            archive.value = true
            val title = "Home check A $word"
            val card = wait("it in the archive") { nodes().find { it.words() == title } }
            rest(60)
            shoot("archive")
            val held = generateSequence(card) { it.parent }.first { SemanticsActions.CustomActions in it.config }
            held.config[SemanticsActions.CustomActions].first { it.label == "Unarchive" }.action()
            until("it back in the list") { row(a) != null }
            dispatch("thread.unarchive", buildJsonObject { put("threadId", b) })
            until("both back") { row(b) != null }
            archive.value = false
            rest(40)
        }

        part("a new title, or why not (H-128)") {
            val before = row(c)!!.title
            actions.retitle(listOf(key(c)))
            until("an answer", 130) { row(c)?.title != before || navigator.toasts.isNotEmpty() }
            report += "        title: ${row(c)?.title}, said: ${navigator.toasts.map { it.first }}"
        }

        part("moving to another project (H-136)") {
            checkNotNull(other) { "there is only one project" }
            actions.moveToProject(key(c), other)
            until("the move") { row(c)?.projectId == other }
            until("saying so") { navigator.toasts.any { it.first == "Moved" } }
        }

        part("no project, then a project of its own (H-137)") {
            actions.moveToProject(key(c), null)
            rest(20)
            report += "        moved: project=${phone.shell.value.projects[row(c)?.projectId]} worktree=${row(c)?.worktreePath}"
            until("a folder of its own", 5) { row(c)?.let { phone.shell.value.projects[it.projectId]?.isScratch == true && it.worktreePath != null } == true }
            val before = phone.shell.value.projects.keys.toSet()
            actions.turnIntoProject(key(c))
            until("the project") { row(c)?.let { phone.shell.value.projects[it.projectId]?.isScratch == false && it.projectId != other } == true }
            val own = row(c)!!.projectId
            assertTrue("the test created a new project", own !in before)
            madeProjects += own
            dispatch("thread.delete", buildJsonObject { put("threadId", c) })
            until("c gone") { row(c) == null }
            call("projects.mutate", buildJsonObject { put("type", "project.delete"); put("commandId", UUID.randomUUID().toString()); put("projectId", own) })
            until("its project gone") { own !in phone.shell.value.projects }
        }

        part("force stop (H-165)") {
            val busy = launch("Home check busy", model = "bench-stream", project = project, settle = false)
            until("it running") { row(busy)?.status == "running" && key(busy) in store.snapshot.threads }
            actions.forceStop(phone.id, PressureNote.Agent("Home check busy", "1 GB", busy, row(busy)!!.latestRunId, movable = false, stoppable = true))
            press("Force stop")
            until("it stopped") { navigator.toasts.any { it.first == "Stopped" } }
            until("the run over") { row(busy)?.status != "running" }
        }

        // A replay computer may have no code-host account. Never ask an arbitrary user's
        // computer about a hard-coded repository. The offline case runs in OneHomeTest.
        val pullUrl = System.getenv("VITA_TEST_PULL_REQUEST")
        if (pullUrl == null) report += "skip    H-99 needs a signed-in test repository (VITA_TEST_PULL_REQUEST)"
        else part("the state of a branch's pull request (H-99)") {
            val pull = requireNotNull(dev.mako.vita.protocol.review.parsePullLink(pullUrl))
            val link = dev.mako.vita.protocol.PullRequestLink(other ?: project, pull.repository, pull.number, pullUrl, host = pull.host)
            store.pullStates.want(phone.id, link)
            val state = wait("an answer", 20) { store.pullStates.known.value[PullStates.key(phone.id, link)] }
            assertTrue(state in setOf("open", "draft", "merged", "closed"))
            report += "        state: $state"
        }

        part("options for another computer (H-140, H-166)") {
            report += "        options: ${call("threadHandoff.options", buildJsonObject { put("threadId", a) })}, guests: ${actions.machine(phone.id)?.mayShare}, linked: ${actions.machine(phone.id)?.mayMove}"
        }

        part("looking into an issue (H-207)") {
            actions.triage()
            val route = wait("a draft", 60) { navigator.opened.filterIsInstance<Route.NewThread>().lastOrNull() ?: navigator.toasts.find { it.second == "Copy" }?.let { throw AssertionError(it.first) } }
            report += "        triage: ${route.projectId} known=${phone.shell.value.projects[route.projectId]}"
            assertTrue("a draft without a project", phone.shell.value.projects[route.projectId]?.isScratch == true)
            report += "        prompt: ${route.toString().take(300)}"
        }
    }

    private fun handle(id: String) = wait("the handle of $id") { nodes().find { it.words() == "Move ${row(id)!!.title}" } }

    private fun drag(id: String, to: String, past: Float, held: () -> Unit) {
        val target = handle(to)
        dragTo(id, target.positionInRoot.y + target.size.height * (0.5f + past), held)
    }

    /** A finger on a card's handle, moved step by step, and lifted after [held]. */
    private fun dragTo(id: String, y: Float, held: () -> Unit) {
        val from = handle(id)
        val x = from.positionInRoot.x + from.size.width / 2f
        val start = from.positionInRoot.y + from.size.height / 2f
        val compose = owners().last() as View
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, at: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, at, 0).let { compose.dispatchTouchEvent(it); it.recycle(); pump() }
        send(MotionEvent.ACTION_DOWN, start)
        val trace = mutableListOf<Float>()
        repeat(24) {
            send(MotionEvent.ACTION_MOVE, start + (y - start) * (it + 1) / 24f)
            nodes().lastOrNull { n -> n.words() == "Move ${row(id)!!.title}" }?.let { trace += it.positionInRoot.y }
        }
        val step = abs(y - start) / 24f
        val jump = trace.zipWithNext { one, two -> abs(two - one) }.max()
        report += "        drag: a finger's step is $step px, the card's longest $jump px"
        assertTrue("the card jumped $jump px at once: $trace", jump < step * 2 + 24)
        rest(10)
        try {
            held()
        } finally {
            send(MotionEvent.ACTION_UP, y)
        }
        // From the finger into its place, and never across the sheet.
        val path = List(40) { pump(); nodes().lastOrNull { n -> n.words() == "Move ${row(id)!!.title}" }?.positionInRoot?.y ?: y }
        val far = path.maxOf { abs(it + from.size.height / 2f - y) }
        report += "        let go: at most $far px from the finger, then at ${path.last()}"
        assertTrue("the card flew $far px away", far < 420f)
    }
}
