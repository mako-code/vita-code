package dev.mako.vita.protocol

import java.net.URI
import java.net.URLDecoder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
data class PreviewNav(
    val _tag: String = "Idle",
    val url: String = "",
    val title: String = "",
    val code: Int = 0,
    val description: String = "",
)

@Serializable
data class PreviewViewport(val _tag: String = "fill", val width: Int? = null, val height: Int? = null, val presetId: String? = null)

@Serializable
data class PreviewReveal(val id: String, val force: Boolean = false)

/** One browser tab of a thread. Only tabs the server itself runs can be streamed. */
@Serializable
data class PreviewTab(
    val threadId: String,
    val tabId: String,
    val navStatus: PreviewNav = PreviewNav(),
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val viewport: PreviewViewport? = null,
    val colorScheme: String? = null,
    val zoomFactor: Double? = null,
    val runtime: String? = null,
    val reveal: Boolean? = null,
    val revealRequest: PreviewReveal? = null,
    val updatedAt: String = "",
) {
    val url: String get() = if (navStatus._tag == "Idle") "" else navStatus.url
    val title: String get() = when {
        navStatus._tag == "Idle" -> LiveWords.current.newTab()
        navStatus.title.isNotBlank() -> navStatus.title
        else -> hostOf(navStatus.url).ifEmpty { navStatus.url }
    }
}

/** The tabs of one thread, put together from a list and the events around it. */
class PreviewTabs(private val threadId: String) {
    data class State(val tabs: List<PreviewTab> = emptyList(), val loaded: Boolean = false) {
        val latest: PreviewTab? get() = tabs.maxByOrNull { it.updatedAt }
    }

    private var epoch: String? = null
    private var revision = 0L
    private var listed = false
    private var sessions = listOf<PreviewTab>()

    /** Events a list may not know about yet, because it can arrive after them. */
    private val recent = ArrayDeque<JsonObject>()

    val state: State get() = State(sessions.filter { it.runtime == "server" }, listed)

    fun list(result: JsonObject) {
        val from = result["serverEpoch"].str()
        val at = result["revision"].long() ?: 0
        if (listed && from == epoch && at < revision && recent.isEmpty()) return
        epoch = from
        revision = at
        listed = true
        sessions = result["sessions"].arr().orEmpty().mapNotNull { decode(it.obj()) }
        recent.removeAll { it["serverEpoch"].str() != from || (it["revision"].long() ?: 0) <= at }
        recent.forEach(::apply)
    }

    /** Returns true when the server restarted, so only a new list can be trusted. */
    fun event(event: JsonObject): Boolean {
        if (event["threadId"].str() != threadId) return false
        recent.addLast(event)
        if (recent.size > 200) recent.removeFirst()
        if (epoch != null && event["serverEpoch"].str() != epoch) return true
        apply(event)
        return false
    }

    private fun apply(event: JsonObject) {
        val at = event["revision"].long() ?: return
        if (at <= revision) return
        val tabId = event["tabId"].str()
        val index = sessions.indexOfFirst { it.tabId == tabId }
        when (event["type"].str()) {
            "closed" -> sessions = sessions.filter { it.tabId != tabId }
            "failed" -> if (index >= 0) {
                val now = sessions[index]
                sessions = sessions.toMutableList().also {
                    it[index] = now.copy(
                        navStatus = PreviewNav(
                            "LoadFailed", event["url"].str().orEmpty(), event["title"].str().orEmpty(),
                            event["code"].long()?.toInt() ?: 0, event["description"].str().orEmpty(),
                        ),
                        canGoBack = event["canGoBack"].bool() ?: now.canGoBack,
                        canGoForward = event["canGoForward"].bool() ?: now.canGoForward,
                        updatedAt = event["createdAt"].str() ?: now.updatedAt,
                    )
                }
            }
            else -> {
                val next = decode(event["snapshot"].obj())
                if (next != null) sessions = if (index < 0) sessions + next else sessions.toMutableList().also { it[index] = next }
            }
        }
        epoch = event["serverEpoch"].str()
        revision = at
    }

    private fun decode(json: JsonObject?): PreviewTab? =
        json?.let { runCatching { WireJson.decodeFromJsonElement(PreviewTab.serializer(), it) }.getOrNull() }
}

/** The zoom steps a tab can have. */
val PreviewZoomLevels = listOf(0.25, 0.33, 0.5, 0.67, 0.75, 0.8, 0.9, 1.0, 1.1, 1.25, 1.5, 1.75, 2.0, 2.5, 3.0, 4.0, 5.0)

fun previewZoom(current: Double?, step: Int): Double {
    val at = PreviewZoomLevels.indexOf(current ?: 1.0).let { if (it < 0) 7 else it }
    return PreviewZoomLevels[(at + step).coerceIn(PreviewZoomLevels.indices)]
}

private val loopbackPrefix = Regex("^(?:localhost|127\\.0\\.0\\.1|0\\.0\\.0\\.0|\\[::1?])(?::|/|$)", RegexOption.IGNORE_CASE)
private val protocolPrefix = Regex("^([A-Za-z][A-Za-z\\d+.-]*):")
private val bareHostPort = Regex("^[^/?#:@]+:\\d+(?:[/?#]|$)")
private val schemeWithAuthority = Regex("^(?:[a-z][a-z\\d+.-]*://|https?:/)", RegexOption.IGNORE_CASE)
private val otherSchemes = setOf(
    "about", "blob", "chrome", "data", "file", "ftp", "javascript", "mailto", "sms", "ssh", "tel", "view-source", "ws", "wss",
)

/** What the address bar opens for what was typed, or null when it is not a web address. */
fun webAddress(typed: String): String? {
    val text = typed.trim()
    if (text.isEmpty()) return null
    val protocol = protocolPrefix.find(text)?.groupValues?.get(1)?.lowercase()
    if (protocol in otherSchemes) return null
    val hasScheme = schemeWithAuthority.containsMatchIn(text) || ((protocol == "http" || protocol == "https") && !bareHostPort.containsMatchIn(text))
    val whole = if (hasScheme) text else (if (loopbackPrefix.containsMatchIn(text)) "http://" else "https://") + text
    return whole.toHttpUrlOrNull()?.toString()
}

private val loopbackV4 = Regex("^127(?:\\.(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}$")

/** The names the tunnel carries to the machine. */
private fun HttpUrl.isTunnelled() = host == "localhost" || host.endsWith(".localhost") || host == "::1" || loopbackV4.matches(host)

private fun HttpUrl.isUnspecified() = host == "0.0.0.0" || host == "::"

private fun HttpUrl.isLoopback() = isTunnelled() || isUnspecified()

/** [url] as this phone opens it when it points at the machine's own localhost, else null. */
fun loopbackAddress(url: String): String? {
    val parsed = url.toHttpUrlOrNull()?.takeIf { it.isLoopback() } ?: return null
    // The unspecified address would name this phone's own interfaces.
    return (if (parsed.isUnspecified()) parsed.newBuilder().host("localhost").build() else parsed).toString()
}

/** The address a local preview loads. Only a page of the machine itself, since the preview has a way into its localhost. */
fun localPreviewAddress(url: String): String? = loopbackAddress(url)

/**
 * Whether [url] may be the page in the view that reaches the machine's localhost. A page from anywhere
 * else would reach every port there through the tunnel, so it belongs in the phone's browser.
 */
fun isLocalPage(url: String): Boolean = url.toHttpUrlOrNull()?.isTunnelled() == true

fun hostOf(url: String): String = url.toHttpUrlOrNull()?.let {
    val name = if (':' in it.host) "[${it.host}]" else it.host
    if (it.port == HttpUrl.defaultPort(it.scheme)) name else "$name:${it.port}"
}.orEmpty()

fun portOf(url: String): Int? = url.toHttpUrlOrNull()?.port

/** A PDF of this environment shown in a tab, as a link the phone can fetch itself. */
fun previewPdf(url: String, baseUrl: String): String? {
    val page = url.toHttpUrlOrNull() ?: return null
    val base = baseUrl.toHttpUrlOrNull() ?: return null
    if (!page.encodedPath.startsWith("/api/assets/") || !page.encodedPath.endsWith(".pdf", ignoreCase = true)) return null
    // Any site can serve a page at this path. Only this environment's own files are opened here.
    val same = page.scheme == base.scheme && page.host == base.host && page.port == base.port
    if (!same && !page.isLoopback()) return null
    return base.newBuilder().encodedPath(page.encodedPath).encodedQuery(page.encodedQuery).fragment(null).build().toString()
}

/** Whether the machine lets this phone reach its localhost. */
fun allowsPreviewTunnel(config: ServerConfig?): Boolean {
    if (config == null) return false
    val policy = config.policy?.limits?.get("previewTunnel").bool()
    return config.settings["enablePreviewTunnel"].bool() != false && policy != false
}

private const val LongestName = 120
private val safeEnding = Regex("\\.[A-Za-z0-9]{1,16}$")

/** At most [most] characters, without half of one that takes two. */
private fun String.cutTo(most: Int): String = if (length <= most) this else take(if (this[most - 1].isHighSurrogate() && this[most].isLowSurrogate()) most - 1 else most)

/** A long name is cut before its ending, which says what opens the file. */
private fun shortName(name: String): String {
    if (name.length <= LongestName) return name
    val ending = safeEnding.find(name)?.value.orEmpty()
    return name.removeSuffix(ending).cutTo(LongestName - ending.length).trimEnd(' ', '.').ifEmpty { "download" } + ending
}

/** The name a download is saved under. */
fun downloadName(url: String, disposition: String?): String {
    val header = disposition.orEmpty()
    val encoded = Regex("filename\\*\\s*=\\s*[^']*'[^']*'([^;]+)", RegexOption.IGNORE_CASE).find(header)?.groupValues?.get(1)
    val plain = Regex("filename\\s*=\\s*(?:\"([^\"]*)\"|([^;]+))", RegexOption.IGNORE_CASE).find(header)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }
    val fromHeader = encoded?.let { runCatching { URLDecoder.decode(it.trim().replace("+", "%2B"), "UTF-8") }.getOrNull() } ?: plain?.trim()
    val path = runCatching { URI(url).path }.getOrNull()?.trimEnd('/')?.substringAfterLast('/')
    val name = (fromHeader ?: path).orEmpty().replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().trim('.')
    return shortName(name.ifEmpty { "download" })
}
