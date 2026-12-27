package dev.mako.vita.code.review.file

import android.content.ActivityNotFoundException
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.text
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.sendOutside
import dev.mako.vita.code.review.Gallery
import dev.mako.vita.code.review.GalleryItem
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.VideoPlayer
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.attemptOr
import dev.mako.vita.code.review.bytes
import dev.mako.vita.code.review.code.CodePage
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.may
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.said
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayNamed
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.Copying
import dev.mako.vita.code.ui.menu.FileActs
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.fileMenu
import dev.mako.vita.code.ui.pageTheme
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.parseMarkdown
import dev.mako.vita.protocol.review.Preview
import dev.mako.vita.protocol.review.Table
import dev.mako.vita.protocol.review.decodeText
import dev.mako.vita.protocol.review.parseTable
import dev.mako.vita.protocol.review.previewOf
import dev.mako.vita.protocol.threadId
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val Limit = 1024L * 1024

/** Every page made by the render tool carries this near its top. */
private const val RenderMark = "id=\"t3-theme\""

/** A file of a message, as it was sent or as it waits in a draft, whatever the working copy holds now. */
@Composable
fun AttachmentScreen(route: Route.Attachment) {
    val machine = connection(route.environmentId)
    val access = machine?.chatAccess?.collectAsStateWithLifecycle()?.value
    key(route, machine, access) { AttachmentBody(route, machine, access != null) }
}

@Composable
private fun AttachmentBody(route: Route.Attachment, machine: EnvironmentConnection?, hasAccess: Boolean) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val online = machine.online()
    val kind = remember(route) { previewOf(route.name, route.mimeType) }
    val type = mimeOf(route.name, route.mimeType)
    val own = remember(route) { route.draftKey?.let(graph.drafts::open) }
    // Drafts may still be on their way from the disk. Once found, the file stays while the screen leaves.
    val found = remember(route) { arrayOfNulls<DraftFile>(1) }
    if (found[0] == null) found[0] = own?.files?.find { it.id == route.attachmentId || it.uploadedId == route.attachmentId }
    val waiting = found[0]
    // What has not been sent is still on this phone, and needs no connection to be read.
    val local = remember(waiting) { waiting?.let(graph.drafts.files::of)?.takeIf { it.exists() } }
    // A cached signed address must not outlive the session's right to read an attachment.
    if (local == null && (!hasAccess || !machine.may(Scope.OrchestrationRead))) {
        return CodePage(route.name, null, navigator::back) { NoFileAccess(machine) }
    }
    var round by rememberSaveable { mutableIntStateOf(0) }
    val asset = remember(route) { attachmentAsset(route.environmentId, route.attachmentId, route.name, route.mimeType) }
    val address = rememberAsset(asset, online && local == null, round)
    val url = address.url?.url
    var preview by rememberSaveable { mutableStateOf(kind != Preview.Markdown || graph.prefs[ReviewPrefs.markdownPreview]) }
    val hasSource = kind == Preview.Html || kind == Preview.Markdown || kind == Preview.Table || kind == Preview.Svg
    val showsText = kind == Preview.Text || kind == Preview.Markdown || kind == Preview.Table || (hasSource && !preview)
    // A page on this phone has no address, so it is read and handed to the web view.
    val reads = showsText || local != null && (kind == Preview.Html || kind == Preview.Svg)
    val text by produceState<Result<Loaded>?>(null, url, local, reads) {
        if (!reads || (url == null && local == null)) return@produceState
        value = try {
            val raw = if (local != null) withContext(Dispatchers.IO) { local.inputStream().use { it.readNBytes(Limit.toInt()) } } else download(graph.environments.http, url!!, Limit, cut = true)
            // A cut can fall inside a letter, whose first bytes then make no sense on their own.
            val whole = raw.size < Limit
            val decoded = withContext(Dispatchers.Default) { decodeText(if (whole) raw else raw.copyOf(raw.indexOfLast { it >= 0 } + 1)) }
            if (decoded == null) Result.failure(NotTextException()) else Result.success(Loaded(decoded, !whole))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    // What the connection cut short is fetched once more when it is back.
    LaunchedEffect(online) { if (online && text?.exceptionOrNull()?.lost == true) round++ }
    val rendered by produceState<Boolean?>(null, url, kind) {
        if (kind != Preview.Html || url == null) return@produceState
        value = attemptOr(false) { RenderMark in download(graph.environments.http, url, 64L * 1024, cut = true).decodeToString() }
    }
    fun save() {
        graph.scope.launch(Dispatchers.Main) {
            val error = attempt {
                if (local == null) saveAsset(context, graph, asset, route.name, route.mimeType)
                else saveToPhone(context, route.name, type) { out -> local.inputStream().use { it.copyTo(out) } }
            }
            navigator.toast(error ?: say(R.string.review_saved))
        }
    }
    fun elsewhere(share: Boolean = false) {
        scope.launch {
            attempt {
                try {
                    context.sendOutside(route.name, type, share) { copy ->
                        if (local != null) local.copyTo(copy)
                        else downloadTo(graph.environments.http, graph.assets.url(asset, renew = true).url, copy)
                    }
                } catch (_: ActivityNotFoundException) {
                    navigator.toast(say(R.string.review_no_app))
                }
            }?.let { navigator.toast(it) }
        }
    }
    fun remove() {
        val file = waiting ?: return
        own?.detach(file.id)
        navigator.back()
        navigator.toast(say(R.string.review_taken_out), say(R.string.review_undo)) { own?.attach(listOf(file)) }
    }
    val limit = machine.fileLimit()
    fun intoMessage() {
        val threadId = route.threadId ?: return
        val most = limit ?: return
        graph.scope.launch(Dispatchers.Main) {
            val problem = attempt { addToDraft(graph, graph.drafts.open(Drafts.thread(route.environmentId, threadId)), most, route.name, route.mimeType) { downloadTo(graph.environments.http, graph.assets.url(asset, renew = true).url, it) } }
            navigator.toast(problem ?: say(R.string.review_added))
        }
    }
    val loaded = text?.getOrNull()
    val reachable = online || local != null
    val size = route.sizeBytes ?: waiting?.sizeBytes
    val menus = LocalMenus.current
    fun menu(): Menu = fileMenu(
        MenuHead(route.name, listOfNotNull(size?.takeIf { it > 0 }?.let(::bytes), if (waiting != null) say(R.string.review_not_sent) else null).joinToString("  ·  ").ifEmpty { null }),
        FileActs(
            add = if (waiting == null && online && route.threadId != null && limit != null) ({ intoMessage() }) else null,
            save = if (reachable) ({ save() }) else null, share = if (reachable) ({ elsewhere(share = true) }) else null,
            copies = if (loaded != null && showsText) listOf(Copying.contents(whole = !loaded.partial) { Links.copyContents(context, navigator, loaded.text) }) else emptyList(),
            openWith = if (reachable) ({ elsewhere() }) else null,
            wraps = graph.prefs[AppearancePrefs.codeWordBreak], onWrap = if (loaded != null && showsText && (!hasSource || !preview)) ({ graph.prefs[AppearancePrefs.codeWordBreak] = it }) else null,
            reload = if (local == null && online) ({ round++ }) else null,
        ),
    ).let { all ->
        if (waiting == null) all
        else Menu(all.head, all.strip, all.groups + listOf(listOf(removal(route.name, draftName(own?.key, route.draftKey?.substringAfterLast('/')?.let { machine?.shell?.value?.threads?.get(it)?.title })) { remove() })))
    }
    @Composable fun gallery(model: Any) = Gallery(listOf(GalleryItem(route.name, model)), 0, menu = { menu() }, onClose = navigator::back)
    if (kind == Preview.Image && local != null) return gallery(local)
    CodePage(
        route.name, listOfNotNull(size?.takeIf { it > 0 }?.let(::bytes), if (waiting != null) say(R.string.review_not_sent) else null, if (!reachable) say(R.string.review_offline) else null).joinToString("  ·  ").ifEmpty { null }, navigator::back,
        menu = { menu() },
    ) {
        Column {
            if (hasSource) Forms(kind, preview) { preview = it; if (kind == Preview.Markdown) graph.prefs[ReviewPrefs.markdownPreview] = it }
            val failure = text?.exceptionOrNull()
            when {
                local == null && address.error != null -> Trouble(address.error) { round++ }
                local == null && url == null -> if (online) TextWaiting() else Quiet(sayNamed(R.string.review_file_waits, R.string.review_file_waits_unnamed, machine?.saved?.label))
                kind == Preview.Zip -> key(round) {
                    // Files go to the conversation, also from a ZIP that was attached to an answer.
                    val target = remember(route) { route.threadId?.let { graph.drafts.open(Drafts.thread(route.environmentId, it)) } ?: own }
                    ZipView(route.attachmentId, { graph.assets.url(asset, renew = true).url }, local, route.name, size, machine.fileLimit(), target) { save() }
                }
                kind == Preview.Other || failure is NotTextException || (local != null && kind == Preview.Epub) -> Column(Modifier.padding(24.dp)) {
                    Text(if (kind == Preview.Epub) say(R.string.review_book_not_sent) else say(R.string.review_kind_not_shown), Vita.type.body, color = Vita.colors.muted)
                    Button(say(R.string.review_open_elsewhere), Modifier.fillMaxWidth().padding(top = 16.dp), onClick = { elsewhere() })
                }
                failure != null -> Trouble(failure.said()) { round++ }
                !showsText && local != null -> LocalPreview(kind, local, route.name, loaded)
                !showsText && kind == Preview.Html -> if (rendered == null) TextWaiting() else {
                    val colors = Vita.colors
                    var failed by remember(url) { mutableStateOf(false) }
                    LaunchedEffect(online) { if (online && failed) round++ }
                    if (failed) Trouble(say(R.string.review_page_failed)) { round++ }
                    else WebDocument(url!!, Modifier.fillMaxSize(), theme = if (rendered == true) remember(colors) { pageTheme(colors) } else null) { failed = true }
                }
                !showsText -> AssetPreview(kind, route.name, asset, address, online, gallery = { gallery(it) }) { round++ }
                loaded == null -> TextWaiting()
                loaded.text.isEmpty() -> Quiet(say(R.string.review_file_empty))
                else -> Column(Modifier.fillMaxSize()) {
                    if (loaded.partial) Text(say(R.string.review_first_megabyte), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted)
                    when {
                        kind == Preview.Table && preview -> TableView(remember(loaded) { parseTable(loaded.text, route.name.endsWith(".tsv", true)) })
                        kind == Preview.Markdown && preview -> {
                            val blocks by produceState(emptyList<MdBlock>(), loaded) { value = withContext(Dispatchers.Default) { parseMarkdown(loaded.text, MdOptions(frontmatter = true)) } }
                            MarkdownText(blocks, Modifier.weight(1f))
                        }
                        else -> PlainSource(route.name, loaded.text)
                    }
                }
            }
        }
    }
}

/** The message a file waits in, by the [key] of its draft and the [title] of its chat. */
internal fun draftName(key: String?, title: String?): String = when {
    !title.isNullOrBlank() && key?.startsWith("thread:") == true -> say(R.string.review_remove_from_chat, title)
    key?.startsWith("task:") == true -> say(R.string.review_remove_from_task)
    else -> say(R.string.review_remove_from_draft)
}

/** Takes a file out of the message its [name] says. It asks in the menu, so whoever thinks again still has the file open. */
internal fun removal(file: String, name: String, run: () -> Unit) =
    Ask(name, say(R.string.review_remove_file_ask, file), say(R.string.review_remove), icon = Icons.Remove, run = run)

/** A file of a draft. Its bytes are on this phone. */
@Composable
private fun LocalPreview(kind: Preview, file: File, name: String, loaded: Loaded?) {
    val context = LocalContext.current
    var failed by remember(file) { mutableStateOf(false) }
    when {
        failed -> Quiet(say(R.string.review_file_not_shown))
        kind == Preview.Pdf -> PdfView(file, name = name) { Links.browse(context, it) }
        kind == Preview.Audio -> AudioView(file.path, name) { failed = true }
        kind == Preview.Video -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { VideoPlayer(file.path, Modifier.fillMaxWidth(), autoplay = false) { failed = true } }
        loaded == null -> TextWaiting()
        loaded.partial -> Quiet(say(R.string.review_page_too_large))
        else -> WebDocument(file.path, Modifier.fillMaxSize(), scripts = kind == Preview.Html, html = loaded.text) { failed = true }
    }
}
