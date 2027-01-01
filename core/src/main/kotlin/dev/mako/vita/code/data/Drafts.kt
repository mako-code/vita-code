package dev.mako.vita.code.data

import dev.mako.vita.protocol.WireJson
import java.lang.ref.WeakReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.ConnectWords
import dev.mako.vita.protocol.ComposerWords
import dev.mako.vita.protocol.ContextMaxRecords
import dev.mako.vita.protocol.Gap
import dev.mako.vita.protocol.Gapped
import dev.mako.vita.protocol.MessageMaxChars
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ProjectMember
import dev.mako.vita.protocol.Quote
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.attachmentRecord
import dev.mako.vita.protocol.contextReferences
import dev.mako.vita.protocol.follow
import dev.mako.vita.protocol.formatQuote
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.reference
import dev.mako.vita.protocol.referencedRecords
import dev.mako.vita.protocol.str
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

const val MaxAttachments = 100

/** A file picked for a message. The phone keeps its own copy until the message is delivered. */
@Serializable
data class DraftFile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    /** Name of the copy inside the app's attachment folder. */
    val file: String,
    val image: Boolean = false,
    val pasted: Boolean = false,
    /** Where the file came from, so picking it twice adds it once. */
    val origin: String? = null,
    val uploadedId: String? = null,
    val uploadedTo: String? = null,
) {
    val video: Boolean get() = mimeType.startsWith("video/")
    val audio: Boolean get() = mimeType.startsWith("audio/")

    /** Pictures, films and recordings are worth a look. Documents are their chip. */
    val visual: Boolean get() = image || video || audio

    val record: JsonObject get() = attachmentRecord(image, id, name, mimeType, sizeBytes)
}

/** What somebody changes in a queued message: how it was, and which of its [attachments] stay. */
@Serializable
data class QueuedChange(val text: String, val attachments: List<Attachment>, val model: ModelSelection? = null, val stay: List<Attachment> = attachments)

/** The owner can be a child of the thread that posted the notification. */
@Serializable
data class AnswerTarget(val computer: String, val thread: String, val request: String, val question: String)

@Serializable
data class SavedDraft(
    val text: String = "",
    val records: List<JsonObject> = emptyList(),
    val files: List<DraftFile> = emptyList(),
    val model: ModelSelection? = null,
    val runtimeMode: String? = null,
    val plan: Boolean? = null,
    val freshSession: Boolean = false,
    val place: TaskPlace? = null,
    val notes: List<DraftNote> = emptyList(),
    /** When a new task should start by itself. Null starts it when it is sent. */
    val later: Long? = null,
    /** Set while this is a queued message that is being changed. */
    val change: QueuedChange? = null,
    /** What was ticked, when this answers a question. */
    val chosen: List<String> = emptyList(),
    /** Which of its request's questions is in front. The first one knows it. */
    val page: Int = 0,
    /** The name under which its computer was asked to plan it, for as long as no answer came. */
    val planId: String? = null,
    val updatedAt: Long = 0,
    /** Where in [text] something is still the user's to decide. The text itself is plain words. */
    val gaps: List<Gap> = emptyList(),
    val notification: AnswerTarget? = null,
) {
    /** What the user should know about it, in the language of now. */
    val notice: String? get() = notes.joinToString("\n\n") { it.text }.ifEmpty { null }
    val empty: Boolean get() = text.isBlank() && files.isEmpty() && notes.isEmpty()
}

/** Something to tell about a draft. It is saved as what happened and not as a sentence, because the language can change. */
@Serializable
data class DraftNote(val kind: Kind, val detail: String = "", val code: Int = 0) {
    enum class Kind {
        /** [detail] is the text itself, as a server or an agent wrote it. */
        Said, PromptFromLink, PromptWasHidden, ModelUnavailable, MessageReturned,

        /** [detail] is the number. */
        PullRequestNotLoaded, EditReturned, EditDiscarded, ModelNotSaved, TaskNotStarted, SideChatNotStarted, ThreadArchived, ThreadDeleted, WorktreeChanged, NoModel, MachineGone,

        /** [detail] is a computer's name. */
        ProjectGone, Refused,

        /** [detail] is a file's name, [code] the answer's status. */
        FileGone, UploadNotAccepted,

        /** The run that refused the message. A later one must never inherit the Stop action. */
        BackgroundWork,
    }

    /** Why a message could not go out, in contrast to something worth knowing before it does. */
    val failure: Boolean get() = kind != Kind.PromptFromLink && kind != Kind.PromptWasHidden && kind != Kind.ModelUnavailable && kind != Kind.PullRequestNotLoaded && kind != Kind.ThreadDeleted

    val text: String
        get() = with(ComposerWords.current) {
            when (kind) {
                Kind.Said -> detail
                Kind.PromptFromLink -> ConnectWords.current.promptFromLink()
                Kind.PromptWasHidden -> ConnectWords.current.promptWasHidden()
                Kind.ModelUnavailable -> modelUnavailable()
                Kind.PullRequestNotLoaded -> pullRequestNotLoaded(detail)
                Kind.MessageReturned -> messageReturned()
                Kind.EditReturned -> editReturned()
                Kind.EditDiscarded -> editDiscarded()
                Kind.ModelNotSaved -> modelNotSaved()
                Kind.TaskNotStarted -> taskNotStarted()
                Kind.SideChatNotStarted -> sideChatNotStarted()
                Kind.ThreadArchived -> threadArchived()
                Kind.ThreadDeleted -> threadDeleted()
                Kind.BackgroundWork -> backgroundRunning()
                Kind.WorktreeChanged -> worktreeChanged()
                Kind.NoModel -> chooseModel()
                Kind.MachineGone -> machineGone()
                Kind.ProjectGone -> projectGone(detail)
                Kind.Refused -> refused(detail)
                Kind.FileGone -> fileGone(detail)
                Kind.UploadNotAccepted -> uploadNotAccepted(detail, code)
            }
        }
}

/** What someone is writing, alive for as long as the app is. Every screen that shows it shares it. */
@Stable
class Draft internal constructor(val key: String, saved: SavedDraft) {
    val text = TextFieldState(saved.text)
    var records by mutableStateOf(saved.records)
        private set
    var files by mutableStateOf(saved.files)
        private set
    var model by mutableStateOf(saved.model)
    var runtimeMode by mutableStateOf(saved.runtimeMode)
    var plan by mutableStateOf(saved.plan)
    var freshSession by mutableStateOf(saved.freshSession)
    var place by mutableStateOf(saved.place)
    var later by mutableStateOf(saved.later)
    var change by mutableStateOf(saved.change)
    var chosen by mutableStateOf(saved.chosen)
    var page by mutableStateOf(saved.page)
    internal var notification by mutableStateOf(saved.notification)

    /** Whether a queued message has other words or files than before. */
    val rewritten: Boolean get() = change?.let { string != it.text || files.isNotEmpty() || it.stay.size != it.attachments.size } == true
    var planId by mutableStateOf(saved.planId)

    /** Why the last message came back and the like, until the user has read it. */
    var notes by mutableStateOf(saved.notes)

    /** [notes] as text. Set it only to what a server or an agent wrote, or to null once it was read. */
    var notice: String?
        get() = notes.joinToString("\n\n") { it.text }.ifEmpty { null }
        set(said) {
            notes = if (said == null) emptyList() else listOf(DraftNote(DraftNote.Kind.Said, said))
        }

    fun note(kind: DraftNote.Kind, detail: String = "") {
        notes = listOf(DraftNote(kind, detail))
    }

    /** What is on its way and still stands here, so that a second tap does not send it twice. */
    var underway by mutableStateOf<String?>(null)

    /** Files or pasted context still on their way in. Sending waits for them. */
    var importing by mutableStateOf(0)

    /** Raised by whoever put something in and wants the user to go on writing. */
    var focusAsked by mutableStateOf(0)
    internal var touched = false

    /** What the message box keeps with this draft, for as long as there is one. */
    @Volatile var help: Any? = null

    /** Whether it was dictated or polished, for the pets alone. */
    @Volatile var ways: Set<How> = emptySet()

    /** Sent or discarded. What a screen still shows of it is not saved again. */
    @Volatile internal var ended = false

    val string: String get() = text.text.toString()

    /** The gaps as they stood in the text when somebody last looked, which is after every change of it. */
    private var marked by mutableStateOf(saved.marked())
    private fun SavedDraft.marked() = gaps.filter { it.start in 0..<it.end && it.end <= text.length }.let { if (it.isEmpty()) Gapped.None else Gapped(text, it) }

    /** What in the message is still the user's to decide, where it stands now. */
    val gaps: List<Gap> get() = gapsIn(string)

    /** The same in [now], for whoever shows a text that is only on its way in. */
    fun gapsIn(now: String): List<Gap> = marked.let { it.gaps.follow(it.text, now) }

    /** Takes the gaps along to where the text has them now. Whoever sees the text change calls it, since two changes at once look like one that lies over both. */
    fun follow() {
        if (marked.gaps.isEmpty() || marked.text == string) return
        marked = Gapped(string, gaps)
    }

    private inline fun edit(change: TextFieldBuffer.() -> Unit) = Snapshot.withMutableSnapshot {
        follow()
        text.edit(change)
        follow()
    }

    /** Puts [words] into the gap with this number. Null gives it back to what stood there while nobody had said anything. An answer that is [taken] over from before stays open to change. */
    fun fill(index: Int, words: String?, taken: Boolean = false) = Snapshot.withMutableSnapshot {
        val all = gaps
        val gap = all.getOrNull(index) ?: return@withMutableSnapshot
        val next = words ?: gap.unsaid
        val by = next.length - (gap.end - gap.start)
        if (string.substring(gap.start, gap.end) != next) text.edit {
            val caret = selection.max
            replace(gap.start, gap.end, next)
            placeCursorBeforeCharAt(if (caret >= gap.end) caret + by else minOf(caret, gap.start + next.length))
        }
        marked = Gapped(string, all.mapIndexed { at, one ->
            if (at < index) one else if (at == index) one.copy(end = one.start + next.length, answered = words != null, taken = taken && words != null) else one.copy(start = one.start + by, end = one.end + by)
        })
    }

    /** Ends what is known about answered gaps, once nobody goes back to them. While another one waits, they are still counted. */
    fun settle() {
        val all = gaps
        if (all.isNotEmpty() && all.none { it.marked }) marked = Gapped.None
    }
    val blank: Boolean get() = text.text.isBlank() && files.isEmpty()

    internal fun snapshot() = SavedDraft(string, records, files, model, runtimeMode, plan, freshSession, place, notes, later, change, chosen, page, planId, gaps = gaps, notification = notification)

    /** Keep the selection, edit history and the current text field when a checkout goes away. */
    internal fun retarget(next: SavedDraft) = Snapshot.withMutableSnapshot {
        place = next.place
        files = next.files
        model = next.model
    }

    internal fun restore(saved: SavedDraft) = Snapshot.withMutableSnapshot {
        text.edit { replace(0, length, saved.text); placeCursorAfterCharAt(length - 1) }
        text.undoState.clearHistory()
        marked = saved.marked()
        records = saved.records
        files = saved.files
        model = saved.model
        runtimeMode = saved.runtimeMode
        plan = saved.plan
        freshSession = saved.freshSession
        place = saved.place
        later = saved.later
        change = saved.change
        chosen = saved.chosen
        page = saved.page
        notification = saved.notification
        planId = saved.planId
        notes = saved.notes
    }

    /** Puts [insert] at the caret, or over the selection, with a space where words would touch. */
    fun insert(insert: String, spaced: Boolean = true) = edit {
        val from = selection.min
        val to = selection.max
        val before = if (spaced && from > 0 && !charAt(from - 1).isWhitespace()) " " else ""
        val after = if (spaced && (to >= length || !charAt(to).isWhitespace())) " " else ""
        val whole = before + insert + after
        replace(from, to, whole)
        placeCursorBeforeCharAt((from + whole.length).coerceAtMost(length))
    }

    /** Only an active selection in the chat itself should be replaced. Home always appends. */
    fun insertQuote(quote: Quote, atEnd: Boolean = false): Boolean {
        val source = formatQuote(quote)
        val size = text.text.length
        if (size + source.length + 2 > MessageMaxChars) return false
        if (atEnd) replace(size, size, (if (size > 0) "\n" else "") + source + " ") else insert(source)
        focusAsked++
        return true
    }

    fun setText(next: String) = edit {
        replace(0, length, next)
        placeCursorBeforeCharAt(length)
    }

    /** Writes [next] over everything, with what it leaves to the user. */
    fun setText(next: Gapped) = Snapshot.withMutableSnapshot {
        marked = Gapped.None
        setText(next.text)
        marked = next
    }

    /** Replaces a stretch, as a menu does with the word that opened it. */
    fun replace(start: Int, end: Int, insert: String) = edit {
        val from = start.coerceIn(0, length)
        replace(from, end.coerceIn(from, length), insert)
        placeCursorBeforeCharAt((from + insert.length).coerceAtMost(length))
    }

    /** Remembers [record], so its chip has something behind it. False when the message is full. */
    fun remember(record: JsonObject): Boolean {
        val others = records.filter { it["contextId"] != record["contextId"] }
        if (referencedRecords(string, others).size >= ContextMaxRecords) return false
        records = others + record
        return true
    }

    fun mention(record: JsonObject): Boolean = remember(record).also { if (it) insert(record.reference()) }

    /** A search selection goes in together, without replacing anything selected in the editor. */
    fun appendExcerpts(excerpts: List<JsonObject>, prompt: String): Boolean {
        if (excerpts.isEmpty() || excerpts.size > ContextMaxRecords) return false
        val before = string
        val addition = (if (before.isEmpty()) "" else "\n\n") + prompt + "\n" + excerpts.joinToString(" ") { it.reference() }
        val next = before + addition
        if (next.length > MessageMaxChars || liveRecords().size + excerpts.size > ContextMaxRecords) return false
        // An unfinished code block can swallow the references. Never append only part of the selection.
        if (referencedRecords(next, excerpts).size != excerpts.size) return false
        Snapshot.withMutableSnapshot {
            records += excerpts
            replace(before.length, before.length, addition)
            focusAsked++
        }
        return true
    }

    /**
     * Adds files and returns how many did not fit. Documents get a chip where the caret is, and
     * pictures do too once there is text to refer to them from. A document whose chip was deleted is
     * not in the message, so it neither takes up room nor keeps the same file from being added again.
     */
    fun attach(added: List<DraftFile>): Int {
        val live = liveFiles()
        val fresh = added.filter { new -> live.none { it.id == new.id || (new.origin != null && it.origin == new.origin) } }
        val fitting = fresh.take((MaxAttachments - live.size).coerceAtLeast(0))
        val chips = !text.text.isBlank()
        files = files.filter { old -> fitting.none { it.id == old.id } } + fitting
        fitting.forEach { file ->
            if (!file.visual || (file.image && chips)) mention(file.record) else remember(file.record)
        }
        return fresh.size - fitting.size
    }

    /** Adds files whose chips are already in the text on its way in. */
    fun adopt(added: List<DraftFile>) {
        files = files + added.filter { new -> files.none { it.id == new.id } }
    }

    fun update(id: String, change: (DraftFile) -> DraftFile) {
        files = files.map { if (it.id == id) change(it) else it }
    }

    /** Keep the slot and every reference to it. A picker can return after its file was removed. */
    fun replaceFile(id: String, next: DraftFile): Boolean = Snapshot.withMutableSnapshot {
        val live = liveFiles()
        val old = live.find { it.id == id } ?: return@withMutableSnapshot false
        if (files.any { it.id != id && it.id == next.id } || live.any { it.id != id && next.origin != null && it.origin == next.origin }) return@withMutableSnapshot false
        val oldContext = old.record["contextId"]
        val chips = contextReferences(string).filter { it.id == oldContext.str() }
        val record = next.record
        val kept = records.filter { it["contextId"] != oldContext }
        if (chips.isEmpty() && !next.visual && referencedRecords(string, kept).size >= ContextMaxRecords) return@withMutableSnapshot false
        records = kept + record
        update(id) { next }
        if (chips.isNotEmpty()) edit {
            chips.asReversed().forEach { replace(it.start, it.end, record.reference()) }
        } else if (!next.visual) insert(record.reference())
        true
    }

    /** Takes a file out together with every chip that points at it. */
    fun detach(id: String) {
        val file = files.find { it.id == id } ?: return
        files = files - file
        val contextId = file.record["contextId"].str()
        // A note about a page goes on without its picture, and must not name one that is gone.
        records = records.map { if (contextId != null && it["screenshotContextId"].str() == contextId) JsonObject(it - "screenshotContextId") else it }
        val chips = contextReferences(string).filter { it.id == contextId }
        if (chips.isNotEmpty()) edit {
            chips.asReversed().forEach { chip ->
                val end = if (chip.end < length && charAt(chip.end) == ' ') chip.end + 1 else chip.end
                replace(chip.start, end, "")
            }
        }
    }

    /**
     * Documents live only as chips, so a deleted chip lets its document go. The records stay until
     * the message is sent, which is what lets undo bring a chip back whole.
     */
    fun liveFiles(): List<DraftFile> {
        if (files.isEmpty()) return emptyList()
        val ids = contextReferences(string).mapTo(HashSet()) { it.id }
        return files.filter { it.visual || it.record["contextId"].str() in ids }
    }

    fun liveRecords(): List<JsonObject> = referencedRecords(string, records)

    /** Empties the message and keeps the choices around it. */
    fun clear() = Snapshot.withMutableSnapshot {
        edit { replace(0, length, "") }
        text.undoState.clearHistory()
        records = emptyList()
        files = emptyList()
        freshSession = false
        change = null
        chosen = emptyList()
        page = 0
        notice = null
        planId = null
        ways = emptySet()
    }

    /** Restores [other] intact. The composer can ask which files to remove before sending. */
    internal fun takeIn(other: Draft) = Snapshot.withMutableSnapshot {
        val context = other.liveRecords()
        val more = other.string.trim()
        val left = other.gapsIn(more)
        setText(listOf(string.trimEnd(), more).filter { it.isNotEmpty() }.joinToString("\n\n"))
        val at = string.length - more.length
        if (left.isNotEmpty()) marked = Gapped(string, gaps + left.map { it.copy(start = it.start + at, end = it.end + at) })
        records = records.filter { mine -> context.none { it["contextId"] == mine["contextId"] } } + context
        // The source draft may be discarded right after this handoff. Preserve every
        // attachment, even if the combined draft now exceeds the limit for sending.
        adopt(other.liveFiles())
        ways += other.ways
    }

    /** Gives a message back, in front of whatever was written since. [left] is what it still leaves to the user. */
    fun giveBack(message: String, returned: List<DraftFile>, context: List<JsonObject>, reason: DraftNote?, left: List<Gap> = emptyList()) = Snapshot.withMutableSnapshot {
        val now = string
        setText(if (now.isBlank()) message else if (message.isBlank()) now else "${message.trimEnd()}\n\n$now")
        if (left.isNotEmpty() && message.isNotBlank()) marked = Gapped(string, left.filter { it.end <= message.trimEnd().length } + gaps)
        records = context + records.filter { mine -> context.none { it["contextId"] == mine["contextId"] } }
        files = returned + files.filter { mine -> returned.none { it.id == mine.id } }
        if (reason != null) notes = listOf(reason)
    }
}

/** Every unfinished message on this phone, saved a moment after each change. */
class Drafts(
    private val vault: Vault,
    val files: AttachmentFiles,
    private val scope: CoroutineScope,
    /** Ids of the saved machines, or null while they are not read yet. */
    private val machines: StateFlow<Set<String>?> = MutableStateFlow(null),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val observe: CoroutineDispatcher = Dispatchers.Default,
    private val editor: CoroutineDispatcher = Dispatchers.Default,
) {
    /** The drafts opened last. Every chat that is opened has one, so the others stay only while something shows them. */
    private val live = LinkedHashMap<String, Draft>(16, 0.75f, true)

    /** Every draft that somebody may still have. [current] is false once its key was given up. */
    private class Watched(val key: String, val draft: WeakReference<Draft>) {
        lateinit var job: Job
        var current = true
        // A direct save can change what is on disk between two identical editor snapshots.
        var revision by mutableIntStateOf(0)
    }
    private val watched = ArrayList<Watched>()
    private fun all(): List<Draft> = (live.values + watched.mapNotNull { it.draft.get() }).distinct()

    /** Gives [key] up, so that the next one who opens it begins anew. */
    private fun giveUp(key: String): Draft? {
        val before = watched.find { it.key == key && it.current }?.also { it.current = false }
        return live.remove(key) ?: before?.draft?.get()
    }
    private val saved = MutableStateFlow<Map<String, SavedDraft>>(emptyMap())
    private val submitted = MutableStateFlow(saved.value)
    private val loaded = CompletableDeferred<Unit>()
    private val completeRead = CompletableDeferred<Unit>()
    private val removedBeforeLoad = mutableListOf<Removal>()
    private val sendingAnswers = mutableSetOf<String>()
    internal val notificationChanges = MutableStateFlow(0L)

    private data class Removal(val computer: String, val project: String? = null, val destination: TaskPlace? = null) {
        fun matches(key: String, place: TaskPlace?): Boolean {
            if (project != null) return place?.environmentId == computer && place.projectId == project
            return place?.environmentId == computer || key.substringAfter(':').startsWith("$computer/")
        }

        fun moved(draft: SavedDraft): SavedDraft? {
            val target = destination ?: return null
            val previous = draft.place ?: return null
            val same = computer == target.environmentId
            val pull = previous.pullRequest != null
            val base = previous.newWorktree && (same || pull)
            return draft.copy(
                place = target.copy(
                    newWorktree = base || pull,
                    branch = previous.branch.takeIf { base },
                    fromRemote = base && previous.fromRemote,
                    branchChosen = base && previous.branchChosen,
                    pullRequest = previous.pullRequest,
                    group = previous.group.takeIf { same },
                ),
                model = draft.model.takeIf { same },
                files = draft.files.map { file ->
                    if (file.uploadedTo == target.environmentId) file else file.copy(uploadedId = null, uploadedTo = null)
                },
            )
        }
    }

    /** False while the saved drafts could not be read. What they hold, files too, is not known then. */
    @Volatile var whole = false
        private set

    init {
        scope.launch(io) {
            val first = vault.look(FileName, unread)
            val stored = readable((first as? Kept.Some)?.value.orEmpty())
            submitted.value = stored
            take(stored, complete = first !is Kept.Unread)
            loaded.complete(Unit)
            // What is written from now on is kept, and the saved drafts join it when they can be read.
            if (first is Kept.Unread) launch {
                take(readable((vault.await(FileName, unread) as? Kept.Some)?.value.orEmpty()), complete = true)
            }
            // A forced save and a discard can happen between two reads of the editor.
            // Observe both sides, even if the draft list goes from empty back to empty.
            combine(saved, submitted) { drafts, sent -> drafts != sent }.collect { changed ->
                if (!changed) return@collect
                delay(200) // Keep saving even when typing continues without a pause.
                if (saved.value != submitted.value) save()
            }
        }
    }

    // The vault reads the latest snapshot under its write lock, including on retries.
    private fun save() = vault.save(FileName, serializer) {
        saved.value.also { submitted.value = it }
    }

    /** What is written since is newer than what was saved. */
    private fun take(stored: Map<String, SavedDraft>, complete: Boolean) = synchronized(live) {
        // The vault can unlock after several checkouts have been removed in succession.
        val kept = if (removedBeforeLoad.isEmpty()) stored else buildMap {
            for ((key, draft) in stored) {
                var current: SavedDraft? = draft
                for (removal in removedBeforeLoad) {
                    val before = current ?: break
                    if (removal.matches(key, before.place)) current = removal.moved(before)
                }
                current?.let { put(key, it) }
            }
        }
        saved.update { kept + it }
        for (record in watched) {
            val draft = record.draft.get() ?: continue
            if (record.current && !draft.touched && draft.blank) kept[draft.key]?.let(draft::restore)
        }
        if (complete) removedBeforeLoad.clear()
        whole = complete
        if (complete) completeRead.complete(Unit)
        if (kept.values.any { it.notification != null }) notificationChanges.update { it + 1 }
    }

    suspend fun awaitLoaded() = loaded.await()
    internal suspend fun awaitWhole() = completeRead.await()

    internal val storage: StateFlow<VaultTrouble> get() = vault.trouble

    /** The new task being written on the screen in front. */
    @Volatile var onScreen: String? = null

    /** The chat that this task is about to open as, from Send until it has. A screen that is made anew just then goes on there. */
    @Volatile var leadsTo: Route.Thread? = null

    fun open(key: String): Draft = synchronized(live) {
        live[key]?.let { return@synchronized it }
        val draft = watched.find { it.key == key && it.current }?.draft?.get() ?: Draft(key, saved.value[key] ?: SavedDraft()).also(::watch)
        live[key] = draft
        while (live.size > MostLive) live.remove(live.keys.first())
        watched.filter { it.draft.get() == null }.forEach { it.current = false; it.job.cancel(); watched -= it }
        draft
    }

    /** A message that is never saved, for boxes that hand their text to someone else. [key] is where that is, for a recording that leads back. */
    fun scratch(text: String = "", key: String = "scratch"): Draft = Draft(key, SavedDraft(text))

    /** Saves what is written in [draft] for as long as somebody has it. The watching alone does not keep it. */
    private fun watch(draft: Draft) {
        val key = draft.key
        val record = Watched(key, WeakReference(draft))
        // Observe the initial text before open() hands the draft to its editor. If the first
        // change races the observer's first read, an entire one-edit reply can otherwise be lost.
        record.job = scope.launch(observe, start = CoroutineStart.UNDISPATCHED) {
            snapshotFlow {
                record.draft.get()?.takeIf { !it.ended }?.let { record.revision to it.snapshot() }
            }.drop(1).takeWhile { it != null }.filterNotNull().collect { (revision, next) ->
                synchronized(live) {
                    // A forced save or a checkout move can get here before an older observation.
                    if (!record.current || record.revision != revision) return@collect
                    record.draft.get()?.touched = true
                    saved.update { it.withDraft(key, next) }
                }
            }
        }
        watched += record
    }

    private fun Map<String, SavedDraft>.withDraft(key: String, next: SavedDraft): Map<String, SavedDraft> {
        if (get(key)?.copy(updatedAt = 0) == next) return this
        // Settings alone are worth keeping for a thread, but never make a task of their own.
        val keep = !next.empty || next.change != null || next.chosen.isNotEmpty() || next.page > 0 || (key(key) == "thread" && next != SavedDraft())
        return if (keep) this + (key to next.copy(updatedAt = System.currentTimeMillis())) else this - key
    }

    // Publish the editor and its bookkeeping together, before the next snapshot observation.
    // Called with live locked. No file I/O while holding the editor lock.
    private fun capture(draft: Draft, remove: Set<String> = emptySet(), receipts: Set<String> = emptySet()) {
        val record = watched.first { it.current && it.draft.get() === draft }
        val next = Snapshot.withMutableSnapshot {
            record.revision++
            draft.snapshot()
        }
        draft.touched = true
        saved.update { previous ->
            val changed = previous.withDraft(draft.key, next)
            if (receipts.isEmpty()) changed - remove else changed - remove + receipts.associateWith { SavedDraft() }
        }
    }

    // A receipt lives in the same encrypted file as the returned words and files. If Android
    // stops the app before the outbox shrinks, reopening a draft cannot prepend the message twice.
    private fun receipt(entry: Outgoing) = "returned:${entry.environmentId}/${entry.id}"
    internal fun wasReturned(entry: Outgoing) = receipt(entry) in saved.value
    internal fun trimReceipts(queued: List<Outgoing>) = synchronized(live) {
        val receipts = saved.value.keys.filter { it.startsWith("returned:") }
        if (receipts.isNotEmpty()) {
            val keep = queued.mapTo(hashSetOf(), ::receipt)
            saved.update { it - (receipts - keep).toSet() }
        }
    }

    /** Move a group into its draft once, including any text typed while a new chat was opening.
     * Keep the receipts until the outbox confirms that it has saved the removal. */
    internal suspend fun restoreMessages(
        entries: List<Outgoing>,
        destination: String,
        source: String?,
        fill: (Draft) -> Unit,
    ): Pair<Draft, Boolean> {
        // A refusal can arrive on a network thread during a tap or an IME edit. Make
        // the transfer on the same dispatcher as the editor, keeping both disk writes off it.
        val draft = withContext(editor) {
            synchronized(live) {
                val result = open(destination)
                if (!wasReturned(entries.first())) {
                    Snapshot.withMutableSnapshot {
                        fill(result)
                        if (source != null) {
                            val pending = open(source)
                            if (!pending.blank) result.takeIn(pending)
                            pending.clear()
                        }
                    }
                    if (source != null) giveUp(source)?.ended = true
                    capture(result, setOfNotNull(source), entries.mapTo(hashSetOf(), ::receipt))
                }
                result
            }
        }
        // Even a retry with a receipt in memory must confirm that the file is on disk.
        return draft to withContext(io) { whole && save() }
    }

    /** Only for a typed answer. Never put decisions, secret requests or retries here. */
    suspend fun answerFromNotification(target: AnswerTarget, text: String, send: suspend (saved: Boolean) -> Unit) {
        awaitLoaded()
        val key = "notice:${target.computer}/${target.thread}/${UUID.randomUUID()}"
        synchronized(live) {
            sendingAnswers += key
            saved.update { it + (key to SavedDraft(text, notification = target)) }
        }
        var delivered = false
        try {
            send(withContext(io) { whole && save() })
            delivered = true
        } finally {
            synchronized(live) {
                sendingAnswers -= key
                if (delivered) saved.update { it - key } else notificationChanges.update { it + 1 }
            }
            if (delivered) withContext(io) { if (whole) save() }
        }
    }

    /** Offer an unconfirmed answer once. A live response with the same words also confirms a lost acknowledgement. */
    internal fun recoverNotifications(computer: String, threadId: String, state: ThreadState) = synchronized(live) {
        if (notificationChanges.value == 0L) return@synchronized
        for ((key, draft) in saved.value) {
            val target = draft.notification ?: continue
            if (target.computer != computer || target.thread != threadId || key in sendingAnswers) continue
            val request = state.requests.find { it.kind == "user_input" && it.id == target.request }
            val field = question(computer, threadId, target.request, target.question)
            if (key == field) {
                // A failed answer was restored earlier. Do not lose edits if a restart also lost the request.
                if (request == null && state.live) returnAnswer(open(field), open(thread(computer, threadId)))
                continue
            }
            if (request?.answers?.get(target.question).str() == draft.text) {
                saved.update { it - key }
                continue
            }
            val question = if (request?.status == "pending") open(field) else null
            val destination = if (question != null && question.chosen.isEmpty() && (question.blank || question.string == draft.text)) {
                question.notification = target
                question
            } else open(thread(computer, threadId))
            if (destination.string != draft.text) {
                destination.setText(if (destination.string.isEmpty()) draft.text else destination.string + "\n\n" + draft.text)
            }
            capture(destination, setOf(key))
        }
    }

    /** Removing the source and keeping the destination must be one vault snapshot. */
    internal fun returnAnswer(answer: Draft, message: Draft) = synchronized(live) {
        if (!answer.blank) message.takeIn(answer)
        giveUp(answer.key)?.ended = true
        capture(message, setOf(answer.key))
    }

    /** Package replacement can end this process before the next snapshot notification or the 200 ms save. */
    suspend fun saveBeforeUpdate(busy: (Draft) -> Boolean = { false }): Boolean {
        awaitLoaded()
        if (!whole) return false
        synchronized(live) {
            for (record in watched) {
                val draft = record.draft.get() ?: continue
                if (!record.current || draft.ended) continue
                if (draft.importing > 0 || draft.underway != null || busy(draft)) return false
                val next = Snapshot.withMutableSnapshot {
                    record.revision++
                    draft.snapshot()
                }
                saved.update { it.withDraft(draft.key, next) }
            }
        }
        return save()
    }

    private fun key(name: String) = name.substringBefore(':')

    /** Unsent new tasks with something in them, newest first. */
    val tasks: Flow<List<Pair<String, SavedDraft>>> = combine(saved, machines) { all, known ->
        all.filter { (key, draft) -> key.startsWith("task:") && !draft.empty && !draft.away(known) }.toList().sortedByDescending { it.second.updatedAt }
    }.distinctUntilChanged()

    /** Written for a machine that is not here now, such as one of an account that signed out. It waits unseen. */
    private fun SavedDraft.away(known: Set<String>?) = known != null && place != null && place.environmentId !in known

    /** Where the next new task is written: the draft that was left open, unless its machine is gone. */
    fun nextTask(): String = task().takeIf { saved.value[it]?.away(machines.value) != true } ?: task(UUID.randomUUID().toString())

    /** The requests and messages of a thread for which something was typed. */
    internal fun answered(environmentId: String, threadId: String): Set<String> = synchronized(live) {
        val start = answers(environmentId, threadId)
        (saved.value.keys + all().filterNot { it.blank }.map { it.key }).filter { it.startsWith(start) }.mapTo(HashSet()) { it.removePrefix(start).substringBefore('/') }
    }

    /** One short line per unsent reply. Settings, edits and answers to requests stay private to the composer. */
    val replies: Flow<Map<String, String>> = saved.map { all ->
        buildMap {
            for ((key, draft) in all) {
                if (!key.startsWith("thread:")) continue
                val line = draft.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120)
                put(key, line ?: draft.files.firstOrNull()?.name ?: continue)
            }
        }
    }.distinctUntilChanged()

    /** Threads with an unsent message, as `environment/thread`. */
    val threads: Flow<Set<String>> = saved.map { all ->
        all.filter { (key, draft) -> key.startsWith("thread:") && (draft.text.isNotBlank() || draft.files.isNotEmpty()) }.keys.mapTo(HashSet()) { it.removePrefix("thread:") } as Set<String>
    }.distinctUntilChanged()

    /** What was typed or ticked for a request: each question's id with the key of its draft. */
    internal fun answersTo(environmentId: String, threadId: String, requestId: String): List<Pair<String, String>> = synchronized(live) {
        val start = question(environmentId, threadId, requestId, "")
        (saved.value.keys + all().filterNot { it.blank && it.chosen.isEmpty() && it.page == 0 }.map { it.key }).filter { it.startsWith(start) }.map { it.removePrefix(start) to it }
    }

    /** Every queued message of a thread that somebody has begun to change. */
    fun edits(environmentId: String, threadId: String): List<Draft> = synchronized(live) {
        val start = edit(environmentId, threadId, "")
        (saved.value.keys + all().filter { it.change != null }.map { it.key }).filter { it.startsWith(start) }.map(::open)
    }

    /** Questions for a side chat that no computer has answered yet. */
    fun asides(environmentId: String, threadId: String): List<Draft> = synchronized(live) {
        val start = aside(environmentId, threadId, "")
        val keys = saved.value.keys.filterTo(linkedSetOf()) { it.startsWith(start) }
        // A chat can reopen before the observer has saved its question. The live text wins
        // both when the question has just been written and when it has just been cleared.
        for (record in watched) {
            if (!record.current || !record.key.startsWith(start)) continue
            val draft = record.draft.get() ?: continue
            if (draft.blank || draft.ended) keys.remove(record.key) else keys.add(record.key)
        }
        keys.map(::open)
    }

    /** A local message that Home can show. A newer edit can precede its snapshot observer. */
    fun preview(key: String): SavedDraft? = synchronized(live) {
        if (!whole || !key.startsWith("thread:") && !key.startsWith("task:")) return null
        val savedDraft = saved.value[key] ?: return null
        if (savedDraft.empty || savedDraft.away(machines.value) || savedDraft.notification != null || savedDraft.change != null) return null
        val editor = watched.find { it.current && it.key == key }?.draft?.get()
        if (editor != null) {
            if (editor.ended || editor.underway != null || editor.importing > 0) return null
            if (editor.snapshot() != savedDraft.copy(updatedAt = 0)) return null
        }
        savedDraft
    }

    /** Called on the editor thread. Never discard replacement text or reset a chat's preferences. */
    fun discardIfUnchanged(key: String, shown: SavedDraft): Boolean = synchronized(live) {
        if (preview(key) !== shown || shown.planId != null) return false
        if (key.startsWith("thread:")) {
            val reply = open(key)
            reply.clear()
            reply.freshSession = shown.freshSession
            capture(reply)
        } else discard(key)
        true
    }

    fun discard(key: String) = synchronized(live) {
        giveUp(key)?.let { draft ->
            draft.ended = true
            draft.clear()
        }
        saved.update { it - key }
    }

    /** Ends a draft that was sent, without emptying the one a screen may still show. */
    fun release(key: String) = synchronized(live) {
        giveUp(key)?.ended = true
        saved.update { it - key }
    }

    fun forget(environmentId: String) = forget(Removal(environmentId))

    /** Computer removal must survive a restart even inside the normal edit debounce. */
    internal suspend fun forgetAndSave(environmentId: String) {
        awaitLoaded()
        forget(environmentId)
        if (whole) withContext(io) {
            save()
        }
    }

    /** Move unsent tasks once the final set of successful removals is known. A checkout on
     * the same computer can still use the chosen base branch and the existing uploaded files. */
    fun removeCheckouts(checkouts: List<ProjectMember>, removed: List<ProjectMember>) {
        val remaining = checkouts.filterNot { member ->
            removed.any { it.environmentId == member.environmentId && it.project.id == member.project.id }
        }
        for (from in removed) {
            val to = remaining.firstOrNull { it.environmentId == from.environmentId } ?: remaining.firstOrNull()
            val place = to?.let { TaskPlace(it.environmentId, it.project.id) }
            forget(Removal(from.environmentId, from.project.id, place))
        }
    }

    private fun forget(removal: Removal) = synchronized(live) {
        // Removal can race both the first vault read and a change of destination between saves.
        if (!whole) removedBeforeLoad += removal
        val affected = saved.value.filter { (key, draft) -> removal.matches(key, draft.place) }.toMutableMap()
        val open = mutableMapOf<String, Watched>()
        for (record in watched) {
            if (!record.current) continue
            val draft = record.draft.get() ?: continue
            if (removal.matches(record.key, draft.place)) {
                open[record.key] = record
                affected[record.key] = draft.snapshot()
            } else affected.remove(record.key)
        }
        for ((key, draft) in affected) {
            val next = removal.moved(draft)
            if (next == null) discard(key) else {
                open[key]?.let { record ->
                    record.draft.get()?.retarget(next)
                    record.revision++
                }
                saved.update { it.withDraft(key, next) }
            }
        }
    }

    /** Both the draft and the upload must belong to the computer the clipboard identifies.
     * Live edits take precedence over a stale saved copy, even after a task changes destination. */
    fun findFile(environmentId: String, id: String): DraftFile? = synchronized(live) {
        fun lookup(key: String, place: TaskPlace?, files: List<DraftFile>): DraftFile? {
            val owner = place?.environmentId ?: if (key.startsWith("task:")) "" else key.substringAfter(':').substringBefore('/')
            if (owner != environmentId) return null
            return files.find { it.id == id || (it.uploadedTo == environmentId && it.uploadedId == id) }
        }
        val open = HashSet<String>()
        for (record in watched) {
            if (!record.current) continue
            val draft = record.draft.get() ?: continue
            open.add(record.key)
            lookup(record.key, draft.place, draft.files)?.let { return@synchronized it }
        }
        saved.value.firstNotNullOfOrNull { (key, saved) ->
            if (key in open) null else lookup(key, saved.place, saved.files)
        }
    }

    /** Files some draft still needs. */
    internal fun filesInUse(): Set<String> = synchronized(live) {
        saved.value.values.flatMapTo(HashSet()) { draft -> draft.files.map { it.file } } + all().flatMap { draft -> draft.files.map { it.file } }
    }

    companion object {
        private const val FileName = "drafts"
        private const val MostLive = 24
        private val serializer = MapSerializer(String.serializer(), SavedDraft.serializer())
        private val unread = MapSerializer(String.serializer(), JsonElement.serializer())

        /** One that cannot be read costs only itself. */
        internal fun readable(all: Map<String, JsonElement>): Map<String, SavedDraft> = all.mapNotNull { (key, one) ->
            runCatching { WireJson.decodeFromJsonElement(SavedDraft.serializer(), one) }.getOrNull()?.let { key to it }
        }.toMap()

        fun thread(environmentId: String, threadId: String) = "thread:$environmentId/$threadId"
        fun edit(environmentId: String, threadId: String, runId: String) = "edit:$environmentId/$threadId/$runId"
        fun aside(environmentId: String, threadId: String, id: String) = "aside:$environmentId/$threadId/$id"
        fun question(environmentId: String, threadId: String, requestId: String, questionId: String) = "question:$environmentId/$threadId/$requestId/$questionId"
        fun answers(environmentId: String, threadId: String) = "question:$environmentId/$threadId/"
        fun task(id: String = "new") = "task:$id"
    }
}

/** The app's own copies of attached files, so previews and sending work offline and after a restart. */
class AttachmentFiles(private val directory: File) {
    init {
        directory.mkdirs()
    }

    fun of(file: DraftFile): File = File(directory, file.file)

    fun create(extension: String): File = File(directory, UUID.randomUUID().toString() + extension.takeIf { it.isNotEmpty() }?.let { ".$it" }.orEmpty())

    /** Deletes copies nobody refers to. Fresh ones are left alone, since they may be on their way into a draft. */
    fun sweep(used: Set<String>) {
        val limit = System.currentTimeMillis() - 60 * 60_000
        directory.listFiles().orEmpty().filter { it.name !in used && it.lastModified() < limit }.forEach { it.delete() }
    }
}
