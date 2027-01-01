package dev.mako.vita.code.live.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.util.Base64
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.live.R
import dev.mako.vita.code.live.mimeTypeOf
import dev.mako.vita.code.ui.windowProbe
import dev.mako.vita.protocol.LiveWords
import dev.mako.vita.protocol.PreviewControl
import dev.mako.vita.protocol.await
import dev.mako.vita.protocol.downloadName
import dev.mako.vita.protocol.isLocalPage
import dev.mako.vita.protocol.loopbackAddress
import dev.mako.vita.protocol.portOf
import dev.mako.vita.code.live.picture
import dev.mako.vita.protocol.PageError
import dev.mako.vita.protocol.PickedElement
import dev.mako.vita.protocol.pickedElement
import dev.mako.vita.protocol.with
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okhttp3.Request

/** A file a page wants to hand over. */
internal class PageFile(val name: String, val mimeType: String, val size: Long, val source: String? = null, val fetch: suspend (OutputStream) -> Unit)

/** A page shown by this phone's own web view, which reaches the machine's localhost through a tunnel. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
internal class LocalPage(
    context: Context,
    private val profile: String,
    private val route: TunnelRoute,
    private val onPickFiles: (accept: String, many: Boolean, ValueCallback<Array<Uri>>) -> Unit,
    private val onFile: (PageFile) -> Unit,
    private val onScrolled: (down: Boolean) -> Unit,
) {
    class Failure(val url: String, val trouble: TunnelTrouble?, val message: String)

    /** A dialog of the page. It waits until [answer] is called. */
    class Ask(val dialog: PreviewControl.Dialog, val answer: (accept: Boolean, text: String, password: String) -> Unit)

    var url by mutableStateOf("")
        private set
    var canGoBack by mutableStateOf(false)
        private set
    var failure by mutableStateOf<Failure?>(null)
        private set
    var ask by mutableStateOf<Ask?>(null)
        private set
    var crashed by mutableStateOf(false)
        private set

    /** What the page now shown has said went wrong in it. */
    var errors by mutableStateOf<List<PageError>>(emptyList())
        private set

    /** Goes up with every page that is shown. */
    var loaded by mutableStateOf<String?>(null)
        private set
    var visit by mutableIntStateOf(0)
        private set

    /** What was said since the next page was asked for. A quick one speaks before its view says that it has begun. */
    private var early: List<PageError>? = null

    private var closed = false

    /** The view is destroyed. What still arrives for it then is too late, and nothing may be asked of it again. */
    private val gone: Boolean get() = crashed || closed

    /** How many files are being fetched. */
    var fetches by mutableIntStateOf(0)
        private set

    private var travelled = 0

    /** Files a page made itself and is about to pass over, by the word it has to say with them. */
    private val expected = HashMap<String, String>()

    val view: WebView = WebView(context).apply {
        // Each machine has cookies and storage of its own, although all their pages are called localhost.
        WebViewCompat.setProfile(this, profile)
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setSupportMultipleWindows(true)
        }
        webViewClient = Client()
        webChromeClient = Chrome()
        setDownloadListener { url, agent, disposition, type, length -> download(url, agent, disposition, type, length) }
        setOnScrollChangeListener { _, _, y, _, before ->
            val moved = y - before
            travelled = if (travelled * moved >= 0) travelled + moved else moved
            if (kotlin.math.abs(travelled) > 24 * resources.displayMetrics.density || y == 0) {
                onScrolled(travelled > 0 && y > 0)
                travelled = 0
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(this, Bridge, setOf("*")) { _, message, _, _, _ -> message.data?.let(::received) }
        }
    }

    /** After a crash this only keeps the address, for the page that takes over. */
    fun load(address: String) {
        if (closed) return
        val here = loopbackAddress(address) ?: return outside(Uri.parse(address))
        failure = null
        url = here
        if (crashed) return
        route.forgetTroubles()
        view.loadUrl(here)
    }

    fun back() {
        if (gone) return
        // The failure belongs to the page that is left. If the one before fails as well, it says so itself.
        failure = null
        route.forgetTroubles()
        view.goBack()
    }

    fun reload() {
        if (gone) return
        val failed = failure
        if (failed != null) load(failed.url) else view.reload()
    }

    /** Finds what lies at a place on the page, in shares of its size. Null where there is nothing, or no page any more. */
    fun pick(x: Float, y: Float, around: Int, onPicked: (PickedElement?) -> Unit) {
        if (gone) return onPicked(null)
        view.evaluateJavascript(pickScript(x, y, around)) { answer -> onPicked(pickedElement(scriptText(answer))) }
    }

    // A comparison keeps two frames. Cap each at 4 MiB even on large displays.
    fun comparisonFrame(): Bitmap? = if (gone) null else view.picture(1024)

    fun picture(): Bitmap? = if (gone) null else view.picture()

    fun resume() {
        if (!gone) view.onResume()
    }

    fun pause() {
        if (!gone) view.onPause()
    }

    fun close() {
        if (closed) return
        val before = crashed
        closed = true
        if (!before) release()
    }

    /** Called once, by whichever comes first: the crash or [close]. */
    private fun release() {
        canGoBack = false
        expected.clear()
        ask?.answer?.invoke(false, "", "")
        if (!crashed) view.stopLoading()
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    /** Only the machine's own pages are shown here. Any other page would reach its ports through the tunnel. */
    private fun outside(address: Uri) {
        runCatching { view.context.openLink(address.toString()) }
    }

    private fun moved(address: String?) {
        if (gone) return
        if (failure == null && !address.isNullOrEmpty() && address != "about:blank") url = address
        canGoBack = view.canGoBack()
    }

    private fun ask(type: String, message: String, default: String = "", answer: (Boolean, String, String) -> Unit) {
        if (gone) return answer(false, "", "")
        var answered = false
        // The dialog can still be tapped while it folds away.
        val waiting = Ask(PreviewControl.Dialog(type, message, default, UUID.randomUUID().toString())) { accept, text, password ->
            if (!answered) {
                answered = true
                ask = null
                answer(accept, text, password)
            }
        }
        ask = waiting
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (gone) return true
            val scheme = request.url.scheme?.lowercase()
            if (scheme == "http" || scheme == "https") {
                val address = request.url.toString()
                if (!request.isForMainFrame || isLocalPage(address)) return false
                // The address of every interface means the machine as well, under its own name.
                if (loopbackAddress(address) != null) view.post { if (!gone) load(address) } else outside(request.url)
                return true
            }
            if (scheme == "blob" || scheme == "data" || scheme == "about") return false
            if (scheme == "mailto" || scheme == "tel") {
                runCatching { view.context.openLink(request.url.toString()) }
            }
            return true
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            // These name every interface of whoever asks, which here would be this phone.
            val host = request.url.host
            if (host == "0.0.0.0" || host == "[::]" || host == "::") return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArray(0).inputStream())
            // What a form sends or a redirect leads to is not asked about above. It stays where it is and nothing is loaded.
            val scheme = request.url.scheme?.lowercase()
            if (!request.isForMainFrame || (scheme != "http" && scheme != "https") || isLocalPage(request.url.toString())) {
                if (request.isForMainFrame) view.post { early = emptyList() }
                return null
            }
            view.post { if (!gone) outside(request.url) }
            return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArray(0).inputStream())
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            errors = early.orEmpty()
            early = null
            loaded = null
            visit++
            moved(url)
        }
        override fun onPageFinished(view: WebView, url: String?) {
            if (gone) return
            moved(url)
            if (failure == null && !crashed && url == view.url) loaded = url
        }
        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = moved(url)

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (gone || !request.isForMainFrame) return
            val address = request.url.toString()
            // A link can lead to another port, so the failure is about the address that failed.
            url = address
            val local = SocksServer.isLoopbackName(request.url.host.orEmpty())
            failure = Failure(address, if (local) route.troubleAt(portOf(address) ?: 80) else null, error.description.toString())
        }

        /** The tunnel already proves which machine this is, and development servers sign for themselves. */
        @SuppressLint("WebViewClientOnReceivedSslError")
        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) =
            if (!gone && SocksServer.isLoopbackName(Uri.parse(error.url).host.orEmpty())) handler.proceed() else handler.cancel()

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) =
            ask("auth", view.context.getString(R.string.live_sign_in_to, host) + if (realm.isEmpty()) "" else "\n$realm") { accept, name, password ->
                if (accept) handler.proceed(name, password) else handler.cancel()
            }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (gone) return true
            crashed = true
            // Android wants a view without its renderer taken away and destroyed at once.
            release()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            if (!gone && message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                fun List<PageError>.more() = with(message.message().orEmpty(), message.sourceId(), message.lineNumber())
                errors = errors.more()
                early = early?.more()
            }
            return false
        }

        override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
            ask("alert", message) { _, _, _ -> result.confirm() }
            return true
        }

        override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
            ask("confirm", message) { accept, _, _ -> if (accept) result.confirm() else result.cancel() }
            return true
        }

        override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult): Boolean {
            ask("confirm", message.ifEmpty { view.context.getString(R.string.live_leave_page) }) { accept, _, _ -> if (accept) result.confirm() else result.cancel() }
            return true
        }

        override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult): Boolean {
            ask("prompt", message, defaultValue.orEmpty()) { accept, text, _ -> if (accept) result.confirm(text) else result.cancel() }
            return true
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            if (gone) return false
            val answer = ValueCallback<Array<Uri>> { files -> if (!gone) callback.onReceiveValue(files) }
            onPickFiles(params.acceptTypes.orEmpty().joinToString(","), params.mode == FileChooserParams.MODE_OPEN_MULTIPLE, answer)
            return true
        }

        /** A new window opens in place of the page, since there is only one. */
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (gone || !isUserGesture) return false
            (resultMsg.obj as WebView.WebViewTransport).webView = windowProbe(view.context, { WebViewCompat.setProfile(it, profile) }) { address ->
                if (!gone && (address.scheme == "http" || address.scheme == "https")) load(address.toString())
            }
            resultMsg.sendToTarget()
            return true
        }
    }

    // Downloads

    private fun download(address: String, agent: String?, disposition: String?, type: String?, length: Long) {
        if (gone) return
        when (address.substringBefore(':').lowercase()) {
            "http", "https" -> {
                val name = downloadName(address, disposition)
                val cookies = WebViewCompat.getProfile(view).cookieManager.getCookie(address)
                onFile(PageFile(name, mimeTypeOf(name, type), length, "$address#${disposition.orEmpty()}") { out ->
                    val request = Request.Builder().url(address)
                    if (agent != null) request.header("User-Agent", agent)
                    if (cookies != null) request.header("Cookie", cookies)
                    withContext(Dispatchers.Main.immediate) { fetches++ }
                    try {
                        route.http.newCall(request.build()).await().use { response ->
                            if (!response.isSuccessful) throw IOException(LiveWords.current.answeredError(response.code))
                            withContext(Dispatchers.IO) { response.body.byteStream().copyTo(out) }
                        }
                    } finally {
                        withContext(NonCancellable + Dispatchers.Main.immediate) { fetches-- }
                    }
                })
            }
            "data" -> offer(address, disposition.orEmpty())
            // Only the page itself can read these, so it is asked to pass the content over.
            "blob" -> {
                val word = UUID.randomUUID().toString()
                expected[word] = disposition.orEmpty()
                view.evaluateJavascript(
                    "fetch(${quote(address)}).then(r=>r.blob()).then(b=>{const f=new FileReader();f.onload=()=>$Bridge.postMessage('$word'+f.result);f.readAsDataURL(b)})", null,
                )
            }
        }
    }

    private fun quote(text: String) = kotlinx.serialization.json.JsonPrimitive(text).toString()

    private fun received(message: String) {
        val disposition = expected.remove(message.take(36)) ?: return
        offer(message.drop(36), disposition)
    }

    private fun offer(data: String, disposition: String) {
        val name = downloadName("", disposition)
        val head = data.substringBefore(',')
        val body = data.substringAfter(',', "")
        val type = head.removePrefix("data:").substringBefore(';').ifEmpty { "text/plain" }
        val bytes = runCatching { if (head.endsWith(";base64")) Base64.decode(body, Base64.DEFAULT) else Uri.decode(body).toByteArray() }.getOrNull() ?: return
        val ending = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
        val whole = if ('.' in name || ending == null) name else "$name.$ending"
        onFile(PageFile(whole, type, bytes.size.toLong(), disposition) { out -> withContext(Dispatchers.IO) { out.write(bytes) } })
    }

    private companion object {
        const val Bridge = "vitaFiles"
    }
}
