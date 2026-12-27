package dev.mako.vita.code.composer

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.data.ThreadMove
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.ContextWindow
import dev.mako.vita.protocol.EnvironmentDescriptor
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.QueuedMessage
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.ThreadControl
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws the composer's screens into VITA_PICTURES, to look at them without a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposerPictures {
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    @Before
    fun wanted() {
        assumeTrue(folder != null)
        // "+en-rXA" shows every translatable word accented and about 40% longer.
        System.getenv("VITA_LOCALE")?.let { RuntimeEnvironment.setQualifiers(it) }
    }

    private class Stub(val sheets: SheetStack) : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private fun json(text: String) = WireJson.parseToJsonElement(text).obj()!!

    private val config = dev.mako.vita.protocol.ServerConfig.of(json(
        """{"newProjectsRoot":"/Users/sam/Projects","scratchWorkspaceRoot":"/scratch","settings":{},"managedPolicy":{"organization":"Acme","limits":{"maxRuntimeMode":"auto"}},
        "providers":[{"instanceId":"claude","driver":"claudeAgent","enabled":true,"installed":true,"auth":{"status":"authenticated"},"updateRequiredModels":[{"slug":"next","name":"Opus Next"}],
          "models":[{"slug":"opus","name":"Opus","isDefault":true},{"slug":"sonnet","name":"Sonnet"},{"slug":"old","name":"Older one","isLegacy":true}],
          "usageLimits":{"windows":[{"id":"five_hour","label":"Session","usedPercent":62,"resetsAt":"2030-03-03T13:00:00Z"},{"id":"seven_day","label":"Weekly","usedPercent":97,"resetsAt":"2030-03-05T13:00:00Z"}],"resetCredits":{"availableCount":2,"nextExpiresAt":"2030-04-01T00:00:00Z"}}},
         {"instanceId":"codex","driver":"codex","enabled":true,"installed":true,"auth":{"status":"authenticated","subscriptionSharing":true,"email":"sam@example.com"},"models":[{"slug":"gpt","name":"GPT"}]},
         {"instanceId":"off","driver":"grok","enabled":false,"installed":true,"models":[]}]}""",
    ))

    private fun <T> EnvironmentConnection.set(field: String, value: T) {
        @Suppress("UNCHECKED_CAST")
        (EnvironmentConnection::class.java.getDeclaredField(field).apply { isAccessible = true }.get(this) as MutableStateFlow<T>).value = value
    }

    private fun machine(graph: Graph, id: String, label: String, link: Link = Link.Online): EnvironmentConnection {
        fun part(name: String) = graph.environments.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(graph.environments)
        val make = EnvironmentConnection::class.java.declaredConstructors.first { it.parameterCount == 10 }.apply { isAccessible = true }
        val online: () -> Boolean = { true }
        val saved: () -> Unit = {}
        // Never started, so it only shows what is put into it here.
        val made = make.newInstance(
            SavedEnvironment(id, label), OkHttpClient(), OkHttpClient(), SoftwareDpopKey.generate(), ClientIdentity("Pictures", "1", false), graph.connect, online, part("cache"), graph.scope, saved,
        ) as EnvironmentConnection
        made.set("_link", link)
        made.set("_config", config)
        made.set("_descriptor", EnvironmentDescriptor(id, label))
        val projects = listOf(ProjectShell("p", "demo-shop", workspaceRoot = "/Users/sam/Projects/acme/demo-shop", createdAt = 1), ProjectShell("q", "website", workspaceRoot = "/Users/sam/website", createdAt = 1))
        val thread = ThreadShell("t", "p", "Move payment form to the new API", ModelSelection("claude", "opus"), createdAt = 1, updatedAt = 1)
        made.set("_shell", Shell(1, projects.associateBy { it.id }, mapOf("t" to thread), live = true))
        return made
    }

    private class Scene(val graph: Graph, val sheets: SheetStack, val studio: EnvironmentConnection, val laptop: EnvironmentConnection)

    private fun shoot(name: String, content: @Composable (Scene) -> Unit) {
        for ((suffix, dark, font) in listOf(Triple("", true, 1f), Triple("-light-large", false, 2f))) shoot(name + suffix, dark, font, content)
    }

    private fun shoot(name: String, dark: Boolean, font: Float, content: @Composable (Scene) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val graph = Graph(activity, CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }))
        Language.start(activity, graph.prefs)
        Thread.sleep(200)
        val scene = Scene(graph, SheetStack(), machine(graph, "a", "Studio Mac"), machine(graph, "b", "Laptop", Link.Connecting))
        @Suppress("UNCHECKED_CAST")
        (graph.environments.javaClass.getDeclaredField("_connections").apply { isAccessible = true }.get(graph.environments) as MutableStateFlow<List<EnvironmentConnection>?>).value = listOf(scene.studio, scene.laptop)
        activity.actionBar?.hide()
        activity.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides Stub(scene.sheets), LocalDensity provides Density(density.density, font)) {
                VitaTheme(dark) {
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                        val pages = dev.mako.vita.code.ui.motion.rememberStage<Unit>()
                        dev.mako.vita.code.ui.dock.DockHost(pages) { dev.mako.vita.code.ui.motion.StageHost(pages, root = { content(scene) }) { } }
                        SheetHost(scene.sheets)
                    }
                }
            }
        }
        repeat(90) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            Thread.sleep(8)
        }
        val root = activity.window.decorView
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(picture))
        folder!!.mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        controller.pause().stop().destroy()
    }

    /** A sheet over an empty screen. */
    private fun sheet(name: String, content: @Composable (Scene) -> Unit) = shoot(name) { scene -> remember { scene.sheets.show { content(scene) } } }

    private fun cards(name: String, content: @Composable (Scene) -> Unit) = shoot(name) { scene ->
        Box(Modifier.fillMaxSize().padding(vertical = 24.dp), contentAlignment = Alignment.BottomCenter) { Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { content(scene) } }
    }

    private fun item(type: String, fields: String = "") = WireJson.decodeFromJsonElement(TurnItem.serializer(), json("""{"id":"i","type":"$type","threadId":"t","ordinal":1,"status":"running","updatedAt":"2026-01-01T00:00:00Z","requestId":"r"$fields}"""))

    @Test
    fun pictures() {
        shoot("new-task") { NewThreadScreen(Route.NewThread("a", "p")) }
        shoot("not-started") { scene ->
            remember {
                val draft = scene.graph.drafts.open("task:refused")
                draft.setText("Move the payment form to the new API")
                draft.notes = listOf(DraftNote(DraftNote.Kind.PromptFromLink), DraftNote(DraftNote.Kind.WorktreeChanged))
            }
            NewThreadScreen(Route.NewThread("a", "p", draftId = "task:refused"))
        }
        shoot("clone") { AddProjectScreen(Route.AddProject("a", "https://github.com/acme/shop", prompt = "Fix it")) }
        shoot("clone-move") { AddProjectScreen(Route.AddProject("a", "https://github.com/acme/shop", move = ThreadMove("b", "t", "Move payment form to the new API"))) }
        shoot("add-project") { AddProjectScreen(Route.AddProject("a")) }
        sheet("projects") { ProjectSheet(listOf(it.studio, it.laptop), "a", "p", { _, _ -> }, {}, {}) }
        sheet("machines") { MachineSheet(listOf(it.studio, it.laptop), "a", null) {} }
        sheet("git") { GitSheet(GitTarget(it.studio, "/Users/sam/Projects/acme/demo-shop", "t", "p")) {} }
        sheet("usage") { scene -> UsageSheet(scene.studio, dev.mako.vita.protocol.ModelCatalog.of(config, null, null).provider("claude")) }
        sheet("context") { ContextSheet(ContextWindow(140_000, 200_000), true, {}) {} }
        sheet("secret") { SecretSheet(it.studio, "t", it.graph.drafts.scratch(), null) {} }
        sheet("audio") { AudioHintSheet({}, {}, {}) }
        sheet("queue") { scene ->
            val control = ThreadControl(queue = listOf(1L, 2L).map { QueuedMessage(Run("r$it", it, "queued", requestedAt = 1), null, "Then update the tests and run them once more", true) }, held = true, canResume = true)
            CompositionLocalProvider(dev.mako.vita.code.ui.menu.LocalMenus provides remember { dev.mako.vita.code.ui.menu.Menus() }) { QueueSheet(scene.studio, "t", control, emptyMap(), true, null, {}, {}) {} }
        }
        cards("approval") { scene ->
            val answering = Answering(rememberCoroutineScope(), scene.studio.saved.label)
            ApprovalCard(item("approval_request", ""","requestKind":"command","prompt":"rm -rf build && ./gradlew assemble","reason":"The old output is in the way","options":[]"""), null, 3, true, answering) {}
        }
        cards("requests") { scene ->
            val answering = Answering(rememberCoroutineScope(), scene.studio.saved.label)
            SecretCard(scene.studio, item("secret_request", ""","delivery":"file""""), true, answering)
            LimitCard(UsageLimit("r", "2030-03-03T13:00:00Z", false, false), "Claude", true, answering, {}, {}) {}
        }
        cards("link") { scene -> LinkCard(scene.studio, item("link_request"), true, Answering(rememberCoroutineScope(), "Studio Mac")) }
        cards("status") {
            StatusLine("Laptop", null)
            val facts = ThreadFacts(control = ThreadControl(stop = ThreadControl.Stop.Unresponsive, held = true, queue = listOf(QueuedMessage(Run("r", 1, "queued", requestedAt = 1), null, "Then", true))), compactTokens = 240_000)
            StatusLines(facts, it.graph.drafts.scratch(), false, null, dev.mako.vita.protocol.ComposerWords.current.signedOut("Claude"), null, null, false, true, 2 to false, "Studio Mac", Feedback("fb_12", null), {}, {}, {}, {}, {}, {}, {}, {})
        }
    }
}
