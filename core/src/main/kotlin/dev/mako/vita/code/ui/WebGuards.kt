package dev.mako.vita.code.ui

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.LocalRoute
import java.io.ByteArrayInputStream

/**
 * A web view that runs script, anywhere but in the preview of a computer's pages. [content] is there only while no
 * preview holds the way into a computer's localhost, which the page would share. [end] is called right before a
 * preview takes it, and destroys the web view at once.
 */
@Composable
fun OffTheLocalRoute(end: () -> Unit, content: @Composable () -> Unit) {
    val held by LocalRoute.held.collectAsStateWithLifecycle()
    val ending by rememberUpdatedState(end)
    DisposableEffect(Unit) {
        val watch = LocalRoute.watch { ending() }
        onDispose { watch.close() }
    }
    if (!held) content()
}

/**
 * The view for a window a page opens. Android names the address only by loading it, so this view takes the load,
 * hands the address of the page to [onAddress] and goes. It never loads anything: a page in it would run unseen,
 * with whatever the view of its opener can reach. [prepare] comes before anything else is done with the view.
 */
fun windowProbe(context: Context, prepare: (WebView) -> Unit = {}, onAddress: (Uri) -> Unit): WebView {
    // The view is never in a window, so its own queue would not run.
    val main = Handler(Looper.getMainLooper())
    val probe = WebView(context)
    prepare(probe)
    var gone = false
    fun end(address: Uri?) {
        if (gone) return
        gone = true
        address?.let(onAddress)
        probe.stopLoading()
        probe.destroy()
    }
    probe.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val address = request.url
            main.post { end(address) }
            return true
        }

        // A form that posts and a redirect are not asked about above.
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val address = request.url.takeIf { request.isForMainFrame }
            main.post { end(address) }
            return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
    }
    // A window opened without an address never asks for anything.
    main.postDelayed({ end(null) }, 10_000)
    return probe
}
