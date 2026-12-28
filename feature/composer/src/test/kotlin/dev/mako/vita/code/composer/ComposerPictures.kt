package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.PicturesOnRequest
import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.data.ThreadMove
import dev.mako.vita.code.ui.Route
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
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws the composer's screens into VITA_PICTURES, to look at them without a phone. */
@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposerPictures {
    @Before
    fun locale() {
        // "+en-rXA" shows every translatable word accented and about 40% longer.
        System.getenv("VITA_LOCALE")?.let { RuntimeEnvironment.setQualifiers(it) }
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
            SavedEnvironment(id, label), Stage.http, Stage.http, SoftwareDpopKey.generate(), ClientIdentity("Pictures", "1", false), graph.connect, online, part("cache"), graph.scope, saved,
        ) as EnvironmentConnection
        made.set("_link", link)
        made.set("_config", config)
        made.set("_descriptor", EnvironmentDescriptor(id, label))
        val projects = listOf(ProjectShell("p", "demo-shop", workspaceRoot = "/Users/sam/Projects/acme/demo-shop", createdAt = 1), ProjectShell("q", "website", workspaceRoot = "/Users/sam/website", createdAt = 1))
        val thread = ThreadShell("t", "p", "Move payment form to the new API", ModelSelection("claude", "opus"), createdAt = 1, updatedAt = 1)
        made.set("_shell", Shell(1, projects.associateBy { it.id }, mapOf("t" to thread), live = true))
        return made
    }

    private fun item(type: String, fields: String = "") = WireJson.decodeFromJsonElement(TurnItem.serializer(), json("""{"id":"i","type":"$type","threadId":"t","ordinal":1,"status":"running","updatedAt":"2026-01-01T00:00:00Z","requestId":"r"$fields}"""))

    @Test
    fun pictures() = capture("", "")

    @Test
    fun largeText() = capture("light,2", "-light-large")

    private fun capture(look: String, suffix: String) {
        val stage = Stage(look = look)
        try {
            drawPictures(stage, suffix)
        } finally {
            stage.end()
        }
    }

    private fun drawPictures(stage: Stage, suffix: String) {
        val graph = stage.graph
        stage.until("saved computers loaded") { graph.environments.connections.value != null }
        val studio = machine(graph, "a", "Studio Mac")
        val laptop = machine(graph, "b", "Laptop", Link.Connecting)
        @Suppress("UNCHECKED_CAST")
        val connections = graph.environments.javaClass.getDeclaredField("_connections")
            .apply { isAccessible = true }.get(graph.environments) as MutableStateFlow<List<EnvironmentConnection>?>
        connections.value = listOf(studio, laptop)

        fun shoot(name: String, content: @Composable () -> Unit) {
            stage.show(content)
            stage.turn(600)
            stage.shot(name + suffix, expectContent = true)
        }

        fun sheet(name: String, content: @Composable () -> Unit) {
            stage.sheet { content() }
            stage.turn(900)
            stage.shot(name + suffix, expectContent = true)
            stage.pressBack()
            check(!stage.sheets.open) { "The $name sheet is still open" }
        }

        fun cards(name: String, content: @Composable () -> Unit) = shoot(name) {
            Box(Modifier.fillMaxSize().padding(vertical = 24.dp), contentAlignment = Alignment.BottomCenter) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
            }
        }

        shoot("new-task") { NewThreadScreen(Route.NewThread("a", "p")) }
        shoot("not-started") {
            remember {
                val draft = graph.drafts.open("task:refused")
                draft.setText("Move the payment form to the new API")
                draft.notes = listOf(DraftNote(DraftNote.Kind.PromptFromLink), DraftNote(DraftNote.Kind.WorktreeChanged))
            }
            NewThreadScreen(Route.NewThread("a", "p", draftId = "task:refused"))
        }
        shoot("clone") { AddProjectScreen(Route.AddProject("a", "https://github.com/acme/shop", prompt = "Fix it")) }
        shoot("clone-move") { AddProjectScreen(Route.AddProject("a", "https://github.com/acme/shop", move = ThreadMove("b", "t", "Move payment form to the new API"))) }
        shoot("add-project") { AddProjectScreen(Route.AddProject("a")) }
        // Each sheet opens over the same empty background. Back must close it before the next.
        stage.show { }
        sheet("projects") { ProjectSheet(listOf(studio, laptop), "a", "p", { _, _ -> }, {}, {}) }
        sheet("machines") { MachineSheet(listOf(studio, laptop), "a", null) {} }
        sheet("git") { GitSheet(GitTarget(studio, "/Users/sam/Projects/acme/demo-shop", "t", "p")) {} }
        sheet("usage") { UsageSheet(studio, dev.mako.vita.protocol.ModelCatalog.of(config, null, null).provider("claude")) }
        sheet("context") { ContextSheet(ContextWindow(140_000, 200_000), true, {}) {} }
        sheet("secret") { SecretSheet(studio, "t", graph.drafts.scratch(), null) {} }
        sheet("audio") { AudioHintSheet({}, {}, {}) }
        sheet("queue") {
            val control = ThreadControl(queue = listOf(1L, 2L).map { QueuedMessage(Run("r$it", it, "queued", requestedAt = 1), null, "Then update the tests and run them once more", true) }, held = true, canResume = true)
            QueueSheet(studio, "t", control, emptyMap(), true, null, {}, {}) {}
        }
        cards("approval") {
            val answering = Answering(rememberCoroutineScope(), studio.saved.label)
            ApprovalCard(item("approval_request", ""","requestKind":"command","prompt":"rm -rf build && ./gradlew assemble","reason":"The old output is in the way","options":[]"""), null, 3, true, answering) {}
        }
        cards("requests") {
            val answering = Answering(rememberCoroutineScope(), studio.saved.label)
            SecretCard(studio, item("secret_request", ""","delivery":"file""""), true, answering)
            LimitCard(UsageLimit("r", "2030-03-03T13:00:00Z", false, false), "Claude", true, answering, {}, {}) {}
        }
        cards("link") { LinkCard(studio, item("link_request"), true, Answering(rememberCoroutineScope(), "Studio Mac")) }
        cards("status") {
            StatusLine("Laptop", null)
            val facts = ThreadFacts(control = ThreadControl(stop = ThreadControl.Stop.Unresponsive, held = true, queue = listOf(QueuedMessage(Run("r", 1, "queued", requestedAt = 1), null, "Then", true))), compactTokens = 240_000)
            StatusLines(facts, graph.drafts.scratch(), false, null, dev.mako.vita.protocol.ComposerWords.current.signedOut("Claude"), null, null, false, true, 2 to false, "Studio Mac", Feedback("fb_12", null), {}, {}, {}, {}, {}, {}, {}, {})
        }
        stage.readCard()
        val summary = Language.resources.getString(R.string.composer_summary)
        check(stage.whole(summary)) { "The last status control never came fully into view" }
        stage.shot("status-end$suffix", expectContent = true)
    }
}
