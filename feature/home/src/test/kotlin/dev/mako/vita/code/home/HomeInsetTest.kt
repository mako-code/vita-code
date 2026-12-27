package dev.mako.vita.code.home

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Insets
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.theme.vitaColors
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What stands at the bottom of the screen: clear of the system's bar and of the tabs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeInsetTest {
    private object Nowhere : Navigator {
        override fun open(route: Route, origin: androidx.compose.ui.geometry.Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @androidx.compose.runtime.Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private fun owner(view: View): View? = if (view is RootForTest) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { owner(group.getChildAt(it)) } }

    /** The test's own frames, since those of the system end every animation at once here. */
    private val clock = BroadcastFrameClock()
    private var time = 0L

    private fun frame(root: View?) {
        val looper = shadowOf(Looper.getMainLooper())
        Snapshot.sendApplyNotifications()
        looper.idleFor(Duration.ofMillis(16))
        time += 16_000_000
        clock.sendFrame(time)
        looper.idle()
        (root as? RootForTest)?.measureAndLayoutForTest()
    }

    private fun rest(root: View? = null) = repeat(60) { frame(root) }

    private fun nodes(root: View): List<SemanticsNode> {
        fun under(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::under)
        return under((root as RootForTest).semanticsOwner.unmergedRootSemanticsNode)
    }

    private fun picture(root: View, name: String): Bitmap {
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        System.getenv("VITA_PICTURES")?.let { folder -> File(folder).mkdirs(); File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) } }
        return picture
    }

    @Test fun `the bar for chosen threads stands above the system's bar`() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.actionBar?.hide()
        activity.window.setDecorFitsSystemWindows(false)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val graph = Graph(activity, scope)
        val dark = mutableStateOf(false)
        val recomposer = Recomposer(Dispatchers.Main + clock)
        val frames = CoroutineScope(Dispatchers.Main + clock)
        frames.launch { recomposer.runRecomposeAndApplyChanges() }
        val page = ComposeView(activity)
        page.setParentCompositionContext(recomposer)
        activity.setContentView(page)
        page.setContent {
            VitaTheme(dark.value) {
                CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides Nowhere, LocalMenus provides remember { Menus() }) {
                    val view = LocalView.current
                    val context = LocalContext.current
                    val inside = rememberCoroutineScope()
                    val parts = remember {
                        val store = HomeStore.of(graph)
                        val ui = HomeUi().apply { selected = setOf("a:1") }
                        val actions = HomeActions(store, ui, Nowhere, HomeFrame(), view, inside)
                        HomeParts(store, ui, actions, MenuMaker(actions, Nowhere, Menus(), { vitaColors(context, Tint.Anthracite, true) }), Nowhere, ThreadRowLayout.Default)
                    }
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground), contentAlignment = Alignment.BottomCenter) {
                        SelectionBar(parts, listOf("a:1", "a:2"))
                    }
                }
            }
        }
        rest()
        val root = checkNotNull(owner(activity.window.decorView))
        val density = root.resources.displayMetrics.density
        // Nothing, the gesture handle, and three buttons.
        for (inset in listOf(0, 24, 48)) {
            dark.value = inset == 48
            val insets = WindowInsets.Builder().setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, (inset * density).toInt())).build()
            root.dispatchApplyWindowInsets(insets)
            rest(root)
            val all = nodes(root)
            val button = generateSequence(all.last { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Settle" } == true }) { it.parent }
                .first { SemanticsActions.OnClick in it.config || SemanticsProperties.Role in it.config || SemanticsProperties.Disabled in it.config }
            picture(root, "select-inset-$inset")
            // 8 dp of ground below the card, as below the bar of the app, and 12 dp inside it.
            assertEquals("above $inset dp", (inset + 8 + 12) * density, root.height - button.boundsInRoot.bottom, 1.5f)
        }
        recomposer.cancel()
        frames.cancel()
        controller.pause().stop().destroy()
        scope.cancel()
    }

    @Test fun `the end of the list follows the bar while it measures, less what the chosen threads take`() {
        var bar = 96.dp
        var taken = 0.dp
        val around = object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 4.dp
            override fun calculateTopPadding() = 8.dp
            override fun calculateRightPadding(layoutDirection: LayoutDirection) = 6.dp
            override fun calculateBottomPadding() = bar
        }
        val room = ListRoom(around) { taken }
        assertEquals(112.dp, room.calculateBottomPadding())
        // Large text makes the bar higher, and nothing is made anew for that.
        bar = 164.dp
        assertEquals(180.dp, room.calculateBottomPadding())
        taken = 200.dp
        assertEquals(16.dp, room.calculateBottomPadding())
        assertEquals(listOf(4.dp, 8.dp, 6.dp), listOf(room.calculateLeftPadding(LayoutDirection.Ltr), room.calculateTopPadding(), room.calculateRightPadding(LayoutDirection.Ltr)))
    }
}
