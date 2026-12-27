package dev.mako.vita.code.review.file

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.review.Glyphs
import dev.mako.vita.code.review.PathText
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.VideoPlayer
import dev.mako.vita.code.review.ZoomImage
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.bytes
import dev.mako.vita.code.review.code.CodeActions
import dev.mako.vita.code.review.code.CodeState
import dev.mako.vita.code.review.code.CodeSurface
import dev.mako.vita.code.review.placeOf
import dev.mako.vita.code.review.said
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.parseMarkdown
import dev.mako.vita.protocol.review.FolderEntry
import dev.mako.vita.protocol.review.Preview
import dev.mako.vita.protocol.review.Table
import dev.mako.vita.protocol.review.decodeText
import dev.mako.vita.protocol.review.foundRows
import dev.mako.vita.protocol.review.parseTable
import dev.mako.vita.protocol.review.previewOf
import dev.mako.vita.protocol.review.sourceFile
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.FileHeader

internal const val AskAbove = 50L * 1024 * 1024
private const val EntryLimit = 10L * 1024 * 1024

/** Takes what is only read to see whether it can be read. */
private object Nowhere : java.io.OutputStream() {
    override fun write(byte: Int) = Unit
    override fun write(bytes: ByteArray, from: Int, count: Int) = Unit
}

internal class ZipContents(val file: File, val entries: Map<String, FileHeader>, val locked: Boolean) {
    val rows = entries.values.map { FolderEntry(it.fileName.trimEnd('/').replace('\\', '/'), if (it.isDirectory) "directory" else "file") }

    // Only transfers the user has asked to finish outlive a closed viewer.
    private val transfers = mutableSetOf<Job>()
    fun transfer(scope: CoroutineScope, work: suspend () -> Unit) {
        val job = scope.launch(Dispatchers.Main) { work() }
        synchronized(transfers) { transfers.add(job) }
        job.invokeOnCompletion { synchronized(transfers) { transfers.remove(job) } }
    }

    suspend fun awaitTransfers() = synchronized(transfers) { transfers.toList() }.joinAll()

    /** For showing an entry, which needs all of it at once and so has a [limit]. */
    fun read(path: String, password: String?, limit: Long): ByteArray = java.io.ByteArrayOutputStream().also { copy(path, password, it, limit) }.toByteArray()

    /** Writes an entry to [out] piece by piece and says how long it was. Whatever its size, no more than a piece is ever held. */
    fun copy(path: String, password: String?, out: java.io.OutputStream, limit: Long = Long.MAX_VALUE): Long {
        val header = entries.getValue(path)
        return ZipFile(file, password?.toCharArray()).use { zip ->
            zip.getInputStream(header).use { input ->
                // The size an archive states for a file is only a claim, so the bytes are counted.
                var total = 0L
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > limit) throw TooLargeException(header.uncompressedSize)
                    out.write(buffer, 0, count)
                }
                total
            }
        }
    }

    companion object {
        fun open(file: File): ZipContents {
            val all = ZipFile(file).use { zip ->
                if (!zip.isValidZipFile) throw ZipException("damaged")
                zip.fileHeaders
            }
            // Names that climb out of the archive are never real files of it.
            val named = all.filter { header -> !header.fileName.startsWith("/") && header.fileName.split('/', '\\').none { it == ".." } && header.fileName.isNotBlank() }
            return ZipContents(file, named.associateBy { it.fileName.trimEnd('/').replace('\\', '/') }, named.any { it.isEncrypted })
        }
    }
}

/** What is inside a ZIP, without unpacking it to the phone. */
@Composable
fun ZipView(id: String, sign: suspend () -> String, local: File?, name: String, sizeBytes: Long?, limit: Long?, draft: Draft?, onSaveAll: () -> Unit) =
    key(id, local, name) { ArchivePreview(sign, local, sizeBytes, limit, draft, onSaveAll) }

@Composable
private fun ArchivePreview(sign: suspend () -> String, local: File?, sizeBytes: Long?, limit: Long?, draft: Draft?, onSaveAll: () -> Unit) {
    val context = LocalContext.current
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    var agreed by remember { mutableStateOf(false) }
    var go by remember { mutableStateOf(local != null || sizeBytes == null || sizeBytes <= AskAbove) }
    var job by remember { mutableStateOf<Job?>(null) }
    var done by remember { mutableLongStateOf(0) }
    var total by remember { mutableLongStateOf(sizeBytes ?: -1) }
    var exact by remember { mutableStateOf(true) }
    var began by remember { mutableLongStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    var zip by remember { mutableStateOf<ZipContents?>(null) }
    fun start() {
        problem = null
        began = System.currentTimeMillis()
        done = 0
        job = scope.launch {
            try {
                if (local != null) {
                    zip = withContext(Dispatchers.IO) { ZipContents.open(local) }
                    return@launch
                }
                withPreviewFile(context.cacheDir, "zip") { target ->
                    // Limit I/O even when only a stream is available and the size is unknown.
                    val allowed = if (agreed) Long.MAX_VALUE else AskAbove
                    var nextUpdate = 0L
                    downloadTo(graph.environments.http, sign(), target, allowed) { now, all ->
                        val time = android.os.SystemClock.elapsedRealtime()
                        if (time >= nextUpdate || now == all) {
                            nextUpdate = time + 50
                            done = now
                            if (all > 0) total = all
                        }
                    }
                    val opened = withContext(Dispatchers.IO) { ZipContents.open(target) }
                    zip = opened
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) { opened.awaitTransfers() }
                    }
                }
            } catch (error: CancellationException) {
                problem = say(R.string.review_zip_stopped)
                throw error
            } catch (error: TooLargeException) {
                total = error.bytes
                exact = error.exact
                go = false
            } catch (error: ZipException) {
                problem = say(R.string.review_zip_damaged)
            } catch (error: Exception) {
                problem = error.said()
            }
        }
    }
    LaunchedEffect(go) { if (go && zip == null) start() }
    val contents = zip
    when {
        !go -> Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (exact) say(R.string.review_zip_large, bytes(total)) else say(R.string.review_preview_large, bytes(AskAbove)), Vita.type.body)
            FlowRow(Modifier.graphicsLayer { translationX = -12.dp.toPx() }) { QuietAction(say(R.string.review_load_anyway)) { agreed = true; go = true }; QuietAction(say(R.string.review_save_to_phone), color = Vita.colors.muted, onClick = onSaveAll) }
        }
        problem != null -> Column { Trouble(problem!!) { start() }; QuietAction(say(R.string.review_zip_save), Modifier.padding(start = 12.dp), Vita.colors.muted, onClick = onSaveAll) }
        contents == null -> {
            val part = if (total > 0) (done / total.toFloat()).coerceIn(0f, 1f) else 0f
            val spent = System.currentTimeMillis() - began
            val left = if (part > 0.03f && spent > 1_500) ((spent / part) * (1 - part) / 1000).toLong() else null
            val colors = Vita.colors
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Spacer(Modifier.fillMaxWidth().height(5.dp).drawBehind { drawRoundRect(colors.lifted, cornerRadius = CornerRadius(size.height)); drawRoundRect(colors.ink, size = Size(size.width * part, size.height), cornerRadius = CornerRadius(size.height)) })
                Text(listOfNotNull(if (total > 0) say(R.string.review_loaded_of, bytes(done), bytes(total)) else bytes(done), left?.let { if (it < 60) sayCount(R.plurals.review_seconds_left, it.toInt()) else sayCount(R.plurals.review_minutes_left, (it / 60 + 1).toInt()) }).joinToString("  ·  "), Vita.type.small.copy(fontFeatureSettings = "tnum"), color = colors.muted)
                QuietAction(say(R.string.review_stop), Modifier.graphicsLayer { translationX = -12.dp.toPx() }) { job?.cancel() }
            }
        }
        contents.entries.isEmpty() -> Quiet(say(R.string.review_zip_empty))
        else -> ZipTree(contents, limit, draft, onSaveAll)
    }
}

@Composable
private fun ZipTree(zip: ZipContents, limit: Long?, draft: Draft?, onSaveAll: () -> Unit) {
    var password by remember { mutableStateOf<String?>(null) }
    var wrong by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (zip.locked && password == null) return PasswordPrompt(say(R.string.review_zip_locked), if (wrong) say(R.string.review_wrong_password) else null) { typed ->
        scope.launch {
            val test = zip.entries.entries.filter { it.value.isEncrypted && !it.value.isDirectory }.minByOrNull { it.value.uncompressedSize }
            wrong = withContext(Dispatchers.IO) { test != null && runCatching { zip.copy(test.key, typed, Nowhere) }.isFailure }
            if (!wrong) password = typed
        }
    }
    val stage = rememberStage<String>()
    StageHost(stage, root = { ZipRows(zip, onSaveAll) { stage.push(it) } }, overlay = true) { path ->
        ZipEntry(zip, path, password, limit, draft, stage::pop)
    }
}

@Composable
private fun ZipRows(zip: ZipContents, onSaveAll: () -> Unit, onOpen: (String) -> Unit) {
    var filter by remember { mutableStateOf("") }
    val searching = filter.isNotBlank()
    val shown = zip.rows.filter { !searching || (it.path.contains(filter.trim(), ignoreCase = true) && !it.folder) }
    val whole = remember(shown) { foundRows(shown) }
    // Small archives open unfolded. Large ones show their top.
    var folded by remember { mutableStateOf(if (zip.entries.size > 60) whole.filter { it.entry.folder && it.depth >= 0 }.mapTo(HashSet<String>()) { it.entry.path } as Set<String> else emptySet()) }
    val rows = remember(whole, folded, searching) { if (searching) whole else whole.filter { row -> folded.none { row.entry.path.startsWith("$it/") } } }
    Column {
        TextBox(filter, { filter = it }, say(R.string.review_zip_find), Modifier.padding(horizontal = 12.dp, vertical = 4.dp), leading = Icons.Search)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 8.dp, bottom = 48.dp)) {
            itemsIndexed(rows, key = { _, row -> row.entry.path }) { index, row ->
                val folder = row.entry.folder
                val open = searching || row.entry.path !in folded
                val touch = when {
                    !folder -> Modifier.touchRow { onOpen(row.entry.path) }
                    searching -> Modifier
                    else -> Modifier.touchRow { folded = if (open) folded + row.entry.path else folded - row.entry.path }
                }
                Row(
                    Modifier.fillMaxWidth().listCard(placeOf(index, rows.size), (52 + minOf(row.depth, 10) * 16).dp).then(touch).heightIn(min = 48.dp).padding(start = (24 + minOf(row.depth, 10) * 16).dp, end = 24.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (folder) {
                        val turn by animateFloatAsState(if (open) 0f else -90f, Springs.spatial(), label = "folder")
                        Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = turn }, 16.dp, Vita.colors.faint)
                    } else Icon(fileIcon(row.entry.name), size = 16.dp, color = Vita.colors.faint)
                    PathText(row.entry.name, Modifier.weight(1f), Vita.type.body, Vita.colors.ink)
                    if (!folder) Text(bytes(zip.entries[row.entry.path]?.uncompressedSize ?: 0), Vita.type.small, color = Vita.colors.faint)
                }
            }
            if (rows.isEmpty()) item { Quiet(say(R.string.review_zip_no_file)) }
            item { QuietAction(say(R.string.review_zip_save), Modifier.padding(start = 12.dp, top = 12.dp), Vita.colors.muted, onClick = onSaveAll) }
        }
    }
}

private sealed interface EntryPreview {
    class Bytes(val data: ByteArray) : EntryPreview
    class Media(val file: File) : EntryPreview
}

@Composable
private fun ZipEntry(zip: ZipContents, path: String, password: String?, limit: Long?, draft: Draft?, onClose: () -> Unit) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val name = path.substringAfterLast('/')
    val kind = previewOf(name)
    val media = kind == Preview.Pdf || kind == Preview.Video || kind == Preview.Audio
    val read by key(zip, path) {
        produceState<Result<EntryPreview>?>(null) {
            try {
                if (media) {
                    // A movie needs a file. Stream it there directly, without keeping a second copy in memory.
                    withPreviewFile(context.cacheDir, name.substringAfterLast('.', "bin")) { file ->
                        val length = withContext(Dispatchers.IO) {
                            file.outputStream().use { zip.copy(path, password, it, EntryLimit) }
                        }
                        value = Result.success(if (length == 0L) EntryPreview.Bytes(byteArrayOf()) else EntryPreview.Media(file))
                        awaitCancellation()
                    }
                } else {
                    val bytes = withContext(Dispatchers.IO) { zip.read(path, password, EntryLimit) }
                    value = Result.success(EntryPreview.Bytes(bytes))
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                value = Result.failure(error)
            }
        }
    }
    val item = read?.getOrNull()
    val data = (item as? EntryPreview.Bytes)?.data
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            QuietAction(say(R.string.review_zip_all_files), onClick = onClose)
            PathText(name, Modifier.weight(1f), Vita.type.label, Vita.colors.muted)
            IconButton(Glyphs.Save, say(R.string.review_save_to_phone)) { zip.transfer(graph.scope) { navigator.toast(attempt { saveToPhone(context, name, mimeOf(name)) { out -> withContext(Dispatchers.IO) { zip.copy(path, password, out) } } } ?: say(R.string.review_saved)) } }
            if (draft != null && limit != null) IconButton(Icons.Plus, say(R.string.review_add_to_message)) {
                zip.transfer(graph.scope) { navigator.toast(attempt { addToDraft(graph, draft, limit, name) { copy -> withContext(Dispatchers.IO) { copy.outputStream().use { zip.copy(path, password, it, limit) } } } } ?: say(R.string.review_added)) }
            }
        }
        val failure = read?.exceptionOrNull()
        when {
            failure is TooLargeException -> Quiet(say(R.string.review_entry_too_large, bytes(failure.bytes)))
            failure != null -> Quiet(say(R.string.review_entry_damaged))
            item is EntryPreview.Media -> when (kind) {
                Preview.Pdf -> PdfView(item.file, name = name)
                Preview.Audio -> AudioView(item.file.path, name) {}
                else -> VideoPlayer(item.file.path, Modifier.fillMaxWidth(), autoplay = false)
            }
            data == null -> TextWaiting()
            data.isEmpty() -> Quiet(say(R.string.review_file_empty))
            kind == Preview.Image -> ZoomImage(data, name)
            else -> {
                // A page inside an archive is only ever shown as text.
                val text by produceState<Pair<Boolean, String?>>(false to null, data) { value = withContext(Dispatchers.Default) { true to decodeText(data) } }
                val words = text.second
                when {
                    !text.first -> TextWaiting()
                    words == null -> Quiet(say(R.string.review_entry_not_text))
                    kind == Preview.Table -> TableView(remember(words) { parseTable(words, name.endsWith(".tsv", true)) })
                    kind == Preview.Markdown -> MarkdownText(remember(words) { parseMarkdown(words, MdOptions(frontmatter = true)) })
                    else -> PlainSource(name, words)
                }
            }
        }
    }
}

/** Code to read, with nothing to pick. */
@Composable
internal fun PlainSource(name: String, text: String) {
    val files = remember(text) { listOf(sourceFile(name, text)) }
    CodeSurface(files, remember(text) { CodeState() }, remember { CodeActions() }, plain = true, padding = PaddingValues(top = 4.dp, bottom = 48.dp))
}
