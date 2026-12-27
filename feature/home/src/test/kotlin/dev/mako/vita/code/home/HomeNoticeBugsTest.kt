package dev.mako.vita.code.home

import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeNoticeBugsTest {
    @Test
    fun `the reconnect notice waits for one uninterrupted gap of 800 milliseconds`() {
        val ui = HomeUi()
        val notice = LinkNotice("Reconnecting", LinkNotice.Kind.Trying)
        val pending = mutableStateOf<LinkNotice?>(null)
        val main = shadowOf(Looper.getMainLooper())
        HomeStage { WaitForNotice(ui, pending.value, kept = null, told = false) }.use { stage ->
            fun show(value: LinkNotice?) {
                pending.value = value
                stage.frame(0)
            }
            repeat(3) {
                show(notice)
                main.idleFor(Duration.ofMillis(640))
                assertNull(ui.notice)
                show(null)
                main.idleFor(Duration.ofMillis(300))
                assertNull(ui.notice)
            }
            show(notice)
            main.idleFor(Duration.ofMillis(799))
            assertNull(ui.notice)
            main.idleFor(Duration.ofMillis(1))
            assertEquals(notice, ui.notice)
            show(null)
            assertNull(ui.notice)
        }
    }

    @Test
    fun `the approval code fits after a long computer name at large type`() = HomeStage {
        Notice(LinkNotice(say(R.string.home_notice_approve, "Development computer in the upstairs office", "123456"), LinkNotice.Kind.NeedsYou)) {}
    }.use { stage ->
        stage.font = 2f
        stage.watch(200)
        assertTrue(stage.words().toString(), stage.whole("123456"))
    }
}
