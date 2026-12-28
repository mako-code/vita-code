package dev.mako.vita.code.update

import dev.mako.vita.code.settings.UpdateProblem
import dev.mako.vita.code.settings.compareVersions
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.await
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

private const val Repository = "mako-code/vita-code"
private const val Page = "https://github.com/$Repository/releases"
private const val Api = "https://api.github.com/repos/$Repository/releases"
private const val ReleasesPerPage = 10
private const val MaxMetadata = 512L * 1024
internal const val MaxApk = 128L * 1024 * 1024
private val Tag = Regex("""v([0-9]{1,9}\.[0-9]{1,9}\.[0-9]{1,9})""")
private val Digest = Regex("sha256:[0-9a-f]{64}")

internal class Refused(val reason: UpdateProblem) : IOException()
internal class Missing : IOException()
internal class RateLimit(val until: Long) : IOException()

/** Release names are part of the update protocol. Never use a suffix supplied by a server. */
internal enum class Apk(val suffix: String) {
    Arm64("-arm64"), Arm32("-armeabi-v7a"), Universal("");

    fun file(version: String) = "Vita-Code-$version$suffix.apk"

    companion object {
        fun forAbi(abi: String?): Apk = when (abi) {
            "arm64-v8a" -> Arm64
            "armeabi-v7a" -> Arm32
            else -> Universal
        }
    }
}

internal data class Release(val version: String, val size: Long, val digest: String, val apk: Apk, val lines: List<String> = emptyList()) {
    val url get() = "$Page/download/v$version/${apk.file(version)}"
}

internal data class Found(val tag: String, val pageTag: String?, val listTag: String?, val release: Release?)

/** Keep a single snapshot, including the validators that belong to it. Never store the raw response. */
internal fun Found.snapshot(): String = buildJsonObject {
    put("tag", tag)
    put("pageTag", pageTag)
    put("listTag", listTag)
    if (release != null) put("release", buildJsonObject {
        put("size", release.size)
        put("digest", release.digest)
        put("suffix", release.apk.suffix)
        put("lines", release.lines.joinToString("\n"))
    })
}.toString()

internal fun readSnapshot(text: String): Found? {
    val data = try { WireJson.parseToJsonElement(text).obj() } catch (_: IllegalArgumentException) { null } ?: return null
    val tag = data["tag"].str()?.takeIf { Tag.matches("v$it") } ?: return null
    val release = data["release"].obj()?.let {
        val size = it["size"].long()?.takeIf { bytes -> bytes in 1..MaxApk } ?: return null
        val digest = it["digest"].str()?.takeIf(Digest::matches) ?: return null
        val lines = it["lines"].str()?.takeIf(String::isNotEmpty)?.lines().orEmpty()
        // Old snapshots only distinguished arm64 from universal, including after an upgrade.
        val apk = if ("suffix" in it) {
            val suffix = it["suffix"].str() ?: return null
            Apk.entries.firstOrNull { variant -> variant.suffix == suffix } ?: return null
        } else when (it["arm64"].bool()) {
            true -> Apk.Arm64
            false -> Apk.Universal
            null -> return null
        }
        Release(tag, size, digest, apk, lines)
    }
    return Found(tag, data["pageTag"].str(), data["listTag"].str(), release)
}

private fun JsonObject.version() = Tag.matchEntire(this["tag_name"].str().orEmpty())?.groupValues?.get(1)

private suspend fun JsonObject.asset(version: String, wanted: Apk, notesBudgetMs: Long): Release {
    if (version() != version || this["draft"].bool() != false || this["prerelease"].bool() != false) throw Refused(UpdateProblem.Asset)
    val assets = this["assets"].arr()?.mapNotNull { it.obj() } ?: throw Refused(UpdateProblem.Asset)
    // Keep supporting older releases that had only arm64 and universal. Never fall back
    // when an exact asset is present but its checksum, URL or uniqueness check fails.
    val apk = if (wanted == Apk.Arm32 && assets.none { it["name"].str() == wanted.file(version) }) Apk.Universal else wanted
    val file = assets.singleOrNull { it["name"].str() == apk.file(version) } ?: throw Refused(UpdateProblem.Asset)
    val digest = file["digest"].str()?.takeIf(Digest::matches) ?: throw Refused(UpdateProblem.Checksum)
    val size = file["size"].long()?.takeIf { it in 1..MaxApk } ?: throw Refused(UpdateProblem.Size)
    val release = Release(version, size, digest, apk)
    // The address is built here. Neither a name nor a URL in release data chooses where the client goes.
    if (file["browser_download_url"].str() != release.url) throw Refused(UpdateProblem.Source)
    return release.copy(lines = releaseNotes(this["body"].str().orEmpty(), notesBudgetMs))
}

private fun HttpUrl.trusted(asset: Boolean, initialHost: String) =
    isHttps && port == 443 && username.isEmpty() && password.isEmpty() &&
        (host == initialHost || asset && (host == "release-assets.githubusercontent.com" || host == "objects.githubusercontent.com"))

/** No cookies, credentials, or redirects inherited from a connection to a computer. */
internal class GitHub(http: OkHttpClient = OkHttpClient(), private val notesBudgetMs: Long = 250) {
    private val client = http.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(5, TimeUnit.MINUTES).readTimeout(25, TimeUnit.SECONDS).build()

    private suspend fun get(address: String, etag: String? = null, offset: Long? = null): Response {
        var url = address.toHttpUrl()
        val host = url.host
        repeat(5) {
            if (!url.trusted(offset != null, host)) throw Refused(UpdateProblem.Source)
            val request = Request.Builder().url(url).apply {
                if (offset == null) header("Accept", "application/json") else {
                    header("Accept-Encoding", "identity")
                    if (offset > 0) header("Range", "bytes=$offset-")
                }
                if (etag != null) header("If-None-Match", etag)
            }.build()
            val call = client.newCall(request)
            if (offset == null) call.timeout().timeout(30, TimeUnit.SECONDS)
            val response = call.await()
            if (response.code in listOf(200, 206, 304)) return response
            response.use {
                when {
                    it.isRedirect -> url = it.header("Location")?.let(url::resolve) ?: throw Refused(UpdateProblem.Source)
                    it.code == 404 -> throw Missing()
                    it.code == 403 || it.code == 429 -> {
                        val now = System.currentTimeMillis()
                        val reset = it.header("X-RateLimit-Reset")?.toLongOrNull()?.times(1000)
                            ?: (now + (it.header("Retry-After")?.toLongOrNull() ?: 3600) * 1000)
                        throw RateLimit(reset.coerceIn(now + 60_000, now + 86_400_000))
                    }
                    else -> throw IOException()
                }
            }
        }
        throw Refused(UpdateProblem.Source)
    }

    private fun Response.json(): JsonElement {
        if (code != 200 || body.source().request(MaxMetadata + 1)) throw Refused(UpdateProblem.Asset)
        return try {
            WireJson.parseToJsonElement(body.string())
        } catch (_: IllegalArgumentException) {
            throw Refused(UpdateProblem.Asset)
        }
    }

    private fun Response.validator() = header("ETag")?.takeIf { it.length <= 512 && it.all { c -> c in ' '..'~' } }

    /** Background checks can usually avoid GitHub's shared API quota altogether. */
    suspend fun find(
        installed: String,
        apk: Apk,
        previous: Found?,
        manual: Boolean = false,
        refused: (String) -> Boolean = { false },
    ): Found {
        val page = get("$Page/latest", previous?.pageTag).use { response ->
            if (response.code == 304) previous?.tag to previous?.pageTag
            else {
                val tag = try { response.json().obj()?.version() } catch (_: Refused) { null }
                tag to response.validator().takeIf { tag != null }
            }
        }
        val version = page.first
        // The public redirect can still point at yesterday's release just after publication.
        // Check the release list on demand and before withdrawing a previously verified offer.
        val current = version != null && compareVersions(version, installed) <= 0
        if (current && !manual && previous?.release == null) return Found(version, page.second, null, null)
        // A release can be published before the APKs. Never let that tag set a lower bound.
        // Reuse a validator only for the same list, ABI and still eligible selection.
        val old = previous?.takeIf {
            it.listTag != null && it.release?.apk == apk && (version == null || version == it.tag) &&
                compareVersions(it.tag, installed) > 0 && !refused(it.tag)
        }
        var invalid: Refused? = null
        var rejected: String? = null
        for (number in 1..5) {
            val response = get("$Api?per_page=$ReleasesPerPage&page=$number", old?.listTag.takeIf { number == 1 })
            val entries = response.use {
                if (it.code == 304) return old?.takeIf { number == 1 }?.copy(pageTag = page.second) ?: throw Refused(UpdateProblem.Asset)
                it.json().arr() ?: throw Refused(UpdateProblem.Asset)
            }
            val candidates = entries.mapNotNull { item ->
                val data = item.obj() ?: return@mapNotNull null
                val tag = data.version() ?: return@mapNotNull null
                if (compareVersions(tag, installed) <= 0 || data["draft"].bool() == true || data["prerelease"].bool() == true) null
                else tag to data
            }.sortedWith { a, b -> compareVersions(b.first, a.first) }
            for ((tag, data) in candidates) {
                if (refused(tag)) {
                    if (rejected == null) rejected = tag
                    continue
                }
                val update = try { data.asset(tag, apk, notesBudgetMs) } catch (e: Refused) {
                    if (invalid == null) invalid = e
                    continue
                }
                // Retry incomplete releases even if GitHub has not changed the public page.
                val exact = number == 1 && invalid == null && rejected == null && (version == null || version == tag)
                return Found(tag, page.second.takeIf { exact }, response.validator().takeIf { exact }, update)
            }
            if (entries.size < ReleasesPerPage) break
        }
        if (rejected != null) return Found(rejected, null, null, null)
        if (invalid != null) throw invalid
        if (version != null && !current) throw Refused(UpdateProblem.Asset)
        return Found(version ?: installed, page.second, null, null)
    }

    /** A cut connection leaves a prefix. A server ignoring Range sends a fresh copy, never a suffix. */
    suspend fun download(release: Release, file: File, progress: (Long) -> Unit) {
        val size = release.size
        if (size !in 1..MaxApk || file.length() > size) throw Refused(UpdateProblem.Size)
        if (file.length() == size) return
        var start = file.length()
        get(release.url, offset = start).use { response ->
            when (response.code) {
                200 -> start = 0
                206 -> if (response.header("Content-Range") != "bytes $start-${size - 1}/$size") throw Refused(UpdateProblem.Size)
                else -> throw Refused(UpdateProblem.Source)
            }
            val length = response.body.contentLength()
            if (length != -1L && length != size - start) throw Refused(UpdateProblem.Size)
            var copied = start
            val input = response.body.byteStream()
            java.io.FileOutputStream(file, start > 0).use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), size + 1 - copied).toInt())
                    if (read < 0) break
                    copied += read
                    if (copied > size) throw Refused(UpdateProblem.Size)
                    out.write(buffer, 0, read)
                    progress(copied)
                }
                if (copied != size) throw IOException()
            }
        }
    }
}
