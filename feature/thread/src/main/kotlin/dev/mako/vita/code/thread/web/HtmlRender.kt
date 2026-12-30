package dev.mako.vita.code.thread

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.PageTheme
import dev.mako.vita.code.ui.pageTheme
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Bitmap
import android.os.Message
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LocalRoute
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.ui.LocalMarkdown
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.windowProbe
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.HtmlRenderReference
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.htmlRenderFileName
import dev.mako.vita.protocol.htmlRenderFrameHeight
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val WebLink = Regex("^https?:", RegexOption.IGNORE_CASE)

/** Whether a page that began at [home] is now somewhere else. Where in itself it stands does not count. */
internal fun pageLeft(home: String, url: String): Boolean = url.substringBefore('#') != home.substringBefore('#')

/** A page the agent made. It is served without an origin, so it can run code but reach nothing of the machine's. */
internal class HtmlSession(private val host: ThreadHost, private val reference: HtmlRenderReference) : PageSession() {
    enum class Stage { Loading, Shown, Offline, Failed }

    var stage by mutableStateOf(Stage.Loading)
        private set
    override val title: String get() = reference.title
    var folded by mutableStateOf(false)
    var contentHeight by mutableStateOf<Int?>(null)
        private set
    private var renewed = false
    private var crashed = false
    private var openedIn: Any? = null
    var failedSession by mutableStateOf<Any?>(null)
        private set
    private var overflow = PageOverflow(x = false, y = false)
    private var full = false
    private var told: PageTheme? = null
    var onLink: (String) -> Unit = {}

    var theme: PageTheme? = null
        set(value) {
            field = value
            tell()
        }

    /** Gives an open page the colors the app has now. */
    private fun tell() {
        val now = theme ?: return
        if (stage != Stage.Shown || told == now) return
        told = now
        view?.evaluateJavascript("window.postMessage(${now.message}, \"*\")", null)
    }

    override fun wake(context: Context) {
        if (LocalRoute.held.value || view != null || stage == Stage.Failed || opening?.isActive == true) return
        stage = Stage.Loading
        opening = host.mediaParts.scope.launch { open(context, renew = renewed) }
    }

    override fun sleep() {
        opening?.cancel()
        view?.end()
        view = null
        if (stage == Stage.Shown) stage = Stage.Loading
    }

    override fun stop() {
        opening?.cancel()
        view?.endNow()
        view = null
        if (stage == Stage.Shown) stage = Stage.Loading
    }

    fun reload(context: Context) {
        renewed = false
        crashed = false
        failedSession = null
        stage = Stage.Loading
        sleep()
        wake(context)
    }

    override fun placed(full: Boolean) {
        this.full = full
        view?.let { configureViewport(it) }
    }

    private fun configureViewport(page: PageView) {
        page.settings.apply {
            setSupportZoom(full)
            builtInZoomControls = full
            displayZoomControls = false
        }
        page.scrolls = full || overflow.y
    }

    private suspend fun open(context: Context, renew: Boolean) {
        val session = host.connection.mediaSession.value
        openedIn = session
        val ref = attachmentRef(host.environmentId, reference.attachmentId, htmlRenderFileName(reference.title), "text/html")
        val url = try {
            host.graph.assets.url(ref, renew).url
        } catch (_: RpcException) {
            stage = Stage.Failed
            return
        } catch (_: IOException) {
            lost(session)
            return
        }
        if (LocalRoute.held.value) return
        val page = newPageView(context)
        if (page == null) {
            stage = Stage.Failed
            return
        }
        contentHeight = null
        overflow = PageOverflow(false, false)
        prepare(page, url)
        view = page
        told = theme
        page.loadUrl(url + theme?.fragment.orEmpty())
    }

    /** A socket can fail before the link label changes. Allow a manual retry in that case, and let a new connection recover the page by itself. */
    private fun lost(session: Any?) {
        failedSession = session
        stage = if (host.connection.link.value == Link.Online) Stage.Failed else Stage.Offline
    }

    /** The first failure may only mean that the address had run out, so it is signed again once. An [interrupted] transfer says nothing about the page. */
    private fun failed(context: Context, interrupted: Boolean) {
        view?.end()
        view = null
        if (renewed) {
            if (interrupted) lost(openedIn) else stage = Stage.Failed
        } else if (!attached) {
            // It begins again when it is next seen.
            stage = Stage.Loading
        } else {
            renewed = true
            stage = Stage.Loading
            opening = host.mediaParts.scope.launch { open(context, renew = true) }
        }
    }

    @SuppressLint("RequiresFeature")
    private fun prepare(page: PageView, url: String) {
        val address = url.substringBefore('#')
        page.settings.setSupportMultipleWindows(true)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) WebViewCompat.addDocumentStartJavaScript(page, FlushScript, setOf("*"))
        configureViewport(page)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            // The page has no origin to name here. What it can say is only which picture was tapped and how large it is.
            WebViewCompat.addWebMessageListener(page, PageBridge, setOf("*")) { _, message, _, mainFrame, _ ->
                if (mainFrame && view === page) hear(message.data)
            }
        }
        page.webViewClient = object : WebViewClient() {
            private var shown = false
            private val initialTheme = theme

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame && pageLeft(address, request.url.toString())

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                // A form that posts is never asked about above. A page that got away that way does not stay in this frame.
                if (this@HtmlSession.view !== page) return
                if (!pageLeft(address, url)) {
                    shown = false
                    return
                }
                page.end()
                this@HtmlSession.view = null
                stage = Stage.Failed
            }

            // A slow image can delay onPageFinished long after the report is usable.
            override fun onPageCommitVisible(view: WebView, url: String) = show(url)

            override fun onPageFinished(view: WebView, url: String) {
                if (this@HtmlSession.view !== page || pageLeft(address, url)) return
                // The first visible frame can precede the page's message listener.
                if (shown && theme != initialTheme) {
                    told = null
                    tell()
                }
                show(url)
            }

            private fun show(url: String) {
                if (shown || this@HtmlSession.view !== page || pageLeft(address, url)) return
                shown = true
                if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) page.evaluateJavascript(PageScripts, null)
                stage = Stage.Shown
                tell()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && this@HtmlSession.view === page) failed(page.context.applicationContext, interrupted = true)
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame && this@HtmlSession.view === page) failed(page.context.applicationContext, interrupted = false)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                page.end(rendererGone = true)
                if (this@HtmlSession.view !== page) return true
                this@HtmlSession.view = null
                if (crashed) {
                    stage = Stage.Failed
                } else {
                    crashed = true
                    stage = Stage.Loading
                    if (attached) wake(host.graph.context)
                }
                return true
            }
        }
        page.setDownloadListener { file, _, disposition, type, _ ->
            // A page can start this without a tap, so it only ever offers the file.
            if (view === page && attached && (WebLink.containsMatchIn(file) || file.startsWith("data:", ignoreCase = true))) {
                val name = URLUtil.guessFileName(file, disposition, type)
                host.openMediaMenu(MediaTarget(name, type.orEmpty().ifEmpty { "application/octet-stream" }, url = file, disposition = disposition))
            }
        }
        page.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, dialog: Boolean, gesture: Boolean, result: Message): Boolean {
                if (!gesture) return false
                (result.obj as WebView.WebViewTransport).webView = windowProbe(view.context) { address ->
                    val target = address.toString()
                    if (WebLink.containsMatchIn(target)) onLink(target)
                }
                result.sendToTarget()
                return true
            }
        }
    }

    private fun hear(data: String?) {
        val message = parseJson(data ?: return)
        readOverflow(message)?.let {
            // The full-screen viewport must never resize a row in the conversation.
            if (!full) {
                contentHeight = it.height
                overflow = it
            }
            view?.scrolls = full || it.y
            return
        }
        val pictures = readImages(message) ?: return
        if (attached) host.openGallery(pictures.images.map { GalleryImage(it.name, url = it.src) }, pictures.index, null)
    }
}

/** The toolbar owns the two gestures. The page below keeps its own links and controls. */
@Composable
internal fun PreviewHeader(title: String, folded: Boolean, ready: Boolean, toggle: () -> Unit, expand: () -> Unit, at: Long? = null) {
    val colors = Vita.colors
    val angle by animateFloatAsState(if (folded) -90f else 0f, Springs.spatial(), label = "preview")
    BoxWithConstraints(Modifier.fillMaxWidth().background(colors.raised)) {
        val labelFits = maxWidth >= 310.dp * LocalDensity.current.fontScale
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).touchRow(label = say(if (folded) R.string.thread_show_details else R.string.thread_hide_details)) { toggle() }
                    .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, Vita.type.label, maxLines = 2)
                    if (at != null) ChatTime(at, Modifier.align(Alignment.CenterVertically), clockOnly = true)
                }
                Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = angle }, 16.dp, colors.muted)
            }
            if (ready) Box(
                Modifier.semantics { if (!labelFits) contentDescription = say(R.string.thread_full_screen) }
                    .touchRow(label = say(R.string.thread_open_3, title)) { expand() }
                    .heightIn(min = 48.dp).padding(start = 4.dp, end = 10.dp), contentAlignment = Alignment.Center,
            ) {
                Row(Modifier.background(colors.lifted, CircleShape).padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(MediaIcons.Expand, Modifier, 16.dp, colors.ink)
                    if (labelFits) Text(say(R.string.thread_full_screen), Vita.type.small, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun HtmlRender(host: ThreadHost, reference: HtmlRenderReference, modifier: Modifier, at: Long? = null) {
    val parts = host.mediaParts
    val session = remember(host, reference.attachmentId) { parts.shelf.of("page:${reference.attachmentId}") { HtmlSession(host, reference) } }
    val colors = Vita.colors
    val theme = remember(colors) { pageTheme(colors) }
    val open by rememberUpdatedState(rememberPageLinks(host))
    SideEffect {
        session.theme = theme
        session.onLink = { open(it) }
    }
    val inFull = parts.page === session
    val folded = session.folded
    Column(modifier.fillMaxWidth().clip(Shapes.image).border(1.dp, colors.line, Shapes.image)) {
        PreviewHeader(session.title, folded, session.stage == HtmlSession.Stage.Shown && !inFull,
            toggle = { session.folded = !session.folded }, expand = { parts.page = session }, at = at)
        AnimatedVisibility(!folded, enter = expandVertically(Springs.settle(), expandFrom = Alignment.Top),
            exit = shrinkVertically(Springs.settle(), shrinkTowards = Alignment.Top)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val requested = htmlRenderFrameHeight(reference, maxWidth.value.toDouble(), session.contentHeight?.toDouble()).dp
                val limit = (LocalConfiguration.current.screenHeightDp.dp * 0.56f).coerceIn(180.dp, 520.dp)
                val height = if (session.stage == HtmlSession.Stage.Failed || session.stage == HtmlSession.Stage.Offline)
                    minOf(requested, 104.dp) else minOf(requested, limit)
                // A short page may have less room than the message that takes its place.
                val note = inFull || session.stage == HtmlSession.Stage.Failed || session.stage == HtmlSession.Stage.Offline
                val space = if (note) Modifier.heightIn(min = height) else Modifier.height(height)
                Box(Modifier.fillMaxWidth().then(space), contentAlignment = Alignment.Center, propagateMinConstraints = note) {
                    if (inFull) PageNote(say(R.string.thread_open_full_screen))
                    else HtmlContent(host, session)
                }
            }
        }
    }
}

/** A page can lose its renderer or its connection while it is already full screen. */
@Composable
internal fun HtmlContent(host: ThreadHost, session: HtmlSession) {
    val context = LocalContext.current
    // The inline row can scroll out of composition while the page is full screen.
    // The visible copy owns recovery after a disconnect or a local preview.
    val held by LocalRoute.held.collectAsStateWithLifecycle()
    val failed = session.failedSession
    LaunchedEffect(session, failed, session.stage == HtmlSession.Stage.Failed, session.view == null, held) {
        if (held) return@LaunchedEffect
        if (failed == null) session.wake(context)
        else {
            host.connection.mediaSession.first { it !== failed }
            if (session.failedSession === failed) session.reload(context)
        }
    }
    when (session.stage) {
        HtmlSession.Stage.Failed -> PageNote(say(R.string.thread_page_unavailable_tap_to_load_it), Modifier.touchRow(label = say(R.string.thread_load_again), inset = 0.dp) { session.reload(context) })
        HtmlSession.Stage.Offline -> PageNote(say(R.string.thread_this_page_loads_once_is_connected, host.machine))
        else -> {
            PageSlot(session, host.mediaParts.shelf, Modifier.fillMaxSize().semantics { contentDescription = session.title })
            if (session.stage == HtmlSession.Stage.Loading) PageNote(say(R.string.thread_loading_page))
        }
    }
}

@Composable
internal fun PageNote(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Text(text, Vita.type.small.copy(textAlign = TextAlign.Center), color = Vita.colors.muted)
    }
}

/** Follows a web link: into this app when the conversation knows it, and into the browser otherwise. */
@Composable
internal fun rememberPageLinks(host: ThreadHost): (String) -> Unit {
    val markdown = LocalMarkdown.current
    val context = LocalContext.current
    return remember(host, markdown, context) { { url -> if (!markdown.onLink(url) && !context.browse(url)) host.mediaParts.navigator.toast(say(R.string.thread_no_app_on_this_phone_opens)) } }
}

internal fun Context.browse(url: String): Boolean = try {
    openLink(url)
    true
} catch (_: ActivityNotFoundException) {
    false
}
