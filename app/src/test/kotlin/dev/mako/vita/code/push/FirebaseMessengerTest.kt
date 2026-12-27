package dev.mako.vita.code.push

import com.google.firebase.FirebaseApp
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Firebase's own library goes from one project to the next while the app runs. Google is played, and nothing leaves this computer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FirebaseMessengerTest {
    private val app = RuntimeEnvironment.getApplication()
    private val first = relayAt().firebase!!
    private val second = relayAt(project = "another").firebase!!.copy(sender = "210987654321", app = "1:210987654321:android:a4b3c2d1e0f60718293a4b")

    private fun open() = FirebaseApp.getApps(app).map { it.options.projectId }

    @Test
    fun `one project is open at a time, and a refused name does not hold up the next`() = runBlocking {
        val messenger = FirebaseMessenger(app)
        assertEquals("nothing starts with the app", emptyList<String>(), open())
        messenger.register(first)
        assertEquals(listOf("stand-in"), open())
        messenger.register(first)
        assertEquals(listOf("stand-in"), open())
        assertFalse(messenger.isCalled("a-name-of-somebody-else", first))

        // The project was deleted, or its key.
        assertTrue(messenger.forget(first))
        assertEquals("and nothing of it is left open", emptyList<String>(), open())

        messenger.register(second)
        assertEquals(listOf("another"), open())
        answers = 503
        assertFalse("Google can't be asked, so the name stays", messenger.forget(second))
        assertEquals(listOf("another"), open())
        // What names the app to Google, for a key that is restricted to it.
        assertTrue(asked.isNotEmpty() && asked.all { it.getValue("X-Android-Package") == app.packageName })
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

    companion object {
        @Volatile private var answers = 403
        private val asked = CopyOnWriteArrayList<Map<String, String?>>()

        /** The whole network of this process. */
        @BeforeClass @JvmStatic
        fun google() = URL.setURLStreamHandlerFactory { scheme ->
            if (scheme != "https" && scheme != "http") null else object : URLStreamHandler() {
                override fun openConnection(url: URL): URLConnection = object : HttpURLConnection(url) {
                    private val said = HashMap<String, String?>()
                    override fun addRequestProperty(key: String, value: String?) { said[key] = value }
                    override fun getOutputStream() = ByteArrayOutputStream()
                    override fun getResponseCode() = answers.also { asked += said }
                    override fun getErrorStream(): InputStream = "{}".byteInputStream()
                    override fun getInputStream(): InputStream = "{}".byteInputStream()
                    override fun connect() = Unit
                    override fun disconnect() = Unit
                    override fun usingProxy() = false
                }
            }
        }
    }
}
