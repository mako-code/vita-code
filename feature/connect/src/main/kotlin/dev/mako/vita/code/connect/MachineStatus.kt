package dev.mako.vita.code.connect

import android.content.res.Resources
import dev.mako.vita.code.data.ConnectMachine
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.protocol.OrchestrationProtocolVersion

internal enum class Mood { Quiet, Good, Waiting, Bad }

/** One line about a machine on the account, and how it should feel. */
internal data class MachineLine(val text: String, val mood: Mood, val code: String? = null, val traceId: String? = null)

/** [link] is null for a machine this phone doesn't use. */
internal fun machineLine(machine: ConnectMachine?, link: Link?, text: Resources): MachineLine {
    if (link != null) {
        val problem = (link as? Link.Retrying)?.problem ?: (link as? Link.Blocked)?.problem
        return when {
            link == Link.Online -> MachineLine(text.getString(R.string.connect_state_connected), Mood.Good)
            link == Link.Connecting -> MachineLine(text.getString(R.string.connect_state_connecting), Mood.Quiet)
            link == Link.Off -> MachineLine(text.getString(R.string.connect_state_off), Mood.Quiet)
            problem?.trouble == LinkTrouble.Approval -> MachineLine(text.getString(R.string.connect_state_approval), Mood.Waiting, problem.approvalCode, problem.traceId)
            link is Link.Retrying -> MachineLine(link.reason, Mood.Quiet, traceId = problem?.traceId)
            else -> MachineLine((link as Link.Blocked).reason, Mood.Bad, traceId = problem?.traceId)
        }
    }
    val status = machine?.status
    val version = status?.descriptor?.orchestrationProtocolVersion
    return when {
        machine == null -> MachineLine(text.getString(R.string.connect_state_not_listed), Mood.Quiet)
        machine.record.publishesOnly -> MachineLine(text.getString(R.string.connect_state_activity), Mood.Quiet)
        version != null && version < OrchestrationProtocolVersion -> MachineLine(text.getString(R.string.connect_state_old_server), Mood.Quiet)
        version != null && version > OrchestrationProtocolVersion -> MachineLine(text.getString(R.string.connect_state_old_app), Mood.Quiet)
        status?.online == true -> MachineLine(text.getString(R.string.connect_state_ready), Mood.Quiet)
        status?.offlineReason == "tunnel_released" -> MachineLine(text.getString(R.string.connect_state_long_offline), Mood.Quiet, traceId = status.traceId)
        status != null -> MachineLine(text.getString(R.string.connect_state_offline), Mood.Quiet, traceId = status.traceId)
        machine.problem != null -> MachineLine(machine.problem!!.message, Mood.Quiet, traceId = machine.problem!!.traceId)
        else -> MachineLine(text.getString(R.string.connect_state_checking), Mood.Quiet)
    }
}
