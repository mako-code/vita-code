package dev.mako.vita.code.review

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomTest {
    private val phone = Size(1000f, 2000f)

    @Test
    fun `a picture moves until its edge is at the edge of the screen`() {
        assertEquals("not known yet", Offset(500f, 1000f), roomToMove(phone, null, 2f))
        assertEquals("as large as the screen", Offset(500f, 1000f), roomToMove(phone, Size(100f, 200f), 2f))
        // Fitted it is 1000 by 500, so that twice as large it still has room above and below.
        assertEquals("a wide one", Offset(500f, 0f), roomToMove(phone, Size(4000f, 2000f), 2f))
        assertEquals(Offset(2000f, 250f), roomToMove(phone, Size(4000f, 2000f), 5f))
        assertEquals("at rest", Offset.Zero, roomToMove(phone, Size(300f, 100f), 1f))
    }
}
