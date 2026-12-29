package dev.mako.vita.code.first

import android.content.res.Resources
import dev.mako.vita.code.R
import dev.mako.vita.code.data.ExampleWorld
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.data.ScriptedSmart
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.OrchestrationProtocolVersion
import dev.mako.vita.protocol.ProgressLine
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.time.Instant
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

private fun json(text: String) = WireJson.parseToJsonElement(text) as JsonObject
private fun word(text: String) = JsonPrimitive(text)

/**
 * A computer with a few agents that exists only in this process. It speaks the real protocol to the app's own
 * connection, so the screens are the real ones. There is no address and no network behind it, and it says something
 * small by itself when it is answered or written to.
 */
internal class ExampleComputer(private val words: Resources, private val scope: CoroutineScope) {
    /** Words that are worth polishing, for the tour to put into the message box. */
    val roughWords: String get() = say(R.string.first_ex_rough)

    /** Everything happens here, one after another, so nothing has to be guarded. */
    private val inbox = Channel<() -> Unit>(Channel.UNLIMITED)
    private val lines = ArrayList<Line>()
    private var sequence = 1L
    private val began = System.currentTimeMillis()

    val world = ExampleWorld(
        SavedEnvironment(ExampleWorld.Id, say(R.string.first_examples), listOf(SavedRoute.paired("https://examples.invalid".toHttpUrl(), Credential.Bearer("example")))),
        http = OkHttpClient.Builder().addInterceptor { chain -> page(chain.request()) }.build(),
        sockets = object : OkHttpClient() {
            override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket = Line(request, listener).also { line -> inbox.trySend { line.open() } }
        },
        smart = { help -> ScriptedSmart(scope, help, { doing[it.threadId]?.let { id -> ProgressLine(say(id)) } }, ::write) },
    )

    private val talks = LinkedHashMap<String, Talk>()
    private val doing = mapOf(DraftChat to R.string.first_ex_drafts_doing, Start to R.string.first_ex_start_doing)

    init {
        talk(Clean, "shop", R.string.first_ex_clean, minutes = 2) {
            starts(R.string.first_ex_clean_ask)
            says(say(R.string.first_ex_clean_say))
            asks("npm run clean", say(R.string.first_ex_clean_why))
        }
        talk(DraftChat, "shop", R.string.first_ex_drafts, minutes = 14) {
            starts(R.string.first_ex_drafts_ask)
            says(say(R.string.first_ex_drafts_say))
            plan(3, R.string.first_ex_drafts_step_1, R.string.first_ex_drafts_step_2, R.string.first_ex_drafts_step_3, R.string.first_ex_drafts_doing)
            runs("npm test -- drafts", done = false)
        }
        talk(Start, "site", R.string.first_ex_start, minutes = 3) {
            starts(R.string.first_ex_start_ask)
            says(say(R.string.first_ex_start_say))
        }
        talk("search", "shop", R.string.first_ex_search, minutes = 38) { whole(R.string.first_ex_search_ask, "npm test", R.string.first_ex_search_done) }
        talk("packages", "site", R.string.first_ex_update, minutes = 95) { whole(R.string.first_ex_update_ask, "npm outdated", R.string.first_ex_update_done) }
        talk("invoices", "shop", R.string.first_ex_dark, minutes = 26 * 60) {
            whole(R.string.first_ex_dark_ask, "npm test -- invoices", R.string.first_ex_dark_done)
            row["settledOverride"] = word("settled")
            row["settledAt"] = time(now)
        }
        scope.launch(Dispatchers.Default) { for (work in inbox) work() }
    }

    private fun say(id: Int) = words.getString(id)
    private fun time(at: Long) = word(Instant.ofEpochMilli(at).toString())

    /** Something the computer does after a while. */
    private fun later(ms: Long, work: () -> Unit) { scope.launch { delay(ms.milliseconds); inbox.send(work) } }

    private fun write(feature: SmartFeature, raw: String): String = when (feature) {
        SmartFeature.Polish -> if (raw.trim() == roughWords) say(R.string.first_ex_polished) else tidied(raw, words.configuration.locales[0])
        SmartFeature.Reply -> say(R.string.first_ex_drafted)
        else -> say(R.string.first_ex_caught_up)
    }

    private inner class Talk(val id: String, project: String, title: String, private val since: Long) {
        val row = linkedMapOf<String, JsonElement>(
            "id" to word(id), "projectId" to word(project), "title" to word(title), "modelSelection" to json("""{"instanceId":"claude","model":"opus"}"""), "providerInstanceId" to word("claude"),
            "runtimeMode" to word("approval-required"), "interactionMode" to word("default"), "createdAt" to time(since), "updatedAt" to time(since),
        )
        private val items = ArrayList<JsonObject>()
        private val turns = ArrayList<JsonObject>()
        private var request: JsonObject? = null

        /** The hour of the talk. It lies in the past while the talk is being made up, and is now afterwards. */
        var now = since
        private val run get() = "$id-r${turns.size}"
        val works get() = turns.lastOrNull()?.get("status").str() == "running"

        private fun add(type: String, done: Boolean, key: String = "$id-i${items.size + 1}", more: Map<String, JsonElement>) {
            val at = items.indexOfFirst { it["id"].str() == key }
            val stamp = time(now)
            val item = JsonObject(
                mapOf("id" to word(key), "type" to word(type), "threadId" to word(id), "runId" to word(run), "ordinal" to JsonPrimitive((if (at >= 0) at else items.size) + 1), "status" to word(if (done) "completed" else "running"), "startedAt" to (items.getOrNull(at)?.get("startedAt") ?: stamp), "updatedAt" to stamp) +
                    (if (done) mapOf("completedAt" to stamp) else emptyMap()) + more,
            )
            if (at >= 0) items[at] = item else items += item
        }

        fun starts(text: String, message: String = "$id-u${items.size + 1}") {
            val steering = works
            if (!steering) {
                turns += buildJsonObject {
                    put("id", "$id-r${turns.size + 1}"); put("ordinal", turns.size + 1); put("status", "running"); put("userMessageId", message)
                    put("requestedAt", time(now)); put("startedAt", time(now)); put("providerInstanceId", "claude")
                }
                row += mapOf("latestRunId" to word(run), "latestRunRequestedAt" to time(now), "latestRunStartedAt" to time(now), "latestRunCompletedAt" to JsonNull)
            }
            row += mapOf("latestUserMessageAt" to time(now), "settledOverride" to JsonNull, "settledAt" to JsonNull, "snoozedUntil" to JsonNull)
            add("user_message", true, more = mapOf("messageId" to word(message), "text" to word(text), "createdBy" to word("user"), "inputIntent" to word(if (steering) "steer" else "turn_start"), "attachments" to JsonArray(emptyList())))
        }

        fun starts(text: Int) = starts(say(text))

        fun says(text: String, done: Boolean = true, key: String = "$id-i${items.size + 1}") {
            add("assistant_message", done, key, mapOf("messageId" to word("m-$key"), "text" to word(text), "streaming" to JsonPrimitive(!done)))
            if (done) row["latestVisibleMessage"] = buildJsonObject { put("id", "m-$key"); put("role", "assistant"); put("text", text); put("updatedAt", time(now)) }
        }

        fun runs(command: String, done: Boolean, key: String = "$id-i${items.size + 1}") = add("command_execution", done, key, mapOf("input" to word(command)))

        fun plan(done: Int, vararg steps: Int) = add("todo_list", false, more = mapOf("steps" to JsonArray(steps.mapIndexed { index, step ->
            buildJsonObject { put("id", "$index"); put("text", say(step)); put("status", if (index < done) "completed" else if (index == done) "running" else "pending") }
        })))

        val asking get() = request != null

        fun asks(command: String, why: String) {
            val key = "$id-q${items.size}"
            request = buildJsonObject { put("id", key); put("kind", "command"); put("status", "pending"); put("createdAt", time(now)); put("responseCapability", json("""{"type":"live"}""")) }
            row["pendingRuntimeRequest"] = buildJsonObject { put("id", key); put("kind", "command"); put("createdAt", time(now)) }
            add("approval_request", false, key, mapOf("requestId" to word(key), "requestKind" to word("command"), "prompt" to word(command), "reason" to word(why)))
            items[items.lastIndex] = JsonObject(items.last() + ("status" to word("in_progress")))
        }

        fun answered(): Boolean {
            val open = request ?: return false
            request = null
            row["pendingRuntimeRequest"] = JsonNull
            val at = items.indexOfFirst { it["id"] == open["id"] }
            items[at] = JsonObject(items[at] + mapOf("status" to word("completed"), "updatedAt" to time(now), "completedAt" to time(now)))
            return true
        }

        fun ends(status: String = "completed") {
            if (!works) return
            turns[turns.lastIndex] = JsonObject(turns.last() + mapOf("status" to word(status), "completedAt" to time(now)))
            row["latestRunCompletedAt"] = time(now)
        }

        /** A turn from question to answer, a while ago. */
        fun whole(ask: Int, command: String, answer: Int) {
            starts(ask)
            now += 40_000
            runs(command, done = true)
            now += 140_000
            says(say(answer))
            ends()
            row["lastVisitedAt"] = time(now + 60_000)
        }

        fun shell() = JsonObject(row + mapOf(
            "status" to word(if (works) "running" else turns.lastOrNull()?.get("status").str() ?: "idle"), "updatedAt" to time(now),
            "activeRunId" to if (works) word(run) else JsonNull, "activityRunStatus" to if (works) word("running") else JsonNull, "activityRunStartedAt" to if (works) turns.last()["startedAt"]!! else JsonNull,
        ))

        fun whole() = buildJsonObject {
            put("thread", shell())
            put("providerSessions", JsonArray(listOf(json("""{"id":"s","providerInstanceId":"claude","driver":"claudeAgent","status":"running","capabilities":{"turns":{"supportsActiveSteering":true}}}"""))))
            // The real composer requires a running provider attempt before it can steer.
            // Let the tour honor the follow-up choice made during setup.
            if (works) {
                val attempt = word("$run-attempt")
                val active = JsonObject(turns.last() + ("activeAttemptId" to attempt))
                put("runs", JsonArray(turns.dropLast(1) + active))
                put("providerTurns", JsonArray(listOf(buildJsonObject {
                    put("id", "$run-turn"); put("runAttemptId", attempt); put("status", "running")
                })))
            } else put("runs", JsonArray(turns))
            put("messages", JsonArray(emptyList()))
            put("runtimeRequests", JsonArray(listOfNotNull(request)))
            put("visibleTurnItems", JsonArray(items.map { item -> buildJsonObject { put("visibility", "local"); put("sourceThreadId", id); put("sourceItemId", item["id"]!!); put("item", item) } }))
        }

        /** Says to everybody who listens how it stands now. */
        fun tell() {
            now = System.currentTimeMillis()
            push(Shell, buildJsonObject { put("kind", "thread.updated"); put("location", "active"); put("sequence", ++sequence); put("thread", shell()) })
            push("$Thread/$id", snapshot(this))
        }
    }

    private fun talk(id: String, project: String, title: Int, minutes: Int, make: Talk.() -> Unit) {
        talks[id] = Talk(id, project, say(title), began - minutes * 60_000L).apply(make)
    }

    private fun snapshot(talk: Talk?) = buildJsonObject { put("kind", "snapshot"); put("snapshotSequence", ++sequence); put("projection", talk?.whole() ?: JsonObject(emptyMap())) }

    /** Writes [text] into [talk] bit by bit, as an agent does, and ends the turn. */
    private fun replies(talk: Talk, text: String, after: Long = 900) {
        val key = "${talk.id}-a${++sequence}"
        val step = if (' ' in text) 14 else 5
        val ends = (step until text.length step step).map { at -> text.indexOf(' ', at).takeIf { it > 0 && ' ' in text } ?: at }.distinct() + text.length
        ends.forEachIndexed { index, end ->
            later(after + index * 90L) {
                if (!talk.works) return@later
                talk.says(text.substring(0, end), done = end == text.length, key = key)
                if (end == text.length) talk.ends()
                talk.tell()
            }
        }
    }

    private fun take(talk: Talk, text: String, message: String) {
        talk.now = System.currentTimeMillis()
        val steers = talk.works
        talk.starts(text, message)
        talk.tell()
        if (!steers || talk.id == Start || talk.id == DraftChat) replies(talk, say(R.string.first_ex_reply))
    }

    private fun answer(talk: Talk, yes: Boolean) {
        if (!talk.answered()) return
        talk.tell()
        if (!yes) return replies(talk, say(R.string.first_ex_clean_no))
        val key = "${talk.id}-run"
        later(300) { talk.runs("npm run clean", done = false, key); talk.tell() }
        later(2_600) { talk.runs("npm run clean", done = true, key); talk.tell() }
        replies(talk, say(R.string.first_ex_clean_yes), after = 3_200)
    }

    /** For whoever comes back to the step of the tour that answers. */
    fun asksAgain() {
        inbox.trySend {
            val talk = talks[Clean]?.takeIf { !it.asking } ?: return@trySend
            talk.now = System.currentTimeMillis()
            if (!talk.works) talk.starts(R.string.first_ex_clean_ask)
            talk.asks("npm run clean", say(R.string.first_ex_clean_why))
            talk.tell()
        }
    }

    /** What the app asks to be done with a thread. Null is something an example can't do. */
    private fun command(asked: JsonObject): JsonElement? {
        val id = asked["threadId"].str()
        val talk = talks[id] ?: return null
        val now = time(System.currentTimeMillis())
        fun set(vararg fields: Pair<String, JsonElement>) { talk.row += fields; talk.tell() }
        when (asked["type"].str()) {
            "message.dispatch" -> {
                if (asked["dispatchMode"].obj()?.get("type").str() == "queue_after_active") talk.ends()
                take(talk, asked["text"].str().orEmpty(), asked["messageId"].str().orEmpty())
            }
            "runtime-request.respond" -> answer(talk, asked["decision"].str() != "decline")
            "run.interrupt", "thread.stop" -> { talk.answered(); talk.now = System.currentTimeMillis(); talk.ends("interrupted"); talk.tell() }
            "thread.settle" -> set("settledOverride" to word("settled"), "settledAt" to now, "pinnedAt" to JsonNull, "snoozedUntil" to JsonNull)
            "thread.unsettle" -> set("settledOverride" to word("active"), "settledAt" to JsonNull, "unsettledAt" to now)
            "thread.pin" -> set("pinnedAt" to now, "pinOrderKey" to (asked["orderKey"] ?: JsonNull), "snoozedUntil" to JsonNull)
            "thread.pin.reorder" -> set("pinOrderKey" to (asked["orderKey"] ?: return null))
            "thread.active.reorder" -> set("activeOrderKey" to (asked["orderKey"] ?: return null), "activeOrderAt" to now)
            "thread.unpin" -> set("pinnedAt" to JsonNull, "pinOrderKey" to JsonNull)
            "thread.snooze" -> set("snoozedUntil" to (asked["snoozedUntil"] ?: JsonNull), "snoozedAt" to now)
            "thread.unsnooze" -> set("snoozedUntil" to JsonNull, "snoozedAt" to JsonNull)
            "thread.visit" -> set("lastVisitedAt" to (asked["visitedAt"] ?: now))
            "thread.metadata.update" -> asked["title"]?.let { set("title" to it) } ?: return null
            "thread.model-selection.set" -> set("modelSelection" to (asked["modelSelection"] ?: return null))
            "thread.runtime-mode.set" -> set("runtimeMode" to (asked["runtimeMode"] ?: return null))
            "thread.interaction-mode.set" -> set("interactionMode" to (asked["interactionMode"] ?: return null))
            "thread.archive", "thread.delete" -> {
                talks -= talk.id
                push(Shell, buildJsonObject { put("kind", "thread.removed"); put("sequence", ++sequence); put("threadId", id) })
            }
            else -> return null
        }
        return json("""{"sequence":$sequence}""")
    }

    private fun launch(asked: JsonObject): JsonElement? {
        val id = asked["threadId"].str() ?: return null
        val first = asked["initialMessage"].obj()
        val talk = Talk(id, asked["projectId"].str() ?: "shop", asked["title"].str().orEmpty(), System.currentTimeMillis())
        asked["modelSelection"]?.let { talk.row["modelSelection"] = it }
        talks[id] = talk
        take(talk, first?.get("text").str().orEmpty(), first?.get("messageId").str().orEmpty())
        return buildJsonObject { put("threadId", id); put("sequence", sequence) }
    }

    private fun answer(line: Line, id: String, method: String, asked: JsonObject) {
        when (method) {
            Shell -> line.follow(method, id, buildJsonObject {
                put("kind", "snapshot")
                put("snapshot", buildJsonObject {
                    put("snapshotSequence", ++sequence)
                    put("projects", JsonArray(listOf("shop" to R.string.first_ex_shop, "site" to R.string.first_ex_site).map { (key, name) -> json("""{"id":"$key","title":${word(say(name))},"workspaceRoot":"/examples/$key","createdAt":${time(began)},"updatedAt":${time(began)}}""") }))
                    put("threads", JsonArray(talks.values.map { it.shell() }))
                })
            }, Live)
            "subscribeServerConfig" -> line.follow(method, id, buildJsonObject { put("type", "snapshot"); put("config", Config) })
            Thread -> asked["threadId"].str().orEmpty().let { line.follow("$Thread/$it", id, snapshot(talks[it]), Live) }
            "orchestration.dispatchCommand" -> line.exit(id, command(asked))
            "orchestration.launchThread" -> line.exit(id, launch(asked))
            "projects.ensureScratch" -> line.exit(id, json("""{"projectId":"shop"}"""))
            else -> line.exit(id, null)
        }
    }

    private fun push(stream: String, vararg items: JsonElement) = lines.forEach { it.push(stream, items.toList()) }

    /** The app's end of a line that leads nowhere outside this process. */
    private inner class Line(private val request: Request, private val listener: WebSocketListener) : WebSocket {
        private val streams = HashMap<String, String>()

        fun open() {
            lines += this
            listener.onOpen(this, respond(request, 101, ""))
        }

        fun follow(stream: String, id: String, vararg first: JsonElement) {
            streams[id] = stream
            chunk(id, first.toList())
        }

        fun push(stream: String, items: List<JsonElement>) = streams.forEach { (id, name) -> if (name == stream) chunk(id, items) }
        private fun chunk(id: String, items: List<JsonElement>) = listener.onMessage(this, buildJsonObject { put("_tag", "Chunk"); put("requestId", id); put("values", JsonArray(items)) }.toString())

        fun exit(id: String, value: JsonElement?) = listener.onMessage(this, buildJsonObject {
            put("_tag", "Exit"); put("requestId", id)
            put("exit", if (value != null) buildJsonObject { put("_tag", "Success"); put("value", value) } else json("""{"_tag":"Failure","cause":[{"_tag":"Fail","error":{"_tag":"UnknownMethod","message":${word(say(R.string.first_needs_computer))}}}]}"""))
        }.toString())

        override fun send(text: String): Boolean = inbox.trySend {
            val frame = json(text)
            when (frame["_tag"].str()) {
                "Ping" -> listener.onMessage(this, """{"_tag":"Pong"}""")
                "Interrupt" -> streams -= frame["requestId"].str().orEmpty()
                "Request" -> answer(this, frame["id"].str()!!, frame["tag"].str()!!, frame["payload"].obj() ?: JsonObject(emptyMap()))
            }
        }.isSuccess

        override fun close(code: Int, reason: String?): Boolean = inbox.trySend { lines -= this }.isSuccess
        override fun cancel() { inbox.trySend { lines -= this } }
        override fun queueSize() = 0L
        override fun request() = request
        override fun send(bytes: ByteString) = false
    }

    private fun page(request: Request): Response = when (request.url.encodedPath) {
        "/.well-known/t3/environment" -> respond(request, 200, """{"environmentId":"${ExampleWorld.Id}","label":${word(say(R.string.first_examples))},"serverVersion":"1.0.0","orchestrationProtocolVersion":$OrchestrationProtocolVersion,"platform":{"os":"linux","arch":"arm64"},"capabilities":{"threadSettlement":true,"threadSnooze":true,"threadPinReorder":true,"threadActiveReorder":true}}""")
        "/api/auth/session" -> respond(request, 200, """{"authenticated":true,"permissions":${JsonArray(Scope.entries.map { word(it.wire) })}}""")
        else -> respond(request, 404, "{}")
    }

    private fun respond(request: Request, code: Int, body: String) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody()).build()

    companion object {
        const val Clean = "clean"
        const val DraftChat = "drafts"
        const val Start = "start"
        private const val Shell = "orchestration.subscribeShell"
        private const val Thread = "orchestration.subscribeThread"
        private val Live = json("""{"kind":"synchronized"}""")

        private fun levels(vararg all: String) = all.joinToString(",") { """{"id":"$it","label":"${it.replaceFirstChar(Char::uppercase)}"${if (it == "high") ""","isDefault":true""" else ""}}""" }
        private fun model(slug: String, name: String, first: Boolean) = """{"slug":"$slug","name":"$name","isDefault":$first,"isCustom":false,"capabilities":{"optionDescriptors":[{"id":"effort","label":"Effort","type":"select","options":[${levels("low", "medium", "high", "max")}]}]}}"""
        private fun agent(id: String, driver: String, name: String, vararg models: String) = """{"instanceId":"$id","driver":"$driver","displayName":"$name","enabled":true,"installed":true,"status":"ready","auth":{"status":"authenticated"},"models":[${models.joinToString(",")}]}"""
        private val Config = json(
            """{"settings":{"favorites":[{"provider":"claude","model":"opus"},{"provider":"claude","model":"sonnet"},{"provider":"codex","model":"codex"}]},"providers":[${
                agent("claude", "claudeAgent", "Claude", model("opus", "Claude Opus 5.6", true), model("sonnet", "Claude Sonnet 5.6", false))
            },${agent("codex", "codex", "Codex", model("codex", "GPT-6.3 Codex", true))}]}""",
        )

        /** All that can be done for somebody's own words without an agent: spaces, capitals and the full stop. */
        internal fun tidied(raw: String, locale: Locale): String {
            val text = raw.trim().replace(Regex("[ \\t]+"), " ")
            if (text.isEmpty()) return text
            val whole = Regex("(^|[.!?]\\s+)(\\p{Ll})").replace(text) { it.groupValues[1] + it.groupValues[2].uppercase(locale) }
            return if (whole.last().isLetterOrDigit() && ' ' in whole) "$whole." else whole
        }
    }
}
