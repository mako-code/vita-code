package dev.mako.vita.code.review

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.loadFrom
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.review.Forge
import java.io.IOException
import java.time.Duration
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the page of a pull request fetches by itself. Anybody who may comment there can write a picture into it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForgePicturesTest {
    @After fun resetImageLoader() = SingletonImageLoader.reset()

    /** Every address the image loader was asked for. Nothing is fetched. */
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    private lateinit var window: View

    private fun roots(view: View = window): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun nodes(): List<SemanticsNode> = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
    private fun said(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun words() = nodes().flatMap(::said)

    private fun turn(ms: Long) = repeat((ms / 16 + 1).toInt()) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        roots().forEach { it.measureAndLayoutForTest() }
    }

    /** The loader works on other threads. Goes on until [met], or for some seconds at most. */
    private fun until(met: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!met() && System.currentTimeMillis() < end) {
            turn(16)
            Thread.sleep(4)
        }
    }

    @Test fun `a stranger's picture waits for a tap, the code host's own loads`() {
        val place = ForgePlace("e", Forge.GitHub, "https://github.com/acme/shop/pull/7", "/Users/sam/shop", "acme/shop")
        val stranger = "https://pictures.example/github.png?d=secret"
        val attached = "https://github.com/user-attachments/assets/1b2c"
        assertEquals("pictures.example", strangerOf(stranger, place))
        for (own in listOf(attached, "https://private-user-images.githubusercontent.com/1/2.png?jwt=x", "https://github.com/acme/shop/raw/main/shot.png")) assertNull(own, strangerOf(own, place))
        val hosted = place.copy(forge = Forge.GitLab, url = "https://git.acme.example/acme/shop/-/merge_requests/7")
        assertNull("the code host itself", strangerOf("https://git.acme.example/acme/shop/uploads/abc/shot.png", hosted))
        assertEquals("git.acme.example.pictures.example", strangerOf("https://git.acme.example.pictures.example/p.png", hosted))

        val app = RuntimeEnvironment.getApplication()
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(app).components {
                add(Interceptor { chain -> asked += chain.request.data.toString(); ErrorResult(null, chain.request, IOException("No network in tests")) })
            }.build(),
        )
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val graph = Graph(controller.get(), scope)
            controller.get().setTestContent {
                VitaTheme(true) {
                    CompositionLocalProvider(LocalGraph provides graph) {
                        Column {
                            MediaView(ForgeMedia(stranger, "Chart", false), place, Modifier.fillMaxWidth()) {}
                            MediaView(ForgeMedia(attached, "Shot", false), place, Modifier.fillMaxWidth()) {}
                        }
                    }
                }
            }
            window = controller.get().window.decorView
            // Both are on the page from the start, and the stranger's comes first. By the time the other one was
            // asked for, and some time after, it would have been too.
            until { asked.any { "user-attachments" in it } && loadFrom("pictures.example") in words() }
            turn(1_500)
            Thread.sleep(100)
            turn(100)
            assertEquals("A stranger's picture is not fetched before a tap", emptyList<String>(), asked.filter { "pictures.example" in it })
            assertTrue("The code host's own pictures load as before: $asked", asked.any { "user-attachments" in it })
            assertTrue("It names its host: ${words()}", loadFrom("pictures.example") in words())

            val tile = generateSequence(nodes().first { loadFrom("pictures.example") in said(it) }) { it.parent }.first { it.config.getOrNull(SemanticsActions.OnClick)?.action != null }
            tile.config[SemanticsActions.OnClick].action!!()
            until { asked.any { "pictures.example" in it } && loadFrom("pictures.example") !in words() }
            turn(1_500)
            assertTrue("After the tap it is asked for: $asked", asked.any { "pictures.example" in it })
            assertTrue(loadFrom("pictures.example") !in words())
        } finally {
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }
}
