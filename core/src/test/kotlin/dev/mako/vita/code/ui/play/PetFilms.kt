package dev.mako.vita.code.ui.play

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import dev.mako.vita.protocol.play.WearId
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Film strips and raw 120 Hz BGRA frames from the production drawing code. Only written on request. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PetFilms {
    private val pen = PetPen()
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG)
    private val context = RuntimeEnvironment.getApplication()
    private fun shades(dark: Boolean, set: WaveSet) =
        Shades(vitaColors(context, Tint.Anthracite, dark), waveLook(context, WaveChoice(set), dark = true).colors)

    private fun ready(pet: Pet) = PetLife(false, pet).apply { repeat(240) { mood.step(Each) } }

    private fun Canvas.pose(life: PetLife, look: Look, palette: Shades, width: Float, y: Float, scale: Float) {
        val pet = life.pet!!
        val x = width / 2f + (pet.left - pet.right) * scale * 0.3f
        drawColor(palette.ground or Opaque)
        pen.behind(this, palette, pet, life, x, y, scale, 1f, look)
        bar.color = palette.sheet or Opaque
        drawRect(0f, y, width, y + 25f * scale, bar)
        pen.before(this, palette, pet, life, x, y, scale, 1f, look)
    }

    private fun Bitmap.save(folder: File, name: String) {
        File(folder, "$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `all four forms in motion and each answer`() {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        val dark = shades(true, WaveSet.Mako)
        val light = shades(false, WaveSet.Mako)
        val moments = intArrayOf(0, 10, 23, 39, 61, 83, 112, 166)
        val width = 300
        val height = 216
        val sheet = Bitmap.createBitmap(width * moments.size, height * Pet.entries.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        label.textSize = 23f
        for (take in 0..8) {
            val name = when (take) {
                0 -> "petting"
                1, 2, 3 -> "tap-$take"
                4 -> "quick-taps"
                else -> "review/form-${take - 5}"
            }
            for (pet in Pet.entries) {
                val life = ready(pet)
                val look = Look(if (take < 5) 3 else take - 5)
                val choice = Reactions(pet)
                val action = when (take) {
                    0 -> null
                    in 1..3 -> List(take) { choice.choose(it * 800L, Feeling.Idle, look) }.last()
                    else -> List(3) { choice.choose(it * 180L, Feeling.Idle, look) }.last()
                }
                val palette = if (take == 2 || take == 4 || take == 6 || take == 8) light else dark
                var at = 0
                for ((column, time) in moments.withIndex()) {
                    val frame = if (take == 0) time * 3 else time
                    while (at < frame) {
                        if (take == 0) petting(life.mood, at)
                        else if (at == 0) life.mood.answer(action!!, false)
                        life.mood.step(Each)
                        at++
                    }
                    val count = canvas.save()
                    canvas.translate(column * width.toFloat(), pet.ordinal * height.toFloat())
                    canvas.clipRect(0, 0, width - 3, height - 3)
                    canvas.pose(life, look, palette, width.toFloat(), height - 50f, 2.625f)
                    label.color = palette.ink or Opaque
                    if (column == 0) canvas.drawText(pet.title, 16f, height - 15f, label)
                    if (column == 1 && action != null) canvas.drawText(action.name, 16f, height - 15f, label)
                    canvas.restoreToCount(count)
                }
            }
            sheet.save(folder, name)
        }
    }

    /** Eight poses per act at six pixels per dp. Keep form, palette and timing independent. */
    @Test
    fun `inspect the joints and the order of the layers`() {
        val wanted = System.getenv("VITA_LAYERS")?.split(",") ?: return
        val folder = File(checkNotNull(System.getenv("VITA_PICTURES")), "layers")
        val times = floatArrayOf(0f, 0.13f, 0.26f, 0.39f, 0.51f, 0.63f, 0.76f, 0.9f)
        val hold = intArrayOf(0, 30, 90, 160, 202, 220, 244, 300)
        val width = 104 * 6
        val height = 68 * 6
        val sheet = Bitmap.createBitmap(width * times.size, height * 5, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        label.textSize = 21f
        for (pet in Pet.entries.filter { it.title in wanted || "all" in wanted }) {
            val acts = Reactions(pet).choices
            for (stage in listOf(0, 3, 1)) for (dark in listOf(true, false)) {
                if (stage == 1 && (pet != Pet.Soot || !dark)) continue
                val look = if (stage == 1) Look(stage, setOf(WearId("scarf"))) else Look(stage)
                val palette = shades(dark, WaveSet.Mako)
                val form = when (stage) { 0 -> "first"; 1 -> "scarf"; else -> "last" }
                val theme = if (dark) "dark" else "light"
                sheet.eraseColor(palette.ink or Opaque)
                for (row in 0..4) {
                    val life = ready(pet)
                    val action = acts.getOrNull(row)
                    var at = 0
                    for (column in times.indices) {
                        val frame = if (action == null) hold[column] else (times[column] * action.duration * 120).toInt()
                        while (at < frame) {
                            if (action == null) {
                                if (at == 0) life.change { stroke(-0.2f, 0.8f) }
                                if (at == 204) life.change { leave() }
                            } else if (at == 0) life.mood.answer(action, false, -0.27f, 0.72f)
                            life.mood.step(Each)
                            at++
                        }
                        val count = canvas.save()
                        canvas.translate(column * width.toFloat(), row * height.toFloat())
                        canvas.clipRect(0, 0, width - 2, height - 2)
                        canvas.pose(life, look, palette, width.toFloat(), 300f, 6f)
                        label.color = palette.faint or Opaque
                        val name = if (column == 0) action?.name ?: "Hold" else at.toString()
                        canvas.drawText(name, 14f, height - 13f, label)
                        canvas.restoreToCount(count)
                    }
                }
                sheet.save(folder, "${pet.title}/$form-$theme")
            }
        }
        sheet.recycle()
    }

    private fun petting(mood: Mood, frame: Int) {
        when (frame) {
            in 0..350 -> mood.stroke(kotlin.math.sin(frame * 0.028f) * 0.72f, 0.7f + 0.2f * kotlin.math.cos(frame * 0.024f), if (frame < 140) 0.7f else 0.12f)
            351 -> mood.leave()
        }
    }

    @Test
    fun `two short films`() {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        folder.mkdirs()
        val frame = Bitmap.createBitmap(720, 448, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        val pixels = IntArray(frame.width * frame.height)
        val bytes = ByteBuffer.allocate(frame.byteCount).order(ByteOrder.LITTLE_ENDIAN)
        val bgra = bytes.asIntBuffer()
        val look = Look(3)
        for (pet in listOf(Pet.Tod, Pet.Fold)) {
            val palette = if (pet == Pet.Tod) shades(true, WaveSet.Ember) else shades(false, WaveSet.Mako)
            val life = ready(pet)
            File(folder, "${pet.title}.bgra").outputStream().buffered().use { out ->
                repeat(840) { i ->
                    if (i in 48..399) petting(life.mood, i - 48)
                    if (i == 483 || i == 627 || i == 654 || i == 681) life.tap(look, i * 1_000L / 120)
                    life.mood.step(Each)
                    canvas.pose(life, look, palette, 720f, 351f, 5.85f)
                    frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
                    bgra.rewind()
                    bgra.put(pixels)
                    out.write(bytes.array())
                }
            }
        }
    }

    /** A tail or a wing must fit even between two frames chosen for a strip. Ignore the soft edge of a glow. */
    private fun checkFrame(pixels: IntArray, pet: Pet, frame: Int, shades: Shades) {
        fun checkPixel(index: Int, background: Int) {
            val color = pixels[index]
            if (color == (background or Opaque)) return
            val difference = abs(Color.red(color) - Color.red(background)) +
                abs(Color.green(color) - Color.green(background)) +
                abs(Color.blue(color) - Color.blue(background))
            check(difference <= 120) { "$pet reaches the border at frame $frame, pixel $index" }
        }
        for (x in 0 until 288) {
            checkPixel(x, shades.ground)
            checkPixel(pixels.size - 1 - x, shades.sheet)
        }
        for (y in 1 until 191) {
            val background = if (y < 141) shades.ground else shades.sheet
            checkPixel(y * 288, background)
            checkPixel(y * 288 + 287, background)
        }
    }

    /** Full speed, no names or hints. 96 × 64 dp at three pixels per dp. */
    @Test
    fun `a hand on the edge`() {
        val folder = System.getenv("VITA_PICTURES")?.let { File(it, "acts") } ?: return
        val chosen = System.getenv("VITA_ACTS")?.split(",") ?: return
        folder.mkdirs()
        val frame = Bitmap.createBitmap(288, 192, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        val pixels = IntArray(frame.width * frame.height)
        val bytes = ByteBuffer.allocate(frame.byteCount).order(ByteOrder.LITTLE_ENDIAN)
        val bgra = bytes.asIntBuffer()
        for (pet in Pet.entries.filter { it.title in chosen }) {
            val palette = shades(pet != Pet.Burr && pet != Pet.Glim, WaveSet.Mako)
            val look = if (pet == Pet.Soot) Look(1, setOf(WearId("scarf"))) else Look(3)
            val life = ready(pet)
            File(folder, "${pet.title}.bgra").outputStream().buffered().use { out ->
                repeat(1_560) { i ->
                    when (i) {
                        60, 300, 540, 1170, 1192, 1214, 1236 -> life.tap(look, i * 1_000L / 120, -0.27f, 0.72f)
                        804 -> life.change { stroke(-0.2f, 0.8f) }
                        1008 -> life.change { leave() }
                    }
                    if (!life.mood.still) life.mood.step(Each)
                    canvas.pose(life, look, palette, 288f, 141f, 3f)
                    frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
                    checkFrame(pixels, pet, i, palette)
                    bgra.rewind()
                    bgra.put(pixels)
                    out.write(bytes.array())
                }
            }
        }
    }

    private companion object {
        const val Each = 1f / 120
        const val Opaque = -0x1000000
    }
}
