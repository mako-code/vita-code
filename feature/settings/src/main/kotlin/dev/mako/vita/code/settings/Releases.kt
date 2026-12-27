package dev.mako.vita.code.settings

import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.await
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

private const val Repository = "pingdotgg/t3code"
private const val Page = "https://github.com/$Repository/releases"

/** The release line a version belongs to. A computer is only offered updates from its own. */
fun releaseChannel(version: String): String = Regex("""^[^-+]+-(nightly|preview)\.\d{8}\.\d+$""").find(version)?.groupValues?.get(1) ?: "stable"

private fun newest(tags: Sequence<String>, channel: String): String? = tags
    .mapNotNull { Regex("""^v(\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?)$""").find(it)?.groupValues?.get(1) }
    .firstOrNull { releaseChannel(it) == channel }

fun newestInFeed(feed: String, channel: String): String? =
    newest(Regex("""<id>tag:github\.com,2008:Repository/\d+/([^<]+)</id>""").findAll(feed).map { it.groupValues[1] }, channel)

/** Semantic version order: a pre-release comes before its release, and numbers compare as numbers. */
fun compareVersions(left: String, right: String): Int {
    fun core(version: String) = version.substringBefore('+').substringBefore('-').split('.').map { it.toLongOrNull() ?: 0 }
    fun pre(version: String) = version.substringBefore('+').substringAfter('-', "").split('.').filter { it.isNotEmpty() }
    val (a, b) = core(left) to core(right)
    for (index in 0 until maxOf(a.size, b.size)) {
        val order = (a.getOrNull(index) ?: 0).compareTo(b.getOrNull(index) ?: 0)
        if (order != 0) return order
    }
    val (p, q) = pre(left) to pre(right)
    if (p.isEmpty() || q.isEmpty()) return q.size.coerceAtMost(1) - p.size.coerceAtMost(1)
    for (index in 0 until maxOf(p.size, q.size)) {
        val one = p.getOrNull(index) ?: return -1
        val two = q.getOrNull(index) ?: return 1
        val (n, m) = one.toLongOrNull() to two.toLongOrNull()
        val order = when {
            n != null && m != null -> n.compareTo(m)
            n != null -> -1
            m != null -> 1
            else -> one.compareTo(two)
        }
        if (order != 0) return order
    }
    return 0
}

/** The newest version of T3 Code on [current]'s channel, or null when there is nothing newer. */
suspend fun findUpdate(http: OkHttpClient, current: String): String? = withContext(Dispatchers.IO) {
    val client = http.newBuilder().followRedirects(true).build()
    suspend fun read(url: String, accept: String): String = client.newCall(Request.Builder().url(url).header("Accept", accept).build()).await().use {
        if (!it.isSuccessful) throw IOException("GitHub answered with an error (${it.code})")
        it.body.string()
    }
    val channel = releaseChannel(current)
    // The public pages come first, because the API's anonymous quota is shared by everyone on a network.
    var found = if (channel == "stable") {
        newest(listOfNotNull(WireJson.parseToJsonElement(read("$Page/latest", "application/json")).obj()?.get("tag_name").str()).asSequence(), channel)
    } else {
        newestInFeed(read("$Page.atom", "application/atom+xml"), channel)
    }
    var page = 1
    while (found == null) {
        val releases = WireJson.parseToJsonElement(read("https://api.github.com/repos/$Repository/releases?per_page=100&page=$page", "application/vnd.github+json")).arr().orEmpty()
        found = newest(releases.asSequence().mapNotNull { it.obj() }.filter { it["draft"].bool() != true }.mapNotNull { it["tag_name"].str() }, channel)
        if (releases.size < 100) break
        page++
    }
    val version = found ?: throw IOException("No $channel release was found")
    version.takeIf { compareVersions(it, current) > 0 }
}
