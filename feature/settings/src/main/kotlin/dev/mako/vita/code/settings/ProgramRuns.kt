package dev.mako.vita.code.settings

import dev.mako.vita.code.data.Graph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A program that is still as it was after its update was asked for. [text] is why, in the words of this app. */
internal data class ProgramFailure(val environmentId: String, val instanceId: String, val computer: String, val agent: String, val version: String?, val text: Int)

/** What did not work in the last updates. It outlives the sheet they were started in, until it worked or somebody has put it away. */
internal class ProgramRuns {
    private val _failures = MutableStateFlow<List<ProgramFailure>>(emptyList())
    val failures: StateFlow<List<ProgramFailure>> = _failures.asStateFlow()

    fun failed(one: ProgramFailure) = _failures.update { all -> all.filterNot { it.isFor(one.environmentId, one.instanceId) } + one }
    fun clear(environmentId: String, instanceId: String) = _failures.update { all -> all.filterNot { it.isFor(environmentId, instanceId) } }

    private fun ProgramFailure.isFor(environment: String, instance: String) = environmentId == environment && instanceId == instance

    companion object {
        fun of(graph: Graph): ProgramRuns = graph.kept(ProgramRuns::class.java) { ProgramRuns() }
    }
}

/** Those that still hold: the program is there and did not get to the version by another way meanwhile. */
internal fun List<ProgramFailure>.standing(machines: List<Machine>): List<ProgramFailure> = filter { one ->
    val machine = machines.find { it.id == one.environmentId } ?: return@filter false
    // Of a computer that is away nobody knows better.
    if (!machine.ready) return@filter true
    val provider = machine.config?.providers?.find { it.instanceId == one.instanceId } ?: return@filter false
    one.version == null || (provider.installedVersion ?: provider.version) != one.version
}
