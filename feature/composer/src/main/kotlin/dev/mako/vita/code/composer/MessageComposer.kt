package dev.mako.vita.code.composer

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.mako.vita.code.ui.menu.menuOrigin
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.MaxAttachments
import dev.mako.vita.code.data.SavedPrompts
import dev.mako.vita.code.data.ScriptedSmart
import dev.mako.vita.protocol.PolishStyle
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.Upload
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.tour.LightShape
import dev.mako.vita.code.ui.tour.LocalTour
import dev.mako.vita.code.ui.tour.Tour
import dev.mako.vita.code.ui.tour.TourSpot
import dev.mako.vita.code.ui.tour.tourAccess
import dev.mako.vita.code.ui.tour.tourSpot
import dev.mako.vita.protocol.ComposerClip
import dev.mako.vita.protocol.ComposerTrigger
import dev.mako.vita.protocol.ContextMaxRecords
import dev.mako.vita.protocol.ContextWindow
import dev.mako.vita.protocol.MessageMaxChars
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PastedSecret
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.composerTrigger
import dev.mako.vita.protocol.editingTrigger
import dev.mako.vita.protocol.contextReferences
import dev.mako.vita.protocol.decodeClipHtml
import dev.mako.vita.protocol.decodeUriComponent
import dev.mako.vita.protocol.detectSecret
import dev.mako.vita.protocol.detectSecrets
import dev.mako.vita.protocol.formatModelSlugName
import dev.mako.vita.protocol.formatReference
import dev.mako.vita.protocol.hasWords
import dev.mako.vita.protocol.lately
import dev.mako.vita.protocol.modelChipName
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.reference
import dev.mako.vita.protocol.referencedRecords
import dev.mako.vita.protocol.renameRecords
import dev.mako.vita.protocol.replaceReferences
import dev.mako.vita.protocol.stillAt
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadRecord
import dev.mako.vita.protocol.withLinks
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Where a message goes. Everything the composer looks up, it looks up there. */
@androidx.compose.runtime.Immutable
internal data class ComposerPlace(
    val connection: EnvironmentConnection?,
    val threadId: String?,
    val projectId: String?,
    val cwd: String?,
    val repository: String?,
    val pulls: List<PullLink> = emptyList(),
) {
    val environmentId: String? get() = connection?.id
}

/** Choosing files and pictures, each through Android's own picker. */
@Stable
internal class Pickers(val photos: () -> Unit, val files: () -> Unit, val replace: (DraftFile) -> Unit)

@Composable
internal fun rememberPickers(attacher: Attacher, anyFile: Boolean): Pickers {
    val current by rememberUpdatedState(attacher)
    val media = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MaxAttachments)) { current.addUris(it) }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { current.addUris(it) }
    var replacing by rememberSaveable { mutableStateOf<String?>(null) }
    val replacement = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = replacing
        replacing = null
        if (uri != null && id != null) current.replace(id, uri)
    }
    return remember(anyFile) {
        Pickers(
            photos = { media.launch(PickVisualMediaRequest(if (anyFile) ActivityResultContracts.PickVisualMedia.ImageAndVideo else ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            files = { documents.launch(arrayOf("*/*")) },
            replace = { file ->
                replacing = file.id
                replacement.launch(arrayOf(if (anyFile) "*/*" else "image/*"))
            },
        )
    }
}

private enum class ToolSet { Tools, Voice }

/** So long after a recording has gone into the message nothing is sent by a touch that was still meant for the recording. */
private const val ReadFirstMs = 400L

/** What the help with writing has beside the model just now. */
private enum class HelpTool { None, Offers, Polish, Undo, UndoAndAgain }

/**
 * Writing a message, whatever it is for. It owns the text, the chips, files, menus, pastes and
 * dictation. What sending means is up to whoever shows it.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun MessageComposer(
    draft: Draft,
    place: ComposerPlace,
    catalog: ModelCatalog,
    selection: ModelSelection?,
    boundTo: String?,
    mode: String,
    plan: Boolean,
    /** What the button does when there is something to send, and when there is not. Null leaves it to dictation. */
    primary: Primary,
    idle: Primary?,
    canSend: Boolean,
    placeholder: String,
    commands: Set<Command>,
    onPrimary: (Primary, opposite: Boolean) -> Unit,
    onCommand: (String) -> Unit,
    onModel: (ModelSelection) -> Unit,
    onMode: (String) -> Unit,
    onPlan: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** What a run goes by without a choice of the user, to tell theirs apart and to go back to it. */
    defaults: RunDefaults? = null,
    suggestion: String? = null,
    canCompact: Boolean = false,
    offersUsage: Boolean = false,
    context: ContextWindow? = null,
    history: List<String> = emptyList(),
    readOnly: Boolean = false,
    focus: FocusRequester = remember { FocusRequester() },
    dock: DockShape,
    /** The line about now, unless something else has its place. */
    line: NowLine? = null,
    /** What stands there while [line] has nothing to say that the conversation does not show: the summary of the turn, or what waits. */
    summary: NowLine? = null,
    queue: NowLine? = null,
    now: @Composable (NowLine) -> Unit = {},
    /** What else a message can do to an agent at work. Null while none works. */
    steering: Steering? = null,
    /** The thread a reply is written for, or null for a new task. */
    helpFor: ThreadKey? = null,
    /** A reply can be drafted here, now or, as [draftWaits] says, later. */
    draftsReply: Boolean = false,
    draftWaits: String? = null,
    /** What there is to tell about the thread, or null while there is nothing. */
    catchUp: CatchUpPlace? = null,
    /** What the agent's last answer asks, when it asks several things. */
    asked: Asked? = null,
    onLater: (() -> Unit)? = null,
    /** How the thread stands while nobody works on it, or null. */
    rest: Rest? = null,
    /** What the button does, where its own name says too little. */
    primaryName: String? = null,
    /** Takes a pasted key when something on screen is waiting for one. */
    onSecret: (PastedSecret) -> Boolean = { false },
    extraFiles: (@Composable () -> Unit)? = null,
    /** What the agent waits for just now, above the message or in its place. */
    request: Any? = null,
    /** A new thread: what it asks for stands above the message, and what it will use between the message and its controls. */
    task: TaskBox? = null,
) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = Vita.colors
    val scope = rememberCoroutineScope()
    val environmentId by rememberUpdatedState(place.environmentId)
    val say: (String) -> Unit = remember(navigator) { { navigator.toast(it) } }
    val attacher = remember(draft) { Attacher(graph, draft, { environmentId }, say) }
    val skills = remember(catalog, selection?.instanceId) {
        catalog.provider(selection?.instanceId)?.skills.orEmpty().filter { it.usable }
            .associate { it.name to (it.displayName?.trim()?.ifEmpty { null } ?: it.name) }
    }
    // One for as long as the draft is open. A new one would begin the input again, and that opens the keyboard.
    val chips = remember(draft) { Chips() }
    chips.know(skills, catalog.mentions)
    val uploads by graph.uploads.states.collectAsStateWithLifecycle()
    val returnKey by graph.prefs.state(DevicePrefs.returnKey)
    val dictation = remember(graph) { Dictation.of(graph) }
    val canDictate = !readOnly && rememberCanDictate()
    val listening = dictation.draft === draft && dictation.busy
    val begin = rememberDictationStart()
    val filesAllowed = place.connection.fileLimit() != null
    val pickers = rememberPickers(attacher, filesAllowed)
    val secretsAllowed = Command.Secret in commands
    val help = remember(draft, graph.smart) { Help.of(draft, graph.smart, helpFor) }
    val helpReady by graph.smart.ready.collectAsStateWithLifecycle()
    val helpPrefs by graph.prefs.state(DevicePrefs.writingHelp)
    val worded by remember(draft) { derivedStateOf { hasWords(draft.string) } }
    val lesson = LocalTour.current?.takeIf { it.spot == TourSpot.Polish }
    val practice = if (lesson != null) graph.smart as? ScriptedSmart else null
    val canPolish = (practice != null || helpReady && helpPrefs.allows(SmartFeature.Polish)) && worded && !readOnly && !help.busy
    help.Follow(say)
    val filling = rememberFilling(draft, help, dock)
    val hand = remember(dock) { Hand() }
    LaunchedEffect(dock) { snapshotFlow { dock.now.led() }.drop(1).collect { hand.left() } }
    // It opens by itself once, when the words have landed, and never over something the agent waits for.
    LaunchedEffect(filling, help.asks, request) {
        if (request != null) filling.close()
        else if (help.asks) {
            help.asks = false
            // Whoever reads or has a hand on it just now is left alone. The marks say it too.
            filling.arrived(comes = !dock.now.reading && !dock.now.led() && !hand.near)
        }
    }
    val about = help.catchUp
    val toTell = catchUp.takeIf { about != null && helpReady && helpPrefs.allows(SmartFeature.CatchUp) && !readOnly }
    fun tell() {
        dock.now.missed = false
        if (about?.shape == CatchingUp.Shape.Open) about.close() else toTell?.let { about?.open(it.key) }
    }
    if (about != null) {
        val telling by rememberUpdatedState(catchUp)
        LaunchedEffect(about) { about.enter(snapshotFlow { telling }.filterNotNull().first().key) }
        // Whoever writes wants to see what they write.
        LaunchedEffect(about, draft) { snapshotFlow { draft.string }.drop(1).collect { if (it.isNotBlank()) { dock.now.missed = false; about.fold() } } }
    }
    // The words become English in a project where the user wants that. Whoever has nothing but English is not asked.
    val locales by Language.locales.collectAsStateWithLifecycle()
    val otherLanguage = remember(locales) { !Language.onlyEnglish }
    val englishKey = place.repository ?: "${place.environmentId}/${place.projectId}"
    val englishProjects by graph.prefs.state(ComposerPrefs.englishProjects)
    val inEnglish = otherLanguage && englishKey in englishProjects
    val englishHinted by graph.prefs.state(ComposerPrefs.englishHint)
    val styleKey = if (place.environmentId != null && place.projectId != null) "${place.environmentId}/${place.projectId}" else null
    val styles by graph.prefs.state(ComposerPrefs.styles)
    var temporary by remember(draft, styleKey) { mutableStateOf(PolishStyle.Better) }
    val style = PolishStyle.entries.find { it.name == styles[styleKey] } ?: temporary
    val voicePolish by graph.prefs.state(ComposerPrefs.voicePolish)
    fun polish(english: Boolean = inEnglish, mode: PolishStyle = style) {
        graph.prefs[ComposerPrefs.holdHint] = true
        help.startPolish(place, skills, catalog.mentions, english, practice = practice, style = mode)
    }
    fun setEnglish(on: Boolean) {
        graph.prefs[ComposerPrefs.englishHint] = true
        graph.prefs[ComposerPrefs.englishProjects] = if (on) englishProjects + englishKey else englishProjects - englishKey
    }
    fun undoHelp() {
        scope.launch { help.undo() }
    }

    /** Shows what became of the user's words. Closed without a choice it leaves everything as it is, the cursor too. */
    fun showChanges(original: String) {
        val suggested = draft.string
        val wrote = dock.focused
        navigator.sheet { close ->
            // Whoever changed the message meanwhile, by dictation or on another page, keeps what they have.
            ChangesSheet(original, suggested, onOriginal = { if (help.original == original) undoHelp() }, onApply = { if (help.original == original) help.accept() }, close) {
                if (wrote) runCatching { focus.requestFocus() }
            }
        }
    }

    // It goes with the next word, and by itself after a while.
    LaunchedEffect(help.between) { if (help.between) { withTimeoutOrNull(6_000) { snapshotFlow { draft.string }.drop(1).first() }; help.between = false } }
    // Said once, to somebody who has written enough to gain from it. The tour says it itself.
    val hinted = graph.prefs.state(ComposerPrefs.holdHint).value || LocalTour.current != null
    val long by remember(draft) { derivedStateOf { draft.string.length > 48 && draft.string.trim().count { it == ' ' } >= 7 } }
    var longDraft by remember(draft) { mutableStateOf(false) }
    val editorScroll = rememberScrollState()
    val attachmentScroll = rememberLazyListState()
    var savedScroll by remember(draft, longDraft) { mutableStateOf<Int?>(null) }
    val collapsed = savedScroll != null
    fun toggleDraft() {
        val saved = savedScroll
        if (saved == null) {
            savedScroll = editorScroll.value
        } else {
            savedScroll = null
            scope.launch {
                // Let the expanded field measure before restoring the old reading position.
                withFrameNanos { }
                editorScroll.scrollTo(saved)
            }
        }
    }
    val hint = !collapsed && !hinted && canPolish && long && !help.canUndo && !help.turn.moving && !listening

    var shownTools by remember { mutableStateOf(ToolSet.Tools) }
    var camera by remember { mutableStateOf(false) }
    val plus = remember(dock) { PlusCard() }
    val helps = remember(dock) { PlusCard() }
    val answers = remember(dock) { AnswerEach() }
    val blank by remember(draft) { derivedStateOf { draft.blank } }
    val live by remember(draft) { derivedStateOf { draft.liveFiles() } }
    val strip = remember(live, uploads, place.environmentId) { stripFiles(live, uploads, place.environmentId) }
    BackHandler(enabled = shownTools != ToolSet.Tools) { shownTools = ToolSet.Tools }
    val density = LocalDensity.current
    val coming = WindowInsets.imeAnimationTarget
    val keyboardOpen = remember(coming, density) { derivedStateOf { coming.getBottom(density) > 0 } }
    // The parent reads dock.typing while focused. Publishing a new callback after every
    // composition would invalidate the parent again, even with no change in the IME.
    SideEffect { dock.keyboard = keyboardOpen }
    val typing = dock.focused && keyboardOpen.value
    val settings = dock.settings
    // A thread that is settled or sleeps needs no box yet. One line says how it stands, and a touch makes it the box.
    val calm = dock.free && blank && !typing && shownTools == ToolSet.Tools && !settings.shown && !plus.shown && !helps.shown && !answers.card.shown && !listening && draft.importing == 0 && strip.isEmpty() && extraFiles == null && !help.busy && !help.canUndo && (about == null || about.shape == CatchingUp.Shape.Away)
    val rests = rest?.takeIf { calm }
    val slim = calm && (dock.now.reading || rests != null)
    val open = !slim
    SideEffect { dock.slim = slim }

    // Files go out as soon as there is a machine to take them, and again when the target changes.
    val link = place.connection?.link?.collectAsStateWithLifecycle()?.value
    // A replacement can arrive before Compose observes the removal. Upload progress and the
    // server id change a file's metadata but must not start another transfer.
    val uploadIds = remember(draft.files) { draft.files.map { it.id } }
    var previousLink by remember(place.environmentId) { mutableStateOf(link) }
    LaunchedEffect(place.environmentId, link, uploadIds) {
        val reconnected = previousLink != Link.Online && link == Link.Online
        previousLink = link
        if (link == Link.Online) place.environmentId?.let(attacher::upload)
        // Retry an interrupted transfer on reconnect, once. Leave failures alone on opening a draft.
        if (reconnected) live.forEach(attacher::retry)
    }

    fun sheet(content: @Composable (() -> Unit) -> Unit) = navigator.sheet(content)

    fun addSecret(found: PastedSecret? = null) {
        val connection = place.connection ?: return
        val thread = place.threadId ?: return
        sheet { close -> SecretSheet(connection, thread, draft, found, close) }
    }

    // The text that was last looked through for keys.
    val read = remember(draft) { arrayOf(draft.string) }

    /** Puts back what was taken out for the question, where it stood. Once the words there are others, the keys go where the caret is. */
    fun show(start: Int, rest: String, original: String) {
        if (rest.isNotEmpty() && draft.string.startsWith(rest, start)) draft.replace(start, start + rest.length, original)
        else draft.insert(if (rest.isEmpty()) original else original.lines().filter { detectSecret(it) != null }.joinToString("\n"), spaced = false)
        // Somebody chose to show it, so it is not asked about again.
        read[0] = draft.string
    }

    /** False where nothing can keep a key private. The text then stays as it came. */
    fun offerSecret(found: List<PastedSecret>, show: () -> Unit): Boolean {
        if (found.size == 1 && onSecret(found.single())) return true
        val connection = place.connection ?: return false
        val thread = place.threadId ?: return false
        if (!secretsAllowed) return false
        sheet { close -> KeepPrivateSheet(connection, thread, draft, found, show, say, close) }
        return true
    }

    suspend fun importClip(text: String, clip: ComposerClip) {
        draft.importing++
        try {
            val target = place.connection
            val linked = target?.let { runCatching { linkedIds(it) }.getOrDefault(emptySet()) }.orEmpty()
            val wanted = referencedRecords(text, clip.records)
            val (renamed, records) = renameRecords(text, wanted) { UUID.randomUUID().toString() }
            val foreign = records.filter { it["kind"].str() == "thread" && it["environmentId"].str() != target?.id && it["environmentId"].str() !in linked }
            val kept = records - foreign.toSet()
            if (draft.liveRecords().size + kept.size > ContextMaxRecords) {
                say(Language.resources.getString(R.string.composer_remove_some_context_from_this_message_before))
                return
            }
            val lost = ArrayList<String>()
            val asText = foreign.mapNotNullTo(HashSet()) { it["contextId"].str() }
            val files = ArrayList<DraftFile>()
            // An attachment's chip is named after its copy here, so each one that arrives moves.
            val moved = HashMap<String, String>()
            for (record in kept) {
                val attachment = record["attachmentId"].str()
                if (attachment == null) { draft.remember(record); continue }
                val name = record["name"].str() ?: "file"
                val old = record["contextId"].str().orEmpty()
                try {
                    if (draft.liveFiles().size + files.size >= MaxAttachments) throw AttachException("full")
                    val copy = attacher.copyFrom(clip.environmentId, attachment, name, record["mimeType"].str() ?: "application/octet-stream", record["kind"].str() == "image")
                    files += copy
                    val named = copy.record.getValue("contextId")
                    moved[old] = named.str().orEmpty()
                    draft.remember(JsonObject(record + ("attachmentId" to JsonPrimitive(copy.id)) + ("contextId" to named)))
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    lost += name
                    asText += old
                }
            }
            draft.adopt(files)
            draft.insert(replaceReferences(renamed) { if (it.id in asText) it.label else formatReference(it.kind, moved[it.id] ?: it.id, it.label) })
            target?.let { attacher.upload(it.id) }
            val notes = listOfNotNull(
                if (lost.isNotEmpty()) Language.resources.getString(R.string.composer_these_were_not_copied, listed(lost)) else null,
                if (foreign.isNotEmpty()) Language.resources.getQuantityString(R.plurals.composer_are_on_another_computer_so_they_were, foreign.size, listed(foreign.map { it["title"].str().orEmpty() })) else null,
            )
            if (notes.isNotEmpty()) say(notes.joinToString(" "))
        } finally {
            draft.importing--
        }
    }

    /** The paste counts as done from here on, so it arrives also when the chat is left meanwhile. */
    fun bringClip(text: String, clip: ComposerClip) { graph.scope.launch(Dispatchers.Main) { importClip(text, clip) } }

    fun paste(paste: Paste): Boolean {
        if (readOnly) return true
        if (paste.uris.isNotEmpty()) {
            attacher.addUris(paste.uris)
            return true
        }
        val copied = paste.text ?: return false
        val text = if (paste.plain) copied else withLinks(copied, paste.html)
        val clip = decodeClipHtml(paste.html) ?: threadLink(text)?.let { (environment, thread, label) ->
            val title = graph.environments.find(environment)?.shell?.value?.threads?.get(thread)?.title ?: label ?: Language.resources.getString(R.string.composer_thread)
            val record = threadRecord(environment, thread, title)
            bringClip(record.reference(), ComposerClip(environment, thread, listOf(record)))
            return true
        }
        if (clip != null) {
            bringClip(text, clip)
            return true
        }
        if (paste.plain) return false
        val found = detectSecrets(text)
        val start = draft.text.selection.min
        if (found != null && offerSecret(found.secrets) { show(start, found.rest, text) }) {
            if (found.rest.isNotEmpty()) draft.insert(found.rest, spaced = false)
            return true
        }
        val selected = draft.text.selection.length
        if (attacher.addText(text, MessageMaxChars - draft.text.text.length + selected)) return true
        if (text != copied) draft.insert(text, spaced = false)
        return text != copied
    }

    // Keyboards with a clipboard of their own insert text without calling it a paste.
    val offerNow by rememberUpdatedState { found: List<PastedSecret>, show: () -> Unit -> offerSecret(found, show) }
    LaunchedEffect(draft, secretsAllowed) {
        read[0] = draft.string
        snapshotFlow { draft.string }.drop(1).collect { now ->
            val old = read[0]
            read[0] = now
            if (now.length - old.length < 20) return@collect
            val head = now.commonPrefixWith(old).length
            val tail = now.drop(head).commonSuffixWith(old.drop(head)).length
            val inserted = now.substring(head, now.length - tail)
            if (contextReferences(inserted).isNotEmpty() || "never print it)" in inserted) return@collect
            val found = detectSecrets(inserted) ?: return@collect
            if (!offerNow(found.secrets) { show(head, found.rest, inserted) }) return@collect
            draft.replace(head, now.length - tail, found.rest)
            read[0] = draft.string
        }
    }

    // The menu for the word at the caret.
    val menuScope = remember(place, catalog, selection?.instanceId, commands, canCompact, offersUsage) {
        MenuScope(graph, place.connection, place.threadId, place.projectId, place.cwd, place.repository, place.pulls, catalog, selection?.instanceId, commands, canCompact, offersUsage)
    }
    var menu by remember(draft) { mutableStateOf<Pair<ComposerTrigger, Menu>?>(null) }
    var highlighted by remember(draft) { mutableStateOf<String?>(null) }
    var lookingUp by remember(draft) { mutableStateOf<ComposerTrigger?>(null) }
    var dismissed by remember(draft) { mutableStateOf<ComposerTrigger?>(null) }
    var menuRound by remember(draft) { mutableIntStateOf(0) }
    val focused = dock.focused
    LaunchedEffect(draft, menuScope, focused, readOnly, menuRound) {
        var before: String? = null
        var active: ComposerTrigger? = null
        snapshotFlow {
            val range = draft.text.selection
            if (!focused || readOnly || !range.collapsed) null else draft.string to range.end
        }.map { input ->
            // After Back, normal prose must not extend a dismissed multi-word path search.
            val next = input?.let { (text, caret) -> editingTrigger(text, caret, before, active?.takeUnless { it == dismissed }) }
            active = next?.takeIf { it.kind == ComposerTrigger.Kind.Path }
            before = if (active == null) null else input?.first
            next
        }.distinctUntilChanged().collectLatest { trigger ->
            // A failed insertion leaves the old query in the field. A different query at that same
            // position is a new request, including a replacement from the keyboard or dictation.
            highlighted = null
            lookingUp = trigger
            if (trigger != dismissed) dismissed = null
            if (trigger == null || trigger == dismissed) {
                menu = null
                return@collectLatest
            }
            if (menu?.first?.kind != trigger.kind || menu?.first?.start != trigger.start) menu = null
            val spaced = trigger.kind == ComposerTrigger.Kind.Path && ' ' in trigger.query
            menuFor(menuScope, trigger, draft.string, menu?.second).collect { result ->
                // Back can dismiss local matches before the computer finishes searching.
                if (trigger != dismissed) menu = trigger to result
                // The command flow continues observing saved prompts even after results are ready.
                if (trigger.kind == ComposerTrigger.Kind.Command) lookingUp = null
            }
            // Give the next word a chance to narrow a capped search. Do not keep sending prose.
            lookingUp = null
            if (spaced && active == trigger && menu?.second?.visible != true && trigger.query.count { it == ' ' } > 1) active = null
        }
    }
    fun dismissMenu(trigger: ComposerTrigger?) {
        dismissed = trigger
        lookingUp = null
        highlighted = null
        menu = null
    }
    /** What was picked put nothing into the message, so its word is still there to choose for. */
    fun reopenMenu(trigger: ComposerTrigger) {
        if (dismissed != trigger) return
        dismissed = null
        menuRound++
    }
    BackHandler(enabled = menu?.second?.visible == true) { dismissMenu(lookingUp ?: menu?.first) }

    // Skills and commands of the folder are read once, when writing begins.
    LaunchedEffect(place.environmentId, place.cwd, selection?.instanceId, focused) {
        val instance = selection?.instanceId
        if (focused && instance != null && place.cwd != null && link == Link.Online) Snapshots.refresh(place.connection, instance, place.cwd)
    }

    val currentDraft by rememberUpdatedState(draft)
    val locked by rememberUpdatedState(readOnly)
    fun pick(trigger: ComposerTrigger, row: MenuRow) {
        // Text can still change between the tap and now, by dictation or autocorrect.
        val selection = draft.text.selection
        if (!selection.collapsed || readOnly || menu?.first != trigger || !trigger.stillAt(draft.string, selection.end)) return
        dismissMenu(trigger)
        when (val pick = row.pick) {
            is Pick.Insert -> {
                val template = row.saved?.let { PromptTemplate.parse(it.text) }
                if (template != null) {
                    val original = draft.string
                    val query = original.substring(trigger.start, trigger.end)
                    fun here() = scope.isActive && !locked && currentDraft === draft
                    navigator.fillPrompt(template, onCancel = {
                        if (here()) {
                            reopenMenu(trigger)
                            runCatching { focus.requestFocus() }
                        }
                    }) { words, anyway ->
                        val caret = draft.text.selection
                        when {
                            !here() -> return@fillPrompt PromptLanding.Gone
                            draft.string == original && caret == selection -> draft.replace(trigger.start, trigger.end, words)
                            !anyway -> return@fillPrompt PromptLanding.Changed
                            // The word that opened the menu may only have moved along with the text.
                            caret.collapsed && draft.string.substring(0, caret.end).endsWith(query) -> draft.replace(caret.end - query.length, caret.end, words)
                            else -> draft.insert(words)
                        }
                        PromptLanding.Landed
                    }
                    return
                }
                if (pick.record != null && !draft.remember(pick.record)) {
                    reopenMenu(trigger)
                    return say(Language.resources.getString(R.string.composer_too_many_context_items_remove_some_and))
                }
                val end = if (draft.string.getOrNull(trigger.end) == ' ' && pick.text.endsWith(' ')) trigger.end + 1 else trigger.end
                draft.replace(trigger.start, end, pick.text)
            }
            is Pick.Run -> {
                draft.replace(trigger.start, trigger.end, "")
                when (pick.command) {
                    Command.Wrapped.word -> navigator.open(Route.Settings("wrapped"))
                    Command.Model.word -> settings.open(all = true)
                    Command.Secret.word -> addSecret()
                    Command.Plan.word -> onPlan(!plan)
                    else -> onCommand(pick.command)
                }
            }
            is Pick.SkillFile -> scope.launch {
                val before = draft.string
                draft.importing++
                try {
                    val file = withTimeoutOrNull(15_000) {
                        runCatching { place.connection?.call("projects.readFile", buildJsonObject { put("cwd", place.cwd.orEmpty()); put("relativePath", pick.path) }).obj() }.getOrNull()
                    }
                    val body = file?.takeIf { it["exists"].bool() != false && it["truncated"].bool() != true }?.get("contents").str()?.let(::withoutFrontMatter)
                    when {
                        draft.string != before -> Unit
                        body.isNullOrBlank() -> { reopenMenu(trigger); say(Language.resources.getString(R.string.composer_that_skills_instructions_cant_be_read)) }
                        before.length + body.length > MessageMaxChars -> { reopenMenu(trigger); say(Language.resources.getString(R.string.composer_that_skill_is_too_long_for_this)) }
                        else -> draft.replace(trigger.start, trigger.end, "$body\n")
                    }
                } finally {
                    draft.importing--
                }
            }
        }
    }

    // The field keeps focus. Remember a row by identity while the computer adds results.
    fun menuKey(key: MenuKey): Boolean {
        if (readOnly || !draft.text.selection.collapsed) return false
        val caret = draft.text.selection.end
        val shown = menu
        val trigger = lookingUp ?: shown?.first ?: composerTrigger(draft.string, caret) ?: return false
        if (!trigger.stillAt(draft.string, caret)) return key == MenuKey.Enter || key == MenuKey.Tab
        if (trigger == dismissed) return false
        if (key == MenuKey.Escape) { dismissMenu(trigger); return true }
        // Never submit while the first result is pending, or use a match from the preceding query.
        if (shown?.first != trigger) return true
        val rows = shown.second.rows
        if (rows.isEmpty()) return lookingUp != null || shown.second.visible
        val at = if (highlighted == null) 0 else rows.indexOfFirst { it.id == highlighted }
        if (at < 0) {
            highlighted = null
            return true
        }
        when (key) {
            MenuKey.Up -> highlighted = rows[(at + rows.size - 1) % rows.size].id
            MenuKey.Down -> highlighted = rows[(at + 1) % rows.size].id
            MenuKey.Tab, MenuKey.Enter -> {
                val row = rows[at]
                // An app action needs an explicit choice. Never run the first slash command by default.
                if (row.pick is Pick.Run && (highlighted != row.id || key == MenuKey.Tab)) highlighted = row.id
                else pick(trigger, row)
            }
            MenuKey.Escape -> Unit
        }
        return true
    }

    // Earlier messages, walked with the arrow keys and given up as soon as something is typed.
    var recalled by remember(draft) { mutableIntStateOf(-1) }
    fun recall(older: Boolean): Boolean {
        // Once it was sent or cleared, the walk begins again at the newest one.
        val at = if (draft.string.isEmpty()) -1 else recalled
        if (draft.string.isNotEmpty() && draft.string != history.getOrNull(at)) return false
        val next = if (older) at + 1 else at - 1
        if (next < -1 || next > history.lastIndex) return next > history.lastIndex && history.isNotEmpty()
        recalled = next
        draft.setText(history.getOrNull(next).orEmpty())
        return true
    }

    val overLimit = live.size > MaxAttachments
    val failed = live.any { uploads["${place.environmentId}/${it.id}"] is Upload.Failed }
    val importing = draft.importing > 0
    // Adding files, processing text or editing a folded draft needs the editor back.
    LaunchedEffect(collapsed, uploadIds, importing, failed, help.busy) {
        if (collapsed) {
            if (importing || failed || help.busy) savedScroll = null
            else {
                val before = draft.string
                snapshotFlow { draft.string }.first { it != before }
                savedScroll = null
            }
        }
    }
    val shown = when {
        listening -> Primary.Finish
        slim && canDictate -> Primary.Voice
        !blank -> primary
        idle != null -> idle
        else -> primary
    }
    val enabled = when (shown) {
        Primary.Voice, Primary.Stop -> true
        Primary.Finish -> dictation.state !is Dictation.State.Transcribing
        Primary.Resume -> canSend
        else -> canSend && !overLimit && !importing && !failed && !blank
    }

    fun speak() {
        val raw = graph.prefs[DevicePrefs.rawAudio] && filesAllowed && catalog.model(selection)?.audio == true
        fun listen() = begin(draft, if (raw) { to, file, name -> Attacher(graph, to, { environmentId }, say).addRecording(file, name) } else null)
        if (raw || !filesAllowed || catalog.model(selection)?.audio != true || graph.prefs[ComposerPrefs.audioHint]) return listen()
        graph.prefs[ComposerPrefs.audioHint] = true
        sheet { close -> AudioHintSheet(close, { navigator.open(Route.Settings("voice")) }, { listen() }) }
    }

    // The button turns into Stop under the finger, so the second half of a double tap must not stop what was just sent.
    val sentAt = remember { longArrayOf(0) }
    fun send(what: Primary, opposite: Boolean) {
        if (what != Primary.Stop && what != Primary.Resume && draft.liveFiles().size > MaxAttachments) {
            return say(Language.resources.getString(R.string.composer_remove_attachments_until_there_are_at_most, MaxAttachments))
        }
        if (what != Primary.Stop && filling.asksFirst()) return
        if (what != Primary.Stop) {
            settings.close()
            plus.close()
            helps.close()
            about?.close()
            filling.sent()
            help.dismissError()
        }
        if ((what == Primary.Send || what == Primary.Queue || what == Primary.Steer) && Command.Wrapped in commands &&
            draft.string.trim() == "/wrapped" && draft.files.isEmpty() && draft.liveRecords().isEmpty()
        ) {
            draft.replace(0, draft.string.length, "")
            navigator.open(Route.Settings("wrapped"))
            return
        }
        onPrimary(what, opposite)
    }

    // The same button ends a recording and then sends. What came into the message is read first, so the second half of a double tap does not send it.
    val saidAt = remember { longArrayOf(-ReadFirstMs) }
    val heard = remember { booleanArrayOf(listening) }
    SideEffect {
        if (heard[0] && !listening) saidAt[0] = SystemClock.uptimeMillis()
        heard[0] = listening
    }

    fun press(opposite: Boolean) {
        shownTools = ToolSet.Tools
        when {
            shown == Primary.Voice -> speak()
            // The hardware keyboard comes here too, also while the button is off.
            listening -> if (enabled) dictation.finish()
            shown != Primary.Stop && SystemClock.uptimeMillis() - saidAt[0] < ReadFirstMs -> Unit
            failed && shown != Primary.Stop -> say(Language.resources.getString(R.string.composer_retry_or_remove_the_failed_attachment))
            shown == Primary.Stop && SystemClock.uptimeMillis() - sentAt[0] < 700 -> Unit
            enabled -> {
                // The words as they stand are the ones that go.
                if (help.busy) help.cancel()
                if (shown != Primary.Stop && draft.gaps.none { it.open }) sentAt[0] = SystemClock.uptimeMillis()
                send(shown, opposite)
            }
        }
    }
    DisposableEffect(draft) { onDispose { if (dictation.draft === draft) dictation.dropFollowUp() } }

    // What was only said is where polishing helps most, so it is offered once the words are there.
    var said by remember(draft) { mutableStateOf<Pair<String, Long>?>(null) }
    LaunchedEffect(draft, listening) {
        val before = said
        if (listening) said = draft.string to dictation.transcriptRevision
        else if (before != null) {
            said = null
            if (dictation.draft === draft && dictation.transcriptRevision != before.second && draft.string != before.first) {
                if (voicePolish && canPolish && practice == null && !help.turn.moving) polish()
                else if (draft.string.split(' ').size >= 4) help.offered = true
            }
        }
    }
    LaunchedEffect(draft) { snapshotFlow { draft.string to help.offered }.collect { (now, offered) -> if (offered) { snapshotFlow { draft.string }.first { it != now }; help.offered = false } } }

    val notes: @Composable ColumnScope.() -> Unit = {
        val visible = menu?.takeIf { it.second.visible }
        AnimatedVisibility(visible != null, Modifier.weight(1f, fill = false).leaveHeader(), enter = expandVertically(Springs.spatial(), Alignment.Bottom) + fadeIn(Springs.quick()), exit = shrinkVertically(Springs.quick(), Alignment.Bottom) + fadeOut(Springs.quick())) {
            val last = remember { mutableStateOf(visible) }
            if (visible != null) last.value = visible
            last.value?.let { (trigger, rows) -> MenuCard(trigger, rows, Modifier.padding(bottom = 8.dp), highlighted) { pick(trigger, it) } }
        }
        if (overLimit) {
            Text(stringResource(R.string.composer_remove_attachments_until_there_are_at_most, MaxAttachments),
                Vita.type.small, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = Vita.colors.rose)
        }
        DictationStatus(draft)
        Box(Modifier.animateContentSize(Springs.spatial(), Alignment.BottomStart)) {
            HelpLines(
                help, hint, { graph.prefs[ComposerPrefs.holdHint] = true }, { polish() },
                onEnglish = if (!otherLanguage || englishHinted) null else ({ setEnglish(true); scope.launch { help.undo(); polish(english = true) } }), onOwnLanguage = { graph.prefs[ComposerPrefs.englishHint] = true },
            )
        }
        // It gives way as soon as somebody answers in their own way.
        val asks = asked != null && !answers.away && blank && !slim && !listening && !help.busy && (about == null || about.shape == CatchingUp.Shape.Away)
        AnimatedVisibility(asks, enter = expandVertically(Springs.spatial(), Alignment.Bottom) + fadeIn(Springs.quick()), exit = shrinkVertically(Springs.quick(), Alignment.Bottom) + fadeOut(Springs.quick())) {
            val last = remember { mutableStateOf(asked) }
            if (asked != null) last.value = asked
            last.value?.let { QuestionsLine(it, answers) }
        }
        task?.lines?.invoke()
        if (about != null) CatchUpCard(about, toTell ?: catchUp, last = shownTools == ToolSet.Tools) { step -> draft.setText(about.with(step.message, draft.string)) }
    }
    val offerPolish = canPolish && !listening && !importing && !help.turn.moving
    if (lesson != null && practice != null && enabled && offerPolish) {
        val undo = help.canUndo
        val perform by rememberUpdatedState { if (undo) undoHelp() else polish() }
        DisposableEffect(lesson, draft, undo) {
            val action = Tour.Rewrite(undo) { if (lesson.spot == TourSpot.Polish && !help.busy) perform() }
            lesson.rewrite = action
            onDispose { if (lesson.rewrite === action) lesson.rewrite = null }
        }
    }
    val shelf: (@Composable () -> Unit)? = if (strip.isEmpty() && draft.importing == 0 && extraFiles == null) null else ({
        Column {
            extraFiles?.invoke()
            if (collapsed && strip.isNotEmpty() && !failed && !importing) {
                Row(Modifier.press(onClick = { toggleDraft() }).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Attach, size = 16.dp, color = colors.muted)
                    Text("${stringResource(R.string.composer_files)} · ${strip.size}", Vita.type.small, color = colors.muted)
                }
            } else if (strip.isNotEmpty() || draft.importing > 0) AttachmentStrip(
                strip, place.environmentId, uploads, { plus.plus },
                onOpen = { file -> keyboard?.hide(); openLocal(navigator, graph, draft, place.environmentId, place.threadId, file) },
                onRetry = attacher::retry, onReplace = pickers.replace, onRemove = attacher::remove, preparing = draft.importing, list = attachmentScroll,
            )
        }
    })
    fun openHistory() = sheet { close -> HistorySheet(history, catalog, { draft.setText(it) }, close) }
    val effort = rememberEffort(catalog, selection, draft.string, draft::setText, onModel)
    var sliding by remember(effort.state) { mutableStateOf(false) }
    DisposableEffect(dock) { onDispose { settings.close(); plus.close(); helps.close(); answers.card.close(); dock.focused = false } }
    RunSettingsHost(settings, place, catalog, selection, boundTo, effort, mode, plan, defaults, onModel, onMode, onPlan)
    // Begins a word that opens a menu, such as `@`.
    fun begin(sign: String) {
        val text = draft.string
        val at = draft.text.selection.min
        draft.insert(if (at > 0 && !text[at - 1].isWhitespace()) " $sign" else sign, spaced = false)
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    PlusCardHost(
        plus,
        first = listOfNotNull(
            PlusItem(stringResource(R.string.composer_camera), ComposerIcons.Camera) { keyboard?.hide(); camera = true }, PlusItem(stringResource(R.string.composer_photos), Icons.Image) { pickers.photos() },
            if (filesAllowed) PlusItem(stringResource(R.string.composer_files_3), Icons.File) { pickers.files() } else null,
        ),
        groups = listOf(
            PlusGroup(
                stringResource(R.string.composer_group_prompt),
                tiles = listOfNotNull(
                    PlusItem(stringResource(R.string.composer_mention), ComposerIcons.At) { begin("@") }, PlusItem(stringResource(R.string.composer_commands), ComposerIcons.Slash) { begin("/") },
                    if (secretsAllowed) PlusItem(stringResource(R.string.composer_secret), ComposerIcons.Key) { addSecret() } else null,
                ),
                rows = task?.starts.orEmpty().map { start -> PlusItem(start.label, start.icon) { start.sign?.let(::begin) ?: start.onClick() } } + listOfNotNull(
                    if (!offerPolish) null else PlusItem(stringResource(R.string.composer_polish), ComposerIcons.Polish) { polish() },
                    help.original?.let { original -> PlusItem(stringResource(R.string.composer_compare_prompt), Icons.Clock) { showChanges(original) } },
                    if (!helpReady || !helpPrefs.allows(SmartFeature.Polish) || readOnly || practice != null) null else
                        PlusItem(stringResource(R.string.composer_polish_style), ComposerIcons.Polish, stringResource(style.label())) {
                            val snapshot = draft.string
                            navigator.sheet { close ->
                                SheetBody(stringResource(R.string.composer_polish_style), scrolls = true) {
                                    PolishStyle.entries.forEach { option ->
                                        ThingRow(stringResource(option.label()), chosen = style == option) {
                                            if (styleKey == null) temporary = option
                                            else graph.prefs[ComposerPrefs.styles] = graph.prefs[ComposerPrefs.styles] + (styleKey to option.name)
                                            close()
                                            if (offerPolish && draft.string == snapshot && !help.busy) polish(mode = option)
                                        }
                                    }
                                }
                            }
                        },
                    if (!helpReady || !helpPrefs.allows(SmartFeature.Polish) || readOnly || practice != null) null else
                        PlusItem(stringResource(R.string.composer_voice_polish), ComposerIcons.Polish, stringResource(if (voicePolish) CoreR.string.core_on else CoreR.string.core_off)) {
                            graph.prefs[ComposerPrefs.voicePolish] = !voicePolish
                        },
                    // Switched on, it does at once what it says. The project remembers it.
                    if (!canPolish || !otherLanguage) null else PlusItem(stringResource(R.string.composer_polish_in_english), ComposerIcons.Polish, stringResource(if (inEnglish) CoreR.string.core_on else CoreR.string.core_off)) { setEnglish(!inEnglish); if (!inEnglish) polish(english = true) },
                    if (!worded || readOnly) null else PlusItem(stringResource(CoreR.string.core_prompt_save), Icons.SaveView) { say(Language.resources.getString(if (SavedPrompts.save(graph.prefs, draft.string)) CoreR.string.core_prompt_saved else CoreR.string.core_prompt_there)) },
                    if (history.isEmpty() || !blank) null else PlusItem(stringResource(R.string.composer_earlier_messages_2), Icons.Clock) { openHistory() },
                ),
            ),
            PlusGroup(
                stringResource(R.string.composer_group_conversation),
                rows = listOfNotNull(
                    if (blank || steering == null || steering.byDefault != true && !steering.possible) null
                    else if (steering.byDefault) PlusItem(stringResource(R.string.composer_send_when_done), Icons.SendWhenDone) { press(true) }
                    else PlusItem(stringResource(R.string.composer_send_right_away), Icons.SendNow) { press(true) },
                    if (blank || onLater == null) null else PlusItem(stringResource(R.string.composer_send_later), Icons.SendLater) { onLater() },
                    (context?.fraction ?: dock.now.modelUsed)?.let { used ->
                        val label = if (context?.fraction != null) R.string.composer_memory else R.string.composer_ring_model
                        PlusItem(stringResource(label), ComposerIcons.Agent, stringResource(R.string.composer_used, percent(used)), { MemoryRing(used) }) { dock.now.openMemory() }
                    },
                ),
            ),
        ),
    )
    // What the pen opens never changes with what goes on, or a hand that knows the place would do the other thing. Only who switched one off has a sign for the other.
    val offers = if (toTell == null && !(draftsReply && draftWaits == null && helpPrefs.allows(SmartFeature.Reply))) emptyList() else listOfNotNull(
        if (!helpPrefs.allows(SmartFeature.CatchUp)) null else PlusItem(stringResource(R.string.composer_catch_me_up), ComposerIcons.CatchUp, detail = stringResource(R.string.composer_catch_me_up_detail), blocked = if (toTell == null) stringResource(R.string.composer_catch_me_up_waits) else null) { tell() },
        if (!draftsReply || !helpPrefs.allows(SmartFeature.Reply)) null else PlusItem(stringResource(R.string.composer_draft_a_reply), Icons.DraftReply, detail = stringResource(R.string.composer_draft_a_reply_detail), blocked = draftWaits) { help.startReply() },
    )
    LaunchedEffect(blank, offers.size) { if (!blank || offers.isEmpty()) helps.close() }
    HelpCardHost(helps, stringResource(R.string.composer_help_with_writing), offers)
    filling.write = { runCatching { focus.requestFocus() } }
    filling.Host()
    if (helpFor != null) AnswerCardHost(answers, asked, helpFor) { message -> draft.setText(if (draft.string.isBlank()) message else draft.string.trimEnd() + "\n\n" + message) }
    val tools: @Composable () -> Unit = {
        AnimatedContent(
            if (listening) ToolSet.Voice else shownTools,
            transitionSpec = { HandedOver.come.togetherWith(HandedOver.leave) }, label = "tools", modifier = Modifier.fillMaxWidth(),
        ) { set ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                when (set) {
                    ToolSet.Voice -> {
                        Listening(dictation)
                    }
                    ToolSet.Tools -> DockTools(stops = idle == Primary.Stop) {
                        PlusButton(plus.shown, Modifier.layoutId(Tool.Add).tourAccess(TourSpot.Send).onGloballyPositioned { plus.plus = it.boundsInRoot() }.slidesInto(plus, !readOnly), enabled = !readOnly) { plus.toggle() }
                        val model = catalog.model(selection)
                        val account = remember(catalog, model) {
                            model?.let { catalog.provider(it.instanceId) }?.let { accountWord(it, catalog.providers.filterNot { other -> other.off }) }
                        }
                        val options by remember(catalog, selection, draft, LocalConfiguration.current.locales) {
                            derivedStateOf { catalog.summary(selection) { draft.string } }
                        }
                        val name = remember(model, selection, LocalConfiguration.current.locales) { model?.let(::modelChipName) ?: selection?.model?.let { formatModelSlugName(it).removePrefix("Claude ") } ?: Language.resources.getString(R.string.composer_choose_a_model) }
                        val details = if (sliding) effort.state.level?.name.orEmpty() else options
                        val spoken = if (details.isEmpty()) stringResource(R.string.composer_model, model?.name ?: name)
                        else stringResource(R.string.composer_model_2, model?.name ?: name, details)
                        val level = if (plan && !sliding) stringResource(R.string.composer_plans_first) else details.substringBefore(" · ")
                        ModelChip(
                            name, level, model?.driver, settings.shown,
                            if (account == null) spoken else "$spoken · $account",
                            Modifier.layoutId(Tool.Model).tourSpot(TourSpot.Model).onGloballyPositioned { settings.chip = it.boundsInRoot() }.slidesEffort(effort) { sliding = it }, sliding, account, plan,
                        ) { if (settings.shown) settings.close() else settings.open() }
                        dock.now.agents?.let { AgentsButton(it, Modifier.layoutId(Tool.Agents).menuOrigin(dock.now.agentsOrigin).tourAccess(TourSpot.Send)) { dock.now.openAgents() } }
                        val helpTool = when {
                            !helpReady -> HelpTool.None
                            help.canUndo -> if (help.replied) HelpTool.UndoAndAgain else HelpTool.Undo
                            blank && !help.busy && offers.isNotEmpty() -> HelpTool.Offers
                            // Keep the pen within reach as the user writes. Agents and Stop take precedence
                            // on busy threads, where Polish is also in Add and on a long press of Send.
                            offerPolish && !help.offered && idle != Primary.Stop && dock.now.agents == null -> HelpTool.Polish
                            else -> HelpTool.None
                        }
                        // It takes its room at once and is seen a moment later, and the model's button has given way by then.
                        AnimatedContent(
                            helpTool, Modifier.layoutId(Tool.Help).tourAccess(TourSpot.Send), { HandedOver.come.togetherWith(HandedOver.leave).using(null) }, Alignment.CenterEnd, label = "help",
                        ) { shown -> when (shown) {
                            HelpTool.None -> Unit
                            HelpTool.Polish -> DockGlyph(ComposerIcons.Polish, stringResource(R.string.composer_polish)) { if (offerPolish) polish() }
                            HelpTool.Undo, HelpTool.UndoAndAgain -> AfterHelp(shown == HelpTool.UndoAndAgain, { undoHelp() }, help.original?.let { mine -> { showChanges(mine) } }) { scope.launch { help.again() } }
                            HelpTool.Offers -> offers.singleOrNull()?.takeIf { it.blocked == null }?.let { DockGlyph(it.icon, it.name) { it.run() } } ?: DockGlyph(
                                ComposerIcons.Help, stringResource(R.string.composer_help_with_writing), Modifier.onGloballyPositioned { helps.plus = it.boundsInRoot() }.slidesInto(helps, true),
                                if (helps.shown) colors.ink else colors.muted,
                            ) { helps.toggle() }
                        } }
                        if (canDictate) DockGlyph(Icons.Mic, stringResource(R.string.composer_dictate_2), Modifier.layoutId(Tool.Dictate).tourAccess(TourSpot.Send)) { speak() }
                        if (!blank && idle == Primary.Stop) Box(Modifier.layoutId(Tool.Stop).tourAccess(TourSpot.Send)) { PrimaryButton(Primary.Stop, true) { onPrimary(Primary.Stop, false) } }
                    }
                }
            }
        }
    }
    val button: @Composable () -> Unit = {
        val hold = Hold(help.turn, enabled && canPolish && !blank && !listening && !help.turn.moving, help.writing, { polish() }, { help.cancel() }, { help.between = true })
        AnimatedContent(rests?.action, transitionSpec = { HandedOver.come.togetherWith(HandedOver.leave).using(null) }, contentAlignment = Alignment.CenterEnd, label = "rests") { action ->
            if (action == null) PrimaryButton(shown, enabled, name = primaryName.takeUnless { shown == Primary.Finish }, stands = true, hold = hold) { press(false) }
            else Text(action, Vita.type.label, Modifier.press { rest?.run?.invoke() }.heightIn(min = 48.dp).padding(horizontal = 12.dp).wrapContentHeight(), maxLines = 1)
        }
    }
    // In a short window the compact project row is already above the message.
    val setup = task?.takeUnless { it.compact }
    val field: @Composable (androidx.compose.ui.text.TextStyle, Int) -> Unit = { style, lines ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
            ComposerField(
                draft, chips, if (importing) stringResource(R.string.composer_copying) else suggestion ?: placeholder, (place.environmentId.orEmpty()) to place.threadId,
                Modifier.fillMaxWidth().pointerInput(help) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (help.busy) help.cancel()
                        hand.down = true
                        try { do { val event = awaitPointerEvent(PointerEventPass.Final) } while (event.changes.any { it.pressed }) } finally { hand.left() }
                    }
                }.focusRequester(focus).onFocusChanged { dock.focused = it.isFocused },
                readOnly = readOnly || importing || (listening && dictation.state is Dictation.State.Transcribing),
                maxLines = if (collapsed) 2 else lines, style = style, scroll = editorScroll, returnKey = returnKey, placeholderLines = if (suggestion != null && open) 4 else 1, asks = setup == null,
                onPaste = { paste(it) }, onSubmit = { if (!blank || listening) press(it) },
                onChip = { token -> if (!focused && task == null) runCatching { focus.requestFocus() } else chip(token, draft, place, catalog, navigator, attacher) { sheet(content = it) } },
                onAcceptSuggestion = suggestion?.let { text -> { scope.launch { draft.setText(text) }; true } },
                onLongDraft = { longDraft = it }, onRecall = { recall(it) }, onMenuKey = { menuKey(it) }, turn = help.turn, words = dock.words, marks = filling.marks, onGap = { filling.open(it) },
            )
            SpokenMarks(draft, filling.marks, dock.words, Modifier.matchParentSize()) { filling.open(it) }
            }
            if (longDraft && !blank && !failed && !importing && !help.busy && !listening) {
                IconButton(
                    if (collapsed) Icons.Expand else Icons.Shrink,
                    stringResource(if (collapsed) R.string.composer_expand_draft else R.string.composer_collapse_draft),
                    Modifier.align(Alignment.Top), tint = colors.muted, onClick = { toggleDraft() },
                )
            }
            if (dock.now.missed && toTell != null && blank && !listening && !help.busy && about?.shape == CatchingUp.Shape.Away) MissedWord({ dock.now.missed = false }) { tell() }
        }
    }
    Column(modifier.fillMaxWidth().tourSpot(TourSpot.Send, LightShape(30.dp))) {
        notes()
        DockPanel(
            slim, rests?.line ?: line?.takeIf { slim || it.kind.stays } ?: summary.takeIf { !slim } ?: queue, shelf, onTouch = { if (!readOnly) runCatching { focus.requestFocus(); keyboard?.show() } }, now = now,
            mark = {
                val agents = dock.now.agents
                // The way to the agents stays at hand while the box rests, also when all of them are done.
                if (agents != null) AgentsButton(agents, Modifier.menuOrigin(dock.now.agentsOrigin).tourAccess(TourSpot.Send)) { dock.now.openAgents() }
                else if (rests == null) Box(Modifier.size(40.dp, 48.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) { ModelMark(catalog.model(selection)?.driver, 17.dp, colors.muted) }
            },
            tools = tools, primary = button,
            head = setup?.let { { Text(placeholder, Vita.type.small, Modifier.clearAndSetSemantics {}.padding(bottom = 6.dp), color = colors.muted, maxLines = 1) } },
            rows = setup?.let { { SetupRows(it.rows, it.enabled, it.destination) } }, brief = { setup?.let { SetupLine(it.rows, it.enabled) } },
            written = dock.words, forms = { help.turn.moving },
        ) { field(if (setup != null) Vita.type.ask else Vita.type.body, Int.MAX_VALUE) }
    }
    if (camera) CameraScreen(
        video = filesAllowed, limit = place.connection.fileLimit()?.bytes,
        onCapture = { file, name, type -> camera = false; attacher.addCopy(file, name, type) }, onClose = { camera = false },
    )
}

/** Whether somebody has a hand on the message or the conversation, or had it there a moment ago. */
private class Hand {
    var down = false
    private var leftAt = -AfterMs
    val near: Boolean get() = down || SystemClock.uptimeMillis() - leftAt < AfterMs

    fun left() {
        down = false
        leftAt = SystemClock.uptimeMillis()
    }

    private companion object { const val AfterMs = 1_200L }
}

/** What a new thread has in its message box beyond the message. */
internal class TaskBox(
    val rows: List<SetupRow>,
    /** Something to begin with, among what the plus offers. */
    val starts: List<Start>,
    val compact: Boolean,
    val enabled: Boolean,
    /** Where all the choices together lead, on one line above the start. */
    val destination: String?,
    /** What has to be said about it, above the message. */
    val lines: @Composable () -> Unit,
)

/** Offers at the end of the empty field to say what happened since the user was here. Pushed aside, it stays away. */
@Composable
private fun MissedWord(onDismiss: () -> Unit, onClick: () -> Unit) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val away = remember { Animatable(0f) }
    val dismiss = stringResource(R.string.composer_dismiss)
    Text(
        stringResource(R.string.composer_catch_me_up), Vita.type.label,
        Modifier.graphicsLayer { translationX = away.value; alpha = 1f - (abs(away.value) / 72.dp.toPx()).coerceIn(0f, 1f) }
            .draggable(rememberDraggableState { by -> scope.launch(start = CoroutineStart.UNDISPATCHED) { away.snapTo(away.value + by) } }, Orientation.Horizontal, onDragStopped = { speed ->
                val (far, fast) = with(density) { 36.dp.toPx() to 600.dp.toPx() }
                if (abs(away.value) > far || abs(speed) > fast) onDismiss() else away.animateTo(0f, Springs.spatial(), speed)
            })
            .semantics { customActions = listOf(CustomAccessibilityAction(dismiss) { onDismiss(); true }) }
            .press(onClick = onClick).padding(start = 14.dp),
        maxLines = 1,
    )
}

private suspend fun linkedIds(connection: EnvironmentConnection): Set<String> {
    if (connection.descriptor.value?.has("peerLinks") != true) return emptySet()
    val answer = connection.call("peerLinks.names").obj()
    return (answer?.get("links") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNullTo(HashSet()) { it.obj()?.get("environmentId").str() }
}

private val copiedThread = Regex("(?:\\[((?:\\\\.|[^\\[\\]\\\\\\n])*)]\\(<?)?<?(?:t3-thread://v2|https://app\\.t3\\.codes/threads)/([^/\\s<>()]+)/([^/\\s<>()?#]+)>?\\)?")
private val escapedLetter = Regex("\\\\(.)")

/** A copied link to a thread, alone or with its title, as environment, thread and title. */
internal fun threadLink(text: String): Triple<String, String, String?>? {
    val match = copiedThread.matchEntire(text.trim()) ?: return null
    val environment = decodeUriComponent(match.groupValues[2]) ?: return null
    val thread = decodeUriComponent(match.groupValues[3]) ?: return null
    return Triple(environment, thread, match.groupValues[1].replace(escapedLetter, "$1").ifBlank { null })
}

private val frontMatterEnd = Regex("\\n---[ \\t]*(?:\\r?\\n|$)")

private fun withoutFrontMatter(text: String): String {
    if (!text.startsWith("---")) return text.trim()
    val end = frontMatterEnd.find(text, 3) ?: return text.trim()
    return text.substring(end.range.last + 1).trim()
}

/** Keeps each folder's skills and commands current without asking for them on every key. */
private object Snapshots {
    private const val FreshMs = 5 * 60_000L
    private val asked = lately<String, Long>(200)

    suspend fun refresh(connection: EnvironmentConnection?, instanceId: String, cwd: String, force: Boolean = false) {
        if (connection == null) return
        val key = "${connection.id}/$instanceId/$cwd"
        val now = System.currentTimeMillis()
        if (!force && now - (asked[key] ?: 0) < FreshMs) return
        asked[key] = now
        try {
            connection.call("server.refreshProviders", buildJsonObject {
                put("instanceId", instanceId)
                put("cwd", cwd)
                if (force) put("fresh", true)
            })
        } catch (error: CancellationException) {
            asked.remove(key)
            throw error
        } catch (_: Exception) {
            asked[key] = now - FreshMs + 10_000
        }
    }
}

internal suspend fun reloadSkills(connection: EnvironmentConnection, instanceId: String, cwd: String) = Snapshots.refresh(connection, instanceId, cwd, force = true)

/** The shared dock can be as high as the whole window. A long menu should scroll before it covers
 * Back or the thread title. Preserve a row to pick when the keyboard leaves very little room. */
private fun Modifier.leaveHeader(): Modifier = layout { measurable, constraints ->
    val reserve = 56.dp.roundToPx()
    val height = if (constraints.hasBoundedHeight) {
        (constraints.maxHeight - reserve).coerceIn(minOf(constraints.maxHeight, maxOf(reserve, constraints.minHeight)), constraints.maxHeight)
    } else constraints.maxHeight
    val menu = measurable.measure(constraints.copy(maxHeight = height))
    layout(menu.width, menu.height) { menu.place(0, 0) }
}

private fun PolishStyle.label() = when (this) {
    PolishStyle.Better -> R.string.composer_better
    PolishStyle.Specific -> R.string.composer_specific
    PolishStyle.Simple -> R.string.composer_simple
    PolishStyle.Bigger -> R.string.composer_bigger
}
