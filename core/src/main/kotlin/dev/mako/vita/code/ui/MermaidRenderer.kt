package dev.mako.vita.code.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.ui.theme.VitaColors
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.tukaani.xz.LZMAInputStream

/**
 * Draws Mermaid diagrams with the library itself, in one web view that is never on screen. The page
 * and the library come from the app's assets, and every other request is refused, so a diagram can
 * neither load nor send anything. The web view goes away when it has had nothing to do for a while.
 */
internal object MermaidRenderer {
    private data class Key(val code: String, val dark: Boolean, val ground: Color, val ink: Color, val scale: Float)

    private val kept = Spare.Pictures.Diagrams.cache<Key, Drawing> { key, drawing ->
        2L * key.code.length + if (drawing is Drawing.Done) drawing.bitmap.allocationByteCount else 0
    }
    private val scope: CoroutineScope = MainScope()
    private val turn = Mutex()
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<Drawing>>()
    private val requests = AtomicInteger()
    private var page: WebView? = null
    private var ready = CompletableDeferred<Unit>()
    private var rest: Job? = null
    private var releaseAfterDraw = false

    init {
        Spare.add {
            scope.launch {
                rest?.cancel()
                if (waiting.isEmpty()) close() else releaseAfterDraw = true
            }
        }
    }

    private fun key(code: String, colors: VitaColors, scale: Float) = Key(code.trim(), colors.dark, colors.raised, colors.ink, scale)

    fun kept(code: String, colors: VitaColors, scale: Float): Drawing? = kept[key(code, colors, scale)]

    suspend fun draw(context: Context, code: String, colors: VitaColors, scale: Float): Drawing {
        kept(code, colors, scale)?.let { return it }
        return turn.withLock {
            kept(code, colors, scale) ?: withContext(Dispatchers.Main) { request(context.applicationContext, code.trim(), colors, scale) }.also { drawing ->
                // A renderer that did not answer may do so next time.
                if (drawing !is Drawing.Failed || drawing.message != Silent) kept.put(key(code, colors, scale), drawing)
            }
        }
    }

    private val Silent: String get() = say(R.string.core_text_the_renderer_didnt_answer)

    private suspend fun request(context: Context, code: String, colors: VitaColors, scale: Float): Drawing {
        rest?.cancel()
        val view = page ?: try {
            open(context).also { page = it }
        } catch (_: RuntimeException) {
            // The system's web view can be missing or in the middle of an update.
            return Drawing.Failed(Silent)
        }
        val id = requests.incrementAndGet()
        val answer = CompletableDeferred<Drawing>()
        waiting[id] = answer
        try {
            val drawing = withTimeoutOrNull(20_000) {
                ready.await()
                val longest = if (scale > 4) 3072 else 2048
                view.evaluateJavascript("request($id, ${JsonPrimitive(code)}, ${look(colors)}, $scale, $longest)", null)
                answer.await()
            }
            if (drawing == null) close()
            return drawing ?: Drawing.Failed(Silent)
        } finally {
            // Also when whoever asked has gone.
            waiting.remove(id)
            if (releaseAfterDraw) close() else rest = scope.launch {
                delay(45_000)
                close()
            }
        }
    }

    private fun close() {
        releaseAfterDraw = false
        page?.destroy()
        page = null
        ready = CompletableDeferred()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun open(context: Context): WebView = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setGeolocationEnabled(false)
        addJavascriptInterface(Host, "Host")
        val opened = ready
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val name = request.url.takeIf { it.host == Origin }?.lastPathSegment
                val type = when (name) {
                    "diagram.html" -> "text/html"
                    "mermaid.min.js" -> "text/javascript"
                    else -> return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                // WebView reads this stream off the UI thread. Keep only the decoder's
                // 2 MiB dictionary in memory, and leave the browser's script URL unchanged.
                val stream = if (name == "mermaid.min.js") {
                    LZMAInputStream(context.assets.open("markdown/$name.lzma").buffered(), 2304)
                } else context.assets.open("markdown/$name")
                return WebResourceResponse(type, "utf-8", stream)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun onPageFinished(view: WebView, url: String) {
                opened.complete(Unit)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                waiting.values.forEach { it.complete(Drawing.Failed(Silent)) }
                close()
                return true
            }
        }
        // It lays out like a page of this size, though nothing shows it.
        layout(0, 0, 1080, 1920)
        loadUrl("https://$Origin/diagram.html")
    }

    private const val Origin = "diagram.invalid"
    private const val LargestSide = 8192

    /** What the page calls. It runs on a thread of the web view. */
    @Keep
    private object Host {
        @Keep
        @JavascriptInterface
        fun done(id: Int, width: Double, height: Double, png: String) {
            val answer = waiting[id] ?: return
            val bytes = Base64.decode(png, Base64.DEFAULT)
            // The page was asked for a picture of a certain size. One that claims to be far larger is not unpacked.
            val claimed = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
            val picture = if (claimed.outWidth > LargestSide || claimed.outHeight > LargestSide) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            answer.complete(if (picture == null) Drawing.Failed(say(R.string.core_text_the_picture_couldnt_be_read)) else Drawing.Done(picture, width.toFloat(), height.toFloat()))
        }

        @Keep
        @JavascriptInterface
        fun failed(id: Int, message: String) {
            waiting[id]?.complete(Drawing.Failed(message.take(2_000).lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().take(200).trimEnd(':', '.') + "."))
        }
    }

    private fun Color.css() = "#%02x%02x%02x".format((red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

    private fun look(colors: VitaColors) = buildJsonObject {
        put("dark", colors.dark)
        put("ground", colors.raised.css())
        put("surface", colors.lifted.css())
        put("surfaceAlt", colors.line.css())
        put("ink", colors.ink.css())
        put("border", colors.faint.css())
        put("line", colors.muted.css())
        val series = listOf(colors.iris, colors.mint, colors.amber, colors.violet, colors.rose, colors.silver)
        put("series", JsonArray((series + series).map { JsonPrimitive(it.css()) }))
    }
}
