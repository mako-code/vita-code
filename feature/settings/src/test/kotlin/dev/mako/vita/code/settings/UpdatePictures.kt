package dev.mako.vita.code.settings

import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** VITA_UPDATES=1 VITA_PICTURES=<folder> with --tests '*UpdatePictures'. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpdatePictures {
    @Test fun states() {
        assumeTrue(System.getenv("VITA_UPDATES") == "1")
        val current = AppUpdateState("0.12.1", checked = true, lastSuccess = 1767268800000L)
        val next = current.copy(available = "0.13.0", size = 28_915_712,
            notes = listOf("•  Resume interrupted downloads.", "•  Keep your place when reopening a chat."))
        val source = object : AppUpdates {
            override val state = MutableStateFlow(current)
            override fun check() = Unit
            override fun download() = Unit
            override fun install() = Unit
            override fun confirmed(intent: Intent, launched: Boolean) = Unit
            override fun seen() = Unit
        }
        for (dark in listOf(true, false)) for (scale in listOf(1f, 2f)) {
            val theme = if (dark) "dark" else "light"
            val page = StrandPage(dark, scale) {
                CompositionLocalProvider(LocalUpdates provides source) { UpdatesPage {} }
            }
            try {
                for ((name, state) in listOf(
                    "current" to current, "available" to next,
                    "downloading" to next.copy(bytes = 12_789_000, stage = UpdateStage.Downloading),
                    "ready" to next.copy(stage = UpdateStage.Ready),
                    "refused" to current.copy(problem = UpdateProblem.Signer, refusedVersion = "0.13.0"),
                    "permission" to next.copy(stage = UpdateStage.Permission),
                    "offline" to current.copy(checked = false, problem = UpdateProblem.Offline, stale = true),
                )) {
                    source.state.value = state
                    page.turn(80)
                    page.shot("$name-$theme-$scale")
                }
            } finally { page.end() }
        }
    }
}
