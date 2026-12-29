package dev.mako.vita.code.data

import dev.mako.vita.code.core.R
import dev.mako.vita.protocol.HelperPlaces
import dev.mako.vita.protocol.HelperThreads
import dev.mako.vita.protocol.HelperTurn
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.NotificationSummaries
import dev.mako.vita.protocol.ProgressThread
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.TokenCounts
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.WritingPrompt
import dev.mako.vita.protocol.launchFields
import dev.mako.vita.protocol.messageFields
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/** How patient the writing help is. Tests shorten it. */
class SmartLimits(
    /** How long one answer may take. */
    val answerMs: Long = HelperThreads.AnswerTimeoutMs,
    val sweepEveryMs: Long = 5 * 60_000L,
    /** How long to look for what a helper started before it was stopped. */
    val lookMs: Long = 3_000,
    val summaryMs: Long = NotificationSummaries.TimeoutMs,
    /** How long a launch that was cut off can still arrive. After that a thread the computer does not know never came to be. */
    val lateMs: Long = 30 * 60_000L,
    /** How long a computer's own text model may take. */
    val textMs: Long = 120_000,
    /** How long a computer whose text model refused is left alone with what the app writes by itself. */
    val restMs: Long = 10 * 60_000L,
    /** How long a helper may lie untouched before it counts as left behind. */
    val idleMs: Long = maxOf(answerMs, HelperThreads.SweepIdleMs),
)

/** The user's computers, and whether the app is out of sight. */
internal class SmartComputers(
    val all: StateFlow<List<EnvironmentConnection>?>,
    /** False while the saved computers could not be read, and [all] lacks some that are still the user's. */
    val whole: () -> Boolean = { true },
    val away: () -> Boolean,
) {
    fun find(id: String?): EnvironmentConnection? = all.value?.find { it.id == id }
}

/** Why nothing was written, as a sentence for the user. */
internal open class SmartException(message: String) : Exception(message)

/** Trying again soon would change nothing. */
internal class SmartHopeless(message: String) : SmartException(message)

/** The user switched the feature off. It may come back, so nothing is given up for good. */
internal class SmartOff(message: String) : SmartException(message)

/** The thread's own computer can't write, and the user picked none to step in. The way on is that setting. */
internal class SmartElsewhere(message: String) : SmartException(message)

/** The agent did something else than write, so nothing it said may be used. */
internal class SmartActed(message: String) : SmartException(message)

/** Where the progress lines of one working turn are written. */
internal class ProgressSlot(val runId: String) {
    @Volatile var thread: ProgressThread? = null
    @Volatile var closed = false
}

/**
 * Has a text written on one of the user's computers, on the way [helpWay] says. Its own text model needs no thread, and
 * dropping the request ends it. An agent writes in a side chat of our own hidden thread, the home, see
 * [HelperThreads]. T3 shows a side chat only inside its parent, and announces none. A computer without side chats
 * gets a thread of its own for each text. Every way out stops and deletes it. What a lost connection or a killed app
 * leaves behind is in the [ledger] and ended as soon as its computer is back. The sweep finds the rest.
 */
internal class SmartHelper(private val computers: SmartComputers, private val prefs: Prefs, private val ledger: SmartLedger, private val scope: CoroutineScope, private val limits: SmartLimits) {
    /** Threads still in use, which the sweep leaves alone, and those of them that are being written in. */
    private val busy: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val writing: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())

    /** Our homes on each computer, the one in use first. */
    private val homes = ConcurrentHashMap<String, List<String>>()

    /** Threads that have a home's signs but words in them, by computer. They are never used, and nothing of theirs is ours. */
    private val spoiled = ConcurrentHashMap<String, Set<String>>()
    private val making = ConcurrentHashMap<String, Mutex>()
    private val turns = ConcurrentHashMap<String, SmartTurns>()

    /** Computers whose text model failed, and until when it is not asked for what the app writes by itself. */
    private val pausing = ConcurrentHashMap<String, Long>()
    private fun ConcurrentHashMap<String, Long>.holds(computer: EnvironmentConnection) = (this[computer.id] ?: 0) > System.nanoTime()
    private fun ConcurrentHashMap<String, Long>.hold(computer: EnvironmentConnection, ms: Long) { this[computer.id] = System.nanoTime() + ms * 1_000_000 }

    /**
     * The computer that writes: the thread's own. Another one only when the user picked it to step in, because the
     * thread's text travels there. Nothing here ever picks a computer by itself.
     */
    fun computer(environmentId: String?): EnvironmentConnection? {
        val able = computers.all.value.orEmpty().filter { it.canHelp() }
        return able.find { it.id == environmentId } ?: able.find { it.id == prefs[DevicePrefs.writingHelp].environmentId }
    }

    /** The one that writes [feature], or null when it stays off there. */
    fun computer(environmentId: String?, feature: SmartFeature): EnvironmentConnection? = computer(environmentId)?.takeIf { it.helpWay(feature, prefs[DevicePrefs.writingHelp]) != null }

    private fun turns(computer: EnvironmentConnection) = turns.getOrPut(computer.id) { SmartTurns() }

    /** Whether [computer] could begin at once with [feature], which nobody asked for. */
    fun free(computer: EnvironmentConnection, feature: SmartFeature): Boolean =
        turns(computer).free() && !(pausing.holds(computer) && computer.helpWay(feature, prefs[DevicePrefs.writingHelp]) == HelpWay.TextModel)

    /** Has [feature] answer [prompt] on [computer]. [onText] gets the answer so far, where it can be seen to grow. */
    suspend fun write(computer: EnvironmentConnection, feature: SmartFeature, prompt: WritingPrompt, slot: ProgressSlot? = null, onText: (String) -> Unit = {}): String = turns(computer).take(feature) {
        // Asked here again, because the feature can go off while its text waits for a place.
        if (!prefs[DevicePrefs.writingHelp].allows(feature)) throw SmartOff(sentence(R.string.core_smart_off))
        val way = computer.helpWay(feature, prefs[DevicePrefs.writingHelp]) ?: throw SmartHopeless(sentence(R.string.core_smart_no_model, computer.saved.label))
        // What nobody asked for waits until the text model is well again.
        if (way == HelpWay.TextModel && !feature.asked && pausing.holds(computer)) throw IOException(sentence(R.string.core_smart_unread))
        val day = LocalDate.now().toEpochDay()
        var use: HelperUsage? = null
        try {
            if (way == HelpWay.TextModel) {
                val model = computer.textModel()?.key.orEmpty().substringAfter('/')
                val result = textAnswer(computer, feature, prompt)
                val tokens = TokenCounts(textTokens(prompt.instructions) + textTokens(prompt.material), outputTokens = textTokens(result))
                use = HelperUsage(computer.id, model, tokens, estimated = true)
                result
            } else byAgent(computer, feature, prompt, slot, onText) { use = it }
        } finally {
            synchronized(prefs) { prefs[DevicePrefs.helpUses] = prefs[DevicePrefs.helpUses].plus(feature, day, use) }
        }
    }

    private suspend fun textAnswer(computer: EnvironmentConnection, feature: SmartFeature, prompt: WritingPrompt): String {
        // A failure must never silently turn a cleanup request into a persistent agent chat.
        return try {
            byTextModel(computer, prompt).also { pausing -= computer.id }
        } catch (error: HttpStatusException) {
            if (!feature.asked) pausing.hold(computer, limits.restMs)
            val name = computer.textModel()?.name.orEmpty()
            throw SmartException(if (error.explained) sentence(R.string.core_smart_text_model, computer.saved.label, error.message.orEmpty()) else sentence(R.string.core_smart_failed, name, computer.saved.label))
        } catch (error: IOException) {
            // A connection that broke is soon back.
            if (!feature.asked) pausing.hold(computer, minOf(limits.restMs, 60_000))
            throw error
        }
    }

    /**
     * Asks the computer's own text model over the route that T3 made for tidying up what was dictated. It has no tools
     * and remembers nothing. Whoever stops waiting ends the request, and with it the process on the computer.
     */
    private suspend fun byTextModel(computer: EnvironmentConnection, prompt: WritingPrompt): String {
        val material = prompt.material
        val asked = buildJsonObject {
            putJsonObject("options") {
                put("speechCustomWords", JsonArray(emptyList()))
                putJsonObject("speechPostProcessingPrompt") { put("mode", "custom"); put("customInstructions", prompt.instructions) }
            }
            put("transcript", material)
            putJsonObject("draft") { put("text", ""); putJsonObject("selection") { put("start", 0); put("end", 0) } }
        }
        val answer = withTimeoutOrNull(limits.textMs) {
            computer.post("/api/voice/post-process", asked.toString().toRequestBody(Json), timeoutMs = limits.textMs + 5_000)
        } ?: throw SmartException(sentence(R.string.core_smart_slow))
        val said = answer.obj()?.get("text").str()?.trim() ?: throw IOException(sentence(R.string.core_smart_unread))
        // The server gives back what it got when the model said nothing.
        if (said.isEmpty() || said == material) throw SmartException(sentence(R.string.core_smart_empty))
        return said
    }

    private suspend fun byAgent(computer: EnvironmentConnection, feature: SmartFeature, prompt: WritingPrompt, slot: ProgressSlot?, onText: (String) -> Unit, record: (HelperUsage) -> Unit): String {
        val help = prefs[DevicePrefs.writingHelp]
        val config = computer.config.value
        val catalog = ModelCatalog.of(config, null, null)
        val model = helpModel(catalog, config, feature, help.model(feature)) ?: throw SmartHopeless(sentence(R.string.core_smart_no_model, computer.saved.label))
        val selection = catalog.withEffort(ModelSelection(model.instanceId, model.slug), help.effort(feature))
        val fresh = computer.descriptor.value?.has("freshContext") == true
        val held = slot?.thread?.takeIf { it.takes(computer.id, slot.runId, System.currentTimeMillis(), fresh) }
        if (slot != null && held == null) release(slot)
        val threadId = held?.threadId ?: UUID.randomUUID().toString()
        val turn = HelperTurn(held?.runs.orEmpty())
        var ended = false
        var observed: ThreadState? = null
        var said = ""
        var acted = false
        var kept = false
        val since = computer.serverNow()
        busy += threadId
        writing += threadId
        try {
            if (held != null) {
                ask(computer, threadId, prompt.whole, selection, fresh)
            } else {
                slot?.thread = ProgressThread(computer.id, threadId, slot.runId, 0, emptySet(), System.currentTimeMillis())
                start(computer, threadId, feature, prompt.whole, selection)
            }
            // A turn that waits for an approval nobody gives ends here too.
            val done = withTimeoutOrNull(limits.answerMs) {
                computer.thread(threadId).firstOrNull { state ->
                    observed = state
                    acted = turn.acted(state)
                    if (acted) return@firstOrNull true
                    val text = turn.answer(state)
                    if (text != said) {
                        said = text
                        onText(text)
                    }
                    turn.finished(state)
                } ?: throw IOException(sentence(R.string.core_smart_unread))
            } ?: throw SmartException(sentence(R.string.core_smart_slow))
            if (acted) throw SmartActed(sentence(R.string.core_smart_acted))
            ended = true
            if (said.isBlank()) throw SmartException(if (turn.failed(done)) sentence(R.string.core_smart_failed, model.provider, computer.saved.label) else sentence(R.string.core_smart_empty))
            if (slot != null && !slot.closed) {
                // From here on whoever closes the slot ends the thread. While it counts as written in, closing leaves that to this turn.
                writing -= threadId
                slot.thread = ProgressThread(computer.id, threadId, slot.runId, (held?.lines ?: 0) + 1, done.runs.mapTo(HashSet()) { it.id }, System.currentTimeMillis())
                kept = true
                // Closed while this line was written: nobody will ask again.
                if (slot.closed) release(slot)
            }
            return said
        } finally {
            writing -= threadId
            if (!kept) {
                if (slot?.thread?.threadId == threadId) slot.thread = null
                withContext(NonCancellable) { end(computer, threadId, running = !ended, acted = if (acted) turn else null, feature = feature, since = since) }
            }
            // Stopping a helper discards its words, but the provider may already have counted tokens.
            // Only estimate from a complete answer. A partial reply can't tell us what the provider generated.
            val usage = observed?.helperUsage(computer.id, model.slug, held?.runs.orEmpty())
            if (usage != null) record(usage)
            else if (ended && said.isNotBlank()) record(HelperUsage(computer.id, model.slug, TokenCounts(textTokens(prompt.whole), outputTokens = textTokens(said)), estimated = true))
        }
    }

    private suspend fun start(computer: EnvironmentConnection, threadId: String, feature: SmartFeature, prompt: String, selection: ModelSelection) {
        withContext(Dispatchers.IO) { ledger.add(computer.id, threadId) }
        if (aside(computer, threadId, feature, prompt, selection)) return
        // A thread of its own for each would fill T3's list.
        if (feature == SmartFeature.Progress || feature == SmartFeature.Recap) throw IOException(sentence(R.string.core_smart_unread))
        launch(computer, threadId, UUID.randomUUID().toString(), HelperThreads.title(feature.key), prompt, selection)
        tag(computer, threadId, HelperThreads.Tag)
        tag(computer, threadId, HelperThreads.featureTag(feature.key))
        // T3 announces every thread that finishes, but never a snoozed one.
        attempt { computer.dispatch("thread.snooze") { put("threadId", threadId); put("snoozedUntil", Instant.ofEpochMilli(computer.serverNow() + 86_400_000L).toString()) } }
    }

    /** Makes a thread in T3's folder for tasks without a project. Without a [prompt] it stays empty. */
    private suspend fun launch(computer: EnvironmentConnection, threadId: String, commandId: String, title: String, prompt: String?, selection: ModelSelection) {
        val projectId = computer.call("projects.ensureScratch").obj()?.get("projectId").str() ?: throw IOException(sentence(R.string.core_smart_unread))
        val fields = launchFields(commandId, threadId, UUID.randomUUID().toString(), TaskPlace(computer.id, projectId), title, prompt.orEmpty(), emptyList(), emptyList(), selection, HelperThreads.RuntimeMode, "default")
        // A title written from the prompt would cost another turn and hide what this is.
        computer.call("orchestration.launchThread", JsonObject((if (prompt == null) fields - "initialMessage" else fields) + ("generateTitle" to JsonPrimitive(false))))
    }

    /** Asks in a side chat of our home. False when this computer has none to offer, and nothing was asked. */
    private suspend fun aside(computer: EnvironmentConnection, threadId: String, feature: SmartFeature, prompt: String, selection: ModelSelection): Boolean {
        if (computer.descriptor.value?.has("sideChats") != true) return false
        if (!fork(computer, threadId, feature, selection)) return false
        // A side chat takes its rights from the home, which somebody could have changed in T3.
        computer.dispatch("thread.runtime-mode.set") { put("threadId", threadId); put("runtimeMode", HelperThreads.RuntimeMode) }
        ask(computer, threadId, prompt, selection)
        return true
    }

    /** [fresh] begins without what was said there before, so a long row of texts does not cost more with each. */
    private suspend fun ask(computer: EnvironmentConnection, threadId: String, prompt: String, selection: ModelSelection, fresh: Boolean = false) {
        computer.dispatch("message.dispatch") {
            put("threadId", threadId)
            messageFields(UUID.randomUUID().toString(), prompt, emptyList(), emptyList(), selection, followUp = null, freshContext = fresh).forEach { (name, value) -> put(name, value) }
        }
    }

    private suspend fun fork(computer: EnvironmentConnection, threadId: String, feature: SmartFeature, selection: ModelSelection): Boolean {
        var refused: String? = null
        repeat(2) {
            try {
                val home = home(computer, selection)
                // Still there, so it was refused for another reason than that the user had deleted it.
                if (home == refused) return false
                refused = home
                // A side chat starts from what its home holds. One that can't be read is not used this time,
                // and one that somebody wrote in never again.
                val held = withTimeoutOrNull(limits.lookMs) { computer.thread(home).firstOrNull { it.live } ?: ThreadState() } ?: return false
                // It was deleted since, so the next one is asked.
                if (!held.live) {
                    homes.computeIfPresent(computer.id) { _, before -> before - home }
                    return@repeat
                }
                if (!HelperThreads.isUntouched(held)) {
                    spoiled.compute(computer.id) { _, before -> before.orEmpty() + home }
                    homes.computeIfPresent(computer.id) { _, before -> before - home }
                    return@repeat
                }
                computer.dispatch("thread.fork") {
                    put("createdBy", "user")
                    put("creationSource", "mobile")
                    put("sourceThreadId", home)
                    put("targetThreadId", threadId)
                    putJsonObject("sourcePoint") { put("type", "latest_stable") }
                    put("sideChat", true)
                    put("title", HelperThreads.title(feature.key))
                }
                return true
            } catch (_: RpcException) {
                homes.computeIfPresent(computer.id) { _, before -> before - refused.orEmpty() }
            }
        }
        return false
    }

    /** The home on [computer], made when there is none yet. */
    private suspend fun home(computer: EnvironmentConnection, selection: ModelSelection): String = making.getOrPut(computer.id) { Mutex() }.withLock {
        homes[computer.id]?.firstOrNull()?.let { return it }
        findHomes(computer, computer.archivedThreads())
        homes[computer.id]?.firstOrNull() ?: makeHome(computer, selection).also { made -> homes.compute(computer.id) { _, before -> before.orEmpty() + made } }
    }

    private fun findHomes(computer: EnvironmentConnection, archived: List<ThreadShell>) {
        val shell = computer.shell.value
        val found = HelperThreads.places(archived + shell.helpers.values, shell.scratchProjectId).homes - spoiled[computer.id].orEmpty()
        // One made since the list was read is not in it.
        homes.compute(computer.id) { _, before -> (found + before.orEmpty()).distinct() }
    }

    /**
     * Every phone makes the home under the same name and command, so two of them at once, or one that was interrupted,
     * make one. T3 never gives a name out twice, so after the user deleted that home the next has a name of its own.
     */
    private suspend fun makeHome(computer: EnvironmentConnection, selection: ModelSelection): String {
        suspend fun make(id: String): String {
            launch(computer, id, "$id:launch", HelperThreads.HomeTitle, null, selection)
            computer.dispatch("thread.tag.set") { put("threadId", id); put("tag", HelperThreads.HomeTag); put("tagged", true) }
            archive(computer, id)
            return id
        }
        // Half made, it would stand in T3's sidebar.
        return withContext(NonCancellable) {
            // The name every phone shares may be the very thread that somebody wrote in.
            if (!spoiled[computer.id].isNullOrEmpty()) return@withContext make(UUID.randomUUID().toString())
            try {
                make(UUID.nameUUIDFromBytes("${HelperThreads.HomeTag}:${computer.id}".toByteArray()).toString())
            } catch (_: RpcException) {
                make(UUID.randomUUID().toString())
            }
        }
    }

    /** Whether [block] worked. What did not is left to the sweep. */
    private suspend fun attempt(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }

    /** [Never] is a no that asking again a moment later does not change. The next sweep still looks again. */
    private enum class Done { Yes, Unknown, No, Never }

    /** Asks a few times, because a computer can refuse while something under a thread is still stopping. */
    private suspend fun insist(block: suspend () -> Done): Done {
        var last = Done.No
        for (pause in listOf(300L, 900L, 2_700L, 0L)) {
            last = try {
                block()
            } catch (error: RpcException) {
                when {
                    // This phone lacks the right to do it.
                    error.errorTag == "EnvironmentAuthorizationError" -> Done.Never
                    "already archived" in "${error.message} ${error.error}" -> Done.Yes
                    error.saysMissing -> Done.Unknown
                    else -> Done.No
                }
            } catch (_: IOException) {
                return Done.No
            }
            if (last == Done.Yes || last == Done.Never) break
            delay(pause)
        }
        return last
    }

    private suspend fun archive(computer: EnvironmentConnection, threadId: String): Done = insist {
        computer.dispatch("thread.archive") { put("threadId", threadId) }
        Done.Yes
    }

    private fun places(computer: EnvironmentConnection) = HelperPlaces(computer.shell.value.scratchProjectId, homes[computer.id].orEmpty())

    /**
     * The thread as it is now, archived or not, with only what tells whose it is. Null when the computer knows none
     * by that id. An answer that could not be had or read is an error, because not read is not gone.
     */
    private suspend fun look(computer: EnvironmentConnection, threadId: String): ThreadShell? {
        val answer = try {
            computer.call("orchestration.getThreadProjection", buildJsonObject { put("threadId", threadId); put("fields", JsonArray(emptyList())) })
        } catch (error: RpcException) {
            if (error.saysMissing) return null else throw error
        }
        val thread = answer.obj()?.get("thread").obj() ?: throw IOException(sentence(R.string.core_smart_unread))
        return runCatching { WireJson.decodeFromJsonElement(ThreadShell.serializer(), JsonObject(thread.filterKeys { it in Signs })) }.getOrNull()?.takeIf { it.id == threadId }
            ?: throw IOException(sentence(R.string.core_smart_unread))
    }

    /**
     * The only way a helper is deleted here. It looks at the thread first, whoever asks and whatever they knew, because
     * somebody can have made it theirs since. Anything else is left exactly as it is: the settings offer what looks
     * left behind, and ask first.
     */
    private suspend fun remove(computer: EnvironmentConnection, threadId: String): Done = insist {
        val thread = look(computer, threadId) ?: return@insist Done.Unknown
        val known = withContext(Dispatchers.IO) { ledger.of(computer.id) }.any { it.threadId == threadId }
        val places = places(computer)
        if (!HelperThreads.mayDelete(thread, places, known)) {
            return@insist if (HelperThreads.mayStillQualify(thread, places)) Done.No else Done.Never
        }
        computer.dispatch("thread.delete") { put("threadId", threadId) }
        Done.Yes
    }

    private suspend fun tag(computer: EnvironmentConnection, threadId: String, tag: String) = attempt { computer.dispatch("thread.tag.set") { put("threadId", threadId); put("tag", tag); put("tagged", true) } }

    /**
     * Stops [threadId] when it may still run, and deletes it. What it [acted] on by itself is stopped and stays where the
     * user can look at it. An entry can name any thread, so only one made [since] the turn began counts as started by it.
     */
    private suspend fun end(computer: EnvironmentConnection, threadId: String, running: Boolean, acted: HelperTurn? = null, feature: SmartFeature? = null, since: Long = Long.MAX_VALUE): Done {
        var removed = Done.No
        try {
            withTimeoutOrNull(EndMs) {
                if (running) attempt { computer.dispatch("thread.stop") { put("threadId", threadId) } }
                if (acted != null && feature != null) {
                    var started = emptySet<String>()
                    withTimeoutOrNull(limits.lookMs) { computer.thread(threadId).firstOrNull { state -> started = acted.started(state); acted.finished(state) } }
                    for (id in started) {
                        var made = false
                        attempt { made = look(computer, id)?.let { it.createdAt >= since - ClockSlackMs } == true }
                        if (!made) continue
                        tag(computer, id, HelperThreads.featureTag(feature.key))
                        attempt { computer.dispatch("thread.stop") { put("threadId", id) } }
                    }
                }
                removed = remove(computer, threadId)
                if (removed == Done.Yes) withContext(Dispatchers.IO) { ledger.remove(threadId) }
            }
        } finally {
            busy -= threadId
        }
        return removed
    }

    /** Done with [slot] for good: its turn ended, nobody looks at it any more, or the feature went off. */
    fun close(slot: ProgressSlot) {
        slot.closed = true
        release(slot)
    }

    private fun release(slot: ProgressSlot) {
        val thread = slot.thread ?: return
        slot.thread = null
        if (thread.threadId in writing) return
        val computer = computers.find(thread.environmentId) ?: return
        scope.launch { end(computer, thread.threadId, running = false) }
    }

    /** Looks after every computer for as long as the app runs: once when it connects, and then from time to time. */
    suspend fun sweep() {
        computers.all.collectLatest { all ->
            if (all != null && computers.whole()) withContext(Dispatchers.IO) { ledger.keep(all.mapTo(HashSet()) { it.id }) }
            coroutineScope {
                for (computer in all.orEmpty()) launch {
                    // A short network interruption can reconnect the same computer many times.
                    // Remember a complete scan only. Each deletion still rechecks the thread.
                    var scannedAt: Long? = null
                    combine(computer.shell.map { it.live }, computer.link, computer.scopes, computer.alertnessFlow) { live, _, scopes, mode ->
                        // Background cleanup must wait for session permissions before reading the archive.
                        if (live && scopes != null && computer.mayStartWork()) mode else Alertness.Asleep
                    }.distinctUntilChanged().collectLatest { mode ->
                        if (mode == Alertness.Asleep) return@collectLatest
                        val recent = scannedAt?.let { (System.nanoTime() - it) / 1_000_000 < limits.sweepEveryMs } == true
                        var old: List<String>? = if (recent) emptyList() else null
                        while (true) {
                            val before = old
                            old = sweep(computer, old)
                            if (before == null && old?.isEmpty() == true) scannedAt = System.nanoTime()
                            delay(limits.sweepEveryMs)
                        }
                    }
                }
            }
        }
    }

    /** [old] are archived side chats of our homes that are still to be deleted, null before anybody looked. Returns what is left of them. */
    private suspend fun sweep(computer: EnvironmentConnection, old: List<String>?): List<String>? {
        val written = withContext(Dispatchers.IO) { ledger.of(computer.id) }
        // A notification wake should not fetch every archived conversation. Still recover
        // interrupted helpers, even in the background, and scan when the user comes back.
        if (computer.alertness != Alertness.Awake && written.isEmpty() && computer.shell.value.helpers.isEmpty()) return old
        var archived = old
        if (archived == null) attempt {
            val all = computer.archivedThreads()
            findHomes(computer, all)
            val roots = places(computer)
            archived = all.mapNotNull { if (HelperThreads.mayDelete(it, roots, known = false)) it.id else null }
        }
        // Without the list nobody knows the homes, and a side chat of ours would pass for somebody else's.
        if (!homes.containsKey(computer.id)) return archived
        for (left in written) {
            if (left.threadId in busy) continue
            val thread = try {
                look(computer, left.threadId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Not read is not gone. It stays written down until the computer says what became of it.
                continue
            }
            // Gone, or somebody made it theirs.
            val removed = if (thread != null && HelperThreads.isOwn(thread, places(computer))) end(computer, left.threadId, running = true) else Done.Unknown
            // A launch that was cut off can still arrive for a while. After that the thread never came to be.
            if (removed == Done.Unknown && System.currentTimeMillis() - left.at > limits.lateMs) withContext(Dispatchers.IO) { ledger.remove(left.threadId) }
        }
        val known = written.mapTo(HashSet()) { it.threadId }
        val left = computer.shell.value.helpers.values.filter { it.id !in busy }
        val now = computer.serverNow()
        HelperThreads.toStop(left, places(computer), known, now, limits.answerMs).forEach { end(computer, it, running = true) }
        HelperThreads.toSweep(left, places(computer), known, now, limits.idleMs).forEach { end(computer, it, running = false) }
        archived?.take(OldAtOnce)?.forEach { remove(computer, it) }
        return archived?.drop(OldAtOnce)
    }

    private companion object {
        const val EndMs = 20_000L
        val Json = "application/json".toMediaType()
        const val OldAtOnce = 20

        /** How far a computer's stamp on a new thread may lie before the moment this phone read its clock. */
        const val ClockSlackMs = 2_000L

        /** What [HelperThreads] judges a thread by, and what a [ThreadShell] can't be without. */
        val Signs = setOf("id", "projectId", "title", "modelSelection", "runtimeMode", "lineage", "tags", "createdAt", "deletedAt")
    }
}

/** [selection] at the model's own effort of that name, or at its default when it has none. */
internal fun ModelCatalog.withEffort(selection: ModelSelection, effort: HelpEffort): ModelSelection {
    val option = options(selection).find { it.reasoning && !it.isSwitch }
    val choice = option?.choices?.find { it.id.equals(effort.wire, ignoreCase = true) && it.id !in option.typedOnly } ?: return normalize(selection)
    return normalize(selection.copy(options = JsonArray(listOf(buildJsonObject { put("id", option.id); put("value", choice.id) }))))
}

internal fun sentence(id: Int, vararg values: Any): String = Language.resources.getString(id, *values)
