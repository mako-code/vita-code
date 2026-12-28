package dev.mako.vita.code.connect

import android.Manifest
import android.content.ComponentName
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.theme.VitaTheme
import java.time.Duration
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

/** What the page about notifications says and offers while pushes are on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-420dpi")
class PushSettingsTest {
    private object Nowhere : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private lateinit var activity: ComponentActivity
    private val controllers = ArrayList<ActivityController<ComponentActivity>>()
    private val graphs = ArrayList<Graph>()

    /** The next test may run in the same process. */
    @After fun end() {
        controllers.forEach { it.pause().stop().destroy() }
        graphs.forEach { it.scope.cancel() }
    }

    private fun shown(offered: Boolean): Graph {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().also { controllers += it }.get()
        val graph = Graph(activity, CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })).also { graphs += it }
        graph.prefs[AlertPrefs.alerts] = true
        graph.prefs[AlertPrefs.push] = true
        PushOffer.of(graph).available.value = offered
        activity.setTestContent { VitaTheme { CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides Nowhere) { NotificationSettings({}, relay = { dev.mako.vita.code.ui.kit.ValueRow("Relay") { } }) } } }
        turn()
        return graph
    }

    private fun turn() = repeat(40) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        roots().forEach { it.measureAndLayoutForTest() }
    }

    private fun roots(view: View = activity.window.decorView): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun row(title: String): SemanticsNode? = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
        .lastOrNull { node -> node.config.getOrNull(SemanticsActions.OnClick) != null && node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == title } }

    private fun word(id: Int) = activity.getString(id)

    @Test
    fun `the ongoing notification stays a choice of its own while pushes are on`() {
        val graph = shown(offered = true)
        fun ongoing() = row(word(R.string.connect_ongoing))!!.config
        assertNull("it can be switched", ongoing().getOrNull(SemanticsProperties.Disabled))
        assertEquals(word(dev.mako.vita.code.core.R.string.core_on), ongoing().getOrNull(SemanticsProperties.StateDescription))
        assertTrue("and says what it does", ongoing()[SemanticsProperties.Text].any { it.text == word(R.string.connect_ongoing_about) })
        ongoing()[SemanticsActions.OnClick].action!!()
        turn()
        assertFalse(graph.prefs[AlertPrefs.ongoing])
        assertEquals(word(dev.mako.vita.code.core.R.string.core_off), ongoing().getOrNull(SemanticsProperties.StateDescription))
    }

    private fun says(text: String) = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } }

    @Test
    fun `a computer that is reached without encryption is told apart, with what brings its pushes`() {
        val offer = PushOffer.of(shown(offered = true))
        offer.without.value = listOf("Studio", "Laptop")
        offer.open.value = listOf("Studio")
        turn()
        assertTrue(says("No push from Studio: reached without encryption here. T3 Connect or Tailscale brings pushes."))
        assertTrue("the other one has another reason", says("No push from Laptop. This phone stays connected as set below."))
        offer.open.value = emptyList()
        turn()
        assertTrue(says("No push from Studio and Laptop. This phone stays connected as set below."))
    }

    @Test
    fun `without a relay there is no switch for pushes`() {
        shown(offered = false)
        assertNull(row(word(R.string.push_wake)))
        PushOffer.of(shown(offered = true)).available.value.let(::assertTrue)
        assertTrue(row(word(R.string.push_wake)) != null)
    }

    @Test
    fun `without a relay staying connected can be chosen, and comes before what most people do not need`() {
        val graph = shown(offered = false)
        PushOffer.of(graph).desk.value = object : RelayDesk {
            override suspend fun use(text: String, password: String): RelayTrouble? = null
            override suspend fun remove() = Unit
        }
        turn()
        val (working, always) = word(R.string.connect_while_working) to word(R.string.connect_always)
        for (name in listOf(working, always)) assertNull("$name can be touched", row(name)!!.config.getOrNull(SemanticsProperties.Disabled))
        assertTrue(says("Hears about work started anywhere. Uses a little more battery."))
        assertTrue(row(always)!!.boundsInRoot.top < row("Relay")!!.boundsInRoot.top)
        row(always)!!.config[SemanticsActions.OnClick].action!!()
        turn()
        assertEquals(Keep.Always, graph.prefs[AlertPrefs.keep])
        // With pushes from every computer there is nothing to choose, and what is off stands below what is on.
        PushOffer.of(graph).available.value = true
        turn()
        assertTrue(row("Relay")!!.boundsInRoot.top < roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.last { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == always } }.boundsInRoot.top)
    }
}
