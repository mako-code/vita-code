package dev.mako.vita.code.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Build
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import dev.mako.vita.code.BuildConfig
import dev.mako.vita.code.PhoneKeys
import dev.mako.vita.code.VitaApp
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.settings.AppUpdateMode
import dev.mako.vita.code.settings.UpdateMode
import dev.mako.vita.code.settings.UpdateProblem
import dev.mako.vita.code.settings.UpdateStage
import dev.mako.vita.code.ui.OpenPages
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Route
import java.io.File
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdaterTest {
    private val app = RuntimeEnvironment.getApplication() as VitaApp
    private val folder = app.noBackupFilesDir
    private val server = MockWebServer().apply { start() }
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val call = chain.request()
        chain.proceed(call.newBuilder().url(server.url(call.url.encodedPath)).build())
    }.build()
    private val client = GitHub(http)
    private val updates = Updater(app, client)

    @After fun close() {
        try {
            // The application owns the delayed preferences writer. It must finish before Robolectric removes files.
            runBlocking { withTimeout(5_000) { app.scope.coroutineContext.job.cancelAndJoin() } }
        } finally {
            server.close()
        }
    }

    @Test fun noAutomaticRequestsWhenOffAndPrivateIsQuiet() = runBlocking {
        val now = System.currentTimeMillis()
        val checks = Updater(app, client) { now }
        assertEquals(UpdateMode.Notify, app.graph.prefs[AppUpdateMode])
        app.graph.prefs[AppUpdateMode] = UpdateMode.Off
        checks.look()
        assertEquals(0, server.requestCount)
        server.enqueue(MockResponse(code = 404))
        assertEquals(SixHours, checks.look(manual = true))
        assertEquals(UpdateProblem.Missing, checks.state.value.problem)
        assertNull(checks.state.value.available)
        assertEquals(1, server.requestCount)
    }

    @Test fun throttleSurvivesProcessDeathAndAnExplicitRequestBypassesOnlyTheClock() = runBlocking {
        server.enqueue(MockResponse(body = """{"tag_name":"v${BuildConfig.VERSION_NAME}"}"""))
        updates.look()
        assertTrue(updates.state.value.checked)
        val again = Updater(app, client)
        again.look()
        assertEquals(1, server.requestCount)
        server.enqueue(MockResponse.Builder().code(403).addHeader("Retry-After", "90").build())
        again.look(manual = true)
        again.look(manual = true)
        assertEquals(UpdateProblem.Limit, again.state.value.problem)
        assertEquals(2, server.requestCount)
    }

    private fun asset(version: String, digest: String, body: String = ""): String {
        val apk = Apk.forAbi(Build.SUPPORTED_ABIS.firstOrNull()).file(version)
        val url = "https://github.com/mako-code/vita-code/releases/download/v$version/$apk"
        return """{"tag_name":"v$version","draft":false,"prerelease":false,"body":${JsonPrimitive(body)},"assets":[{"name":"$apk","browser_download_url":"$url","size":7,"digest":"$digest"}]}"""
    }

    private fun listReleases(version: String, vararg releases: String) {
        server.enqueue(MockResponse(body = """{"tag_name":"v$version"}"""))
        server.enqueue(MockResponse(body = releases.joinToString(",", "[", "]")))
    }

    private fun offer(version: String, digest: String, body: String = "") {
        listReleases(version, asset(version, digest, body))
    }

    @Test fun onlySuccessfulChecksStartSixHoursAndFailuresBecomeVisible() = runBlocking {
        val first = 1_750_000_000_000L
        var now = first
        val checks = Updater(app, client) { now }
        val current = MockResponse(body = """{"tag_name":"v${BuildConfig.VERSION_NAME}"}""")
        server.enqueue(current)
        assertEquals(SixHours, checks.look())
        now += SixHours
        server.enqueue(MockResponse(code = 503))
        assertEquals(Retry, checks.look())
        assertEquals(first, checks.state.value.lastSuccess)
        assertFalse(checks.state.value.stale)
        val again = Updater(app, client) { now }
        assertEquals(Retry, again.look())
        assertEquals(2, server.requestCount)
        now = first + Fortnight
        server.enqueue(MockResponse(code = 503))
        again.look()
        assertTrue(again.state.value.stale)
        assertEquals(first, again.state.value.lastSuccess)
        now += Retry
        server.enqueue(current)
        assertEquals(SixHours, again.look())
        assertFalse(again.state.value.stale)
        assertEquals(now, again.state.value.lastSuccess)
    }

    @Test fun neverReachedGitHub() = runBlocking {
        var now = 1_750_000_000_000L
        repeat(2) { server.enqueue(MockResponse(code = 503)) }
        val checks = Updater(app, client) { now }
        checks.look()
        assertFalse(checks.state.value.stale)
        now += Fortnight
        checks.look()
        assertTrue(checks.state.value.stale)
        assertNull(checks.state.value.lastSuccess)
    }

    @Test fun signInAndShareSheetsKeepTheWorkerOutUntilReturn() {
        app.openLink("https://example.org/sign-in")
        assertTrue(app.outside)
        app.outside = false
        app.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain"), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertTrue(app.outside)
    }

    @Test fun parsedOnceAndOnlyInertLinesAreStored() = runBlocking {
        val bad = "\\".repeat(32_768)
        offer("10.0.0", "sha256:" + "a".repeat(64), "# News\n[Read](https://example.org)\n" + bad)
        // Test the size and content bounds independently of how long a cold Markdown parser takes.
        val reader = Updater(app, GitHub(http, notesBudgetMs = Long.MAX_VALUE))
        reader.look()
        val notes = reader.state.value.notes
        assertEquals(listOf("# News", "Read"), notes.take(2))
        assertTrue(notes.joinToString("").length <= 4096)
        val saved = app.getSharedPreferences("updates", Context.MODE_PRIVATE).getString("found", "")!!
        assertFalse(saved.contains("example.org"))
        assertFalse(saved.contains("notes"))
        val next = Updater(app, client)
        next.look()
        assertEquals(notes, next.state.value.notes)
        assertEquals(2, server.requestCount)
    }

    @Test fun manualCheckFindsAFreshReleaseWhileThePublicPageIsStillCached() = runBlocking {
        val installed = BuildConfig.VERSION_NAME
        val next = "10.0.0"
        val release = asset(next, "sha256:" + "a".repeat(64))
        server.enqueue(MockResponse.Builder().addHeader("ETag", "old").body("""{"tag_name":"v$installed"}""").build())
        updates.look()
        assertNull(updates.state.value.available)
        assertEquals(1, server.requestCount)

        server.enqueue(MockResponse(code = 304))
        server.enqueue(MockResponse(body = "[$release]"))
        updates.look(manual = true)
        assertEquals(next, updates.state.value.available)
        assertEquals(3, server.requestCount)
        server.takeRequest()
        assertEquals("old", server.takeRequest().headers["If-None-Match"])
    }

    @Test fun aClockCorrectionMakesAFutureSuccessStaleUntilTheNextSuccess() = runBlocking {
        var now = 1_750_000_000_000L
        val current = MockResponse(body = """{"tag_name":"v${BuildConfig.VERSION_NAME}"}""")
        server.enqueue(current)
        Updater(app, client) { now }.look()
        now -= Fortnight
        val next = Updater(app, client) { now }
        server.enqueue(MockResponse(code = 503))
        assertEquals(Retry, next.look())
        assertTrue(next.state.value.stale)
        server.enqueue(current)
        server.enqueue(MockResponse(body = "[]"))
        next.look(manual = true)
        assertFalse(next.state.value.stale)
        assertEquals(now, next.state.value.lastSuccess)
    }

    @Test fun metadataAloneNeverPreventsTryingTheSameVersionAgain() = runBlocking {
        val version = "10.0.0"
        val digest = "sha256:" + "a".repeat(64)
        listReleases(version, """{"tag_name":"v$version","draft":false,"prerelease":false,"assets":[]}""")
        updates.look()
        assertNull(updates.state.value.available)
        assertNull(updates.state.value.refusedVersion)
        offer(version, "bad")
        updates.look(manual = true)
        assertEquals(UpdateProblem.Checksum, updates.state.value.problem)
        assertNull(updates.state.value.refusedVersion)
        val next = Updater(app, client)
        offer(version, digest)
        next.look(manual = true)
        assertEquals(version, next.state.value.available)
        assertNull(next.state.value.problem)
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "https://example.org/file").build())
        next.fetch(digest, false)
        assertEquals(UpdateProblem.Source, next.state.value.problem)
        assertNull(next.state.value.refusedVersion)
        offer(version, digest)
        next.look(manual = true)
        assertEquals(version, next.state.value.available)
    }

    @Test fun aDistantTagWithoutAnApkDoesNotHideTheNewestFittingRelease() = runBlocking {
        val high = "999999999.0.0"
        val empty = """{"tag_name":"v$high","draft":false,"prerelease":false,"assets":[]}"""
        val digest = "sha256:" + "a".repeat(64)
        listReleases(high, empty)
        updates.look()
        assertNull(updates.state.value.refusedVersion)
        val next = Updater(app, client)
        listReleases(high, empty, asset("9.0.0", digest), asset("11.0.0", digest).replace("false", "true"), asset("10.0.0", digest))
        next.look(manual = true)
        assertEquals("10.0.0", next.state.value.available)
        assertNull(next.state.value.problem)
        offer(high, digest)
        next.look(manual = true)
        assertEquals(high, next.state.value.available)
    }

    @Test fun onlyTheExactTagOfAFailedDownloadIsExcludedAfterRestart() = runBlocking {
        val high = "999999999.0.0"
        val digest = "sha256:" + "a".repeat(64)
        offer(high, digest)
        updates.look()
        server.enqueue(MockResponse(body = "archive"))
        updates.fetch(digest, false)
        assertEquals(high, updates.state.value.refusedVersion)
        val next = Updater(app, client)
        server.enqueue(MockResponse(code = 404))
        next.look(manual = true)
        assertEquals(UpdateProblem.Checksum, next.state.value.problem)
        val replacement = asset(high, "sha256:" + "b".repeat(64))
        listReleases(high, replacement, asset("9.0.0", digest), asset("10.0.0", digest))
        next.look(manual = true)
        assertEquals("10.0.0", next.state.value.available)
        assertNull(next.state.value.refusedVersion)
        assertNull(next.state.value.problem)
        listReleases(high, replacement)
        next.look(manual = true)
        assertEquals(high, next.state.value.refusedVersion)
        assertEquals(UpdateProblem.Checksum, next.state.value.problem)
        assertNull(next.state.value.available)
    }

    @Test fun interruptedFileSurvivesButARejectedFileDoesNot() = runBlocking {
        val content = "archive"
        val digest = "sha256:" + content.encodeUtf8().sha256().hex()
        offer("10.0.0", digest)
        updates.look()
        assertEquals("10.0.0", updates.state.value.available)
        assertEquals(2, server.requestCount)
        server.enqueue(MockResponse.Builder().chunkedBody("arc", 3).build())
        assertFalse(updates.fetch(digest, false))
        val partial = File(folder, "update.apk")
        assertEquals("arc", partial.readText())
        val after = Updater(app, client)
        server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 3-6/7").body("hivx").build())
        assertTrue(after.fetch(digest, false))
        assertEquals(UpdateProblem.Checksum, after.state.value.problem)
        assertFalse(partial.exists())
        assertTrue(app.packageManager.packageInstaller.mySessions.isEmpty())

        assertTrue(after.fetch(digest, false))
        assertEquals(4, server.requestCount)
        offer("10.0.0", "sha256:" + "0".repeat(64))
        after.look(manual = true)
        assertEquals(UpdateProblem.Checksum, after.state.value.problem)
        assertNull(after.state.value.available)
        offer("10.0.1", digest)
        after.look(manual = true)
        val pm = shadowOf(app.packageManager)
        val signing = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(Signature("app".toByteArray()))) }
        pm.getInternalMutablePackageInfo(app.packageName).signingInfo = signing
        pm.setPackageArchiveInfo(partial.absolutePath, PackageInfo().apply {
            packageName = app.packageName
            versionName = "10.0.1"
            longVersionCode = BuildConfig.VERSION_CODE + 1L
            signingInfo = signing
        })
        pm.setCanRequestPackageInstalls(false)
        server.enqueue(MockResponse(body = content))
        assertTrue(after.fetch(digest, false))
        assertEquals(UpdateStage.Permission, after.state.value.stage)
        pm.setCanRequestPackageInstalls(true)
        val resumed = Updater(app, client)
        resumed.look()
        assertEquals(UpdateStage.Ready, resumed.state.value.stage)
        assertEquals(9, server.requestCount)
    }

    /** The library keeps one instance for the whole process, and other tests start their own. */
    private fun forgetWork() {
        val work = Class.forName("androidx.work.impl.WorkManagerImpl")
        for (field in listOf("sDelegatedInstance", "sDefaultInstance")) ReflectionHelpers.setStaticField(work, field, null)
    }

    @Test fun downloadingByHandReplacesATransferThatWaitsAfterAFailure() = runBlocking {
        forgetWork()
        // Whenever it is run, it fails and is left waiting for its next try.
        val waits = object : WorkerFactory() {
            override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                object : Worker(appContext, workerParameters) { override fun doWork() = Result.retry() }
        }
        WorkManager.initialize(app, Configuration.Builder().setWorkerFactory(waits).build())
        try {
            val digest = "sha256:" + "a".repeat(64)
            offer("10.0.0", digest)
            updates.look()
            fun waiting(name: String) = WorkManager.getInstance(app).getWorkInfosForUniqueWork("$name.$digest").get().single().id
            updates.download()
            val first = waiting("vita.download")
            updates.state.value = updates.state.value.copy(stage = UpdateStage.Downloading)
            updates.download()
            assertEquals("a transfer that runs is left alone", first, waiting("vita.download"))
            updates.state.value = updates.state.value.copy(stage = UpdateStage.Idle, problem = UpdateProblem.Interrupted)
            updates.download()
            assertNotEquals("one that waits gives way to a new one", first, waiting("vita.download"))
            val release = Release("10.0.0", 7, digest, Apk.forAbi(Build.SUPPORTED_ABIS.firstOrNull()))
            app.transfer(release, automatic = true)
            val automatic = waiting("vita.wifi")
            app.transfer(release, automatic = true)
            assertEquals("by itself it keeps its pauses", automatic, waiting("vita.wifi"))
        } finally {
            WorkManager.getInstance(app).cancelAllWork().result.get()
            forgetWork()
        }
    }

    @Test fun aPreviouslyRefusedVersionCanBeInstalledIndependently() = runBlocking {
        val installed = BuildConfig.VERSION_NAME
        app.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
            .putInt("code", BuildConfig.VERSION_CODE - 1)
            .putString("failed", installed)
            .putString("failed.$installed", UpdateProblem.Checksum.name)
            .commit()
        listReleases(installed)
        updates.look(manual = true)
        assertTrue(updates.state.value.checked)
        assertNull(updates.state.value.refusedVersion)
        assertNull(updates.state.value.problem)
    }

    @Test fun updateRestoresOnceAndRemovesItsFile() = runBlocking {
        PhoneKeys.install()
        val old = UpdatePlace(BuildConfig.VERSION_CODE - 1, Place.Settings, OpenPages.Kept(listOf(Route.Settings("updates"))), false)
        assertTrue(app.graph.keepPlace(old))
        assertEquals(old, app.graph.afterUpdate())
        assertNull(app.graph.afterUpdate())
        val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val current = BuildConfig.VERSION_NAME
        prefs.edit().putInt("code", old.from).putString("found", """{"tag":"$current","release":{"version":"$current","size":7,"digest":"sha256:${"f".repeat(64)}","lines":"New words","arm64":true}}""").commit()
        val apk = File(folder, "update.apk").apply { writeText("archive") }
        server.enqueue(MockResponse(body = """{"tag_name":"v$current"}"""))
        updates.look()
        assertFalse(apk.exists())
        assertTrue(updates.state.value.updated)
        assertEquals("New words", updates.state.value.notes.single())
        updates.seen()
        val next = Updater(app, client)
        next.look()
        assertFalse(next.state.value.updated)
    }

    @Test fun onlyAnExplicitInstallCanAskAndOnlyForItsOwnSession() = runBlocking {
        app.graph.prefs[AppUpdateMode] = UpdateMode.Off
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        updates.look()
        val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val ask = Intent("android.test.confirm")
        val pending = Intent().putExtra(PackageInstaller.EXTRA_SESSION_ID, 12)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(Intent.EXTRA_INTENT, ask)
        app.watch.inFront = true
        prefs.edit().putInt("session", 12).putBoolean("automatic", true).commit()
        updates.result(pending)
        assertNull(updates.state.value.confirmation)
        assertEquals(-1, prefs.getInt("session", -1))
        prefs.edit().putInt("session", 13).putBoolean("automatic", false).commit()
        updates.result(pending)
        assertNull(updates.state.value.confirmation)
        assertEquals(13, prefs.getInt("session", -1))
        updates.result(pending.putExtra(PackageInstaller.EXTRA_SESSION_ID, 13))
        assertEquals(ask, updates.state.value.confirmation)
        updates.confirmed(ask, true)
        assertNull(updates.state.value.confirmation)
    }
}
