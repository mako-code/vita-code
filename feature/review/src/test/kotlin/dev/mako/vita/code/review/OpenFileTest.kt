package dev.mako.vita.code.review

import android.content.ComponentName
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import coil3.request.ImageRequest
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.AssetUrl
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.review.file.AssetState
import dev.mako.vita.code.review.file.Loaded
import dev.mako.vita.code.review.file.TooLargeException
import dev.mako.vita.code.review.file.rememberAddress
import dev.mako.vita.code.review.file.stillOpen
import dev.mako.vita.code.review.file.workspaceAsset
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.signedAsset
import dev.mako.vita.protocol.HttpStatusException
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpenFileTest {
    @Test
    fun `reading a file again closes nothing by itself`() {
        val open = Loaded("a", false)
        val lost = IOException("lost")
        fun after(next: Result<Loaded>, shown: Loaded? = open, asked: Boolean = false) = stillOpen(shown?.let { Result.success(it) }, next, asked)
        assertSame("the same text keeps the place and what is written about it", open, after(Result.success(Loaded("a", false))).getOrNull())
        assertEquals("b", after(Result.success(Loaded("b", false))).getOrThrow().text)
        assertEquals("the rest of it", false, after(Result.success(Loaded("a", false)), Loaded("a", true)).getOrThrow().partial)
        assertSame(open, after(Result.failure(lost)).getOrNull())
        assertSame("somebody asked for it", lost, after(Result.failure(lost), asked = true).exceptionOrNull())
        assertSame("nothing was open", lost, after(Result.failure(lost), shown = null).exceptionOrNull())
        for (refused in listOf(ToldException("It was deleted."), HttpStatusException(403, null, "no", null), TooLargeException(9), IllegalStateException())) {
            assertSame("a refusal is an answer", refused, after(Result.failure(refused)).exceptionOrNull())
        }
    }

    @Test
    fun `an open file outlives a lost connection and leaves only when it is refused`() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        Graph(activity, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        var online by mutableStateOf(true)
        var round by mutableIntStateOf(0)
        var asked = 0
        var answer: () -> AssetUrl = { throw IOException("lost") }
        lateinit var shown: AssetState
        activity.setTestContent { shown = rememberAddress("file", online, round, { null }) { asked++; answer() } }
        fun settle() = repeat(8) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
        fun blink() { online = false; settle(); online = true; settle() }

        settle()
        assertNotNull("nothing was open yet, so the failure is said", shown.error)
        answer = { AssetUrl("one", Long.MAX_VALUE, null) }
        blink()
        assertEquals("one" to null, shown.url?.url to shown.error)

        val before = asked
        answer = { AssetUrl("two", Long.MAX_VALUE, null) }
        online = false
        settle()
        assertEquals("one", shown.url?.url)
        blink()
        assertEquals("one" to before, shown.url?.url to asked)

        answer = { throw IOException("lost") }
        round = 1
        settle()
        assertNotNull("it was asked for again, so the failure is said", shown.error)
        answer = { AssetUrl("three", Long.MAX_VALUE, null) }
        blink()
        assertEquals("three" to null, shown.url?.url to shown.error)
        round = 2
        answer = { throw ToldException("It was deleted.") }
        blink()
        assertNull(shown.url)
        assertEquals("It was deleted.", shown.error)
    }

    @Test
    fun `a new signature shares the same file but names alone never identify a picture`() {
        val app = RuntimeEnvironment.getApplication()
        val signed = AssetUrl("https://server.example/signed/one", 0, "7", cacheTag = "first-pairing")
        val photo = workspaceAsset("one", "/home", "logo.png", "shop")
        fun request(ref: AssetRef, address: AssetUrl = signed) = ImageRequest.Builder(app).signedAsset(ref, address).build()
        val original = request(photo)
        assertNotNull(original.diskCacheKey)
        assertNotNull(original.memoryCacheKey)
        val renewed = request(photo, signed.copy(url = "https://server.example/signed/two"))
        assertEquals(original.diskCacheKey, renewed.diskCacheKey)
        assertEquals(original.memoryCacheKey, renewed.memoryCacheKey)
        assertNotEquals(original.data, renewed.data)
        assertFalse(original.diskCacheKey!!.contains("/signed/"))
        val others = listOf(
            request(workspaceAsset("two", "/home", "logo.png", "shop")),
            request(workspaceAsset("one", "/other", "logo.png", "shop")),
            request(workspaceAsset("one", "/home", "logo.png", "other")),
            request(photo, signed.copy(cacheTag = "next-pairing")),
            request(photo, signed.copy(revision = "8")),
            request(AssetRef.attachment("one", "logo.png")),
        )
        for (different in others) {
            assertNotEquals(original.memoryCacheKey, different.memoryCacheKey)
            assertNotEquals(original.diskCacheKey, different.diskCacheKey)
        }
    }
}
