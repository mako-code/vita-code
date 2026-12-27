package dev.mako.vita.code

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.connect.ActivityCard
import dev.mako.vita.code.connect.ActivityRow
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.widget.AgentLine
import dev.mako.vita.code.widget.AgentsNow
import dev.mako.vita.code.widget.AgentsPlan
import dev.mako.vita.code.widget.limitBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetBugsTest {
    @Test
    fun `a narrow usage widget still draws its limit at high density`() {
        val image = limitBar(50, 25, 16, 3f, 0xffff0000.toInt(), 0xff0000ff.toInt(), -1)
        assertEquals(16, image.width)
        assertEquals(0xffff0000.toInt(), image.getPixel(2, image.height / 2))
        assertEquals(0xff0000ff.toInt(), image.getPixel(14, image.height / 2))
    }

    @Test
    fun `compact agent rows leave a full tap target and room for the count`() {
        val app = RuntimeEnvironment.getApplication()
        val rows = (1..8).map { ActivityRow("", "$it", "Task $it", "", Phase.Running, 0L) }
        val busy = AgentsNow.Busy(ActivityCard(rows, active = rows.size, attention = 0), rows.map { AgentLine(it) })
        val plan = AgentsPlan.of(app, busy, DpSize(320.dp, 240.dp), app.resources)
        assertTrue(plan.rows.isNotEmpty() && !plan.tall)
        assertTrue("each thread gets ${plan.high} dp", plan.high >= 48f)
        assertEquals(rows.size, plan.rows.size + plan.left)
        assertTrue(plan.frame.tall <= 240f - 32f)
    }
}
