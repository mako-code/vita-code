package dev.mako.vita.code.ui.strand

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RibbonMemoryTest {
    private val memory = ManagementFactory.getThreadMXBean() as ThreadMXBean

    @Test fun `packing the mesh needs no array per corner`() {
        var count = 0
        val read: (FloatArray) -> Unit = { count++ }
        repeat(3) { RibbonMesh.corners(read) }
        count = 0
        val before = memory.currentThreadAllocatedBytes
        RibbonMesh.corners(read)
        val bytes = memory.currentThreadAllocatedBytes - before
        assertEquals(Ribbon.Columns * (Ribbon.Rows.size + 2 * Threads.Many) + Ribbon.Room * 4, count)
        assertTrue("Packing $count corners took $bytes temporary bytes", bytes < 4096)
    }

    @Test fun `the software drawing buffers wait for a software canvas`() {
        Ribbon.Corners()
        val before = memory.currentThreadAllocatedBytes
        val corners = Ribbon.Corners()
        val bytes = memory.currentThreadAllocatedBytes - before
        assertTrue("Reserved $bytes bytes before drawing", bytes < 4096)
        assertEquals(Ribbon.Vertices * 2, corners.vertices.size)
        assertEquals(Ribbon.Vertices, corners.shades.size)
    }
}
