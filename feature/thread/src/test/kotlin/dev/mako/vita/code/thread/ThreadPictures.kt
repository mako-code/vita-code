package dev.mako.vita.code.thread

import dev.mako.vita.code.thread.Script.Companion.Folder
import dev.mako.vita.code.thread.Script.Companion.question
import dev.mako.vita.protocol.BackgroundTask
import dev.mako.vita.protocol.Checkpoint
import dev.mako.vita.protocol.CheckpointFile
import dev.mako.vita.protocol.FileChange
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PlanStep
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.Subagent
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TimelineRow
import dev.mako.vita.protocol.TurnItem
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Writes a conversation turn by turn, as the wire would tell it. */
internal class Script(private val began: Long = System.currentTimeMillis() - 600_000) {
    private var at = began
    private var ordinal = 0L
    private val items = ArrayList<TurnItem>()
    private val runs = ArrayList<Run>()
    private val checkpoints = ArrayList<Checkpoint>()
    val agents = ArrayList<Subagent>()
    private var run = ""

    private fun add(item: TurnItem) = item.also { items += it }
    private fun item(type: String, status: String, ms: Long) = TurnItem("i${++ordinal}", type, "t", run, ordinal = ordinal, status = status, startedAt = at, updatedAt = at + ms, completedAt = (at + ms).takeIf { status != "running" }).also { at += ms }

    fun turn(prompt: String?) {
        run = "r${runs.size + 1}"
        runs += Run(run, runs.size + 1L, "running", requestedAt = at, startedAt = at, providerInstanceId = "claude")
        if (prompt != null) add(item("user_message", "completed", 10).let { it.copy(messageId = "m${it.id}", text = prompt, createdBy = "user", inputIntent = "turn_start") })
    }

    fun done(files: List<CheckpointFile> = emptyList(), status: String = "completed") {
        runs[runs.lastIndex] = runs.last().copy(status = status, completedAt = at)
        if (files.isNotEmpty()) checkpoints += Checkpoint("c$run", "s", run, status = "ready", files = files, capturedAt = at)
    }

    fun say(text: String, streaming: Boolean = false, sizes: Map<String, MediaSize>? = null) = add(item("assistant_message", if (streaming) "running" else "completed", 1_500).let { it.copy(messageId = "m${it.id}", text = text, streaming = streaming, mediaSizes = sizes) })
    fun ran(command: String, about: String? = null, ms: Long = 9_000, status: String = "completed", exit: Int? = 0) =
        add(item("command_execution", status, ms).copy(input = JsonPrimitive(command), description = about, exitCode = exit.takeIf { status != "running" }))
    fun read(path: String, status: String = "completed") = add(item("dynamic_tool", status, 1_200).copy(toolName = "Read", input = buildJsonObject { put("file_path", path) }))
    fun looked(path: String, width: Int, height: Int) = add(item("dynamic_tool", "completed", 1_200).copy(toolName = "Read", viewedImagePath = path, viewedImageDimensions = MediaSize(width, height), outputOmitted = true))
    fun later(ms: Long) { at += ms }
    fun edited(path: String, diff: String, added: Int, removed: Int, status: String = "completed") =
        add(item("file_change", status, 2_000).copy(fileName = path, additions = added, deletions = removed, diffStr = diff, changes = listOf(FileChange("edit", path))))
    fun told(words: String, kind: String = "subagent", outcome: String = "completed", child: String? = null) = add(item("notification", "completed", 5).copy(summary = words, outcome = outcome, source = buildJsonObject { put("kind", kind); if (child != null) put("childThreadId", child) }))
    fun agent(title: String, progress: String?, status: String = "running", result: String? = null) {
        val id = "a${agents.size + 1}"
        agents += Subagent(id, status, title = title, progress = progress, result = result, runId = run, startedAt = at, completedAt = at.takeIf { status != "running" }, threadId = "t", childThreadId = "child$id")
        add(item("subagent", status, 20).copy(title = title, subagentId = id, progress = progress, result = result, childThreadId = "child$id", origin = "provider_native"))
    }
    fun summedUp(before: Long, after: Long, status: String = "completed") = add(item("compaction", status, 900).copy(beforeTokenCount = before, afterTokenCount = after))
    fun plan(vararg steps: Pair<String, String>) = add(item("todo_list", "running", 5).copy(steps = steps.mapIndexed { at, (text, status) -> PlanStep("p$at", text, status) }))

    fun state() = ThreadState(
        providerSessions = listOf(buildJsonObject { put("providerInstanceId", "claude"); put("driver", "claudeAgent"); put("status", "running") }),
        providerTurns = listOf(buildJsonObject { put("tokenUsage", buildJsonObject { put("usedTokens", 76_000); put("maxTokens", 200_000) }) }),
        sequence = 1, thread = JsonObject(mapOf("id" to JsonPrimitive("t"))), runs = runs.toList(), subagents = agents.toList(), items = items.toList(), checkpoints = checkpoints.toList(), live = true,
        rows = items.mapIndexed { at, item -> TimelineRow(at.toLong(), "local", "t", item.id, item) },
        messages = items.filter { it.type == "user_message" || it.type == "assistant_message" }.map { Message(it.messageId!!, if (it.type == "user_message") "user" else "assistant", it.text.orEmpty(), it.runId, createdAt = it.startedAt!!, updatedAt = it.updatedAt) },
    )

    companion object {
        const val Folder = "/Users/me/Dev/pocket"

        fun shell(tasks: List<BackgroundTask> = emptyList()) = Shell(
            1, mapOf("p" to ProjectShell("p", "Pocket", workspaceRoot = Folder, createdAt = 1)),
            mapOf("t" to ThreadShell("t", "p", "Smooth chats list", ModelSelection("claude", "claude-opus-5-6"), branch = "smooth-list", pendingBackgroundTasks = tasks, createdAt = 1)), live = true,
        )

        const val Diff = "diff --git a/home/ThreadList.kt b/home/ThreadList.kt\n--- a/home/ThreadList.kt\n+++ b/home/ThreadList.kt\n@@ -1,4 +1,4 @@\n fun ThreadList(store: ThreadStore) {\n-    val rows = threads.map(::toRow)\n+    val rows by store.rows.collectAsState()\n     LazyColumn(state = list) {\n"

        fun question(script: Script) = with(script) {
            turn("The chats list stutters when I scroll fast. Find out why and make it smooth. No new libraries.")
            say("Every new message rebuilds the whole list, so a fast fling fights with the work behind it. I'm moving that off the main thread and giving each row its own state.")
        }

        fun working() = Script().apply {
            question(this)
            repeat(3) { read("$Folder/home/File$it.kt") }
            ran("rg -n toRow home", "Find where rows are made")
            ran("tools/measure.sh pixel", "Measure scrolling on the Pixel", 41_000)
            ran("./gradlew :home:compileDebugKotlin", "Compile the home screen", 0, "running")
            read("$Folder/shots/before.png", "running")
            edited("$Folder/home/ThreadList.kt", Diff, 1, 1, "running")
        }

        fun finished(quiet: Boolean = true) = Script().apply {
            question(this)
            ran("rg -n toRow home", "Find where rows are made")
            edited("$Folder/home/ThreadList.kt", Diff, 182, 40)
            ran("./gradlew test", "Run the tests", 41_000, exit = 1, status = "failed")
            say("## The list holds 120 Hz now\n\nA fast fling used to drop 14% of its frames. After the change it drops none, measured over 1,900 frames on your Pixel.\n\n- Rows are prepared off the main thread in `ThreadStore`.\n- Each row keeps its own state, so one new message redraws one row.\n- All 212 tests pass.\n\n## One thing to decide\n\nAvatars still load while you fling. I can wait until the list slows down, which looks calmer but shows them a moment later.")
            done(listOf(CheckpointFile("home/ThreadList.kt", additions = 150, deletions = 30), CheckpointFile("home/ThreadStore.kt", additions = 30, deletions = 10), CheckpointFile("home/ThreadListTest.kt", additions = 2)))
            if (quiet) {
                for (name in listOf("Menus and rows", "The one bar", "Strands")) {
                    told("Background activity updated", "background")
                    turn(null)
                    told("Subagent $name finished")
                    done()
                }
                turn(null)
                ran("git status --short", "Check what changed", 1)
                done()
            }
        }
    }
}

/** Draws the conversation into VITA_PICTURES, to look at it without a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThreadPictures {
    private fun picture() = File.createTempFile("look", ".png").apply {
        val image = android.graphics.Bitmap.createBitmap(900, 600, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(image).drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 900f, 600f, 0xFF1E6E8C.toInt(), 0xFF3C8D7E.toInt(), android.graphics.Shader.TileMode.CLAMP) })
        outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        deleteOnExit()
    }

    private fun ThreadStage.shoot(name: String, script: Script, tasks: List<BackgroundTask> = emptyList(), then: ThreadStage.() -> Unit = {}) {
        show(Script.shell(tasks), script.state())
        // The first conversation of a process takes longer to work out.
        repeat(80) { if (words().size < 14) turn(100) }
        shot("thread-$name")
        println("$name: ${words()}")
        then()
    }

    @Test fun pictures() {
        assumeTrue(System.getenv("VITA_PICTURES")?.let(::File) != null)
        System.getenv("VITA_LOOK")?.let { RuntimeEnvironment.setQualifiers(it) }
        val tail = System.getenv("VITA_TAIL").orEmpty()
        val stage = ThreadStage("light" !in tail, if ("large" in tail) 2f else 1f)
        try {
            stage.all(tail)
        } finally {
            stage.end()
        }
    }

    private fun ThreadStage.all(tail: String) {
        shoot("working$tail", Script.working())
        val look = Script().apply {
            question(this)
            ran("tools/measure.sh pixel", "Measure scrolling on the Pixel", 41_000)
            read("$Folder/shots/before.png", "running")
        }
        shoot("looking$tail", look) {
            mint("$Folder/shots/before.png", picture())
            state(look.apply { ran("true", "Compare both", 0, "running"); }.state())
            state(look.apply { read("$Folder/shots/before.png", "running") }.state())
            turn(1_500)
            shot("thread-looked$tail")
        }
        shoot("finished$tail", Script.finished()) {
            tap(say(R.string.thread_more_about_this_answer))
            shot("thread-answer-menu$tail")
            goBack()
            scroll(-900f)
            shot("thread-reading$tail")
            repeat(3) { scroll(-900f) }
            tap("The chats list stutters when I scroll fast. Find out why and make it smooth. No new libraries.", long = true)
            shot("thread-message-menu$tail")
            goBack()
        }
        val busy = Script.working().apply {
            plan("Find what rebuilds the list" to "completed", "Give each row its own state" to "running", "Measure it on the Pixel" to "pending")
            agent("Menus and rows", "/bin/zsh -lc 'cd /Users/me/Dev/pocket && ./gradlew :home:testDebugUnitTest --tests RowsTest'")
            agent("The one bar", "Reading /Users/me/Dev/pocket/core/src/main/kotlin/dev/mako/core/ui/dock/Dock.kt")
            agent("Strands", "Drawing the mesh in one call")
        }
        shoot("busy$tail", busy, listOf(BackgroundTask("b", command = "tools/measure.sh pixel --every 5", description = "Measure scrolling"))) {
            tap(dev.mako.vita.protocol.waitingOnSubagentsLabel(3))
            turn(600)
            shot("thread-now$tail")
            println("now: ${words()}")
            goBack()
            tap("Smooth chats list")
            shot("thread-menu$tail")
            println("menu: ${words()}")
        }
    }
}
