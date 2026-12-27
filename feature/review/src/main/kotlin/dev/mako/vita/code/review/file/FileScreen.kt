package dev.mako.vita.code.review.file

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.AssetUrl
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.review.Gallery
import dev.mako.vita.code.review.GalleryItem
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.review.ToldException
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.VideoPlayer
import dev.mako.vita.code.review.ZoomImage
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.code.CodeActions
import dev.mako.vita.code.review.code.CodeNote
import dev.mako.vita.code.review.code.CodePage
import dev.mako.vita.code.review.code.CodeState
import dev.mako.vita.code.review.code.CodeSurface
import dev.mako.vita.code.review.code.FindInCode
import dev.mako.vita.code.review.code.PageFind
import dev.mako.vita.code.review.code.Picked
import dev.mako.vita.code.review.code.rememberCodeInk
import dev.mako.vita.code.review.code.rememberFoundInText
import dev.mako.vita.code.review.code.rememberWritten
import dev.mako.vita.code.review.bytes
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.lasting
import dev.mako.vita.code.review.may
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.said
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayNamed
import dev.mako.vita.code.review.work.LineTalk
import dev.mako.vita.code.review.work.WorkDock
import dev.mako.vita.code.review.work.WorkEditor
import dev.mako.vita.code.review.work.addNote
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalMarkdown
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.MarkdownFolds
import dev.mako.vita.code.ui.MarkdownHost
import dev.mako.vita.code.ui.MarkdownPicture
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.dockPadding
import dev.mako.vita.code.ui.imageKey
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.menu.Copying
import dev.mako.vita.code.ui.menu.FileActs
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.fileMenu
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.signedAsset
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdMediaKind
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.await
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.line
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.parseMarkdown
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.LineSelection
import dev.mako.vita.protocol.review.PathInfos
import dev.mako.vita.protocol.review.Preview
import dev.mako.vita.protocol.review.Table
import dev.mako.vita.protocol.review.decodeText
import dev.mako.vita.protocol.review.joinPath
import dev.mako.vita.protocol.review.linkedPath
import dev.mako.vita.protocol.review.parseTable
import dev.mako.vita.protocol.review.previewOf
import dev.mako.vita.protocol.review.sourceFile
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadId
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

private const val WholeLimit = 8L * 1024 * 1024
private const val TextLimit = 1L * 1024 * 1024

/** The text of a file, as much of it as could be had. */
class Loaded(val text: String, val partial: Boolean)

@Composable
fun FileScreen(route: Route.File) = FileScreen(route, LocalNavigator.current::back, Icons.Back, say(R.string.review_back))

/** One file: as what it is when that can be shown, or as its source. */
@Composable
fun FileScreen(route: Route.File, onBack: () -> Unit, backIcon: String, backLabel: String) {
    val machine = connection(route.environmentId)
    key(route, machine) { FileBody(route, machine, onBack, backIcon, backLabel) }
}

@Composable
private fun FileBody(route: Route.File, machine: EnvironmentConnection?, onBack: () -> Unit, backIcon: String, backLabel: String) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val context = LocalContext.current
    val online = machine.online()
    val name = route.path.trimEnd('/').substringAfterLast('/')
    // Leave the whole file composition, including the search bar, source menu and signed preview.
    if (machine == null || !machine.may(Scope.FilesystemRead)) {
        return CodePage(name, null, onBack, backIcon = backIcon, backLabel = backLabel) { NoFileAccess(machine) }
    }
    val limit = machine.fileLimit()
    val kind = remember(route.path) { previewOf(route.path) }
    val whole = joinPath(route.cwd, route.path)
    var round by rememberSaveable(route) { mutableIntStateOf(0) }
    // A line that was asked for can only be shown in the source.
    var preview by rememberSaveable(route) { mutableStateOf(route.line == null && kind != Preview.Text && (kind != Preview.Markdown || graph.prefs[ReviewPrefs.markdownPreview])) }
    val hasSource = kind == Preview.Text || kind == Preview.Markdown || kind == Preview.Table || kind == Preview.Html || kind == Preview.Svg || kind == Preview.Other
    val hasPreview = kind != Preview.Text && kind != Preview.Other
    val showsText = !preview || kind == Preview.Markdown || kind == Preview.Table || !hasPreview
    var selecting by rememberSaveable(route) { mutableStateOf(false) }
    BackHandler(enabled = selecting) { selecting = false }

    val folder by produceState(false, machine, online, whole) {
        if (online) attempt { value = machine.ask("filesystem.getMetadata", buildJsonObject { put("paths", JsonArray(listOf(JsonPrimitive(whole)))) }, PathInfos.serializer()).entries.firstOrNull()?.kind == "directory" }
    }
    if (folder) return FilesScreen(Route.Files(route.environmentId, whole, route.threadId))

    // The last time of asking that was answered. After it the file is only read again because the connection came back.
    val answered = remember(route) { intArrayOf(-1) }
    val loaded by produceState<Result<Loaded>?>(null, machine, online, route.path, route.cwd, round, showsText) {
        if (!online || !showsText) return@produceState
        val asked = answered[0] != round
        val next = try {
            val answer = FileReads.start(machine, route.cwd, route.path, graph.scope, again = round > 0).await()
            if (value == null || asked) value = Result.success(Loaded(answer.contents, answer.truncated))
            if (!answer.truncated || answer.byteLength > WholeLimit) Result.success(Loaded(answer.contents, answer.truncated)) else {
                // The rest comes as a plain download, which has room for more.
                val rest = runCatching { fetch(graph, workspaceAsset(route.environmentId, route.cwd, route.path, route.threadId, download = true), WholeLimit) }.getOrNull()
                Result.success(if (rest == null) Loaded(answer.contents, true) else Loaded(withContext(Dispatchers.Default) { decodeText(rest) } ?: answer.contents, false))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val told = (error as? RpcException)?.error.obj()
            // The computer names the step that failed. Without a file there is nothing to look up.
            if (told?.get("operation").str() == "realpath-target") Result.failure(ToldException(say(R.string.review_file_gone)))
            else if (told?.get("failure").str() == "binary_file") {
                // Not UTF-8 to the machine, but maybe text in an older encoding.
                try {
                    val raw = fetch(graph, workspaceAsset(route.environmentId, route.cwd, route.path, route.threadId, download = true), WholeLimit)
                    withContext(Dispatchers.Default) { decodeText(raw) }?.let { Result.success(Loaded(it, false)) } ?: Result.failure(NotTextException())
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    Result.failure(if (failure is TooLargeException) NotTextException() else failure)
                }
            } else {
                Result.failure(error)
            }
        }
        if (next.isSuccess) answered[0] = round
        value = stillOpen(value, next, asked)
    }
    val asset = remember(route) { workspaceAsset(route.environmentId, route.cwd, route.path, route.threadId) }
    val address = rememberAsset(asset, enabled = online && hasPreview && preview && kind != Preview.Table && kind != Preview.Markdown, round)
    val text = loaded?.getOrNull()

    // Whatever is shown as something else than words is looked through in its source.
    val find = remember(route) { PageFind() }
    val finds = hasSource && (!showsText || text?.text?.isNotEmpty() == true)
    LaunchedEffect(find.open) {
        if (!find.open) return@LaunchedEffect
        selecting = false
        if (kind != Preview.Markdown) preview = false
    }

    // An archive that was opened is on this phone, and needs the computer no more.
    val reached = remember(route) { booleanArrayOf(false) }
    if (online) reached[0] = true
    val menus = LocalMenus.current
    val held = rememberOrigin(26.dp, 0.dp)
    val reach = rememberFileReach(route.environmentId, route.cwd, route.threadId)
    fun menu(): Menu {
        val link = address.url?.url
        val reads = showsText && text != null && !selecting && !preview
        return fileMenu(
            MenuHead(name, route.path.substringBeforeLast('/', "").ifEmpty { null }),
            FileActs(
                add = reach.add?.let { { it(route.path) } }, save = reach.save?.let { { it(route.path) } }, share = reach.share?.let { { it(route.path) } },
                copies = listOfNotNull(
                    Copying.path(route.path) { Links.copy(context, route.path) },
                    if (whole != route.path) Copying.fullPath { Links.copy(context, whole) } else null,
                    if (text != null) Copying.contents { Links.copyContents(context, navigator, text.text) } else null,
                    link?.let { Copying.link { Links.copy(context, it) } },
                ),
                browser = link?.takeIf { kind == Preview.Html || kind == Preview.Pdf }?.let { { Links.browse(context, it) } },
                wraps = graph.prefs[AppearancePrefs.codeWordBreak], onWrap = if (reads) ({ graph.prefs[AppearancePrefs.codeWordBreak] = it }) else null,
                find = if (finds) ({ find.start() }) else null,
                select = if (reads && text.text.length <= TextLimit) ({ selecting = true }) else null,
                reload = if (online) ({ round++ }) else null,
            ),
        )
    }
    CodePage(
        name, listOfNotNull(route.path.substringBeforeLast('/', "").ifEmpty { null }, if (!online) say(R.string.review_offline) else null).joinToString("  ·  ").ifEmpty { null }, onBack,
        menu = { menu() }, backIcon = backIcon, backLabel = backLabel,
        find = if (finds) find else null, findLabel = say(R.string.review_find_in_file), findLeft = if (text?.partial == true) say(R.string.review_find_loaded_only) else null,
    ) {
        Column {
            if (hasSource && hasPreview) Forms(kind, preview) { preview = it; selecting = false; if (kind == Preview.Markdown) graph.prefs[ReviewPrefs.markdownPreview] = it; if (it && kind != Preview.Markdown) find.stop() }
            val failure = loaded?.exceptionOrNull()
            when {
                route.path.isBlank() || route.cwd.isBlank() && !route.path.startsWith("/") -> Quiet(say(R.string.review_bad_path))
                kind == Preview.Zip && reached[0] -> key(machine, route, round) {
                    ZipView(whole, { graph.assets.url(workspaceAsset(route.environmentId, route.cwd, route.path, route.threadId, download = true), renew = true).url }, null, name, null, limit, remember(route) { route.threadId?.let { graph.drafts.open(Drafts.thread(route.environmentId, it)) } }) {
                        graph.scope.launch(Dispatchers.Main) { navigator.toast(attempt { saveAsset(context, graph, workspaceAsset(route.environmentId, route.cwd, route.path, route.threadId, download = true), name) } ?: say(R.string.review_saved)) }
                    }
                }
                preview && kind != Preview.Markdown && kind != Preview.Table && hasPreview -> AssetPreview(kind, name, asset, address, online, held, onMenu = { menus.open(menu(), held) }, onRetry = { round++ })
                failure is NotTextException -> Column {
                    Quiet(say(R.string.review_not_text))
                    QuietAction(say(R.string.review_save_to_phone), Modifier.padding(start = 12.dp)) { graph.scope.launch(Dispatchers.Main) { navigator.toast(attempt { saveAsset(context, graph, workspaceAsset(route.environmentId, route.cwd, route.path, route.threadId, download = true), name) } ?: say(R.string.review_saved)) } }
                }
                failure != null -> Trouble(failure.said()) { round++ }
                text == null -> if (online) TextWaiting() else Quiet(sayNamed(R.string.review_file_waits, R.string.review_file_waits_unnamed, machine.saved.label))
                text.text.isEmpty() -> Quiet(say(R.string.review_file_empty))
                preview && kind == Preview.Table -> { val table by produceState<dev.mako.vita.protocol.review.Table?>(null, text) { value = withContext(Dispatchers.Default) { parseTable(text.text, name.endsWith(".tsv", true)) } }; table?.let { TableView(it) } }
                preview && kind == Preview.Markdown -> MarkdownPage(route, text, find)
                selecting -> SelectText(text.text)
                else -> Source(route, text, find)
            }
        }
    }
}

/** A file that can be read both ways: as what it is, and as it is written. */
@Composable
internal fun Forms(kind: Preview, preview: Boolean, onChange: (Boolean) -> Unit) =
    Segments(listOf(say(if (kind == Preview.Table) R.string.review_table else R.string.review_preview), say(R.string.review_source)), if (preview) 0 else 1, Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { onChange(it == 0) }

internal class NotTextException : Exception()

/** Whether the question got lost on its way, which says nothing about the file. */
internal val Throwable.lost: Boolean get() = this is IOException && this !is ToldException && this !is HttpStatusException && this !is TooLargeException

/**
 * What to show after a file was read again. The same text stays as it stands, with the place in it and what is being
 * written about it. An answer that was lost closes nothing, unless somebody [asked] for it and has to hear of that.
 */
internal fun stillOpen(shown: Result<Loaded>?, next: Result<Loaded>, asked: Boolean): Result<Loaded> {
    val open = shown?.getOrNull() ?: return next
    val read = next.getOrElse { return if (it.lost && !asked) shown else next }
    return if (read.text == open.text && read.partial == open.partial) shown else next
}

@Composable
internal fun NoFileAccess(machine: EnvironmentConnection?) {
    val menus = LocalMenus.current
    val current = LocalOnTop.current
    LaunchedEffect(machine) {
        // The global menu outlives the source that gave it Copy and Share actions.
        if (current) menus.close()
        if (machine != null) FolderModel.forget(machine)
    }
    Quiet(sayNamed(R.string.review_may_not_read, R.string.review_may_not_read_unnamed, machine?.saved?.label))
}

@Composable
internal fun Quiet(message: String) = Text(message, Vita.type.body, Modifier.padding(24.dp), color = Vita.colors.muted)

@Composable
internal fun TextWaiting() {
    if (!lasting(true)) return
    Column(Modifier.padding(24.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) { listOf(0.5f, 0.8f, 0.62f, 0.9f, 0.4f, 0.7f, 0.55f).forEach { Skeleton(Modifier.fillMaxWidth(it).padding(vertical = 5.dp)) } }
}

/** Everything as one text that the system's own handles can select. */
@Composable
internal fun SelectText(text: String) {
    val parts = remember(text) { text.lines().chunked(60).map { it.joinToString("\n") } }
    SelectionContainer { LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp)) { items(parts) { Text(it, Vita.type.code) } } }
}

/** A signed address for a file, asked for again when it runs out or fails. */
class AssetState(val url: AssetUrl?, val error: String?)

@Composable
fun rememberAsset(ref: AssetRef, enabled: Boolean, round: Int): AssetState {
    val assets = LocalGraph.current.assets
    return rememberAddress(ref, enabled, round, { assets.cached(ref) }) { renew -> assets.url(ref, renew) }
}

/**
 * What is open stays open. Once there is an address, a connection that drops and comes back asks for no
 * other one, and a question lost on the way says nothing about the file. Only a refusal takes it away.
 */
@Composable
internal fun rememberAddress(of: Any, enabled: Boolean, round: Int, cached: () -> AssetUrl?, sign: suspend (renew: Boolean) -> AssetUrl): AssetState {
    var state by remember(of) { mutableStateOf(AssetState(if (round == 0) cached() else null, null)) }
    var answered by remember(of) { mutableIntStateOf(-1) }
    LaunchedEffect(of, enabled, round) {
        if (!enabled || answered == round) return@LaunchedEffect
        state = try {
            AssetState(sign(round > 0), null).also { answered = round }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Someone who asked for it again, after it failed or changed, has to hear that this failed too.
            if (round == 0 && state.url != null && error.lost) state else AssetState(null, error.said())
        }
    }
    return state
}

internal suspend fun fetch(graph: Graph, ref: AssetRef, limit: Long): ByteArray = download(graph.environments.http, graph.assets.url(ref, renew = true).url, limit)

internal suspend fun saveAsset(context: android.content.Context, graph: Graph, ref: AssetRef, name: String, mimeType: String? = null): android.net.Uri =
    withPreviewFile(context.cacheDir, "bin") { file ->
        downloadTo(graph.environments.http, graph.assets.url(ref, renew = true).url, file)
        saveToPhone(context, name, mimeOf(name, mimeType)) { out -> file.inputStream().use { it.copyTo(out) } }
    }

@Composable
internal fun AssetPreview(
    kind: Preview, name: String, ref: AssetRef, asset: AssetState, online: Boolean,
    held: Origin? = null, onMenu: (() -> Unit)? = null, gallery: (@Composable (ImageRequest) -> Unit)? = null, onRetry: () -> Unit,
) {
    var failed by remember(asset) { mutableStateOf(false) }
    // The first failure may only mean that the link had run out. A second one is the file itself, unless the connection was lost in between.
    var renewed by remember(name, online) { mutableStateOf(false) }
    // How far it was played outlives the player, which is made anew when the connection comes back.
    val played = remember(name) { mutableIntStateOf(0) }
    // The same for the place in a document, which also outlives a phone that is turned.
    val place = rememberPdfPlace(ref)
    fun broke() { if (renewed) failed = true else { renewed = true; onRetry() } }
    // What failed gets one more try when the computer comes back.
    LaunchedEffect(online) { if (online && failed) onRetry() }
    val url = asset.url?.url
    if (failed || asset.error != null) return Trouble(asset.error ?: say(R.string.review_file_not_shown), onAction = onRetry)
    if (url == null) return if (online) TextWaiting() else Quiet(say(R.string.review_file_waits_unnamed))
    when (kind) {
        // Each completed signing gets a new painter, even if the server issued the same URL.
        Preview.Image -> key(asset) {
            val context = LocalContext.current
            val failedImage by rememberUpdatedState { if (online) broke() else failed = true }
            val model = remember {
                ImageRequest.Builder(context).signedAsset(ref, asset.url, refresh = renewed)
                    .crossfade(150).listener(onError = { _, _ -> failedImage() }, onSuccess = { _, _ -> renewed = false }).build()
            }
            if (gallery != null) gallery(model) else PictureView(model, name, held, onMenu)
        }
        Preview.Svg -> WebDocument(url, Modifier.fillMaxSize(), scripts = false) { broke() }
        Preview.Video -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { VideoPlayer(url, Modifier.fillMaxWidth(), autoplay = false, played) { broke() } }
        Preview.Audio -> AudioView(url, name, played = played) { broke() }
        Preview.Html -> HtmlView(url) { broke() }
        Preview.Pdf -> key(asset) { PdfPage(url, onRetry, name = name, place = place) }
        Preview.Epub -> { val page = remember(url) { bookPage(url, name) }; if (page == null) Quiet(say(R.string.review_book_not_shown)) else WebDocument(page, Modifier.fillMaxSize()) { broke() } }
        else -> Quiet(say(R.string.review_kind_not_shown))
    }
}

@Composable
private fun PictureView(model: ImageRequest, name: String, held: Origin?, onMenu: (() -> Unit)?) {
    var full by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().then(if (held != null) Modifier.menuOrigin(held) else Modifier)) {
        ZoomImage(model, name, modifier = Modifier.semantics { onClick(say(R.string.review_full_screen)) { full = true; true } }, onTap = { full = true }, onHold = onMenu)
    }
    if (full) Gallery(listOf(GalleryItem(name, model)), 0) { full = false }
}

/** A page from the working copy. A PDF it links to opens over it. */
@Composable
private fun HtmlView(url: String, onFailed: () -> Unit) {
    var pdf by remember(url) { mutableStateOf<String?>(null) }
    val base = url.substringBeforeLast('/')
    BackHandler(enabled = pdf != null) { pdf = null }
    val open = pdf
    if (open != null) Column {
        QuietAction(say(R.string.review_back_to_document), Modifier.padding(start = 12.dp)) { pdf = null }
        PdfPage(open)
    } else WebDocument(url, Modifier.fillMaxSize(), stays = { it.startsWith("$base/") }, onPdf = { pdf = it }, onFailed = onFailed)
}

@Composable
internal fun PdfPage(
    url: String, onRetry: (() -> Unit)? = null, http: OkHttpClient = LocalGraph.current.environments.http,
    name: String = android.net.Uri.parse(url).lastPathSegment ?: "PDF", place: PdfPlace? = null, /** Its address leads there from any browser, too. */ browses: Boolean = false,
) {
    val context = LocalContext.current
    val document = url.substringBefore('#')
    var round by remember(document) { mutableIntStateOf(0) }
    var agreed by remember(document) { mutableStateOf(false) }
    val file by key(document, round, agreed) {
        produceState<Result<File>?>(null) {
            try {
                withPreviewFile(context.cacheDir, "pdf") { target ->
                    downloadTo(http, document, target, if (agreed) Long.MAX_VALUE else AskAbove)
                    value = Result.success(target)
                    awaitCancellation()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                value = Result.failure(error)
            }
        }
    }
    val page = Regex("[#&]page=(\\d+)").find(url)?.groupValues?.get(1)?.toIntOrNull()?.minus(1) ?: 0
    val reading = place ?: rememberPdfPlace(document, page)
    when {
        file == null -> TextWaiting()
        file?.exceptionOrNull() is TooLargeException -> Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
            Text(say(R.string.review_preview_large, bytes(AskAbove)), Vita.type.body)
            QuietAction(say(R.string.review_load_anyway)) { agreed = true }
        }
        file!!.isFailure -> Column {
            Trouble(file!!.exceptionOrNull()!!.said()) { if (onRetry != null) onRetry() else round++ }
            if (browses) QuietAction(say(dev.mako.vita.code.core.R.string.core_menu_browser), Modifier.padding(start = 12.dp), Vita.colors.muted) { Links.browse(context, url) }
        }
        else -> key(file) { PdfView(file!!.getOrThrow(), name = name, place = reading) { Links.browse(context, it) } }
    }
}

@Composable
private fun DocumentMedia(route: Route.File, media: MdBlock.Media, modifier: Modifier) {
    val context = LocalContext.current
    val path = linkedPath(route.path, media.url)
    val ref = path?.let { workspaceAsset(route.environmentId, route.cwd, it, route.threadId) }
    val online = connection(route.environmentId).online()
    var round by remember(ref, media.url) { mutableIntStateOf(0) }
    var broken by remember(ref, media.url) { mutableStateOf(false) }
    fun again() { broken = false; round++ }
    // One that has no address yet is signed by itself once the computer is back. One that did not load is asked for again.
    LaunchedEffect(online) { if (online && broken) again() }
    key(ref, round) {
        val asset = if (ref == null) AssetState(AssetUrl(media.url, Long.MAX_VALUE, null), null) else rememberAsset(ref, online, round)
        val address = asset.url
        if (media.kind == MdMediaKind.Video && address != null) VideoPlayer(address.url, modifier.padding(vertical = 8.dp), autoplay = false)
        else {
            var full by remember { mutableStateOf(false) }
            MarkdownPicture(
                address?.url, media.alt, address?.size?.let { IntSize(it.width, it.height) }, modifier, key = ref?.let { imageKey(it, address?.cacheRevision) } ?: media.url,
                unavailable = asset.error != null || address == null && !online, refresh = round > 0,
                onFailed = { if (ref != null) { if (round == 0) round++ else broken = true } },
                onRetry = if (ref == null || !online) null else { { again() } },
            ) { if (address != null) full = true }
            if (full && address != null) {
                val model = if (ref == null) address.url else remember(ref, address) { ImageRequest.Builder(context).signedAsset(ref, address).build() }
                Gallery(listOf(GalleryItem(media.alt.ifEmpty { say(R.string.review_image) }, model)), 0) { full = false }
            }
        }
    }
}

/** A Markdown file set as text, with links and pictures found from where the file lies. */
@Composable
private fun MarkdownPage(route: Route.File, loaded: Loaded, find: PageFind) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val parsed by produceState<Pair<List<MdBlock>, Map<String, Int>>?>(null, loaded) {
        value = withContext(Dispatchers.Default) { parseMarkdown(loaded.text, MdOptions(document = route.path, frontmatter = true)).let { it to headingAnchors(it) } }
    }
    val blocks = parsed?.first
    val list = rememberLazyListState()
    val before = if (loaded.partial) 1 else 0
    val host = remember(route, navigator, parsed) {
        object : MarkdownHost {
            override fun opens(link: String) = !link.startsWith("#") || parsed?.second?.containsKey(anchorOf(link)) == true
            override fun onLink(link: String): Boolean {
                if (link.startsWith("#")) {
                    val at = parsed?.second?.get(anchorOf(link)) ?: return true
                    scope.launch {
                        blocks?.getOrNull(at)?.let(MarkdownFolds::reveal)
                        list.scrollToItem(before + at)
                    }
                    return true
                }
                val path = linkedPath(route.path, link)
                if (path == null) { Links.browse(context, link); return true }
                navigator.open(Route.File(route.environmentId, route.cwd, path, route.threadId, Regex("#L?(\\d+)").find(link)?.groupValues?.get(1)?.toIntOrNull()))
                return true
            }

            override val media: @Composable (MdBlock.Media, Modifier) -> Unit = { media, modifier ->
                DocumentMedia(route, media, modifier)
            }
        }
    }
    val marks = rememberFoundInText(find, blocks, list, before)
    CompositionLocalProvider(LocalMarkdown provides host) {
        MarkdownText(blocks.orEmpty(), list = list, cut = if (loaded.partial) ({ Text(say(R.string.review_file_cut), Vita.type.small, color = Vita.colors.muted) }) else null, marks = marks)
    }
}

/** A file as code. Lines can be copied, and in a thread also quoted or commented on like in a review. */
@Composable
private fun Source(route: Route.File, loaded: Loaded, find: PageFind) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val ink = rememberCodeInk()
    val state = remember(route) { CodeState() }
    val file by produceState<dev.mako.vita.protocol.review.DiffFile?>(null, loaded) { value = withContext(Dispatchers.Default) { sourceFile(route.path, loaded.text) } }
    val files = remember(file) { listOfNotNull(file) }
    val section = "file:${route.path}"
    FindInCode(find, files, state, ink)
    val draft = remember(route) { route.threadId?.let { graph.drafts.open(Drafts.thread(route.environmentId, it)) } }
    var editing by remember(file) { mutableStateOf<Picked?>(null) }
    val written = rememberWritten(route.environmentId, "${route.threadId} ${route.cwd}/${route.path}")
    fun leave() {
        val at = editing ?: return
        editing = null
        state.clear()
        written.drop(navigator) { editing = at; state.picked = at }
    }
    LaunchedEffect(file) {
        val shown = file ?: return@LaunchedEffect
        state.clear()
        val line = route.line ?: return@LaunchedEffect
        val at = (line - 1).coerceIn(0, shown.lines.lastIndex)
        if (state.marked == null) { state.marked = Picked(shown.path, at, at); state.jump(shown.path, at, ink) }
    }
    fun selection(picked: Picked) = file?.takeIf { picked.to < it.lines.size }?.let { LineSelection(section, "File comment", route.path, it.lines, picked.from, picked.to) }
    fun quote(picked: Picked, comment: String, pictures: List<DraftFile> = emptyList()) {
        val lines = selection(picked) ?: return
        val message = draft ?: return
        if (!message.addNote(lines, comment)) return navigator.toast(say(R.string.review_message_full))
        message.attach(pictures)
        // A quote from the bar is not what is being written, and that waits for its line.
        if (editing != null) written.clear()
        editing = null
        state.clear()
        navigator.toast(if (comment.isBlank()) say(R.string.review_quoted) else say(R.string.review_added), say(R.string.review_write)) { navigator.open(Route.Thread(route.environmentId, route.threadId!!)) }
    }
    val actions = remember(file, draft) {
        CodeActions(onLine = { shown, line ->
            val anchor = state.anchor
            editing = null
            if (anchor != null) { state.picked = anchor.until(line); state.anchor = if (line == anchor.from) anchor else null }
            else { state.anchor = Picked(shown.path, line, line); state.picked = state.anchor }
        }, lineLabel = say(R.string.review_pick_line))
    }
    val notes = remember(editing, file) { listOfNotNull(editing?.let { at -> CodeNote("editor", at.path, at.to) { WorkEditor(written, { leave() }) { words, pictures -> quote(at, words, pictures) } } }) }
    Column {
        CodeSurface(
            files, state, actions, Modifier.weight(1f), notes = notes, plain = true, padding = dockPadding(32.dp), topCount = 1,
            top = { item(key = "partial") { if (loaded.partial) Text(say(R.string.review_file_cut_long), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted) } },
        )
    }
    WorkDock(state, editing, { selection(it) }, if (draft == null) null else LineTalk({ quote(it, "") }) { editing = it }, onLeave = { leave() }, rest = DockForm.Hidden)
}
