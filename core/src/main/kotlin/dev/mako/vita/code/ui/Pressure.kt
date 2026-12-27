package dev.mako.vita.code.ui

import android.icu.text.MeasureFormat
import android.icu.text.NumberFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.runtime.Immutable
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.Language
import dev.mako.vita.protocol.HostPressure
import dev.mako.vita.protocol.PressureKind
import dev.mako.vita.protocol.Shell
import java.util.Locale
import kotlin.math.pow

private val locale: Locale get() = Language.resources.configuration.locales[0]
private val ByteUnits = listOf(MeasureUnit.BYTE, MeasureUnit.KILOBYTE, MeasureUnit.MEGABYTE, MeasureUnit.GIGABYTE, MeasureUnit.TERABYTE)

/** The unit an amount is written in, by its place in [ByteUnits]. */
private fun unitOf(bytes: Long): Int = generateSequence(bytes) { it / 1024 }.drop(1).takeWhile { it > 0 }.count().coerceAtMost(ByteUnits.lastIndex)

private fun digits(value: Double, unit: Int) = NumberFormat.getInstance(locale).apply { maximumFractionDigits = if (unit == 0 || value >= 10) 0 else 1 }

/** Memory and storage, counted by 1024 as the computers themselves show it. [spoken] writes the unit out. */
fun sayBytes(bytes: Long, spoken: Boolean = false): String {
    val unit = unitOf(bytes)
    val value = bytes / 1024.0.pow(unit)
    return MeasureFormat.getInstance(locale, if (spoken) MeasureFormat.FormatWidth.WIDE else MeasureFormat.FormatWidth.SHORT, digits(value, unit)).format(Measure(value, ByteUnits[unit]))
}

/** Only the number of [bytes], in the unit [like] is written in: 21 of 34 GB. */
fun sayBytesLike(bytes: Long, like: Long): String {
    val unit = unitOf(like)
    return (bytes / 1024.0.pow(unit)).let { digits(it, unit).format(it) }
}

fun sayCores(cores: Double): String =
    Language.resources.getQuantityString(R.plurals.core_cores, if (cores == 1.0) 1 else maxOf(2, cores.toInt()), NumberFormat.getInstance(locale).apply { maximumFractionDigits = 1 }.format(cores))

/** What [machine] is short of, as a sentence. */
fun pressureTitle(kind: PressureKind, machine: String): String = say(
    when (kind) {
        PressureKind.Memory -> R.string.core_pressure_memory
        PressureKind.Disk -> R.string.core_pressure_disk
        PressureKind.Io -> R.string.core_pressure_io
        PressureKind.Cpu -> R.string.core_pressure_cpu
    },
    machine,
)

/** What that means for the agents there. */
fun pressureAbout(kind: PressureKind, pressure: HostPressure): String = when (kind) {
    PressureKind.Memory -> when (val mac = pressure.macMemory) {
        null -> say(R.string.core_pressure_memory_about)
        else -> mac.agentBytes?.let { say(R.string.core_pressure_mac_usage, sayBytes(it)) } ?: say(R.string.core_pressure_mac)
    }
    PressureKind.Disk -> pressure.diskFreeBytes?.let { say(R.string.core_pressure_disk_left, sayBytes(it)) } ?: say(R.string.core_pressure_disk_about)
    PressureKind.Cpu -> say(R.string.core_pressure_cpu_about)
    PressureKind.Io -> say(R.string.core_pressure_io_about)
}

/** Who weighs on a strained computer, and how much of what it is short of. Without a [threadId] several threads share it. */
@Immutable
data class StrainedAgent(val name: String, val usage: String, val threadId: String?)

/** The heaviest first, by the names their threads have in [shell]. */
fun HostPressure.strainedAgents(shell: Shell): List<StrainedAgent> = heaviestAgents.map { agent ->
    val cores = agent.cpuCores
    StrainedAgent(
        name = agent.threadId?.let { shell.threads[it]?.title } ?: if (agent.threadId == null) say(R.string.core_agent_shared, agent.agent) else agent.agent,
        usage = if (byMemory || cores == null) sayBytes(agent.memoryBytes) else sayCores(cores),
        threadId = agent.threadId,
    )
}
