package dev.mako.vita.code.settings

import android.graphics.Canvas
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.play.PetPen
import dev.mako.vita.code.ui.play.PetTarget
import dev.mako.vita.code.ui.play.Shades
import dev.mako.vita.code.ui.play.care.CarePrefs
import dev.mako.vita.code.ui.play.grow.Climb
import dev.mako.vita.code.ui.play.grow.SeenForms
import dev.mako.vita.code.ui.play.grow.Shore
import dev.mako.vita.code.ui.play.grow.key
import dev.mako.vita.code.ui.play.room
import dev.mako.vita.code.ui.theme.WaveColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal data class RoomArt(
    val pet: Pet,
    val look: Look,
    private val shades: Shades,
    private val wave: WaveColors,
    private val quiet: Int,
    private val progress: Float,
    private val rtl: Boolean,
) {
    private val pen = PetPen()
    private val target by lazy { PetTarget() }
    private val shore = Shore(wave, quiet)
    private val needs = pet.room(look)

    private val face get() = if (rtl && pet.turns) -1f else 1f
    private fun scale(width: Float, density: Float) = minOf(density * 139f / needs.high, width * 0.72f / (needs.left + needs.right))
    private fun seat(width: Float, density: Float) = width / 2f + face * (needs.left - needs.right) * scale(width, density) * 0.3f

    /** The pet comes in, and looks to the side its place is made for. */
    fun welcome(life: PetLife) = life.change { sits = true; looks(if (rtl) -1f else 1f); rise = 1f }

    /** Where the pet is in a room of this [width], with its seat at the height 0. A finger finds all of it. */
    fun place(width: Float, density: Float): Rect {
        val scale = scale(width, density)
        val x = seat(width, density)
        val (before, after) = if (face < 0f) needs.right to needs.left else needs.left to needs.right
        return Rect(x - before * scale, -needs.calm * scale, x + after * scale, 10f * density)
    }

    /** Position in dp within [place]. Test in the same local coordinates as the enlarged drawing. */
    fun hits(life: PetLife, width: Float, x: Float, y: Float, form: Float): Boolean {
        val scale = scale(width, 1f)
        val before = if (face < 0f) needs.right else needs.left
        return target.hits(life, look, shades, x - before * scale, y - needs.calm * scale, scale, form)
    }

    /** [form] is between two stages while the pet is growing. It keeps its place and size meanwhile. */
    fun draw(canvas: Canvas, life: PetLife, width: Float, density: Float, form: Float = look.stage.toFloat(), /** Where the light is on its way, if it is on one. */ climb: Climb? = null) {
        val scale = scale(width, density)
        val x = seat(width, density)
        val turned = life.mood.side
        canvas.save()
        canvas.translate(0f, 6f * density)
        if (climb != null) shore.strands(canvas, width, 52f * density, climb, rtl) else shore.strands(canvas, width, 52f * density, progress, rtl)
        canvas.translate(0f, -6f * density)
        canvas.save()
        canvas.clipRect(0f, -160f * density, width, 0f)
        pen.behind(canvas, shades, pet, life, x, 0f, scale, face, look, form, turned)
        canvas.restore()
        pen.before(canvas, shades, pet, life, x, 0f, scale, face, look, form, turned)
        canvas.translate(0f, 6f * density)
        if (climb != null || progress > 0f && progress < 1f) shore.point(canvas)
        canvas.restore()
    }
}

/** Starts and ends softly and takes two seconds, or less as a part of the moment in which a level is reached. */
private val Growing = spring<Float>(dampingRatio = 1f, stiffness = 10f)
private val GrowingAlong = spring<Float>(dampingRatio = 1f, stiffness = 22f)

/**
 * The form to draw [pet] in. One that came since it was last seen, here or on the message box, grows there, once, and with
 * the light if [ascent] is on the way to its level.
 */
@Composable
internal fun rememberForm(pet: Pet, stage: Int, ascent: Ascent? = null): FloatState {
    val prefs = LocalGraph.current.prefs
    val still = rememberStill()
    val front = LocalOnTop.current
    fun seen() = maxOf(prefs[SeenForms][pet.key] ?: 0, prefs[CarePrefs.forms][pet.key] ?: 0)
    val form = remember(pet) { mutableFloatStateOf(minOf(stage, seen()).toFloat()) }
    LaunchedEffect(pet, stage, front) {
        val seen = seen()
        if (stage <= seen) form.floatValue = stage.toFloat()
        if (stage <= seen || !front) return@LaunchedEffect
        fun grows() {
            prefs[SeenForms] += pet.key to stage
            prefs[CarePrefs.forms] += pet.key to stage
        }
        if (!still) {
            form.floatValue = seen.toFloat()
            val along = ascent != null && ascent.level.stage < stage
            if (along) snapshotFlow { ascent.level.stage }.first { it >= stage } else delay(OpenMs)
            grows()
            animate(seen.toFloat(), stage.toFloat(), animationSpec = if (along) GrowingAlong else Growing) { now, _ -> form.floatValue = now }
        } else grows()
        form.floatValue = stage.toFloat()
    }
    return form
}
