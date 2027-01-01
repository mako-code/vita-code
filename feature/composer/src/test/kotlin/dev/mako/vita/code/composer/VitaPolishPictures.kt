package dev.mako.vita.code.composer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.mako.vita.code.PicturesOnRequest
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.theme.Vita
import java.io.File
import java.time.Duration
import org.junit.Test
import org.junit.runner.RunWith

/** Real hold, rewrite and undo affordance, with a local example answer. Output is 30 fps. */
@RunWith(PicturesOnRequest::class)
internal class VitaPolishPictures : CardTest() {
    @Test fun polish() = with(stage) {
        val folder = File(System.getenv("VITA_PICTURES")!!, "polish").apply { mkdirs() }
        val rough = "keep cart if payment fails. test it"
        val clear = "Keep the cart when payment fails. Add a regression test."
        graph.prefs[ComposerPrefs.holdHint] = true
        graph.prefs[PlayPrefs.pet] = Pet.Soot
        offer(Three)
        mac.thread("t", """{"modelSelection":{"instanceId":"codex","model":"astra"},"providerInstanceId":"codex"}""", "{}")
        show {
            Box(Modifier.fillMaxSize().background(Vita.colors.ground), contentAlignment = Alignment.BottomCenter) {
                ChatDock(host.id, "t", host.thread("t"), now)
            }
        }
        until("the message box") { sees("Reply") || sees("Ask anything") }
        type(rough)
        turn(800)
        val root = window()
        val height = (root.resources.displayMetrics.density * 305).toInt()
        val bitmap = Bitmap.createBitmap(root.width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { translate(0f, (height - root.height).toFloat()) }
        frameTime = Duration.ofNanos(1_000_000_000L / 60)
        val send = place("Send").center
        try {
            repeat(216) { n ->
                when (n) {
                    34 -> finger(MotionEvent.ACTION_DOWN, send.x, send.y)
                    57 -> finger(MotionEvent.ACTION_UP, send.x, send.y)
                    107 -> {
                        check(smart.asked.any { it.second == rough })
                        smart.finishes("polish:" + Drafts.thread(host.id, "t"), clear)
                    }
                }
                repeat(2) { turn(1) }
                root.draw(canvas)
                File(folder, "%04d.png".format(n)).outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            check(draft().string == clear && canTap("Send"))
            check(mac.asked("message.dispatch").isEmpty())
        } finally {
            bitmap.recycle()
        }
    }
}
