package dev.mako.vita.code.update

import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import dev.mako.vita.code.settings.UpdateMode
import dev.mako.vita.code.settings.UpdateProblem
import dev.mako.vita.code.ui.OpenPages
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PendingRequest
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.WireJson
import java.io.File
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The server supplies bytes. Only Android's archive reader supplies the package and current signer set. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class InstallerTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager: PackageManager = app.packageManager
    private val file = File(app.noBackupFilesDir, "update.apk")
    private val name = app.packageName

    private fun info(id: String = name, code: Long = 34, signers: List<String> = listOf("ours")) = PackageInfo().apply {
        packageName = id
        versionName = "0.13.0"
        longVersionCode = code
        signingInfo = SigningInfo().also { signing ->
            shadowOf(signing).setSignatures(signers.map { Signature(it.toByteArray()) }.toTypedArray())
            shadowOf(signing).setPastSigningCertificates(arrayOf(Signature("ours".toByteArray())))
        }
    }

    private fun checkArchive(archive: PackageInfo, problem: UpdateProblem? = null) {
        shadowOf(manager).installPackage(info(code = 33))
        shadowOf(manager).setPackageArchiveInfo(file.absolutePath, archive)
        val data = "test archive ${archive.packageName} ${archive.longVersionCode}"
        val release = Release("0.13.0", data.length.toLong(), "sha256:" + data.encodeUtf8().sha256().hex(), Apk.Universal)
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = data))
            val local = OkHttpClient.Builder().addInterceptor { it.proceed(it.request().newBuilder().url(server.url("/apk")).build()) }.build()
            file.delete()
            runBlocking { GitHub(local).download(release, file) {} }
            if (problem == null) manager.verify(file, release, name)
            else assertEquals(problem, assertThrows(Refused::class.java) { manager.verify(file, release, name) }.reason)
            assertTrue(manager.packageInstaller.mySessions.isEmpty())
        }
    }

    @Test fun ownNewerPackage() = checkArchive(info())
    @Test fun anotherPackage() = checkArchive(info(id = "another.app"), UpdateProblem.Package)
    @Test fun downgrade() = checkArchive(info(code = 32), UpdateProblem.Version)
    @Test fun sameCode() = checkArchive(info(code = 33), UpdateProblem.Version)
    @Test fun anotherVersionName() = checkArchive(info().apply { versionName = "0.14.0" }, UpdateProblem.Version)
    @Test fun otherSignatureEvenWithOurOldCertificate() = checkArchive(info(signers = listOf("other")), UpdateProblem.Signer)
    @Test fun extraSigner() = checkArchive(info(signers = listOf("ours", "other")), UpdateProblem.Signer)
    @Test fun noSigningInformation() = checkArchive(info().apply { signingInfo = null }, UpdateProblem.Signer)

    @Test fun changedFileNeverReachesCommitAndCancelledSessionsAreAbandoned() = runBlocking {
        val release = Release("0.13.0", 3, "sha256:" + "abc".encodeUtf8().sha256().hex(), Apk.Universal)
        file.writeText("bad")
        val installer = manager.packageInstaller
        val failure = assertThrows(Refused::class.java) {
            runBlocking { app.stage(release, file, false) { _, _, _ -> error("Unverified file reached commit") } }
        }
        assertEquals(UpdateProblem.Checksum, failure.reason)
        assertTrue(installer.mySessions.isEmpty())
        file.writeText("abc")
        for (automatic in listOf(true, false)) {
            var staged = false
            assertFalse(app.stage(release, file, automatic) { id, _, _ ->
                val info = checkNotNull(installer.getSessionInfo(id))
                assertEquals(name, info.appPackageName)
                staged = true
                false
            })
            assertTrue(staged)
            assertTrue(installer.mySessions.isEmpty())
        }
    }

    @Test fun onlyIndependentInstalls() {
        for (installer in listOf("com.android.vending", "org.fdroid.fdroid", "dev.imranr.obtainium", "another.store")) {
            assertFalse(independent(name, installer, null, false))
        }
        assertFalse(independent(name, name, "another.store", false))
        assertFalse(independent(name, null, null, true))
        for (installer in listOf(null, "com.android.packageinstaller", "com.google.android.packageinstaller", name)) {
            assertTrue(independent(name, installer, null, false))
        }
    }

    @Test fun onlyReturnablePagesSurviveAndWritingBlocksReplacement() {
        val pages = OpenPages.Kept(listOf(Route.Thread("a", "t", "Chat"), Route.Pair("secret")))
        val saved = UpdatePlace.capture(Place.Home, pages)
        val wire = WireJson.encodeToString(UpdatePlace.serializer(), saved)
        assertFalse(wire.contains("secret"))
        assertEquals(listOf(pages.main.first()), WireJson.decodeFromString(UpdatePlace.serializer(), wire).pages.all)
        assertFalse(saved.writing)
        assertTrue(UpdatePlace.capture(Place.Home, pages.copy(writes = true)).writing)
        assertTrue(UpdatePlace.capture(Place.Home, pages.copy(over = listOf(Route.NewThread()))).writing)
    }

    @Test fun noCommitWhileOtherWorkIsActiveOrUnknown() {
        val thread = ThreadShell("t", "p", "Chat", ModelSelection("a", "m"), createdAt = 1)
        fun blocked(outside: Boolean = false, reading: Boolean = false, outbox: Boolean = true, uploads: Boolean = true,
                    online: List<Shell>? = emptyList()) =
            !canCommit(true, UpdateMode.Wifi, false, false, null, null, occupied(outside, reading, outbox, uploads, online))
        assertFalse(blocked())
        assertTrue(blocked(outside = true))
        assertTrue(blocked(reading = true))
        assertTrue(blocked(outbox = false))
        assertTrue(blocked(uploads = false))
        assertTrue(blocked(online = null))
        assertTrue(blocked(online = listOf(Shell())))
        fun busy(t: ThreadShell) = blocked(online = listOf(Shell(threads = mapOf("t" to t), live = true)))
        assertFalse(busy(thread))
        assertTrue(busy(thread.copy(activeRunId = "r")))
        assertTrue(busy(thread.copy(runningSubagentCount = 1)))
        assertTrue(busy(thread.copy(hasActionableProposedPlan = true)))
        for (status in listOf("starting", "running", "waiting")) assertTrue(busy(thread.copy(status = status)))
        for (kind in listOf("user_input", "approval")) assertTrue(busy(thread.copy(pendingRuntimeRequest = PendingRequest("r", kind, 1))))
        assertTrue(blocked(online = listOf(Shell(live = true, helpers = mapOf("t" to thread.copy(status = "running"))))))
    }

    @Test fun checkAgainAfterCopyingTheFile() {
        val saved = UpdatePlace.capture(Place.Home, OpenPages.Kept())
        val writing = saved.copy(writing = true)
        val wifi = UpdateMode.Wifi
        assertTrue(canCommit(true, wifi, false, false, saved, saved))
        assertFalse(canCommit(true, wifi, true, false, saved, saved))
        assertFalse(canCommit(true, wifi, false, false, writing, writing))
        assertFalse(canCommit(true, wifi, false, false, saved, writing))
        for (choice in listOf(UpdateMode.Notify, UpdateMode.Off)) {
            assertFalse(canCommit(true, choice, false, false, saved, saved))
            assertTrue(canCommit(false, choice, true, false, saved, saved))
            assertFalse(canCommit(false, choice, false, false, saved, saved))
            assertFalse(canCommit(false, choice, true, false, saved, null))
        }
        for (automatic in listOf(true, false)) {
            assertEquals(UpdateProblem.Recording, assertThrows(Refused::class.java) {
                canCommit(automatic, wifi, !automatic, true, saved, saved)
            }.reason)
        }
    }
}
