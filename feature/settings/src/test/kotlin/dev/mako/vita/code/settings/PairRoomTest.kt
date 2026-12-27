package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.protocol.PairingTarget
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w440dp-h268dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PairRoomTest {
    @Test
    fun `a short window leaves room to read a refusal and reach every way to recover`() {
        val page = StrandPage(font = 1.3f) {
            Scanner(
                title = "Connect your computer",
                found = PairingTarget("http://192.168.1.20:3773/".toHttpUrl(), "X"),
                wrong = false, busy = false, problem = Refusal("Unable to reach this computer."), looking = true,
                onClose = {}, onRead = {}, onConnect = {}, onAgain = {}, onPicture = {}, onPaste = {}, onType = {}, onSignIn = null,
            ) {}
        }
        try {
            page.turn(40)
            fun nodes() = page.semantics.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
            val resources = page.root.resources
            val wanted = mutableSetOf("Connect your computer", "Unable to reach this computer.",
                resources.getString(R.string.settings_pair_retry), resources.getString(R.string.settings_pair_scan_again),
                resources.getString(R.string.settings_pair_type))
            val scroll = nodes().first { SemanticsProperties.VerticalScrollAxisRange in it.config }
            page.shot("pair-short-start")
            val height = scroll.boundsInRoot.height
            assertTrue("the page has only $height pixels to show the problem", height > 90)
            repeat(20) {
                for (node in nodes()) {
                    if (node.boundsInRoot.height >= node.size.height - 1 && node.size.height > 0) {
                        node.config.getOrNull(SemanticsProperties.Text)?.forEach { wanted.remove(it.text) }
                    }
                }
                if (wanted.isEmpty()) return
                scroll.config[SemanticsActions.ScrollBy].action!!(0f, height * 0.55f)
                page.turn(38)
            }
            assertTrue("never fully visible $wanted", wanted.isEmpty())
        } finally {
            page.shot("pair-short-end")
            page.end()
        }
    }
}
