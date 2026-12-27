package dev.mako.vita.code.composer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Insets
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.animation.PathInterpolator
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.DockHeight
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.theme.Vita
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** How high the upper edge of the box stood in every frame of one movement, in dp from the lower edge of the screen. */
internal class Take(val name: String, /** How often it was told to turn around. */ private val turns: Int, val top: List<Float>, /** The same above the keyboard, which has a speed of its own. */ private val box: List<Float>) {
    /** How often [way] turned around by more than a hair, which a spring that settles does not do. */
    private fun turns(way: List<Float>): Int {
        var turns = 0
        var going = 0
        var far = way.first()
        for (at in way) {
            val by = at - far
            if (going == 0) { if (abs(by) > Hair) { going = if (by > 0) 1 else -1; far = at } }
            else if (by * going > 0) far = at
            else if (abs(by) > Hair) { turns++; going = -going; far = at }
        }
        return turns
    }

    /** The largest step from one frame to the next, as a share of the whole way, where that is long enough to be seen. */
    private fun leap(way: List<Float>): Float {
        val whole = way.max() - way.min()
        return if (whole < 12f) 0f else way.zipWithNext { a, b -> abs(b - a) }.max() / whole
    }

    val turned: Int get() = turns(top)
    val leapt: Float get() = leap(box)
    val calm: Boolean get() = turned <= turns && leapt < Leap

    override fun toString() = "%-34s %4.0f → %4.0f  (%4.0f … %4.0f)  turns %d  leap %.2f%s".format(name, top.first(), top.last(), top.min(), top.max(), turned, leapt, if (calm) "" else "   <<<  ${top.map { it.roundToInt() }}")

    companion object {
        private const val Hair = 2f

        /** The springs of the app never go further than this in 16 ms, also when they are turned around half way. */
        const val Leap = 0.32f
    }
}

/** Watches the message box of one thread on a [Stage], with a keyboard that comes and goes as Android's does. */
internal class Film(private val stage: Stage) {
    val now = NowState()
    val takes = ArrayList<Take>()
    private var height: DockHeight? = null
    private var density = Density(1f)
    private val root: View get() = stage.window()
    private var keyboard = 0f
    private val tall by lazy { root.height * 0.38f }
    private var moving: WindowInsetsAnimation? = null

    fun open(host: EnvironmentConnection, id: String = "t", above: Boolean = true, onNow: () -> Unit = {}) = stage.show {
        val at = LocalDockHeight.current
        val here = LocalDensity.current
        SideEffect { height = at; density = here }
        Box(Modifier.fillMaxSize()) {
            if (above) Text((1..14).joinToString("\n\n") { "Every new message rebuilt the whole list, so a fast fling fought with the work behind it." }, Vita.type.body, Modifier.padding(24.dp))
            Box(Modifier.align(Alignment.BottomCenter)) { ChatDock(host.id, id, host.thread(id), now, onNow = { onNow() }) }
        }
    }

    private fun insets(bottom: Float) = WindowInsets.Builder().setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, bottom.roundToInt())).setVisible(WindowInsets.Type.ime(), bottom > 0).build()

    /** Android says at once where the keyboard will be, and then how far it has come. */
    fun begin(shown: Boolean) {
        val to = if (shown) tall else 0f
        val move = WindowInsetsAnimation(WindowInsets.Type.ime(), PathInterpolator(0.2f, 0f, 0f, 1f), 285)
        moving = move
        root.dispatchWindowInsetsAnimationPrepare(move)
        root.dispatchApplyWindowInsets(insets(to))
        root.dispatchWindowInsetsAnimationStart(move, WindowInsetsAnimation.Bounds(Insets.NONE, Insets.of(0, 0, 0, tall.roundToInt())))
        val from = keyboard
        frames.clear()
        val ease = PathInterpolator(0.2f, 0f, 0f, 1f)
        val count = (285_000_000.0 / stage.frameTime.toNanos()).roundToInt()
        for (step in 1..count) frames += from + (to - from) * ease.getInterpolation(step / count.toFloat())
        progress(from)
    }

    private val frames = ArrayDeque<Float>()

    private fun progress(at: Float) {
        keyboard = at
        root.dispatchWindowInsetsAnimationProgress(insets(at), listOf(moving!!))
    }

    private fun step() {
        val next = frames.removeFirstOrNull() ?: return
        progress(next)
        if (frames.isEmpty()) { root.dispatchWindowInsetsAnimationEnd(moving!!); moving = null }
    }

    /** What the box takes of the lower edge at this moment, in dp. */
    fun taken(): Float = with(density) { height!!.px(this).toDp().value }

    /** Does [act] and watches what the box does then. [during] is told the number of each frame. */
    fun take(name: String, count: Int = 56, turns: Int = 0, during: (Int) -> Unit = {}, act: () -> Unit): Take {
        val top = arrayListOf<Float>()
        val box = arrayListOf<Float>()
        val strip = if (Folder != null) ArrayList<Bitmap>() else null
        fun look(frame: Int) {
            top += taken()
            box += top.last() - with(density) { keyboard.toDp().value }
            if (strip != null && frame % 2 == 0 && frame <= 34) strip += picture()
        }
        look(0)
        act()
        for (frame in 1..count) {
            during(frame)
            step()
            stage.turn(1)
            look(frame)
        }
        strip?.let { save(name, it) }
        return Take(name, turns, top, box).also { takes += it }
    }

    /** Keeps [pictures] of the box alone, one after every [each] frames. */
    fun strip(name: String, pictures: Int, each: Int) {
        if (Folder == null) return
        save(name, List(pictures) { repeat(each) { stage.turn(1) }; picture(0.3f) }, across = 9)
    }

    /** The lower part of the screen at half its size. */
    private fun picture(share: Float = 0.62f): Bitmap {
        val high = (root.height * share).toInt()
        return Bitmap.createBitmap(root.width / 2, high / 2, Bitmap.Config.ARGB_8888).also { small ->
            Canvas(small).apply { scale(0.5f, 0.5f); translate(0f, (high - root.height).toFloat()) }.let(root::draw)
        }
    }

    private fun save(name: String, all: List<Bitmap>, across: Int = 6) {
        val (wide, high) = all.first().run { width to height }
        val sheet = Bitmap.createBitmap(across * (wide + 8), ((all.size + across - 1) / across) * (high + 8), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(0xFFFF00FF.toInt()) }
        all.forEachIndexed { index, one ->
            val x = index % across * (wide + 8)
            val y = index / across * (high + 8)
            canvas.drawBitmap(one, null, Rect(x, y, x + wide, y + high), Paint())
        }
        Folder!!.mkdirs()
        File(Folder, name.replace(Regex("[^A-Za-z0-9]+"), "-").trim('-') + ".png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    fun tell() = takes.forEach { println("film $it") }

    companion object {
        private val Folder = System.getenv("VITA_PICTURES")?.let(::File)
    }
}
