package dev.mako.vita.code.ui

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import dev.mako.vita.code.ui.strand.Course
import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.RibbonMesh
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.waveLook
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Runs the text of the mesh's own shader, corner by corner, beside what [Ribbon.build] works out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RibbonMeshTest {
    private class Corner(val x: Float, val y: Float, val red: Float, val green: Float, val blue: Float, val alpha: Float)

    /** Says in the colors of six dots what the shader makes of one corner. */
    private val shader = RuntimeShader(
        """
        struct Attributes { float4 a; float4 b; float4 c; };
        struct Varyings { float2 position; float4 shade; float3 spot; };
        uniform float4 atA; uniform float4 atB; uniform float4 atC;
        ${RibbonMesh.Points.replace("Varyings main(", "Varyings corner(")}
        half4 parted(float value) {
            float e = clamp((value + $Off) / $Span, 0.0, 1.0) * 255.0;
            return half4(half(floor(e) / 255.0), half(fract(e)), 0.0, 1.0);
        }
        half4 main(float2 dot) {
            Attributes at;
            at.a = atA; at.b = atB; at.c = atC;
            Varyings v = corner(at);
            if (dot.x < 1.0) return parted(v.position.x);
            if (dot.x < 2.0) return parted(v.position.y);
            if (dot.x < 3.0) return half4(half3(v.shade.rgb), 1.0);
            return half4(half(v.shade.a), 0.0, 0.0, 1.0);
        }
        """,
    )
    private val dots = Bitmap.createBitmap(4, 1, Bitmap.Config.ARGB_8888)

    /** Android refuses shaders of this kind on a picture before it asks the renderer, which can draw them there. */
    private val canvas = object : Canvas(dots) { override fun isHardwareAccelerated() = true }
    private val paint = Paint().apply { blendMode = BlendMode.SRC; isDither = false }
    private val out = IntArray(4)

    private fun send(pose: WavePose, stage: StrandStage): Float {
        val course = Course(2).apply { begin(pose, stage) }
        RibbonMesh.values(pose, stage, course, Ribbon().count(pose, course.low), shader::setFloatUniform)
        shader.setFloatUniform("heads", course.heads)
        shader.setFloatUniform("dyes", pose.dyes)
        return course.threads
    }

    private fun run(at: FloatArray): Corner {
        shader.setFloatUniform("atA", at[0], at[1], at[2], at[3])
        shader.setFloatUniform("atB", at[4], at[5], at[6], at[7])
        shader.setFloatUniform("atC", at[8], at[9], at[10], at[11])
        paint.shader = shader
        canvas.drawRect(0f, 0f, 4f, 1f, paint)
        dots.getPixels(out, 0, 4, 0, 0, 4, 1)
        fun byte(dot: Int, shift: Int) = out[dot] shr shift and 255
        fun place(dot: Int) = (byte(dot, 16) + byte(dot, 8) / 255f) / 255f * Span - Off
        // Compare in screen coordinates, after the mesh canvas translation.
        return Corner(place(0) + RibbonMesh.OriginX, place(1), byte(2, 16) / 255f, byte(2, 8) / 255f, byte(2, 0) / 255f, byte(3, 16) / 255f)
    }

    private fun Ribbon.corner(i: Int): Corner {
        val alpha = (colors[i] ushr 24) / 255f
        fun of(shift: Int) = alpha * (colors[i] shr shift and 255) / 255f
        return Corner(places[i * 2], places[i * 2 + 1], of(16), of(8), of(0), alpha)
    }

    private fun Corner.light(other: Corner) = maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue), abs(alpha - other.alpha))

    private val corners = ArrayList<FloatArray>().also { all -> RibbonMesh.corners { all += it.copyOf() } }

    private fun moment(name: String, dark: Boolean = true, height: Float = 740f, mirrored: Boolean = false, time: Double = 8.0, pose: WavePose.() -> Unit) {
        val stage = StrandStage().apply { width = 1_440f; this.height = height; dp = 3.5f; this.dark = dark; this.mirrored = mirrored }
        val wave = WavePose().apply { begin(time); WavePose.dye(waveLook(RuntimeEnvironment.getApplication(), WaveChoice(WaveSet.Mako), dark).colors, dyes); pose() }
        val ribbon = Ribbon().apply { build(wave, stage) }
        val threads = send(wave, stage)
        val body = corners.count { it[0] == 0f }
        val grid = corners.indexOfFirst { it[0] == 2f || it[0] == 3f }
        fun alike(what: String, old: Corner, new: Corner, light: Corner = old) {
            assertEquals("$name: $what across", old.x, new.x, 0.1f)
            assertEquals("$name: $what down", old.y, new.y, 0.2f)
            assertTrue("$name: $what is lit differently by ${light.light(new)}", light.light(new) < 0.02f)
        }
        for (i in 0 until body step 7) alike("corner $i of the body", ribbon.corner(i), run(corners[i]))
        // Here a thread has seven rows, and there its two edges, with the light of its middle.
        val rows = Ribbon.Across.size
        for (i in 0 until (grid - body) / 2 step 5) for (side in 0..1) {
            val row = body + i * rows
            val thread = i / Ribbon.Columns
            val corner = run(corners[body + i * 2 + side])
            val light = ribbon.corner(row + rows / 2)
            if (thread < threads) {
                alike("thread $thread, column ${i % Ribbon.Columns}, side $side", ribbon.corner(row + side * (rows - 1)), corner, light)
            } else {
                assertEquals("$name: unlit thread $thread", 0f, light.alpha, 0f)
                alike("collapsed thread $thread", Corner(if (mirrored) stage.width else 0f, 0f, 0f, 0f, 0f, 0f), corner)
            }
        }
        val fans = body + (grid - body) / 2 * rows
        var shown = 0
        for (particle in 0 until Ribbon.Room step 9) {
            val sides = (0 until 4).map { run(corners[grid + particle * 4 + it]) }
            val wide = hypot(sides[0].x - sides[3].x, sides[0].y - sides[3].y)
            if (wide < 0.2f) continue
            shown++
            val x = sides.map { it.x }.average().toFloat()
            val y = sides.map { it.y }.average().toFloat()
            // Those that are too faint to be drawn are left out there, so it is looked for by its place.
            val fan = (0 until ribbon.shown).map { fans + it * Ribbon.FanSize }.minBy { hypot(ribbon.places[it * 2] - x, ribbon.places[it * 2 + 1] - y) }
            val old = ribbon.corner(fan)
            assertTrue("$name: particle $particle at $x, $y is at ${old.x}, ${old.y}", hypot(old.x - x, old.y - y) < 0.8f)
            assertTrue("$name: particle $particle is lit differently by ${old.light(sides[0])}", old.light(sides[0]) < 0.03f)
            val reach = abs(ribbon.places[(fan + 1 + Ribbon.FanSize / 2) * 2] - old.x)
            assertEquals("$name: particle $particle reaches", reach, abs(sides[0].x - x), 0.15f)
        }
        println("~~ $name: ${body / 7 + (grid - body) / 5} corners and $shown particles alike")
        if (wave.dust > 0f) assertTrue("$name: $shown particles", shown > 8)
    }

    @Test
    fun `light falls the same way across a thread`() {
        val falls = RuntimeShader(RibbonMesh.Falls + "uniform float3 spot; half4 main(float2 dot) { return half4(half(falls(spot)), 0.0, 0.0, 1.0); }")
        for ((row, across) in Ribbon.Across.withIndex()) {
            falls.setFloatUniform("spot", across, 0f, 1f)
            paint.shader = falls
            canvas.drawRect(0f, 0f, 4f, 1f, paint)
            assertEquals("at $across", Ribbon.AcrossLight[row], (dots.getPixel(0, 0) shr 16 and 255) / 255f, 0.02f)
        }
    }

    @Test
    fun `the renderer draws what the phone's own processor would`() {
        moment("agents at work") { lift = 1f; repeat(4) { surge(0.5f + it * 0.15f); flow(0.6f) } }
        moment("nobody works", time = 431.0) { lift = 0f }
        moment("somebody waits, a finger, a light that runs along", time = 77.0) { lift = 0.6f; call = 1f; callAt = 0.7f; touch = 1f; touchAt = 0.25f; touchCalls = 0.4f; lean = 0.8f; run = 1f; runAt = 0.5f }
        moment("as wide and high as it can be set, after days", time = 500_000.0) { lift = 0.8f; high = 1.5f; wide = 1.8f; dust = 1.55f }
    }

    @Test
    fun `also as ink, from the right, and small in a row`() {
        moment("light theme", dark = false) { lift = 0.7f; call = 0.5f; surge(1f); flow(1f) }
        moment("right to left", mirrored = true) { lift = 0.7f; run = 0.7f; runAt = 0.3f }
        moment("small", height = 90f) { lift = 0.5f; dust = 1f }
        moment("small as ink", dark = false, height = 150f) { lift = 0.5f }
    }

    private companion object {
        const val Off = 600f
        const val Span = 3_000f
    }
}
