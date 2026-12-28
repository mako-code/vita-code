package dev.mako.vita.code.push

import com.google.firebase.FirebaseApp
import com.google.firebase.installations.FirebaseInstallations
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** Firebase's own library goes from one project to the next while the app runs. Google is played, and nothing leaves this computer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], instrumentedPackages = ["com.google.firebase.installations.remote"], shadows = [FakeInstallations::class])
class FirebaseMessengerTest {
    private val app = RuntimeEnvironment.getApplication()
    private val first = relayAt().firebase!!
    private val second = relayAt(project = "another").firebase!!.copy(sender = "210987654321", app = "1:210987654321:android:a4b3c2d1e0f60718293a4b")

    private fun open() = FirebaseApp.getApps(app).map { it.options.projectId }

    // A Robolectric phone has no Play services. Wait for the installation itself so
    // a timeout, a closed app or an unregistered local ID cannot pass for a 503.
    private suspend fun token(): Boolean = withTimeout(8_000) {
        suspendCancellableCoroutine { result ->
            FirebaseInstallations.getInstance().getToken(false).addOnCompleteListener(Runnable::run) { result.resume(it.isSuccessful) }
        }
    }

    @After fun close() { FirebaseApp.getApps(app).forEach { it.delete() } }

    @Test
    fun `one project is open at a time, and a refused name does not hold up the next`() = runBlocking {
        FakeInstallations.asked.clear()
        FakeInstallations.answers = 403
        FakeInstallations.name = "current"
        val messenger = FirebaseMessenger(app)
        assertEquals("nothing starts with the app", emptyList<String>(), open())
        messenger.register(first)
        assertEquals(listOf("stand-in"), open())
        messenger.register(first)
        assertEquals(listOf("stand-in"), open())
        assertFalse(messenger.isCalled("a-name-of-somebody-else", first))

        assertFalse(token())
        assertTrue(FakeInstallations.asked.any { it.path.contains("/projects/stand-in/") })
        // The project was deleted, or its key.
        assertTrue(messenger.forget(first))
        assertFalse("a late callback is not a new registration", messenger.isCalled("any", first))

        FakeInstallations.answers = 200
        messenger.register(second)
        assertEquals(listOf("another"), open())
        assertFalse(messenger.isCalled("a-name-of-somebody-else", second))
        assertTrue("the next project can finish registration", token())
        assertTrue(FakeInstallations.asked.any { it.path.contains("/projects/another/") && it.method == "POST" })
        messenger.register(second)
        assertTrue("the current name survives another registration", messenger.isCalled("current", second))
        assertFalse(FakeInstallations.asked.any { it.path.contains("/projects/another/") && it.method == "DELETE" })
        FakeInstallations.answers = 503
        assertFalse("Google can't be asked, so the name stays", messenger.forget(second))
        assertEquals(listOf("another"), open())
        assertTrue("the server was actually asked to delete the second name",
            FakeInstallations.asked.any { it.method == "DELETE" && it.path.contains("/projects/another/") && it.status == 503 })
        FakeInstallations.answers = 200
        assertTrue("try again when the service recovers", messenger.forget(second))
        assertTrue(FakeInstallations.asked.any { it.method == "DELETE" && it.status == 200 })
        assertFalse("the old name is gone", messenger.isCalled("current", second))

        // Re-enable the same relay in the same process. Robolectric has no Play services,
        // so the installation must succeed and the messaging task must report failure.
        // A second heartbeat DataStore would leave that task pending forever.
        FakeInstallations.name = "new-installation"
        messenger.register(second)
        assertFalse(messenger.isCalled("current", second))
        assertTrue(token())
        assertTrue(messenger.isCalled("new-installation", second))
        withTimeout(8_000) { messenger.failures.first { it } }
        assertTrue(messenger.registrationFailed)
        FakeInstallations.answers = 403
        assertTrue("a refused deletion does not hold up the next relay", messenger.forget(second))
        assertTrue(FakeInstallations.asked.any { it.method == "DELETE" && it.path.endsWith("/new-installation") && it.status == 403 })

        val requests = FakeInstallations.asked.size
        assertFalse("a late callback cannot reopen a retired project", messenger.isCalled("late", first))
        assertEquals(listOf("another"), open())
        messenger.register(first)
        assertTrue("legacy Play services cannot reopen a closed app ID", messenger.needsRestart)
        assertFalse("a late callback is ignored", messenger.isCalled("current", first))
        assertTrue(messenger.forget(first))
        assertFalse(messenger.needsRestart)
        messenger.register(second.copy(key = "AIza" + "b".repeat(35)))
        assertTrue("changing credentials would reopen the same app ID", messenger.needsRestart)
        assertEquals(listOf("another"), open())
        assertEquals("no request to a deferred project", requests, FakeInstallations.asked.size)
        // What names the app to Google, for a key that is restricted to it.
        assertTrue(FakeInstallations.asked.all { it.headers.getValue("X-Android-Package") == app.packageName })
    }

    @Test
    fun `what the library has kept of old names is thrown away, and nothing else`() {
        val old = java.io.File(app.noBackupFilesDir, "PersistedInstallation.W0RFRkFVTFRd+MToxMjM.json").apply { writeText("{}") }
        val other = java.io.File(app.noBackupFilesDir, "something-else").apply { writeText("{}") }
        app.getSharedPreferences("com.google.android.gms.appid", 0).edit().putString("|T|123456789012|*", "old").commit()
        FirebaseMessenger(app).clearOld()
        assertTrue(!old.exists() && other.exists())
        assertTrue(app.getSharedPreferences("com.google.android.gms.appid", 0).all.isEmpty())
    }
}

/** The installation client exposes its URL connection for tests. Keep all of its real registration logic and headers. */
@Implements(className = "com.google.firebase.installations.remote.FirebaseInstallationServiceClient", isInAndroidSdk = false)
class FakeInstallations {
    data class Request(val method: String, val path: String, val headers: Map<String, String?>, val status: Int)

    companion object {
        @Volatile var answers = 403
        @Volatile var name = "current"
        val asked = CopyOnWriteArrayList<Request>()
    }

    @Implementation
    protected fun openConnection(url: URL): HttpURLConnection = object : HttpURLConnection(url) {
        private val said = HashMap<String, String?>()
        override fun addRequestProperty(key: String, value: String?) { said[key] = value }
        override fun getOutputStream() = ByteArrayOutputStream()
        private val status by lazy { answers.also { asked += Request(requestMethod, url.path, said, it) } }
        override fun getResponseCode() = status
        override fun getErrorStream(): InputStream = "{}".byteInputStream()
        override fun getInputStream(): InputStream = """
            {"name":"projects/another/installations/$name","fid":"$name","refreshToken":"refresh",
             "authToken":{"token":"today","expiresIn":"86400s"}}
        """.byteInputStream()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
    }
}
