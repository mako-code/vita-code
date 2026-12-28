package dev.mako.vita.code.update

import dev.mako.vita.code.settings.UpdateProblem
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.BufferedSink
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only this test client rewrites the final network hop. Production still has to approve each real URL first. */
class GitHubTest {
    private val server = MockWebServer().apply { start() }
    private val urls = mutableListOf<String>()
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        urls += request.url.toString()
        chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
    }.build()
    private val github = GitHub(http, notesBudgetMs = Long.MAX_VALUE)
    private val folder = Files.createTempDirectory("updates").toFile()
    private val file = File(folder, "partial")
    private val body = "abcdef"
    private val hash = "sha256:" + body.encodeUtf8().sha256().hex()
    private val release = Release("1.2.3", body.length.toLong(), hash, Apk.Arm64)
    private val current = """{"tag_name":"v1.2.3"}"""
    private val notes = """[Notes](https://example.org) <script>alert(1)</script> ![a](https://example.org/image)"""
    private val asset = """{"name":"Vita-Code-1.2.3-arm64.apk","browser_download_url":"${release.url}","size":6,"digest":"$hash"}"""
    private fun api(assets: String = "$asset,${asset.replace("-arm64", "")}") =
        """[{"tag_name":"v1.2.3","draft":false,"prerelease":false,"name":"../../other","body":"$notes","assets":[$assets]}]"""
    private fun reply(text: String, etag: String = "value") = server.enqueue(MockResponse.Builder().body(text).addHeader("ETag", etag).build())
    private fun redirect(to: String) = server.enqueue(MockResponse.Builder().code(302).addHeader("Location", to).build())
    private fun rejected(reason: UpdateProblem, action: suspend () -> Unit) {
        assertEquals(reason, assertThrows(Refused::class.java) { runBlocking { action() } }.reason)
    }

    @After fun close() {
        server.close()
        folder.deleteRecursively()
    }

    @Test fun currentUsesOnlyThePublicPage() = runBlocking {
        reply(current)
        assertEquals(null, github.find("1.10.0", Apk.Arm64, null).release)
        assertEquals(listOf("https://github.com/mako-code/vita-code/releases/latest"), urls)
    }

    @Test fun anExpiredNotesBudgetKeepsTheVerifiedUpdateWithoutCachingRawMarkdown() = runBlocking {
        reply(current)
        reply(api())
        val found = GitHub(http, notesBudgetMs = 0).find("1.0.0", Apk.Arm64, null)
        assertEquals(release, found.release)
        assertEquals(found, readSnapshot(found.snapshot()))
        assertFalse(found.snapshot().contains("example.org"))
    }

    @Test fun selectsTheExactAssetAndUsesSeparateValidators() = runBlocking {
        reply(current, "page")
        reply(api(), "api")
        val found = github.find("1.0.0", Apk.Arm64, null)
        assertEquals(release.copy(lines = listOf("Notes alert(1)", "a")), found.release)
        assertEquals(found, readSnapshot(found.snapshot()))
        assertEquals("https://api.github.com/repos/mako-code/vita-code/releases?per_page=10&page=1", urls[1])
        assertEquals(2, server.requestCount)
        server.takeRequest()
        server.takeRequest()
        repeat(2) { server.enqueue(MockResponse(code = 304)) }
        assertEquals(found, github.find("1.0.0", Apk.Arm64, found))
        assertEquals("page", server.takeRequest().headers["If-None-Match"])
        assertEquals("api", server.takeRequest().headers["If-None-Match"])
        reply(current)
        reply(api())
        assertEquals("https://github.com/mako-code/vita-code/releases/download/v1.2.3/Vita-Code-1.2.3.apk", github.find("1.0.0", Apk.Universal, null).release!!.url)
    }

    @Test fun armPhonesUseTheMatchingSplitAndOlderListingsStillWork() = runBlocking {
        assertEquals(Apk.Arm64, Apk.forAbi("arm64-v8a"))
        assertEquals(Apk.Arm32, Apk.forAbi("armeabi-v7a"))
        assertEquals(Apk.Universal, Apk.forAbi("x86_64"))
        assertEquals(Apk.Universal, Apk.forAbi(null))
        val small = asset.replace("-arm64", "-armeabi-v7a")
        val universal = asset.replace("-arm64", "")
        reply(current)
        reply(api("$universal,$asset,$small"))
        val found = github.find("1.0.0", Apk.Arm32, null)
        assertEquals("https://github.com/mako-code/vita-code/releases/download/v1.2.3/Vita-Code-1.2.3-armeabi-v7a.apk", found.release!!.url)
        assertEquals(found, readSnapshot(found.snapshot()))
        assertEquals(null, readSnapshot(found.snapshot().replace("-armeabi-v7a", "../../unexpected")))
        reply(current)
        reply(api())
        assertEquals(Apk.Universal, github.find("1.0.0", Apk.Arm32, null).release!!.apk)
        reply(current)
        reply(api("$universal,$small,$small"))
        rejected(UpdateProblem.Asset) { github.find("1.0.0", Apk.Arm32, null) }
        reply(current)
        reply(api("$universal,${small.replace(hash, "invalid")}"))
        rejected(UpdateProblem.Checksum) { github.find("1.0.0", Apk.Arm32, null) }
    }

    @Test fun pageWithoutATagFallsBackToTheApi() = runBlocking {
        reply("<html>latest</html>")
        reply(api(), "fallback")
        val found = github.find("1.0.0", Apk.Arm64, null)
        assertEquals("1.2.3", found.release!!.version)
        assertEquals("https://api.github.com/repos/mako-code/vita-code/releases?per_page=10&page=1", urls.last())
        repeat(2) { server.takeRequest() }
        reply("<html>latest</html>")
        server.enqueue(MockResponse(code = 304))
        assertEquals(found, github.find("1.0.0", Apk.Arm64, found))
        assertEquals(null, server.takeRequest().headers["If-None-Match"])
        assertEquals("fallback", server.takeRequest().headers["If-None-Match"])
        reply(current)
        reply(api())
        github.find("1.0.0", Apk.Arm64, found)
        server.takeRequest()
        assertEquals("fallback", server.takeRequest().headers["If-None-Match"])
    }

    @Test fun aPageOfIncompleteReleasesDoesNotHideTheNextUsableOne() = runBlocking {
        reply(current.replace("1.2.3", "999999999.0.0"))
        reply((4..13).joinToString(",", "[", "]") { api("").drop(1).dropLast(1).replace("1.2.3", "1.2.$it") })
        reply(api())
        val result = github.find("1.0.0", Apk.Arm64, null)
        assertEquals("1.2.3", result.release?.version)
        assertEquals("https://api.github.com/repos/mako-code/vita-code/releases?per_page=10&page=2", urls.last())
        assertEquals(null, result.pageTag)
        assertEquals(null, result.listTag)
    }

    @Test fun privateRepositoryStopsQuietly() {
        server.enqueue(MockResponse(code = 404))
        assertThrows(Missing::class.java) { runBlocking { github.find("1.0.0", Apk.Arm64, null) } }
        assertEquals(1, server.requestCount)
    }

    @Test fun rateLimitIsRespectedEvenForManualChecks() {
        val reset = System.currentTimeMillis() / 1000 + 300
        reply(current)
        server.enqueue(MockResponse.Builder().code(403).addHeader("X-RateLimit-Reset", reset).build())
        val limit = assertThrows(RateLimit::class.java) { runBlocking { github.find("1.0.0", Apk.Arm64, null) } }
        assertEquals(reset * 1000, limit.until)
        val now = System.currentTimeMillis()
        assertTrue(nextCheck(now, 0, limit.until) > 0)
        assertEquals(SixHours - 42, nextCheck(now, now - 42, 0))
        assertEquals(0, nextCheck(now, now - SixHours, 0))
    }

    @Test fun badMetadataNeverChoosesAnAddressOrAnUnverifiableFile() {
        for ((bad, reason) in listOf(
            asset.replace("github.com", "example.org") to UpdateProblem.Source,
            asset.replace("mako-code", "other") to UpdateProblem.Source,
            asset.replace(hash, "sha256:abc") to UpdateProblem.Checksum,
            asset.replace("digest", "other") to UpdateProblem.Checksum,
            asset.replace(":6,", ":0,") to UpdateProblem.Size,
            asset.replace(":6,", ":${MaxApk + 1},") to UpdateProblem.Size,
            asset.replace("-arm64", "") to UpdateProblem.Asset,
            "$asset,$asset" to UpdateProblem.Asset,
        )) {
            reply(current)
            reply(api(bad))
            rejected(reason) { github.find("1.0.0", Apk.Arm64, null) }
        }
        reply(current)
        reply(api().replace("v1.2.3", "v1.2.3/../../other"))
        rejected(UpdateProblem.Asset) { github.find("1.0.0", Apk.Arm64, null) }
    }

    @Test fun httpsAndExactHostsOnEveryHop() {
        val blocked = listOf("http://github.com/file", "file:///tmp/file", "https://github.com.evil.example/a",
            "https://github.com@example.org/a", "https://raw.githubusercontent.com/a", "https://objects.githubusercontent.com:8443/a")
        for (url in blocked) {
            redirect("https://release-assets.githubusercontent.com/first")
            redirect(url)
            rejected(UpdateProblem.Source) { github.download(release, file) {} }
        }
        assertEquals(blocked.size * 2, server.requestCount)
        assertFalse(file.exists())
    }

    @Test fun metadataCannotMoveToAnAssetHost() {
        redirect("https://objects.githubusercontent.com/moved")
        rejected(UpdateProblem.Source) { github.find("1.0.0", Apk.Arm64, null) }
        assertEquals(1, server.requestCount)
    }

    @Test fun cutThenResumeWithTheExactRange() = runBlocking {
        redirect("https://release-assets.githubusercontent.com/a")
        server.enqueue(MockResponse.Builder().body("abc").setHeader("Content-Length", 6).onResponseEnd(mockwebserver3.SocketEffect.ShutdownConnection).build())
        val bytes = mutableListOf<Long>()
        assertThrows(IOException::class.java) { runBlocking { github.download(release, file) { bytes += it } } }
        assertEquals("abc", file.readText())
        server.takeRequest()
        server.takeRequest()
        server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 3-5/6").body("def").build())
        github.download(release, file) { bytes += it }
        assertEquals("bytes=3-", server.takeRequest().headers["Range"])
        assertEquals(listOf(3L, 6L), bytes)
        release.verifyBytes(file)
        assertEquals(body, file.readText())
    }

    @Test fun ignoresRangeByStartingOverAndRejectsMismatchedRange() = runBlocking {
        file.writeText("xxx")
        server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 2-4/6").body("def").build())
        rejected(UpdateProblem.Size) { github.download(release, file) {} }
        assertEquals("xxx", file.readText())
        reply(body)
        github.download(release, file) {}
        assertEquals(body, file.readText())
    }

    @Test fun oversizedAndEndlessResponsesStopAtTheBoundary() {
        server.enqueue(MockResponse.Builder().body("huge").setHeader("Content-Length", Long.MAX_VALUE).build())
        rejected(UpdateProblem.Size) { github.download(release, file) {} }
        server.enqueue(MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = -1L
            override fun writeTo(sink: BufferedSink) {
                try { while (true) sink.writeUtf8("4\r\n1234\r\n").flush() } catch (_: IOException) { }
            }
        }).removeHeader("Content-Length").setHeader("Transfer-Encoding", "chunked").build())
        rejected(UpdateProblem.Size) { github.download(release, file) {} }
        assertTrue(file.length() <= release.size)
    }

    @Test fun checksumAndSizeCoverTheStagedBytesToo() = runBlocking {
        reply("abcdeg")
        github.download(release, file) {}
        rejected(UpdateProblem.Checksum) { release.verifyBytes(file) }
        file.writeText(body)
        release.verifyBytes(file)
        file.writeText("xbcdef")
        rejected(UpdateProblem.Checksum) { release.verifyBytes(file, java.io.ByteArrayOutputStream()) }
        rejected(UpdateProblem.Size) { release.copy(size = 7).verifyBytes(file) }
    }
}
