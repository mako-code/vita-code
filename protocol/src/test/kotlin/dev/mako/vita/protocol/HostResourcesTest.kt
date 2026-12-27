package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HostResourcesTest {
    private val giga = 1L shl 30
    private fun read(json: String) = HostResources.of(WireJson.parseToJsonElement(json))
    private fun computer(more: String = "", cpu: String = "0.23") =
        read("""{"sampledAt":1000,"cpuUtilization":$cpu,"cpuCount":12,"availableMemoryBytes":${23 * giga},"totalMemoryBytes":${64 * giga}$more}""")!!

    @Test fun `a computer says how much of it is in use`() {
        val now = computer()
        assertEquals(1000L, now.sampledAt)
        assertEquals(0.23, now.cpu!!, 0.0)
        assertEquals(12, now.cores)
        assertEquals(41 * giga to 64 * giga, now.memoryUsed to now.memoryTotal)
    }

    @Test fun `in the first moment there is no load yet`() {
        assertNull(computer(cpu = "null").cpu)
        assertNull("left out", read("""{"sampledAt":1,"cpuCount":2,"availableMemoryBytes":1,"totalMemoryBytes":2}""")!!.cpu)
    }

    @Test fun `the disk T3 works on comes first, and the others stay in their order`() {
        val now = computer(""","disks":[{"mount":"/Volumes/Archive","label":"Archive","freeBytes":5,"totalBytes":9},{"mount":"/work","freeBytes":3,"totalBytes":8},{"mount":"/","freeBytes":4,"totalBytes":10,"isT3Storage":true,"isWslDrive":false}]""")
        assertEquals(listOf("/", "/Volumes/Archive", "/work"), now.disks.map { it.mount })
        assertEquals(listOf(null, "Archive", "/work"), now.disks.map { it.name })
        assertEquals(6L, now.disks.first().used)
    }

    @Test fun `drives have the names Windows gives them`() {
        val now = computer(""","disks":[{"mount":"C:\\","label":"Windows","freeBytes":1,"totalBytes":2},{"mount":"D:\\","freeBytes":1,"totalBytes":2}]""")
        assertEquals(listOf("Windows (C:)", "D:"), now.disks.map { it.name })
    }

    @Test fun `a computer that names no disks still says what is free where T3 works`() {
        val one = computer(""","diskFreeBytes":40,"diskTotalBytes":100""").disks.single()
        assertEquals(40L to 100L, one.free to one.total)
        assertNull(one.name)
        assertEquals(40L, computer(""","diskFreeBytes":40,"diskTotalBytes":100,"disks":[]""").disks.single().free)
    }

    @Test fun `without a word about disks there are none`() {
        assertEquals(emptyList<HostDisk>(), computer().disks)
        assertEquals(emptyList<HostDisk>(), computer(""","diskFreeBytes":null,"diskTotalBytes":null""").disks)
        assertEquals("unreadable ones do not count", emptyList<HostDisk>(), computer(""","disks":[{"mount":"/","freeBytes":0,"totalBytes":0},{"freeBytes":1,"totalBytes":2},"?"]""").disks)
    }

    @Test fun `a warning about the disk means the fuller of those T3 works on`() {
        val disks = ""","disks":[{"mount":"/","freeBytes":900,"totalBytes":1000,"isT3Storage":true},{"mount":"/work","freeBytes":21,"totalBytes":1000,"isT3Storage":true},{"mount":"/old","freeBytes":1,"totalBytes":1000}]"""
        assertEquals("/work", computer(""","diskFreeBytes":20,"diskTotalBytes":1000$disks""").tightest?.mount)
        assertEquals("/work", computer(disks).tightest?.mount)
        assertNull(computer().tightest)
    }

    @Test fun `numbers that cannot be are set right`() {
        val odd = read("""{"sampledAt":1,"cpuUtilization":1.7,"cpuCount":4,"availableMemoryBytes":90,"totalMemoryBytes":50,"disks":[{"mount":"/","freeBytes":30,"totalBytes":20}]}""")!!
        assertEquals(1.0, odd.cpu!!, 0.0)
        assertEquals(0L, odd.memoryUsed)
        assertEquals(20L, odd.disks.single().free)
    }

    @Test fun `an answer that says nothing is none`() {
        assertNull(HostResources.of(null))
        assertNull(HostResources.of(JsonNull))
        assertNull(read("{}"))
        assertNull(read("""{"sampledAt":1,"cpuCount":0,"availableMemoryBytes":0,"totalMemoryBytes":0}"""))
    }

    @Test fun `only what the computer calls strained is strained`() {
        fun of(json: String) = HostPressure.of(WireJson.parseToJsonElement(json))!!
        val some = of("""{"memory":"severe","cpu":"elevated","io":"none"}""")
        assertEquals(listOf(Strain.Severe, Strain.None, Strain.Elevated, Strain.None), PressureKind.entries.map(some::strain))
        assertEquals("a word from a newer computer is no alarm", Strain.None, of("""{"cpu":"wild"}""").strain(PressureKind.Cpu))
        // Home stays silent about it, and so does everything else.
        assertEquals(Strain.None, of("""{"memory":"severe","macOSMemory":null}""").strain(PressureKind.Memory))
        assertEquals(Strain.Elevated, of("""{"memory":"elevated","macOSMemory":{"since":1}}""").strain(PressureKind.Memory))
        assertEquals(Strain.Severe, of("""{"cpu":"severe","macOSMemory":null}""").strain(PressureKind.Cpu))
    }

    @Test fun `the curve begins with the first look and keeps one minute`() {
        var trace = emptyList<Load>()
        trace = trace.with(1_000, 0.2)
        assertEquals(listOf(Load(1_000, 0.2f)), trace)
        var before = 1_000L
        for (at in 6_300L..300_000L step 5_300) {
            trace = trace.with(at, 0.5)
            assertEquals(at, trace.last().at)
            // Its end has still to go from the one before to this one, and until then all of the line before is seen.
            assertTrue("it is cut at $at", trace.first().at == 1_000L || trace.first().at < before - TraceMs)
            before = at
        }
        assertTrue("it is no longer than it has to be", trace[1].at >= trace[trace.size - 2].at - TraceMs)
    }

    @Test fun `the same measurement is no new point, and neither is none`() {
        val trace = emptyList<Load>().with(1_000, 0.2)
        assertSame(trace, trace.with(1_000, 0.2))
        assertSame(trace, trace.with(6_000, null))
    }

    @Test fun `a while without a word is a hole in it, and after all of the line it begins anew`() {
        val trace = emptyList<Load>().with(1_000, 0.2).with(6_000, 0.3)
        assertEquals(listOf(1_000L, 6_000L, 60_000L), trace.with(60_000, 0.4).map { it.at })
        assertEquals(listOf(Load(200_000, 0.4f)), trace.with(200_000, 0.4))
        assertEquals("nor with a clock that was put back", listOf(Load(2_000, 0.4f)), trace.with(2_000, 0.4))
    }

    @Test fun `the disks somebody looks at stay, whatever a busy computer leaves out of an answer`() {
        fun disk(mount: String, free: Int) = """{"mount":"$mount","freeBytes":$free,"totalBytes":100,"isT3Storage":${mount == "/"}}"""
        fun of(vararg disks: String) = computer(""","diskFreeBytes":40,"diskTotalBytes":100,"disks":[${disks.joinToString()}]""")
        val first = of(disk("/", 40), disk("/work", 30))
        assertEquals("none of them was read", first.disks, of().keeping(first.disks).disks)
        val later = of(disk("/new", 1), disk("/", 39)).keeping(first.disks)
        assertEquals(listOf("/" to 39L, "/work" to 30L), later.disks.map { it.mount to it.free })
        assertEquals("/", later.tightest?.mount)
        assertEquals("nothing to keep yet", first, first.keeping(emptyList()))
    }

    private fun strained(vararg kinds: PressureKind, since: Long? = null) = HostPressure(
        memory = if (PressureKind.Memory in kinds) "severe" else "none", cpu = if (PressureKind.Cpu in kinds) "severe" else "none", io = if (PressureKind.Io in kinds) "elevated" else "none",
        severeSince = since?.let { mapOf("cpu" to it) },
    )

    @Test fun `peaks of a build are not said, and neither are the breaths of a strain that is`() {
        var said = SaidStrain()
        for (at in 0L..60_000L step 3_000) said = said.at(at, strained(*if (at / 6_000 % 2 == 0L) arrayOf(PressureKind.Cpu) else emptyArray()), at)
        assertEquals(emptyList<PressureKind>(), said.now)
        assertEquals("nor that they are over", false, said.ever)
        said = said.at(63_000, strained(), 63_000)
        for (at in 100_000L..129_000L step 1_000) said = said.at(at, strained(PressureKind.Cpu, PressureKind.Io), at)
        assertEquals(emptyList<PressureKind>(), said.now)
        said = said.at(130_000, strained(PressureKind.Cpu, PressureKind.Io), 130_000)
        assertEquals(listOf(PressureKind.Cpu, PressureKind.Io), said.now)
        said = said.at(140_000, strained(), 140_000).at(150_000, strained(PressureKind.Cpu, PressureKind.Io), 150_000).at(175_000, strained(), 175_000)
        assertEquals(listOf(PressureKind.Cpu, PressureKind.Io), said.now)
        said = said.at(205_000, strained(), 205_000)
        assertEquals(emptyList<PressureKind>() to true, said.now to said.ever)
    }

    @Test fun `memory is said at once, and so is a processor whose computer says how long it lasts`() {
        assertEquals(listOf(PressureKind.Memory), SaidStrain().at(0, strained(PressureKind.Memory, PressureKind.Cpu), 0).now)
        // The computer has a clock of its own.
        assertEquals(listOf(PressureKind.Cpu), SaidStrain().at(5, strained(PressureKind.Cpu, since = 9_000_000), 9_030_000).now)
        assertEquals(emptyList<PressureKind>(), SaidStrain().at(5, strained(PressureKind.Cpu, since = 9_000_000), 9_029_000).now)
    }
}
