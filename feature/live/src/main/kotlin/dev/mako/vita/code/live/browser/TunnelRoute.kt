package dev.mako.vita.code.live.browser

import android.webkit.WebView
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LocalRoute
import dev.mako.vita.code.data.MediaHttp
import dev.mako.vita.code.live.R
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Points the phone's page view at one machine's localhost for as long as it is held. */
internal class TunnelRoute(private val connection: EnvironmentConnection, private val media: MediaHttp) : Closeable {
    private val troubles = ConcurrentHashMap<Int, TunnelTrouble>()
    @Volatile private var ticket: Pair<String, Long>? = null

    private val server = SocksServer(media.sockets, ::request, onTrouble = { port, trouble -> troubles[port] = trouble })

    /** Fetches pages of the machine the way the page view does, for downloads. */
    val http: OkHttpClient by lazy {
        media.streams.newBuilder().proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", server.port))).followRedirects(true).build()
    }

    /** What went wrong with the last connection to a port. */
    fun troubleAt(port: Int): TunnelTrouble? = troubles[port]

    fun forgetTroubles() = troubles.clear()

    private fun request(port: Int, renew: Boolean): Request? {
        if (connection.link.value != Link.Online) return null
        val now = System.currentTimeMillis()
        val known = ticket?.takeIf { !renew && now - it.second < TicketMs }?.first
        val pass = known ?: try {
            runBlocking { connection.mediaTicket() }.also { ticket = it to now }
        } catch (_: IOException) {
            return null
        }
        val url = connection.baseUrl.toHttpUrl().newBuilder().encodedPath("/api/preview/tunnel").query(null)
            .addQueryParameter("wsTicket", pass).addQueryParameter("port", port.toString()).build()
        return Request.Builder().url(url).build()
    }

    private var holds = false

    /** Returns once every new connection of a page view to localhost goes through here. */
    suspend fun engage() {
        // The route is one for all page views of the app. Every other page that runs script is gone before it opens.
        withContext(Dispatchers.Main.immediate) {
            if (!holds) {
                holds = true
                LocalRoute.hold()
            }
        }
        suspendCancellableCoroutine { continuation ->
            // Everything goes out directly except loopback, which is never allowed to mean this phone.
            val config = ProxyConfig.Builder().addProxyRule("socks5://127.0.0.1:${server.port}").addBypassRule("*").removeImplicitRules().build()
            ProxyController.getInstance().setProxyOverride(config, Runnable::run) { if (continuation.isActive) continuation.resume(Unit) }
        }
    }

    /** Called on the main thread. Nothing reaches the machine once the server is closed, so other pages may come back. */
    override fun close() {
        ProxyController.getInstance().clearProxyOverride(Runnable::run) {}
        server.close()
        if (holds) {
            holds = false
            LocalRoute.release()
        }
    }

    companion object {
        private const val TicketMs = 4 * 60_000L

        /** The sentence about what this phone lacks for showing a machine's pages, or null when it has everything. */
        fun missing(): Int? = when {
            WebView.getCurrentWebViewPackage() == null -> R.string.live_webview_off
            !WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) || !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) ->
                R.string.live_webview_old
            else -> null
        }
    }
}
