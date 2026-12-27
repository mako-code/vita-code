package dev.mako.vita.code.settings

import android.content.res.Resources
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.StrainedAgent
import dev.mako.vita.code.ui.pressureAbout
import dev.mako.vita.code.ui.pressureTitle
import dev.mako.vita.code.ui.sayBytes
import dev.mako.vita.code.ui.sayBytesLike
import dev.mako.vita.code.ui.sayCores
import dev.mako.vita.code.ui.strainedAgents
import dev.mako.vita.protocol.HostDisk
import dev.mako.vita.protocol.HostPressure
import dev.mako.vita.protocol.HostResources
import dev.mako.vita.protocol.Load
import dev.mako.vita.protocol.PressureKind
import dev.mako.vita.protocol.SaidStrain
import dev.mako.vita.protocol.Strain
import dev.mako.vita.protocol.keeping
import dev.mako.vita.protocol.with
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest

/** One number of a computer. */
@Immutable
internal data class Gauge(
    val key: String,
    /** What stands large, and the [words] it stands among. */
    val number: String,
    val words: String,
    val name: String,
    /** All of it as one sentence, for whoever listens. */
    val said: String,
    val share: Float,
    val strain: Strain,
)

/** Everything its page says about how a computer is doing. */
@Immutable
internal data class Health(
    val processor: Gauge,
    /** The load since the page was opened. */
    val trace: List<Load>,
    val memory: Gauge,
    val disks: List<Gauge>,
    val remark: Remark?,
    /** When all of this was true, if that is no longer now. */
    val since: Long?,
)

/** What a computer is short of, or that this is over: the one line below its numbers. */
@Immutable
internal data class Remark(val words: String, val strain: Strain, /** What it means, behind a touch. Null when it is over. */ val about: StrainAbout?)

/** What a strain means for the agents, each kind with its own heading, and who weighs on the computer most. */
@Immutable
internal data class StrainAbout(val parts: List<Pair<String, String>>, val agents: List<StrainedAgent>)

/** The one thing a list says about how busy a computer is. */
@Immutable
internal data class HealthBrief(val words: String, val strain: Strain)

/** Older numbers than that are not worth a look when a page is opened. New ones are there in a moment. */
private const val FreshMs = 20_000L

/** A connection that is back by then was hardly gone, as when the app comes forward again. Nothing changes for that. */
private const val PassingMs = 2_000L

@OptIn(ExperimentalCoroutinesApi::class)
private fun EnvironmentConnection.readings(): Flow<Triple<HealthReading, HostPressure?, Boolean>> {
    val opened = System.currentTimeMillis() - FreshMs
    val online = link.map { it == Link.Online }.distinctUntilChanged().transformLatest { there ->
        if (!there) delay(PassingMs)
        emit(there)
    }
    return combine(HealthWatch.of(this).last.filterNotNull(), pressure, online, ::Triple).filter { it.first.at >= opened }
}

/** For one page, whose curve begins with it. Whatever stands there once keeps its place for as long as the page is open. */
internal fun EnvironmentConnection.health(resources: Resources): Flow<Health> {
    var trace = emptyList<Load>()
    var disks = emptyList<HostDisk>()
    var said = SaidStrain()
    var agents = emptyList<StrainedAgent>()
    return readings().map { (reading, told, online) ->
        val now = reading.now.keeping(disks)
        disks = now.disks
        trace = trace.with(now.sampledAt, now.cpu)
        val current = online && !reading.silent
        if (current && told != null) {
            said = said.at(SystemClock.elapsedRealtime(), told, serverNow())
            // Between two peaks the computer names nobody.
            agents = if (PressureKind.Memory !in said.now && PressureKind.Cpu !in said.now) emptyList() else told.strainedAgents(shell.value).ifEmpty { agents }
        }
        // Of a computer that is away nobody knows how it is now.
        healthOf(now, trace, told.takeIf { current }, told?.let { said.remark(it, saved.label, agents, resources) }, reading.at.takeIf { !current }, resources)
    }.distinctUntilChanged().flowOn(Dispatchers.Default)
}

private fun SaidStrain.remark(pressure: HostPressure, machine: String, agents: List<StrainedAgent>, resources: Resources): Remark? {
    if (now.isEmpty()) return if (ever) Remark(resources.getString(R.string.health_short_over), Strain.None, null) else null
    // What it is short of most comes first, on the page and in what a touch says about it.
    val ordered = now.sortedByDescending { levels.getValue(it) }
    val worst = ordered.first()
    return Remark(resources.getString(worst.short), levels.getValue(worst), StrainAbout(ordered.map { pressureTitle(it, machine) to pressureAbout(it, pressure) }, agents))
}

/** The computer itself is the headline of the page, so these do without its name. */
internal val PressureKind.short: Int
    get() = when (this) {
        PressureKind.Memory -> R.string.health_short_memory
        PressureKind.Disk -> R.string.health_short_disk
        PressureKind.Io -> R.string.health_short_io
        PressureKind.Cpu -> R.string.health_short_cpu
    }

/** Null while there is nothing to say but whether it is connected. */
internal fun EnvironmentConnection.healthBrief(resources: Resources): Flow<HealthBrief?> =
    readings().map { (reading, told, online) -> if (online && !reading.silent) briefOf(reading.now, told, resources) else null }.distinctUntilChanged().flowOn(Dispatchers.Default)

private fun HostPressure?.on(kind: PressureKind) = this?.strain(kind) ?: Strain.None

private fun healthOf(now: HostResources, trace: List<Load>, pressure: HostPressure?, remark: Remark?, since: Long?, resources: Resources): Health {
    fun text(id: Int, vararg values: Any) = resources.getString(id, *values)
    val load = now.cpu?.let(::percent)
    val cores = now.cores.takeIf { it > 0 }?.let { sayCores(it.toDouble()) }
    fun String.withCores() = if (cores == null) this else text(R.string.usage_join, this, cores)
    val used = sayBytesLike(now.memoryUsed, now.memoryTotal)
    return Health(
        processor = Gauge(
            "processor", load ?: Unknown, load ?: Unknown, text(R.string.health_processor).withCores(),
            (if (load == null) text(R.string.health_say_unmeasured) else text(R.string.health_say_processor, load)).withCores(), now.cpu?.toFloat() ?: 0f, pressure.on(PressureKind.Cpu),
        ),
        trace = trace,
        memory = Gauge(
            "memory", used, text(R.string.health_of, used, sayBytes(now.memoryTotal)), text(R.string.health_memory),
            text(R.string.health_say_memory, used, sayBytes(now.memoryTotal, spoken = true)), share(now.memoryUsed, now.memoryTotal), pressure.on(PressureKind.Memory),
        ),
        disks = now.disks.map { disk ->
            // The number and its unit are one amount, of which only the number is large.
            val free = sayBytes(disk.free)
            val name = if (now.disks.size == 1) text(R.string.health_disk) else (disk.name ?: text(R.string.health_system)).let { if (disk.ofT3) text(R.string.health_t3, it) else it }
            Gauge(
                disk.mount, sayBytesLike(disk.free, disk.free), text(R.string.health_free, free), name,
                text(R.string.health_say_disk, name, sayBytes(disk.free, spoken = true), sayBytes(disk.total, spoken = true)), share(disk.used, disk.total), if (disk == now.tightest) pressure.on(PressureKind.Disk) else Strain.None,
            )
        },
        remark = remark,
        since = since,
    )
}

private fun share(part: Long, whole: Long): Float = (part.toDouble() / whole).toFloat()

private const val Unknown = "–"

/** How busy it is, or what it is short of. */
private fun briefOf(now: HostResources, pressure: HostPressure?, resources: Resources): HealthBrief? {
    val short = pressure?.let { told -> listOf(PressureKind.Memory, PressureKind.Disk).filter { told.strain(it) != Strain.None }.maxByOrNull { told.strain(it) } }
    val disk: HostDisk? = now.tightest
    return when {
        short == PressureKind.Memory -> HealthBrief(resources.getString(R.string.health_full, percent(now.memoryUsed.toDouble() / now.memoryTotal)), pressure.strain(short))
        short == PressureKind.Disk && disk != null -> HealthBrief(resources.getString(R.string.health_free, sayBytes(disk.free)), pressure.strain(short))
        else -> now.cpu?.let { HealthBrief(resources.getString(R.string.health_busy, percent(it)), pressure.on(PressureKind.Cpu)) }
    }
}
