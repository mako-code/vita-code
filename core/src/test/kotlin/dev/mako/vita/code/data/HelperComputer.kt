package dev.mako.vita.code.data

import dev.mako.vita.code.testing.Subscriptions
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.HelperThreads
import dev.mako.vita.protocol.OrchestrationProtocolVersion
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.EnvironmentApi
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * A computer whose agents write what a test tells them to. It follows the server's own rules for
 * launching, forking, stopping, snoozing, archiving and deleting, and remembers everything, so a test can ask what a
 * helper thread did and whether one was left behind.
 */
internal class HelperComputer(val id: String = "mac", label: String = "Studio Mac", scopes: List<Scope> = Scope.entries, sideChats: Boolean = true, /** Whether it can write a text without a thread. */ private val textModel: Boolean = false) : AutoCloseable {
    class Call(val method: String, val payload: JsonObject, val at: Long)

    /** A thread as the server keeps it. */
    inner class Row(val id: String, val projectId: String, title: String, @Volatile var runtimeMode: String, val launch: JsonObject?) {
        val createdAt = System.currentTimeMillis()
        @Volatile var deleted = false
        @Volatile var sideChat = false
        @Volatile var title = title
        @Volatile var archived = false
        @Volatile var snoozed = false
        @Volatile var touched = System.currentTimeMillis()
        val tags = CopyOnWriteArrayList<String>()
        val turns = CopyOnWriteArrayList<Turn>()

        /** Tasks this thread gave to others. While one runs, the thread can't be archived. */
        val tasks = CopyOnWriteArrayList<String>()

        /** Threads it started that stand on their own. */
        val made = CopyOnWriteArrayList<String>()
        @Volatile var parent: String? = null
        val running: Boolean get() = turns.lastOrNull()?.active == true
        val prompts: List<String> get() = turns.map { it.prompt }

        internal fun shell() = JsonObject(buildMap {
            val last = turns.lastOrNull()
            put("id", JsonPrimitive(id)); put("projectId", JsonPrimitive(projectId)); put("title", JsonPrimitive(title))
            put("modelSelection", launch?.get("modelSelection") ?: json("""{"instanceId":"claudeAgent","model":"claude-opus-5-6"}"""))
            put("runtimeMode", JsonPrimitive(runtimeMode)); put("interactionMode", JsonPrimitive("default"))
            put("createdAt", iso(createdAt)); put("updatedAt", iso(touched))
            put("tags", JsonArray(tags.map(::JsonPrimitive)))
            parent?.let { put("lineage", json("""{"parentThreadId":"$it","rootThreadId":"$it",${if (sideChat) """"relationshipToParent":"fork","sideChat":true""" else """"relationshipToParent":"subagent""""}}""")) }
            if (deleted) put("deletedAt", iso(touched))
            if (snoozed) put("snoozedUntil", iso(touched + 86_400_000))
            if (last != null) {
                put("latestRunId", JsonPrimitive(last.runId)); put("status", JsonPrimitive(last.status))
                put("latestRunStartedAt", iso(last.at)); put("latestRunRequestedAt", iso(last.at))
                if (last.active) put("activeRunId", JsonPrimitive(last.runId)) else put("latestRunCompletedAt", iso(touched))
                last.request?.let { put("pendingRuntimeRequest", json("""{"id":"$it","kind":"command","createdAt":"${Instant.ofEpochMilli(touched)}"}""")) }
            }
        })

        internal fun projection() = JsonObject(mapOf(
            "thread" to shell(),
            "providerTurns" to JsonArray(turns.mapNotNull { it.usage }),
            "runs" to JsonArray(turns.mapIndexed { index, turn -> turn.run(index + 1) }),
            "messages" to JsonArray(turns.map { it.messages() }.flatten()),
            "turnItems" to JsonArray(turns.flatMap { it.items() }),
            "runtimeRequests" to JsonArray(turns.mapNotNull { turn -> turn.request?.let { json("""{"id":"$it","threadId":"$id","runId":"${turn.runId}","kind":"command","status":"pending","createdAt":"${Instant.ofEpochMilli(turn.at)}"}""") } }),
        ))
    }

    /** One answer of an agent, told by the test. */
    inner class Turn(val row: Row, val prompt: String, /** How long it has been going on already. */ ageMs: Long = 0) {
        val runId = "run-${numbers.incrementAndGet()}"
        @Volatile var usage: JsonObject? = null
        val at = System.currentTimeMillis() - ageMs
        @Volatile var status = "running"
        @Volatile internal var request: String? = null
        private val said = CopyOnWriteArrayList<String>()
        private val steps = CopyOnWriteArrayList<JsonObject>()
        val active: Boolean get() = status in setOf("preparing", "starting", "running", "waiting")

        /** What the agent did on the computer. A helper must never get this far. */
        fun acts(what: String) = deeds.add("${row.title}: $what")

        /** Adds to the answer, the way it streams in. */
        fun say(text: String) = change { if (said.isEmpty()) said += text else said[said.lastIndex] += text }

        /** Begins a new message, as an agent does between two steps. */
        fun next(text: String) = change { said += text }

        fun end(status: String = "completed") = change { this.status = status; request = null }
        fun answer(text: String) { say(text); end() }

        /** Uses a tool that nobody was asked about, as T3's own tools are used. */
        fun tool(name: String, input: String = "{}") = step("dynamic_tool", """"toolName":"$name","input":$input""", "running")

        /** Wants to run a command and waits to be allowed to. */
        fun asks(command: String) {
            step("command_execution", """"input":${JsonPrimitive(command)}""", "waiting")
            change { request = "ask-$runId"; status = "waiting" }
        }

        /** Gives a task to a thread of its own. */
        fun delegates(): Row = launchRow("child-${numbers.incrementAndGet()}", row.projectId, "Look around", row.runtimeMode, null).also { child ->
            child.parent = row.id
            child.turns += Turn(child, "Look around")
            row.tasks += child.id
            step("subagent", """"title":"Look around","childThreadId":"${child.id}"""", "running")
            push(child)
        }

        /** Starts a thread that stands on its own, as T3's own tool does. Only this entry names it. */
        fun creates(title: String = "Merge everything"): Row = launchRow("made-${numbers.incrementAndGet()}", "shop", title, row.runtimeMode, null).also { made ->
            made.turns += Turn(made, title)
            row.made += made.id
            push(made)
            step("thread_created", """"title":"$title","targetThreadId":"${made.id}"""", "completed")
        }

        private fun step(type: String, more: String, status: String) = change {
            steps += json("""{"id":"$runId-step-${steps.size}","type":"$type","threadId":"${row.id}","runId":"$runId","ordinal":${numbers.incrementAndGet()},"status":"$status","startedAt":"${Instant.now()}","updatedAt":"${Instant.now()}",$more}""")
        }

        private fun change(what: () -> Unit) {
            synchronized(this@HelperComputer) {
                // The server drops what an agent still says after it was stopped.
                if (!active) return
                what()
                row.touched = System.currentTimeMillis()
            }
            push(row)
        }

        internal fun run(ordinal: Int) = JsonObject(buildMap {
            put("id", JsonPrimitive(runId)); put("ordinal", JsonPrimitive(ordinal)); put("status", JsonPrimitive(status)); put("userMessageId", JsonPrimitive("$runId-ask"))
            put("requestedAt", iso(at)); put("startedAt", iso(at))
            if (!active) put("completedAt", iso(row.touched))
        })

        internal fun items(): List<JsonObject> = listOf(
            json("""{"id":"$runId-user","type":"user_message","threadId":"${row.id}","runId":"$runId","ordinal":${ordinal(0)},"status":"completed","messageId":"$runId-ask","text":${JsonPrimitive(prompt)},"updatedAt":"${Instant.ofEpochMilli(at)}"}"""),
        ) + listOfNotNull(preparation()) + steps + said.mapIndexed { index, text ->
            json("""{"id":"$runId-said-$index","type":"assistant_message","threadId":"${row.id}","runId":"$runId","ordinal":${ordinal(2 + index)},"status":"${if (active) "running" else "completed"}","streaming":$active,"text":${JsonPrimitive(text)},"updatedAt":"${Instant.ofEpochMilli(row.touched)}"}""")
        }

        /** What T3 writes itself into the first turn of every launch, while it makes the folder ready. */
        private fun preparation(): JsonObject? {
            if (row.launch == null || row.sideChat || row.turns.firstOrNull() !== this) return null
            val ready = said.isNotEmpty() || steps.isNotEmpty() || !active
            val ended = if (ready) JsonPrimitive(Instant.ofEpochMilli(at).toString()).toString() else "null"
            return json("""{"id":"turn-item:provider:claudeAgent:native-item:workspace-preparation%3A$runId","type":"command_execution","threadId":"${row.id}","runId":"$runId","nodeId":"node-$runId","providerThreadId":"provider-${row.id}","providerTurnId":null,"nativeItemRef":null,"parentItemId":null,"ordinal":${ordinal(1)},"status":"${if (ready) "completed" else "running"}","title":"Preparing workspace","input":"Preparing workspace","startedAt":"${Instant.ofEpochMilli(at)}","completedAt":$ended,"updatedAt":"${Instant.ofEpochMilli(row.touched)}"}""")
        }

        internal fun messages(): List<JsonObject> = (listOf("ask" to prompt) + said.mapIndexed { index, text -> "said-$index" to text }).map { (name, text) ->
            json("""{"id":"$runId-$name","role":"${if (name == "ask") "user" else "assistant"}","runId":"$runId","text":${JsonPrimitive(text)},"streaming":${active && name != "ask"},"createdAt":"${Instant.ofEpochMilli(at)}","updatedAt":"${Instant.ofEpochMilli(row.touched)}"}""")
        }

        private val base = numbers.addAndGet(100) - 100
        private fun ordinal(index: Int) = base + index
    }

    /** What the server refuses a command with. */
    private class Refusal(message: String, val tag: String = "OrchestrationV2DispatchCommandError") : Exception(message)

    private val numbers = AtomicLong(1_000)
    private val sequence = AtomicLong(1)
    val rows = ConcurrentHashMap<String, Row>()
    val calls = CopyOnWriteArrayList<Call>()

    /** Everything an agent really did here. */
    val deeds = CopyOnWriteArrayList<String>()

    /** Plays the agent of each new turn, on a thread of its own. */
    @Volatile var agent: (Turn) -> Unit = { it.answer("Fine.") }

    /** Commands the computer does not get to carry out, by type and how often. */
    val refuse = ConcurrentHashMap<String, Int>()

    /** Commands this phone has no right to, by type. */
    val forbid: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** While true it can't say what became of a thread, which is not the same as not knowing it. */
    @Volatile var blind = false

    /** While true nobody gets through. */
    @Volatile var away = false
        set(value) {
            field = value
            if (value) hangUp()
        }

    /** What it writes without a thread. */
    val texts = dev.mako.vita.code.testing.TextRoute()

    @Volatile var config = json("""{"settings":{"defaultModelSelection":{"instanceId":"claudeAgent","model":"claude-opus-5-6"}${if (textModel) ""","textGenerationModelSelection":{"instanceId":"claudeAgent","model":"claude-haiku-5-5"}""" else ""}},"scratchWorkspaceRoot":"/Users/sam/.t3/scratch","providers":[{"instanceId":"claudeAgent","driver":"claudeAgent","displayName":"Claude","enabled":true,"installed":true,"auth":{"status":"authenticated"},"supportedRuntimeModes":["approval-required","auto-accept-edits","auto","full-access"],"models":[{"slug":"claude-opus-5-6","name":"Opus 5.6","isDefault":true},{"slug":"claude-haiku-5-5","name":"Haiku 5.5"}]}]}""")

    fun changeConfig(next: JsonObject) {
        config = next
        send("subscribeServerConfig", buildJsonObject { put("type", "snapshot"); put("config", next) })
    }

    /** Ends every connection there is, as a computer does that goes to sleep. */
    fun hangUp() {
        followers.clear()
        val open = sockets.toTypedArray()
        sockets.clear()
        open.forEach { it.close(1012, "gone") }
    }

    /** Called when a helper's first words have arrived and before they are carried out. */
    @Volatile var onLaunch: () -> Unit = {}

    /** Called when a side chat was made, before the app hears of it. */
    @Volatile var onFork: () -> Unit = {}

    private val rights = scopes.map { it.wire }
    private val sockets = ConcurrentHashMap.newKeySet<WebSocket>()
    private val followers = Subscriptions()
    private val descriptor = json("""{"environmentId":"$id","label":"$label","serverVersion":"1.0.0","orchestrationProtocolVersion":$OrchestrationProtocolVersion,"platform":{"os":"darwin","arch":"arm64"},"capabilities":{"threadStop":true,"threadTags":true${if (sideChats) ""","sideChats":true""" else ""}${if (textModel) ""","freshContext":true""" else ""}}}""")
    private val web = MockWebServer()

    // What a test asks

    /** Threads the app had something written in, by how the server first heard of them. Deleted ones too. */
    val helpers: List<Row> get() = rows.values.filter { it.launch != null && it.launch["title"].str() != HelperThreads.HomeTitle && it.projectId == Scratch }.sortedBy { it.turns.firstOrNull()?.at ?: it.createdAt }

    /** The threads its side chats hang on. */
    val homes: List<Row> get() = rows.values.filter { it.launch?.get("title").str() == HelperThreads.HomeTitle && !it.deleted }

    /** Titles of the app's own threads that T3's sidebar had in it at any time. */
    val shown: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Helper threads that still exist, homes a person would see, and what helpers started: their own tasks while they
     * lie around, and threads they made elsewhere while those run. A stopped one of those stays for the user to look at.
     */
    fun leftBehind(): List<String> {
        val tasks = helpers.flatMap { it.tasks }.mapNotNull(rows::get).filter { !it.deleted && (!it.archived || it.running) }
        val made = helpers.flatMap { it.made }.mapNotNull(rows::get).filter { !it.deleted && it.running }
        return (helpers.filter { !it.deleted } + homes.filter { !it.archived } + tasks + made).map { "${it.title} (${if (it.running) "running" else "not gone"})" }
    }

    /** How many follow a thread now, which keeps its agent loaded. */
    fun followed(threadId: String) = followers.count("orchestration.subscribeThread/$threadId")

    fun asked(method: String) = calls.filter { it.method == method }.map { it.payload }

    /**
     * A thread of the user's own. One whose turn began [ageMs] ago is past the first seconds in which no progress line is
     * written. How long those are is for ProgressLinesTest, which needs no time for it.
     */
    fun thread(id: String, title: String, ask: String = "Please fix the crash", reply: String? = "Done, the tests pass.", ageMs: Long = 0, more: (Row) -> Unit = {}): Row {
        val row = launchRow(id, "shop", title, "full-access", null)
        val turn = Turn(row, ask, ageMs)
        row.turns += turn
        if (reply != null) turn.answer(reply)
        more(row)
        push(row)
        return row
    }

    /** Somebody else, such as an agent with T3's tools, asks and is answered in a thread that is there already. */
    fun writeIn(id: String, ask: String, reply: String) {
        val row = rows.getValue(id)
        row.turns += Turn(row, ask).also { it.answer(reply) }
        push(row)
    }

    // The server

    private fun launchRow(id: String, project: String, title: String, mode: String, launch: JsonObject?, more: (Row) -> Unit = {}) = Row(id, project, title, mode, launch).also(more).also { rows[id] = it }

    private fun play(turn: Turn) = thread(isDaemon = true) { runCatching { agent(turn) }.onFailure { println("agent: $it") } }

    /** Nothing may happen between reading a thread and telling of it, or whoever comes just then never hears of the change. */
    private fun push(row: Row) = synchronized(followers) {
        if (row.launch != null && !row.sideChat && !row.archived && !row.deleted) shown += row.title
        val item = if (row.archived || row.deleted) buildJsonObject { put("kind", "thread.removed"); put("sequence", sequence.incrementAndGet()); put("threadId", row.id) }
        else buildJsonObject { put("kind", "thread.updated"); put("location", "active"); put("sequence", sequence.incrementAndGet()); put("thread", row.shell()) }
        send("orchestration.subscribeShell", item)
        send("orchestration.subscribeThread/${row.id}", snapshot(row))
    }

    private fun snapshot(row: Row) = buildJsonObject { put("kind", "snapshot"); put("snapshotSequence", sequence.incrementAndGet()); put("projection", row.projection()) }

    private fun send(stream: String, vararg items: JsonElement) =
        followers.listeners(stream).forEach { (socket, id) -> socket.chunk(id, *items) }

    private fun WebSocket.chunk(id: String, vararg items: JsonElement) =
        send(JsonObject(mapOf("_tag" to JsonPrimitive("Chunk"), "requestId" to JsonPrimitive(id), "values" to JsonArray(items.toList()))).toString())

    private fun WebSocket.exit(id: String, build: () -> JsonElement) {
        val exit = try {
            JsonObject(mapOf("_tag" to JsonPrimitive("Success"), "value" to build()))
        } catch (no: Refusal) {
            json("""{"_tag":"Failure","cause":[{"_tag":"Fail","error":{"_tag":"${no.tag}","message":${JsonPrimitive(no.message)}}}]}""")
        }
        send(JsonObject(mapOf("_tag" to JsonPrimitive("Exit"), "requestId" to JsonPrimitive(id), "exit" to exit)).toString())
    }

    private fun need(payload: JsonObject): Row = find(payload["threadId"].str()).also { if (it.deleted) throw Refusal("Thread ${it.id} is deleted.") }

    /** Deleted ones are still known, by their name alone. */
    private fun find(id: String?): Row = rows[id.orEmpty()] ?: throw Refusal("No orchestration projection exists for thread $id.")

    private fun below(row: Row, sideChats: Boolean): List<Row> = rows.values.filter { it.parent == row.id && !it.deleted && (it.sideChat || !sideChats) }.flatMap { listOf(it) + below(it, sideChats) }

    private fun archive(row: Row) {
        // Archiving detaches the agent's session, which ends the turn it was in.
        row.turns.lastOrNull()?.takeIf { it.active }?.end("cancelled")
        row.archived = true
        push(row)
    }

    private fun fork(payload: JsonObject) {
        val source = find(payload["sourceThreadId"].str())
        if (payload["sideChat"].bool() != true || payload["sourcePoint"].obj()?.get("type").str() != "latest_stable") throw Refusal("Only side chats are played here.")
        if (source.deleted) throw Refusal("Thread ${source.id} was deleted.")
        if (source.parent != null) throw Refusal("A side chat cannot start another side chat.")
        val id = payload["targetThreadId"].str()!!
        if (rows.containsKey(id)) throw Refusal("Thread $id already exists. Use a new thread id.")
        // The rights come from the source, whatever they are now.
        val row = launchRow(id, source.projectId, payload["title"].str()!!, source.runtimeMode, payload) { it.sideChat = true; it.parent = source.id }
        push(row)
    }

    private fun launch(payload: JsonObject): JsonElement {
        if (payload["initialMessage"] != null) onLaunch()
        val id = payload["threadId"].str() ?: "thread-${numbers.incrementAndGet()}"
        synchronized(rows) {
            rows[id]?.let { there ->
                if (there.launch?.get("commandId") != payload["commandId"]) throw Refusal("Thread $id already exists. Use a new thread id.")
                // The same command again. It changes nothing, and a thread that is gone since is not brought back.
                if (there.deleted) throw Refusal("Project identity changed.")
                return buildJsonObject { put("threadId", id); put("resumed", true); put("projection", there.projection()) }
            }
            val row = launchRow(id, payload["projectId"].str()!!, payload["title"].str()!!, payload["runtimeMode"].str()!!, payload)
            val turn = payload["initialMessage"].obj()?.let { Turn(row, it["text"].str().orEmpty()) }
            if (turn != null) row.turns += turn
            push(row)
            if (turn != null) play(turn)
            return buildJsonObject { put("threadId", id); put("resumed", false); put("projection", row.projection()) }
        }
    }

    private fun command(type: String, payload: JsonObject): JsonElement {
        if (type in forbid) throw Refusal("The authenticated token is missing required scope: orchestration:operate.", "EnvironmentAuthorizationError")
        refuse[type]?.takeIf { it > 0 }?.let { refuse[type] = it - 1; throw Refusal("The computer could not do that just now.") }
        when (type) {
            "thread.stop", "run.interrupt" -> need(payload).let { row ->
                (listOf(row) + if (type == "thread.stop") row.tasks.mapNotNull(rows::get) else emptyList()).forEach { one ->
                    one.turns.lastOrNull()?.takeIf { it.active }?.end("interrupted")
                }
            }
            "thread.archive" -> need(payload).let { row ->
                if (row.archived) throw Refusal("Thread ${row.id} is already archived.")
                if (row.tasks.any { rows[it]?.running == true }) throw Refusal("Thread ${row.id} has running delegated tasks. Wait for them or cancel them before archiving.")
                (listOf(row) + below(row, sideChats = true)).filter { !it.archived }.forEach(::archive)
            }
            // A deleted thread takes its side chats and tasks along, and ends whatever runs in them.
            "thread.delete" -> find(payload["threadId"].str()).let { row ->
                (listOf(row) + below(row, sideChats = false)).forEach { one ->
                    one.turns.lastOrNull()?.takeIf { it.active }?.end("cancelled")
                    one.deleted = true
                    push(one)
                }
            }
            "thread.fork" -> { fork(payload); onFork() }
            "thread.runtime-mode.set" -> need(payload).let { row -> row.runtimeMode = payload["runtimeMode"].str()!!; push(row) }
            "thread.snooze" -> need(payload).let { row ->
                if (row.archived) throw Refusal("Thread ${row.id} is archived.")
                if (row.turns.lastOrNull()?.request != null) throw Refusal("Thread ${row.id} has a pending approval and cannot be snoozed.")
                row.snoozed = true
                push(row)
            }
            "thread.tag.set" -> need(payload).let { row ->
                val tag = payload["tag"].str()!!
                if (payload["tagged"].bool() == true) row.tags.addIfAbsent(tag) else row.tags.remove(tag)
                push(row)
            }
            "message.dispatch" -> need(payload).let { row ->
                if (row.archived) throw Refusal("Thread ${row.id} is archived.")
                if (row.sideChat && row.turns.isEmpty()) onLaunch()
                val turn = Turn(row, payload["text"].str().orEmpty())
                row.turns += turn
                push(row)
                play(turn)
            }
            else -> throw Refusal("This computer does not know $type")
        }
        return json("""{"sequence":${sequence.get()}}""")
    }

    private fun answer(socket: WebSocket, id: String, method: String, payload: JsonObject) {
        fun follow(name: String, vararg first: JsonElement) { followers.follow(name, socket, id); socket.chunk(id, *first) }
        fun note(name: String) { calls += Call(name, payload, System.currentTimeMillis()) }
        val live = json("""{"kind":"synchronized"}""")
        when (method) {
            "orchestration.subscribeShell" -> follow(method, buildJsonObject {
                put("kind", "snapshot")
                put("snapshot", JsonObject(mapOf(
                    "snapshotSequence" to JsonPrimitive(sequence.incrementAndGet()),
                    "projects" to JsonArray(listOf(project("shop", "Shop", "/Users/sam/shop"), project(Scratch, "No project", "/Users/sam/.t3/scratch"))),
                    "threads" to JsonArray(rows.values.filter { !it.archived && !it.deleted }.map { it.shell() }),
                )))
            }, live)
            "subscribeServerConfig" -> follow(method, buildJsonObject { put("type", "snapshot"); put("config", config) })
            "orchestration.subscribeThread" -> payload["threadId"].str()!!.let { thread -> synchronized(followers) { rows[thread]?.let { follow("$method/$thread", snapshot(it), live) } } }
            "orchestration.dispatchCommand" -> payload["type"].str()!!.let { type -> note(type); thread(isDaemon = true) { socket.exit(id) { command(type, payload) } } }
            "orchestration.launchThread" -> { note(method); thread(isDaemon = true) { socket.exit(id) { launch(payload) } } }
            "orchestration.getThreadProjection" -> socket.exit(id) { note(method); if (blind) throw Refusal("The database is busy."); find(payload["threadId"].str()).let { row -> if (row.deleted) throw Refusal("No orchestration projection exists for thread ${row.id}."); row.projection() } }
            "projects.ensureScratch" -> { note(method); socket.exit(id) { json("""{"projectId":"$Scratch"}""") } }
            "orchestration.getArchivedShellSnapshot" -> socket.exit(id) { note(method); JsonObject(mapOf("projects" to JsonArray(emptyList()), "threads" to JsonArray(rows.values.filter { it.archived && !it.deleted }.map { JsonObject(it.shell() + ("archivedAt" to iso(it.touched))) }))) }
            else -> { note(method); if (!method.startsWith("subscribe") && !method.startsWith("orchestration.subscribe")) socket.exit(id) { throw Refusal("This computer does not know $method") } }
        }
    }

    private fun project(id: String, title: String, root: String) = json("""{"id":"$id","title":"$title","workspaceRoot":"$root","createdAt":"2026-12-01T09:00:00.000Z","updatedAt":"2026-12-01T09:00:00.000Z"}""")

    private val rpc = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { sockets += webSocket }
        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = json(text)
            when (frame["_tag"].str()) {
                "Ping" -> webSocket.send("""{"_tag":"Pong"}""")
                "Interrupt" -> followers.interrupt(webSocket, frame["requestId"].str())
                "Request" -> answer(webSocket, frame["id"].str()!!, frame["tag"].str()!!, frame["payload"].obj() ?: JsonObject(emptyMap()))
            }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { followers.close(webSocket); sockets -= webSocket; webSocket.close(1000, null) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { followers.close(webSocket); sockets -= webSocket }
    }

    val url: String

    init {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                fun say(body: JsonElement) = MockResponse.Builder().addHeader("Content-Type", "application/json").body(body.toString()).build()
                if (away) return MockResponse.Builder().onRequestStart(SocketEffect.ShutdownConnection).build()
                val reads = Regex("/api/orchestration/threads/([^/]+)/bounded").matchEntire("/" + request.url.pathSegments.joinToString("/"))
                if (reads != null) return rows[reads.groupValues[1]]?.let { say(snapshot(it)) } ?: MockResponse(code = 404, body = """{"_tag":"EnvironmentResourceNotFoundError"}""")
                return when (request.url.encodedPath) {
                    "/api/voice/post-process" -> if (textModel) texts.answer(request) else MockResponse(code = 404, body = "{}")
                    "/ws" -> MockResponse.Builder().webSocketUpgrade(rpc).build()
                    "/.well-known/t3/environment" -> say(descriptor)
                    "/api/auth/session" -> say(json("""{"authenticated":true,"permissions":${JsonArray(rights.map(::JsonPrimitive))}}"""))
                    else -> MockResponse(code = 404, body = "{}")
                }
            }
        }
        web.start()
        url = "http://127.0.0.1:${web.port}"
    }

    override fun close() {
        agent = {}
        runCatching { hangUp() }
        runCatching { web.close() }
    }

    companion object {
        const val Scratch = "scratch"

        /** Old enough for a progress line, and too young for the background to slow down. */
        const val UnderWayMs = 30_000L
        fun json(text: String): JsonObject = WireJson.parseToJsonElement(text) as JsonObject
        private fun iso(at: Long) = JsonPrimitive(Instant.ofEpochMilli(at).toString())
    }
}

/** The app's own side, up to the connection. Closing it is what happens when Android ends the app. */
internal class HelperPhone(vararg computers: HelperComputer) : AutoCloseable {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> println("background: $error") })
    private val folder = Files.createTempDirectory("vita").toFile()
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val key = SoftwareDpopKey.generate()
    private val client = ClientIdentity("Vita helper test", "0.0.1", false)
    val connections: List<EnvironmentConnection> = computers.map { computer ->
        val route = SavedRoute.paired(computer.url.toHttpUrl(), dev.mako.vita.protocol.Credential.Bearer("token"))
        EnvironmentConnection(
            SavedEnvironment(computer.id, computer.id, listOf(route)), http, http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(), key, client,
            Connect(ConnectConfig(), Vault(folder), http, { key }, client, scope), { true }, ShellCache(java.io.File(folder, computer.id).apply { mkdirs() }, scope), scope, { },
        )
    }

    suspend fun connect() = connections.forEach { one ->
        one.start()
        withTimeout(20_000) {
            one.link.first { it == Link.Online }
            one.shell.first { it.live }
            one.config.first { it != null }
            one.scopes.first { it != null }
        }
    }

    override fun close() {
        connections.forEach { it.stop() }
        scope.cancel()
        // The next class may run in this process.
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
        folder.deleteRecursively()
    }
}
