package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement

/** A web server that listens on a computer's own localhost. [threadId] is the chat whose terminal or agent has started it. */
data class LocalServer(
    val port: Int, val url: String, val process: String? = null, val threadId: String? = null, val terminalId: String? = null,
    /** Only a process attributed to a chat and reported on this exact port can be stopped. */
    val stopPid: Int? = null,
)

/** What a computer found listening. One port is said once, however many addresses it answers on. */
fun localServers(json: JsonElement?): List<LocalServer> = json.obj()?.get("servers").arr().orEmpty().mapNotNull { one ->
    val server = one.obj() ?: return@mapNotNull null
    val url = loopbackAddress(server["url"].str() ?: return@mapNotNull null) ?: return@mapNotNull null
    val terminal = server["terminal"].obj()
    val port = portOf(url) ?: return@mapNotNull null
    val thread = terminal?.get("threadId").str() ?: server["agent"].obj()?.get("threadId").str()
    val pid = server["pid"].long()?.takeIf { it in 1..Int.MAX_VALUE && !thread.isNullOrBlank() && server["port"].long() == port.toLong() }
    LocalServer(port, url, server["processName"].str()?.ifEmpty { null }, thread, terminal?.get("terminalId").str(), pid?.toInt())
}.distinctBy { it.port }

/** Those of [threadId] come first, since that is what somebody in that chat looks for. */
fun List<LocalServer>.nearest(threadId: String): List<LocalServer> = sortedWith(compareBy({ it.threadId != threadId }, { it.port }))

/**
 * The page to offer beside a terminal: the one its script names once something answers on that port, with the path
 * the script gives, or else whatever the terminal itself has started.
 */
fun List<LocalServer>.pageOf(threadId: String, terminalId: String, preview: String?): String? {
    val wanted = preview?.let(::loopbackAddress)
    if (wanted != null && any { it.port == portOf(wanted) }) return wanted
    return firstOrNull { it.threadId == threadId && it.terminalId == terminalId }?.url
}

/** What somebody typed to open a page of a computer: a whole address, or only its port. Null when it leads anywhere else. */
fun typedLocalPage(typed: String): String? {
    val text = typed.trim()
    val port = text.removePrefix(":").toIntOrNull()
    if (port != null) return if (port in 1..65535) loopbackAddress("http://localhost:$port") else null
    return loopbackAddress(webAddress(text) ?: return null)
}
