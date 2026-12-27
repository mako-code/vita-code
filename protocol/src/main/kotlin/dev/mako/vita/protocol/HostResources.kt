package dev.mako.vita.protocol

import kotlin.math.abs
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** One disk of a computer. [ofT3] when T3 keeps its data or worktrees on it. */
data class HostDisk(val mount: String, val label: String?, val free: Long, val total: Long, val ofT3: Boolean) {
    val used: Long get() = total - free

    /** What its computer calls it, or null for the one that everything lies on, which has no name of its own. */
    val name: String?
        get() {
            val drive = Drive.matchEntire(mount)?.let { "${it.groupValues[1].uppercase()}:" }
            return if (drive != null) label?.let { "$it ($drive)" } ?: drive else label ?: mount.takeIf { it.length > 1 }
        }
}

private val Drive = Regex("([A-Za-z]):\\\\?")

/** How a computer is doing, as it has measured it itself. One that runs in a container means the container. */
data class HostResources(
    /** By the clock of the computer. It measures every 5 seconds at most, so two answers can be one measurement. */
    val sampledAt: Long,
    /** From 0 to 1 over all [cores]. Null in the first moment, when there is nothing to compare with. */
    val cpu: Double?,
    val cores: Int,
    val memoryUsed: Long,
    val memoryTotal: Long,
    /** Those T3 works on come first. */
    val disks: List<HostDisk>,
    /** The one of [disks] that a warning about the disk is about. */
    val tightest: HostDisk?,
) {
    companion object {
        /** Null for an answer without numbers. */
        fun of(from: JsonElement?): HostResources? {
            val json = from.obj() ?: return null
            val memory = json["totalMemoryBytes"].long()?.takeIf { it > 0 } ?: return null
            val free = json["diskFreeBytes"].long()
            val named = json["disks"].arr().orEmpty().mapNotNull { row ->
                val disk = row.obj() ?: return@mapNotNull null
                disk(disk["mount"].str() ?: return@mapNotNull null, disk["label"].str()?.trim()?.ifEmpty { null }, disk["freeBytes"].long(), disk["totalBytes"].long(), disk["isT3Storage"].bool() == true)
            }.once("disks") { it.mount }
            // An older computer only knows the one T3 works on.
            val disks = named.sortedByDescending { it.ofT3 }.ifEmpty { listOfNotNull(disk("/", null, free, json["diskTotalBytes"].long(), ofT3 = true)) }
            return HostResources(
                sampledAt = json["sampledAt"].long() ?: 0,
                cpu = (json["cpuUtilization"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0),
                cores = json["cpuCount"].long()?.toInt() ?: 0,
                memoryUsed = memory - (json["availableMemoryBytes"].long() ?: 0).coerceIn(0, memory),
                memoryTotal = memory,
                disks = disks,
                // The computer names no disk, only how much is free on it.
                tightest = disks.filter { it.ofT3 }.minByOrNull { if (free == null) it.free else abs(it.free - free) },
            )
        }

        private fun disk(mount: String, label: String?, free: Long?, total: Long?, ofT3: Boolean): HostDisk? =
            if (free == null || total == null || total <= 0) null else HostDisk(mount, label, free.coerceIn(0, total), total, ofT3)
    }
}

/**
 * The same with exactly the disks there were [before], for somebody who looks at them: a computer under load leaves out what
 * it could not read in time, and a list that grows or shrinks by itself moves everything below it.
 */
fun HostResources.keeping(before: List<HostDisk>): HostResources {
    if (before.isEmpty()) return this
    val kept = before.map { old -> disks.find { it.mount == old.mount } ?: old }
    return copy(disks = kept, tightest = tightest?.let { one -> kept.find { it.mount == one.mount } ?: kept.filter { it.ofT3 }.minByOrNull { it.free } })
}

/** How much of the processor was in use at one moment. */
data class Load(val at: Long, val share: Float)

/** So far back a curve of the load goes. */
const val TraceMs = 60_000L

/** After so long without a word nobody knows what was between. */
const val TraceGapMs = 20_000L

/** This curve with the next measurement at its end. It begins with the first look, since the computer keeps none of it. */
fun List<Load>.with(at: Long, share: Double?): List<Load> {
    val last = lastOrNull()
    if (share == null || last?.at == at) return this
    val next = Load(at, share.toFloat())
    if (last == null || at < last.at || at - last.at > TraceMs) return listOf(next)
    // Whoever draws it glides from the last end to this one, and shows a whole curve before each point of that way.
    val first = indexOfLast { it.at < last.at - TraceMs }.coerceAtLeast(0)
    return subList(first, size) + next
}

/** A build has peaks and breaths. What the processor and its disk wait for has to last so long before it is said, or that it is over. */
private const val LastingMs = 30_000L

/** What is said in words of a strain while somebody looks. The most urgent is the first of [now]. */
data class SaidStrain(
    val now: List<PressureKind> = emptyList(),
    /** Something was said. If nothing is any more, that is worth a word too. */
    val ever: Boolean = false,
    /** How bad each of them was when the computer last called it strained. */
    val levels: Map<PressureKind, Strain> = emptyMap(),
    /** Since when it has been other than what is said. */
    private val turned: Map<PressureKind, Long> = emptyMap(),
) {
    /** [now] is by a clock of this phone, and [there] the time on the computer, which may know better since when. */
    fun at(now: Long, pressure: HostPressure, there: Long): SaidStrain {
        val turns = HashMap<PressureKind, Long>()
        val said = PressureKind.entries.filter { kind ->
            val strained = pressure.strain(kind) != Strain.None
            val before = kind in this.now
            if (strained == before) return@filter before
            val known = pressure.since(kind)?.takeIf { strained }?.let { now - (there - it).coerceAtLeast(0) } ?: now
            val since = minOf(turned[kind] ?: now, known)
            val lasts = kind == PressureKind.Memory || kind == PressureKind.Disk || now - since >= LastingMs
            if (!lasts) turns[kind] = since
            if (lasts) strained else before
        }
        return SaidStrain(said, ever || said.isNotEmpty(), said.associateWith { kind -> pressure.strain(kind).takeIf { it != Strain.None } ?: levels[kind] ?: Strain.Elevated }, turns)
    }
}
