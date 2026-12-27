package dev.mako.vita.protocol

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** What a machine can run short of, most urgent first. */
@Serializable
enum class PressureKind(val wire: String) { Memory("memory"), Disk("disk"), Cpu("cpu"), Io("io") }

/** How short of something a machine is, in its own judgment. */
enum class Strain { None, Elevated, Severe }

/** One agent on a strained machine. [threadId] is null for a process several threads share. */
@Serializable
data class PressureAgent(val threadId: String? = null, val agent: String, val memoryBytes: Long = 0, val cpuCores: Double? = null)

@Serializable
data class HostPressure(
    val memory: String = "none",
    val cpu: String = "none",
    val io: String = "none",
    val disk: String = "none",
    val diskFreeBytes: Long? = null,
    @Serializable(PressureOnce::class) val heaviestAgents: List<PressureAgent> = emptyList(),
    val severeSince: Map<String, Long>? = null,
    /** Read apart, because "null" and "absent" mean different things here. */
    @kotlinx.serialization.Transient val macMemory: MacMemory? = null,
    @kotlinx.serialization.Transient private val macCalm: Boolean = false,
) {
    @Serializable
    data class MacMemory(val since: Long, val agentBytes: Long? = null)

    private fun level(kind: PressureKind) = when (kind) {
        PressureKind.Memory -> memory
        PressureKind.Disk -> disk
        PressureKind.Cpu -> cpu
        PressureKind.Io -> io
    }

    val warnings: List<PressureKind>
        get() {
            val severe = PressureKind.entries.filter { level(it) == "severe" }
            // macOS reports pressure that is not the agents' doing.
            if (macCalm) return severe - PressureKind.Memory
            return if (macMemory != null && memory == "elevated") listOf(PressureKind.Memory) + severe else severe
        }

    /** What [warnings] are silent about, because the agents have no part in it, is no strain either. */
    fun strain(kind: PressureKind): Strain = if (macCalm && kind == PressureKind.Memory) Strain.None else when (level(kind)) {
        "severe" -> Strain.Severe
        "elevated" -> Strain.Elevated
        else -> Strain.None
    }

    /** Agents are ranked by whichever is shorter. */
    val byMemory: Boolean get() = macMemory != null || rank(cpu) <= rank(memory)

    fun culprit(threadId: String): PressureAgent? =
        if (macMemory == null && memory != "severe" && cpu != "severe") null else heaviestAgents.find { it.threadId == threadId }

    fun since(kind: PressureKind): Long? = if (kind == PressureKind.Memory && macMemory != null) macMemory.since else severeSince?.get(kind.wire)

    val knowsEpisodes: Boolean get() = severeSince != null

    companion object {
        private fun rank(level: String) = if (level == "severe") 2 else if (level == "elevated") 1 else 0

        fun of(from: JsonElement?): HostPressure? {
            val json = from.obj() ?: return null
            val pressure = runCatching { WireJson.decodeFromJsonElement(serializer(), json) }.getOrNull() ?: return null
            if ("macOSMemory" !in json) return pressure
            val mac = json["macOSMemory"].obj()?.let { WireJson.decodeFromJsonElement(MacMemory.serializer(), it) }
            return pressure.copy(macMemory = mac, macCalm = mac == null)
        }
    }
}

/** A warning hidden on this phone. [until] null hides it until the problem ends. */
@Serializable
data class HiddenPressure(val environmentId: String, val kind: PressureKind, val since: Long? = null, val until: Long? = null)

enum class HidePressure { UntilClear, Hour, Tomorrow }

fun shownPressure(hidden: List<HiddenPressure>, environmentId: String, pressure: HostPressure, now: Long): List<PressureKind> = pressure.warnings.filter { kind ->
    hidden.none { it.environmentId == environmentId && it.kind == kind && if (it.until == null) it.since == pressure.since(kind) else now < it.until }
}

/** Hides what the warning showed, and forgets hides that are over. */
fun hidePressure(
    hidden: List<HiddenPressure>,
    shown: List<Triple<String, HostPressure, List<PressureKind>>>,
    how: HidePressure,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): List<HiddenPressure> {
    val added = shown.flatMap { (environmentId, pressure, kinds) ->
        kinds.map { kind ->
            val since = pressure.since(kind)
            val until = when {
                how == HidePressure.Tomorrow -> Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli()
                how == HidePressure.Hour || since == null -> now + 3_600_000L
                else -> null
            }
            HiddenPressure(environmentId, kind, since, until)
        }
    }
    return hidden.filter { old -> (old.until == null || now < old.until) && added.none { it.environmentId == old.environmentId && it.kind == old.kind } } + added
}

/** Shared processes have no thread, and an agent can have several of them. */
internal object PressureOnce : OnceEach<PressureAgent>(PressureAgent.serializer(), "agents under strain", { it.threadId ?: Any() })
