package dev.mako.vita.code.ui.strand

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** The frame a code is held in: where it is, how large, and how wrong what it saw was, from 0 to 1. */
class FramePose {
    var x = 0f
    var y = 0f
    var radius = 0f
    var wrong = 0f
    var color = Color.White
    var alarm = Color.White
}

/** The strands of a [LinkForm] bent round into a soft square, so that the frame can unwind into the line. */
class FrameForm(private val pose: FramePose, points: Int) : StrandForm() {
    private val round = FloatArray(points)
    private val across = FloatArray(points) { cos(it / (points - 1f) * 2 * PI.toFloat() + PI.toFloat()) }
    private val down = FloatArray(points) { sin(it / (points - 1f) * 2 * PI.toFloat() + PI.toFloat()) }

    init {
        for (i in 0 until points) round[i] = 1f / (abs(across[i]).pow(Corner) + abs(down[i]).pow(Corner)).pow(1f / Corner)
    }

    override fun strands(family: Int) = LinkForm.Count

    override fun lay(line: StrandLine, family: Int, strand: Int, stage: StrandStage) {
        val points = line.points
        val dp = stage.dp
        val t = stage.time
        val m = strand / (LinkForm.Count - 1f)
        val lead = strand == 0
        val color = lerp(pose.color, pose.alarm, pose.wrong)
        val shake = sin(pose.wrong * 6f * PI.toFloat()) * pose.wrong * 9f * dp
        for (i in 0 until points) {
            // Whole numbers of waves, so the end meets the beginning.
            val turn = i / (points - 1f) * 2f * PI.toFloat()
            val swell = 0.55f + 0.45f * sin(turn * 2f - t * 0.7f + m * 2.4f)
            val wave = sin(turn * 6f + t * 1.3f + m * 3.2f) + 0.45f * sin(turn * 9f - t * 0.9f + m * 4.6f)
            val edge = pose.radius * round[i] + (1.2f + 6.4f * m) * dp * swell * wave
            line.x[i] = pose.x + across[i] * edge + shake
            line.y[i] = pose.y + down[i] * edge
            line.near[i] = 0.35f + 0.65f * wave * 0.69f
            line.paint(i, color)
        }
        line.reach = if (lead) 1.5f * dp else max(1.1f, 0.62f * dp)
        line.alpha = if (lead) 1f else 0.42f - 0.2f * m
        if (lead) {
            line.glowReach = 8f * dp
            line.glow = 0.16f
            line.coreReach = 0.9f * dp
            line.core = 0.9f * (1f - pose.wrong)
            line.coreWhite = 1f
        }
    }

    private companion object {
        const val Corner = 7.5f
    }
}
