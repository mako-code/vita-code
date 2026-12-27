package dev.mako.vita.code.review.file

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.text.format.DateUtils
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.mako.vita.code.review.Glyphs
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.attemptOr
import dev.mako.vita.code.review.code.PageFind
import dev.mako.vita.code.review.code.PageFindBar
import dev.mako.vita.code.review.grouped
import dev.mako.vita.code.review.rowLine
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.PageTheme
import dev.mako.vita.code.ui.OffTheLocalRoute
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.review.Table
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The start of a table. Its first row stays while the rest scrolls. */
@Composable
fun TableView(table: Table, modifier: Modifier = Modifier) {
    val columns = table.rows.maxOfOrNull { it.size } ?: 0
    val density = LocalDensity.current
    val character = with(density) { Vita.type.small.fontSize.toDp() } * 0.56f
    val widths = remember(table, character) { List(columns) { column -> (table.rows.maxOf { (it.getOrNull(column)?.lineSequence()?.maxOfOrNull(String::length) ?: 0) }.coerceIn(3, 36) * character.value + 28).dp } }
    val rows = remember(table) { table.rows.drop(1) }
    val sideways = rememberScrollState()
    Column(modifier.fillMaxSize()) {
        if (table.truncated) Text(say(R.string.review_table_cut), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted)
        LazyColumn(Modifier.weight(1f).horizontalScroll(sideways), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 48.dp)) {
            if (table.rows.isNotEmpty()) stickyHeader(key = "head") {
                Row(Modifier.background(Vita.colors.ground).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) { widths.forEachIndexed { at, width -> Text(table.rows[0].getOrElse(at) { "" }, Vita.type.label, Modifier.width(width).padding(horizontal = 12.dp, vertical = 8.dp), maxLines = 2) } }
            }
            itemsIndexed(rows) { index, row ->
                Row(Modifier.rowLine(last = index == rows.lastIndex, start = 12.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) { widths.forEachIndexed { at, width -> Text(row.getOrElse(at) { "" }, Vita.type.small, Modifier.width(width).padding(horizontal = 12.dp, vertical = 8.dp), maxLines = 6) } }
            }
        }
    }
}

/** Sound with the few controls listening needs. It begins at [played]. */
@Composable
fun AudioView(url: String, name: String, modifier: Modifier = Modifier, played: MutableIntState = remember { mutableIntStateOf(0) }, onFailed: () -> Unit) {
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var length by remember { mutableIntStateOf(0) }
    var at by played
    var drag by remember { mutableStateOf<Float?>(null) }
    DisposableEffect(url) {
        val next = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            setOnPreparedListener { length = it.duration.coerceAtLeast(0); if (at > 0) it.seekTo(at); player = it }
            setOnCompletionListener { playing = false; at = 0; it.seekTo(0) }
            setOnErrorListener { _, _, _ -> playing = false; onFailed(); true }
            runCatching { setDataSource(url); prepareAsync() }.onFailure { onFailed() }
        }
        onDispose { player = null; next.release() }
    }
    LifecycleResumeEffect(url) { onPauseOrDispose { if (playing) { player?.pause(); playing = false } } }
    LaunchedEffect(playing, player) { while (playing) { player?.let { at = it.currentPosition }; delay(100) } }
    fun move(to: Int) { at = to.coerceIn(0, length); player?.seekTo(at) }
    val colors = Vita.colors
    Column(modifier.fillMaxSize().wrapContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, Vita.type.title, maxLines = 2)
        Spacer(Modifier.height(32.dp))
        val part = drag ?: if (length > 0) at / length.toFloat() else 0f
        Spacer(
            Modifier.fillMaxWidth().height(48.dp)
                .semantics { contentDescription = say(R.string.review_audio_position); progressBarRangeInfo = ProgressBarRangeInfo(part, 0f..1f); setProgress { move((it * length).toInt()); true } }
                .pointerInput(length) { detectTapGestures { move((it.x / size.width * length).toInt()) } }
                .pointerInput(length) { detectHorizontalDragGestures(onDragEnd = { drag?.let { move((it * length).toInt()) }; drag = null }, onDragCancel = { drag = null }) { change, _ -> change.consume(); drag = (change.position.x / size.width).coerceIn(0f, 1f) } }
                .drawBehind {
                    val thick = 5.dp.toPx()
                    drawRoundRect(colors.lifted, Offset(0f, (size.height - thick) / 2), Size(size.width, thick), CornerRadius(thick))
                    drawRoundRect(colors.ink, Offset(0f, (size.height - thick) / 2), Size(size.width * part, thick), CornerRadius(thick))
                    val radius = minOf(7.dp.toPx(), size.width / 2)
                    val x = (size.width * part).coerceIn(radius, size.width - radius)
                    drawCircle(colors.ink, radius, Offset(x, size.height / 2))
                },
        )
        Row(Modifier.fillMaxWidth()) {
            Text(clock((part * length).toLong()), Vita.type.small.copy(fontFeatureSettings = "tnum"), Modifier.weight(1f), color = colors.muted)
            Text(clock(length.toLong()), Vita.type.small.copy(fontFeatureSettings = "tnum"), color = colors.muted)
        }
        Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            QuietAction(say(R.string.review_back_15), enabled = player != null) { move(at - 15_000) }
            Box(Modifier.size(72.dp).semantics { contentDescription = if (playing) say(R.string.review_pause) else say(R.string.review_play) }.press(player != null) { player?.let { if (playing) it.pause() else it.start(); playing = !playing } }.background(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (playing) Glyphs.Pause else Glyphs.Play, size = 28.dp, color = colors.onAccent, stroke = 2.4f)
            }
            QuietAction(say(R.string.review_forward_15), enabled = player != null) { move(at + 15_000) }
        }
    }
}

private fun clock(ms: Long): String = DateUtils.formatElapsedTime(ms / 1_000)

/** A page in a web view that may run its own code but can't leave. Other addresses open outside. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebDocument(
    url: String, modifier: Modifier = Modifier, scripts: Boolean = true,
    /** Shown instead of what is at the address. */
    html: String? = null,
    /** For a page that takes its colors from the app. */
    theme: PageTheme? = null,
     stays: (String) -> Boolean = { it.substringBefore('#') == url.substringBefore('#') }, onPdf: ((String) -> Unit)? = null, onFailed: () -> Unit,
) {
    val ink = Vita.colors.ink
    // Each address has its own web view, so nothing late from the one before reaches it.
    Box(modifier) { key(url) {
        val told = remember { arrayOf(theme) }
        var progress by remember { mutableFloatStateOf(0f) }
        var lost by remember { mutableStateOf(false) }
        val page = remember { arrayOfNulls<WebView>(1) }
        fun release(view: WebView) {
            if (page[0] !== view) return
            page[0] = null
            view.destroy()
        }
        if (lost) Trouble(say(R.string.review_page_failed)) { lost = false }
        // A page that runs its own code may not, while a preview has a way into a computer's localhost.
        else OffTheLocalRoute(end = { page[0]?.let { release(it) } }) { AndroidView(
            factory = { context ->
                WebView(context).also { page[0] = it }.apply {
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    settings.javaScriptEnabled = scripts
                    settings.domStorageEnabled = scripts
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView, value: Int) { if (page[0] === view) progress = value / 100f }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (page[0] !== view) return true
                            val target = request.url.toString()
                            if (onPdf != null && request.url.path?.endsWith(".pdf", ignoreCase = true) == true && request.url.host == android.net.Uri.parse(url).host) { onPdf(target); return true }
                            if (stays(target) || target == "about:blank" || target == "about:srcdoc") return false
                            if (request.isForMainFrame && request.hasGesture()) Links.browse(view.context, target)
                            return true
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) { if (page[0] === view && request.isForMainFrame) onFailed() }
                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: android.webkit.WebResourceResponse) { if (page[0] === view && request.isForMainFrame) onFailed() }

                        // Unhandled, Android ends the whole app with the page.
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            if (page[0] !== view) return true
                            release(view)
                            progress = 0f
                            lost = true
                            return true
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxSize(), update = {
                if (it.tag != url) {
                    it.tag = url
                    if (html != null) it.loadDataWithBaseURL(null, html, "text/html", "utf-8", null) else it.loadUrl(url + theme?.fragment.orEmpty())
                } else if (theme != null && told[0] != theme) {
                    it.evaluateJavascript("window.postMessage(${theme.message}, \"*\")", null)
                }
                told[0] = theme
            }, onRelease = { release(it) },
        ) }
        if (!lost && progress < 1f) Spacer(Modifier.fillMaxWidth().height(2.dp).drawBehind { drawRect(ink, size = Size(size.width * progress, size.height)) })
    } }
}

/** A PDF, page below page. Pages are drawn when they come near and at the size they are looked at. */
@Composable
fun PdfView(file: File, modifier: Modifier = Modifier, startPage: Int = 0, name: String = file.name, place: PdfPlace = rememberPdfPlace(file.path, startPage), onLink: (String) -> Unit = {}) {
    var password by remember(file) { mutableStateOf<String?>(null) }
    var attempt by remember(file) { mutableIntStateOf(0) }
    val opened by key(file, password) {
        produceState<Result<PdfPages>?>(null) {
            var owned: PdfPages? = null
            try {
                // A close can arrive after the worker opened a renderer but before Compose saw it.
                val pages = withContext(Dispatchers.IO) { PdfPages.open(file, password).also { owned = it } }
                value = Result.success(pages)
                awaitCancellation()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                value = Result.failure(error)
            } finally {
                owned?.let { withContext(NonCancellable + Dispatchers.IO) { it.close() } }
            }
        }
    }
    val pages = opened?.getOrNull()
    val failure = opened?.exceptionOrNull()
    val outside = rememberOutside(file, name)
    when {
        failure is SecurityException && Build.VERSION.SDK_INT < 35 -> Column(modifier) {
            PasswordPrompt(say(R.string.review_pdf_locked), null, possible = false) { }
            QuietAction(say(R.string.review_open_elsewhere), Modifier.padding(start = 12.dp), onClick = outside)
        }
        failure is SecurityException -> PasswordPrompt(say(R.string.review_pdf_locked), if (attempt > 0) say(R.string.review_wrong_password) else null, modifier) { attempt++; password = it }
        failure != null || pages?.count == 0 -> Trouble(say(R.string.review_pdf_damaged), modifier, action = say(R.string.review_open_elsewhere), onAction = outside)
        pages == null -> Box(modifier)
        else -> {
            val list = remember(pages) { LazyListState(place.page.coerceIn(0, pages.count - 1)) }
            val sideways = remember(pages) { ScrollState(0) }
            val scope = rememberCoroutineScope()
            val zoom = place.zoom
            val find = remember(pages) { PageFind() }
            val hits = rememberPdfHits(find, pages, list)
            Column(modifier.fillMaxSize()) {
            if (find.open) PageFindBar(find, say(R.string.review_find_in_document), null)
            val here by remember(list) { derivedStateOf { list.firstVisibleItemIndex + 1 } }
            PdfTools(here, pages.count, if (Build.VERSION.SDK_INT >= 35 && !find.open) ({ find.start() }) else null, outside)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val room = (maxWidth - 24.dp).coerceAtLeast(1.dp)
                val target = with(LocalDensity.current) { (room * zoom).roundToPx() }
                KeepPdfPlace(place, pages, list, sideways, target)
                LazyColumn(Modifier.fillMaxSize().then(if (zoom > 1f) Modifier.horizontalScroll(sideways) else Modifier), list, PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(pages.count, key = { it }) { index ->
                        val known by produceState(pages.shapes[index], pages, index) {
                            value = try {
                                pages.shape(index)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                Float.NaN
                            }
                        }
                        val shape = known ?: 0.707f
                        val pixels = pdfWidth(shape, target)
                        if (pixels == 0) {
                            Quiet(say(R.string.review_pdf_damaged))
                            return@items
                        }
                        // As many at every size, so what is there already stays right until the sharper one has come.
                        val pieces = ceil(WidestPicture / shape / TallestPicture).toInt().coerceAtLeast(1)
                        Box(
                            Modifier.width(with(LocalDensity.current) { pixels.toDp() }).aspectRatio(shape).background(OnPicture.ink).semantics { contentDescription = say(R.string.review_page_of, grouped(index + 1), grouped(pages.count)) }
                                .pointerInput(index) {
                                    detectTapGestures(onDoubleTap = { place.across = 0f; place.zoom = if (place.zoom > 1f) 1f else 2.2f }) { point ->
                                        scope.launch {
                                            val link = runCatching { pages.linkAt(index, point.x / size.width, point.y / size.height) }.getOrNull() ?: return@launch
                                            if (link is Int) list.animateScrollToItem(link.coerceIn(0, pages.count - 1)) else onLink(link.toString())
                                        }
                                    }
                                },
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                for (piece in 0 until pieces) key(piece, pieces) {
                                    val near by remember { derivedStateOf { pieces == 1 || list.near(index, piece / pieces.toFloat(), (piece + 1) / pieces.toFloat()) } }
                                    val bitmap by produceState<Bitmap?>(null, pages, index, pixels, near, known) { value = if (near && known != null) runCatching { pages.draw(index, pixels.coerceAtMost(WidestPicture), piece, pieces) }.getOrNull() else null }
                                    Box(Modifier.weight(1f).fillMaxWidth()) { bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) } }
                                }
                            }
                            val found = hits.all.withIndex().filter { it.value.page == index }
                            if (found.isNotEmpty()) {
                                val light = Vita.colors.iris
                                Spacer(Modifier.matchParentSize().drawBehind {
                                    for ((at, hit) in found) for (area in hit.areas) drawRect(light, Offset(area.left * size.width, area.top * size.height), Size(area.width() * size.width, area.height() * size.height), alpha = if (at == find.index) 0.5f else 0.2f)
                                })
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

/** Goes to the [place] once the pages are laid out at this width, and follows the reader from there on. */
@Composable
private fun KeepPdfPlace(place: PdfPlace, pages: PdfPages, list: LazyListState, sideways: ScrollState, target: Int) {
    LaunchedEffect(place, pages, list, target) {
        val page = place.page.coerceIn(0, pages.count - 1)
        val part = place.part
        val tall = attemptOr(null) { pages.shape(page) }?.let { shape -> pdfWidth(shape, target).takeIf { it > 0 }?.let { it / shape } }
        fun fits() = list.layoutInfo.visibleItemsInfo.find { it.index == page }?.let { abs(it.size - (tall ?: return@let false)) <= 2f } == true
        try {
            // Even a cached page must wait until the new list is applied before forcing a measure.
            withFrameNanos { }
            list.scrollToItem(page, ((tall ?: 0f) * part).toInt())
            if (tall != null && part > 0f && !fits()) {
                // A page has another height until its own is known, and the place in it would be another one.
                list.scrollToItem(page)
                withTimeoutOrNull(1_000) { snapshotFlow { fits() }.first { it } }
                list.scrollToItem(page, (tall * part).toInt())
            }
        } catch (_: CancellationException) {
            // A finger was quicker, and then its place is the right one.
            currentCoroutineContext().ensureActive()
        }
        snapshotFlow { list.layoutInfo.visibleItemsInfo.find { it.index == list.firstVisibleItemIndex }?.let { it.index to list.firstVisibleItemScrollOffset / it.size.coerceAtLeast(1).toFloat() } }.collect { now ->
            if (now != null) { place.page = now.first; place.part = now.second.coerceIn(0f, 1f) }
        }
    }
    val zoomed = place.zoom > 1f
    LaunchedEffect(place, sideways, target, zoomed) {
        if (!zoomed) return@LaunchedEffect
        val across = place.across
        val most = snapshotFlow { sideways.maxValue }.first { it in 1 until Int.MAX_VALUE }
        try {
            sideways.scrollTo((across * most).toInt())
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
        }
        snapshotFlow { sideways.value / sideways.maxValue.coerceAtLeast(1).toFloat() }.collect { place.across = it }
    }
}

/** The hits of a search, page by page. */
@Stable
private class PdfHits {
    var all by mutableStateOf(emptyList<PdfHit>())
}

@Composable
private fun rememberPdfHits(find: PageFind, pages: PdfPages, list: LazyListState): PdfHits {
    val hits = remember(pages) { PdfHits() }
    val query = if (find.open) find.query.trim() else ""
    LaunchedEffect(hits, query) {
        hits.all = emptyList()
        find.total = null
        if (query.isEmpty()) return@LaunchedEffect
        delay(220)
        // A page that cannot be read has nothing to find, and the others are still looked through.
        val found = (0 until pages.count).flatMap { page -> attemptOr(emptyList()) { pages.find(page, query) } }
        hits.all = found
        find.found(found.size, found.indexOfFirst { it.page >= list.firstVisibleItemIndex }.coerceAtLeast(0), shown = true)
    }
    LaunchedEffect(hits, find.steps) {
        val hit = hits.all.getOrNull(find.index) ?: return@LaunchedEffect
        withFrameNanos { }
        list.scrollToItem(hit.page)
        val tall = list.layoutInfo.visibleItemsInfo.find { it.index == hit.page }?.size ?: return@LaunchedEffect
        // What leads up to it stays in sight.
        list.scrollToItem(hit.page, ((hit.areas.minOfOrNull { it.top } ?: 0f) * tall - list.layoutInfo.viewportSize.height / 3f).toInt())
    }
    return hits
}

private const val WidestPicture = 2_400

/** Android refuses to draw a picture of more than 100 MB, and a graphics chip one that is longer than its textures. A page that is longer is drawn in pieces. */
private const val TallestPicture = 4_096

/** Reject malformed dimensions before allocating tiles or asking Compose to lay out an enormous page.
 * A narrower page is cut into at most 64 strips. No Android bitmap can exceed 2400 × 4096 here. */
internal fun pdfWidth(shape: Float, target: Int): Int {
    if (!shape.isFinite() || shape <= 0f || WidestPicture / shape > TallestPicture * 64) return 0
    // Keep a valid page visible even if a zoom or a rotation would exceed the layout limits.
    return minOf(target, 8_190, (65_532 * shape).toInt()).takeIf { it >= shape } ?: 0
}

/** Whether the part of a page between two shares of its height is on the screen, or less than a screen away. */
private fun LazyListState.near(page: Int, from: Float, to: Float): Boolean {
    val info = layoutInfo
    val seen = info.visibleItemsInfo.find { it.index == page } ?: return false
    val room = info.viewportSize.height
    return seen.offset + seen.size * to > info.viewportStartOffset - room && seen.offset + seen.size * from < info.viewportEndOffset + room
}

/** The system draws one page at a time, so everything here waits its turn. */
private class PdfPages(private val descriptor: ParcelFileDescriptor, private val renderer: PdfRenderer) {
    private val turn = Mutex()
    private var closed = false
    val count = renderer.pageCount
    val shapes = HashMap<Int, Float>()

    suspend fun shape(index: Int): Float = shapes[index] ?: onPage(index) { page -> page.width / page.height.toFloat() }.also { shapes[index] = it }

    /** One [piece] of so many [pieces] from top to bottom, of a page that is so wide. */
    suspend fun draw(index: Int, width: Int, piece: Int, pieces: Int): Bitmap = onPage(index) { page ->
        val scale = width / page.width.toFloat()
        val tall = (page.height * scale).roundToInt().coerceAtLeast(pieces)
        val top = tall * piece / pieces
        Bitmap.createBitmap(width, tall * (piece + 1) / pieces - top, Bitmap.Config.ARGB_8888).also {
            it.eraseColor(android.graphics.Color.WHITE)
            page.render(it, null, Matrix().apply { setScale(scale, scale); postTranslate(0f, -top.toFloat()) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    }

    /** A page number or an address, where the reader touched one. */
    suspend fun linkAt(index: Int, x: Float, y: Float): Any? {
        if (Build.VERSION.SDK_INT < 35) return null
        return onPage(index) { page ->
            val px = x * page.width
            val py = y * page.height
            page.gotoLinks.firstOrNull { link -> link.bounds.any { it.contains(px, py) } }?.destination?.pageNumber
                ?: page.linkContents.firstOrNull { link -> link.bounds.any { it.contains(px, py) } }?.uri?.toString()
        }
    }

    /** Where these words stand on a page. Android looks for them from version 15 on. */
    suspend fun find(index: Int, words: String): List<PdfHit> {
        if (Build.VERSION.SDK_INT < 35) return emptyList()
        return onPage(index) { page ->
            val wide = page.width.toFloat()
            val tall = page.height.toFloat()
            page.searchText(words).map { match -> PdfHit(index, match.bounds.map { RectF(it.left / wide, it.top / tall, it.right / wide, it.bottom / tall) }) }
        }
    }

    private suspend fun <T> onPage(index: Int, block: (PdfRenderer.Page) -> T): T = withContext(Dispatchers.IO) {
        turn.withLock {
            if (closed) throw IOException("closed")
            renderer.openPage(index).use(block)
        }
    }

    /** A page being drawn finishes first. */
    suspend fun close() = turn.withLock {
        closed = true
        runCatching { renderer.close() }
        runCatching { descriptor.close() }
        Unit
    }

    companion object {
        fun open(file: File, password: String?): PdfPages {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                val renderer = if (Build.VERSION.SDK_INT >= 35 && password != null) PdfRenderer(descriptor, LoadParams.Builder().setPassword(password).build()) else PdfRenderer(descriptor)
                return PdfPages(descriptor, renderer)
            } catch (error: Throwable) {
                descriptor.close()
                throw error
            }
        }
    }
}

@Composable
fun PasswordPrompt(title: String, problem: String?, modifier: Modifier = Modifier, possible: Boolean = true, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Vita.type.title)
        if (!possible) return@Column Text(say(R.string.review_pdf_locked_old), Vita.type.body, color = Vita.colors.muted)
        TextBox(text, { text = it }, say(R.string.review_password), keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
        if (problem != null) Text(problem, Vita.type.small, color = Vita.colors.rose)
        Button(say(R.string.review_open_action), Modifier.fillMaxWidth(), enabled = text.isNotEmpty()) { onDone(text) }
    }
}
