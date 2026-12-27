package dev.mako.vita.code.review.file

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.addressStrip
import dev.mako.vita.code.review.code.CodePage
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.protocol.webPdfAddress
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.OkHttpClient

/** A public document opened by tapping a link. No connection to the paired computer is involved. */
@Composable
fun WebPdfScreen(route: Route.WebPdf) = WebDocumentPage(route, webDocuments)

@Composable
internal fun WebDocumentPage(route: Route.WebPdf, client: OkHttpClient) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val page = remember(route) { webPdfAddress(route.url) }
    if (page == null) return CodePage("PDF", null, navigator::back) { Quiet(say(R.string.review_bad_path)) }
    val name = remember(page) {
        page.pathSegments.last().filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.takeLast(160)
    }
    CodePage(name, page.host, navigator::back, menu = {
        Menu(MenuHead(name, page.host), addressStrip(route.url, null, context, navigator))
    }) {
        key(route) { PdfPage(route.url, http = client, name = name, browses = true) }
    }
}

// This download must not inherit credentials, a paired computer's transport or its access to local
// services. A login or a redirect can be opened in the browser from the document menu.
private val webDocuments by lazy {
    OkHttpClient.Builder()
        .dns(PublicDocumentDns)
        .followRedirects(false)
        .callTimeout(2, TimeUnit.MINUTES)
        .build()
}

internal object PublicDocumentDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        Dns.SYSTEM.lookup(hostname).filter(::allowed).ifEmpty { throw UnknownHostException(hostname) }

    fun allowed(ip: InetAddress): Boolean {
        if (ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress ||
            ip.isSiteLocalAddress || ip.isMulticastAddress) return false
        val bytes = ip.address
        val first = bytes[0].toInt() and 255
        return if (bytes.size == 16) first and 0xfe != 0xfc
        else first in 1..223 && !(first == 100 && (bytes[1].toInt() and 255) in 64..127)
    }
}
