package dev.mako.vita.code.connect

import android.content.ComponentName
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.LinkPart
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.ConnectAccount
import java.time.Duration
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

private fun phone(): ComponentActivity {
    ShadowChoreographer.setPaused(true)
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    val app = RuntimeEnvironment.getApplication()
    shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    return Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
}

private fun turn() = repeat(60) {
    Snapshot.sendApplyNotifications()
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi")
class ConnectBugsTest {
    @Test
    fun `a long device announcement can still be acknowledged`() {
        val activity = phone()
        lateinit var dialog: RootForTest
        activity.setTestContent {
            VitaTheme {
                Prompt("Devices") {
                    dialog = LocalView.current as RootForTest
                    Text((1..40).joinToString("\n") { "Device $it" }, Vita.type.body)
                    Button(activity.getString(R.string.connect_that_was_me)) {}
                }
            }
        }
        fun nodes() = dialog.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
        turn()
        val scroll = nodes().first { SemanticsProperties.VerticalScrollAxisRange in it.config }
        val range = scroll.config[SemanticsProperties.VerticalScrollAxisRange]
        repeat(6) {
            if (range.value() < range.maxValue()) {
                scroll.config[SemanticsActions.ScrollBy].action!!(0f, scroll.size.height.toFloat())
                turn()
                dialog.measureAndLayoutForTest()
            }
        }
        val button = nodes().single { it.config.getOrNull(SemanticsActions.OnClick) != null }
        assertTrue("button at ${button.boundsInRoot}, scroll ${range.value()} of ${range.maxValue()}", button.boundsInRoot.height >= 48 * activity.resources.displayMetrics.density)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi")
class SignInBugsTest {
    @Test
    fun `the code field is reachable with little room above the keyboard`() {
        val activity = phone()
        lateinit var root: RootForTest
        activity.setTestContent {
            VitaTheme {
                root = LocalView.current as RootForTest
                Box(Modifier.height(80.dp)) {
                    CodeStep("Code", "Check your email", "Digits", false, null, 0, Long.MAX_VALUE, {}) { Resend(0, false) {} }
                }
            }
        }
        fun field() = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).single { it.config.getOrNull(SemanticsActions.SetText) != null }
        turn()
        val scroll = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).first { it.config.getOrNull(SemanticsActions.ScrollBy) != null }
        scroll.config[SemanticsActions.ScrollBy].action?.invoke(0f, field().positionInRoot.y - scroll.positionInRoot.y)
        turn()
        assertTrue("field at ${field().boundsInRoot}", field().boundsInRoot.height >= 48 * activity.resources.displayMetrics.density)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "de-w320dp-h1200dp-420dpi")
class AccountBugsTest {
    private object Nowhere : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    @Test
    fun `copy trace keeps a touch target beside a long retry label`() {
        val activity = phone()
        lateinit var root: RootForTest
        val problem = LinkProblem({ accountUnreachable() }, LinkPart.Relay, LinkTrouble.Network, traceId = "trace")
        val state = AccountView(ConnectAccount("u", "test@example.com", null), problem = problem)
        activity.setTestContent {
            root = LocalView.current as RootForTest
            CompositionLocalProvider(LocalNavigator provides Nowhere, LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                VitaTheme { AccountScreen(state, {}) }
            }
        }
        turn()
        val copy = activity.getString(R.string.connect_copy_trace)
        val button = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).single { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == copy }
        }
        assertTrue("copy at ${button.boundsInRoot}", button.boundsInRoot.width >= 48 * activity.resources.displayMetrics.density)
    }
}
