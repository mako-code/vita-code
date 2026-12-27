package dev.mako.vita.code.settings

import android.content.res.Resources
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkPart
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.data.LinkTrouble

enum class HopResult(val label: Int) { Fine(R.string.settings_hop_fine), Failed(R.string.settings_hop_failed), Unknown(R.string.settings_hop_unknown) }

data class Hop(val name: String, val result: HopResult)

/** What failed on the way to a computer, and what to try, most useful first. */
data class Diagnosis(val headline: String, /** The kind of failure by its name in the code, for the report only. */ val kind: String, val attempt: Int?, val hops: List<Hop>, val steps: List<String>, val facts: List<Pair<String, String>>, val help: String?) {
    /** One plain block for a bug report. It holds no address and no credential. */
    fun text(title: String, resources: android.content.res.Resources): String = buildString {
        appendLine("$title: $headline ($kind)").appendLine()
        hops.forEach { appendLine("${it.name}: ${resources.getString(it.result.label)}") }
        appendLine()
        facts.forEach { (name, value) -> appendLine("$name: $value") }
        if (help != null) appendLine().append(help)
    }.trim()
}

private const val HelpPage = "https://github.com/pingdotgg/t3code/blob/main/docs/user/t3-connect-troubleshooting.md"

fun diagnose(link: Link, host: String, online: Boolean, appVersion: String, hostVersion: String?, resources: Resources): Diagnosis? {
    val problem = when (link) {
        is Link.Retrying -> link.problem ?: LinkProblem({ link.reason }, LinkPart.Machine, LinkTrouble.Other)
        is Link.Blocked -> link.problem ?: LinkProblem({ link.reason }, LinkPart.Machine, LinkTrouble.Other, lasting = true)
        else -> return null
    }
    val attempt = (link as? Link.Retrying)?.attempt
    fun say(id: Int, vararg values: Any) = resources.getString(id, *values)
    val order = if (problem.overConnect) listOf(LinkPart.Phone, LinkPart.Relay, LinkPart.Tunnel, LinkPart.Machine) else listOf(LinkPart.Phone, LinkPart.Machine)
    val failed = if (online) problem.part else LinkPart.Phone
    val at = order.indexOf(failed).coerceAtLeast(0)
    // A lost connection says where it ended, not that everything before it was tried.
    val certain = problem.status != null || !online
    val hops = order.mapIndexed { index, part ->
        val name = when (part) {
            LinkPart.Phone -> say(R.string.settings_hop_phone)
            LinkPart.Relay -> "T3 Connect"
            LinkPart.Tunnel -> say(R.string.settings_hop_tunnel, host)
            LinkPart.Machine -> say(R.string.settings_hop_machine, host)
        }
        Hop(name, if (index == at) HopResult.Failed else if (index < at && certain) HopResult.Fine else HopResult.Unknown)
    }
    val broken = failed == LinkPart.Machine && problem.trouble == LinkTrouble.Other && (problem.status ?: 0) >= 500
    val steps = if (!online) {
        listOf(say(R.string.settings_try_internet))
    } else {
        when (problem.trouble) {
            LinkTrouble.Approval -> listOfNotNull(
                problem.approvalCode?.let { say(R.string.settings_try_approve_code, host, it) } ?: say(R.string.settings_try_approve, host),
                say(R.string.settings_try_approve_command, problem.approvalCode ?: "<code>", host),
            )
            LinkTrouble.MachineOutdated -> listOf(say(R.string.settings_try_update_host, host))
            LinkTrouble.AppOutdated -> listOf(say(R.string.settings_try_update_app))
            // The problem itself says what to allow, and where.
            LinkTrouble.LocalNetwork -> listOf(problem.message)
            LinkTrouble.Clock -> listOf(say(R.string.settings_try_clock, host))
            LinkTrouble.WrongMachine -> listOf(say(R.string.settings_try_wrong, host))
            LinkTrouble.Refused -> listOf(say(if (problem.overConnect) R.string.settings_try_sign_in_again else R.string.settings_try_pair_again, host))
            LinkTrouble.SignIn -> listOf(say(if (problem.overConnect) R.string.settings_try_sign_in else R.string.settings_try_pair_again, host))
            LinkTrouble.Permission -> listOf(say(R.string.settings_try_same_account), say(R.string.settings_try_turn_on, host))
            LinkTrouble.Network, LinkTrouble.Timeout, LinkTrouble.Other -> when (failed) {
                LinkPart.Phone, LinkPart.Relay -> listOf(say(R.string.settings_try_internet), say(R.string.settings_try_vpn_phone))
                LinkPart.Tunnel -> listOf(say(R.string.settings_try_awake, host), say(R.string.settings_try_status, host), say(R.string.settings_try_vpn_host, host))
                // It answered, so it is awake and the way to it is fine.
                LinkPart.Machine -> if (broken) listOf(say(R.string.settings_try_restart, host)) else listOf(say(R.string.settings_try_running, host), if (problem.overConnect) say(R.string.settings_try_status, host) else say(R.string.settings_try_same_network))
            }
        }
    }
    val facts = listOfNotNull(
        problem.status?.let { say(R.string.settings_fact_status) to it.toString() },
        attempt?.takeIf { it > 0 }?.let { say(R.string.settings_fact_attempts) to it.toString() },
        say(R.string.settings_fact_route) to if (problem.overConnect) "T3 Connect" else say(R.string.settings_fact_direct),
        say(R.string.settings_fact_app) to appVersion,
        hostVersion?.let { say(R.string.settings_fact_host) to it },
        problem.traceId?.let { say(R.string.settings_fact_trace) to it },
    )
    val section = when {
        !problem.overConnect -> null
        failed == LinkPart.Phone -> "this-device-cant-reach-t3-connect"
        problem.trouble == LinkTrouble.Clock -> "the-clock-is-off"
        problem.trouble == LinkTrouble.MachineOutdated -> "the-host-runs-an-older-t3-code"
        problem.trouble in setOf(LinkTrouble.SignIn, LinkTrouble.Refused, LinkTrouble.Permission, LinkTrouble.Approval) -> "sign-in-account-or-link-problems"
        failed == LinkPart.Relay -> if (problem.trouble == LinkTrouble.Other) "t3-connect-returned-an-error" else "this-device-cant-reach-t3-connect"
        failed == LinkPart.Tunnel -> "the-hosts-tunnel-is-offline"
        broken -> "t3-code-on-the-host-returned-an-error"
        else -> "the-tunnel-works-but-t3-code-does-not-answer"
    }
    return Diagnosis(if (online) problem.message else say(R.string.settings_phone_offline), problem.trouble.name, attempt?.takeIf { it > 0 }, hops, steps, facts, section?.let { "$HelpPage#$it" })
}
