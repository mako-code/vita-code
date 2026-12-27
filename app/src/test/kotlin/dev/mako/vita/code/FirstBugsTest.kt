package dev.mako.vita.code

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.first.NoticesPage
import dev.mako.vita.code.first.rememberFirstLight
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.theme.VitaTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w891dp-h411dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstBugsTest {
    @Test
    fun `the notification question and its last button are reachable in split screen`() = with(Phone()) {
        var done = false
        activity.setContent {
            CompositionLocalProvider(LocalGraph provides graph) {
                VitaTheme(graph.prefs) {
                    Box(Modifier.height(180.dp)) { NoticesPage(rememberFirstLight(false)) { done = true } }
                }
            }
        }
        turn(500)
        assertTrue(places(activity.getString(R.string.first_notices)).isNotEmpty())
        views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
            .firstNotNullOf { it.config.getOrNull(SemanticsActions.ScrollBy)?.action }(0f, 10_000f)
        turn(900)
        val later = activity.getString(R.string.first_not_now)
        assertTrue(places(later).isNotEmpty())
        tap(later)
        assertTrue(done)
        end()
    }
}
