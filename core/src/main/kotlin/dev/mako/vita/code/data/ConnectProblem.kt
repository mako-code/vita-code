package dev.mako.vita.code.data

import dev.mako.vita.protocol.ConnectWords
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.RelayException
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SocketClosedException
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.relayRefusal
import dev.mako.vita.protocol.str
import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

/** The parts on the way to a machine, nearest first. */
enum class LinkPart { Phone, Relay, Tunnel, Machine }

enum class LinkTrouble {
    Network, Timeout,

    /** Android 17 keeps the app off the local network until the user allows it. */
    LocalNetwork, SignIn, Permission,

    /** The machine answered and turned this phone's sign-in down. Pairing again fixes it. */
    Refused, Clock, WrongMachine, MachineOutdated, AppOutdated, Approval, Other,
}

/** Why a machine can't be reached, and which part of the way failed. */
data class LinkProblem(
    /** Says it in the language of the moment, since a problem can outlast a change of language. */
    private val said: ConnectWords.() -> String,
    val part: LinkPart,
    val trouble: LinkTrouble,
    /** Trying again cannot help until someone does something. */
    val lasting: Boolean = false,
    val overConnect: Boolean = false,
    val status: Int? = null,
    val traceId: String? = null,
    /** The code to compare on the machine while this phone waits to be let in. */
    val approvalCode: String? = null,
) {
    val message: String get() = ConnectWords.current.said()
}

/** An [IOException], so a screen that already handles a lost connection handles this too. */
class LinkException(val problem: LinkProblem, cause: Throwable? = null) : IOException(cause) {
    override val message: String get() = problem.message
}

/** Who is to blame when a code was not taken. */
enum class PairingTrouble { Clock, Code, Stranger, Computer }

private val HttpStatusException.clockIsOff get() = body.obj()?.get("dpopFailureReason").str() == "time_window"

/** T3 Code explains every refusal in an object. A bare page comes from something in between, or from something else at that address. */
private val HttpStatusException.fromServer get() = body.obj() != null

val HttpStatusException.pairingTrouble: PairingTrouble
    get() = when {
        clockIsOff -> PairingTrouble.Clock
        status >= 500 -> PairingTrouble.Computer
        fromServer && status in 400..403 -> PairingTrouble.Code
        else -> PairingTrouble.Stranger
    }

internal fun problemOf(error: Throwable?, route: SavedRoute?, machine: String): LinkProblem {
    val overConnect = route?.signsInThroughConnect == true
    // The relay already reached the machine, so what fails after it was blocked on the way to the tunnel.
    val far = if (route?.isRelay == true) LinkPart.Tunnel else LinkPart.Machine
    fun problem(said: ConnectWords.() -> String, part: LinkPart, trouble: LinkTrouble, lasting: Boolean = false, status: Int? = null, trace: String? = null) =
        LinkProblem(said, part, trouble, lasting, overConnect, status, trace)
    return when (error) {
        is LinkException -> error.problem
        is RelayException -> relayProblem(error)
        is HttpStatusException -> {
            val body = error.body.obj()
            val trace = body?.get("traceId").str()
            when {
                error.clockIsOff ->
                    problem({ machineClock() }, LinkPart.Machine, LinkTrouble.Clock, true, error.status, trace)
                // The sign-in page of a hotel or a proxy whose computer is off. Neither says anything about this phone's sign-in.
                !error.fromServer -> problem({ machineSilent(machine) }, far, LinkTrouble.Network, false, error.status)
                error.status == 401 -> problem(
                    when (body?.get("credentialFailureReason").str()) {
                        "session_revoked" -> { { machineRemovedPhone(machine) } }
                        "session_expired" -> { { machineSignInOver(machine) } }
                        else -> { { machineRefuses(machine) } }
                    },
                    LinkPart.Machine, LinkTrouble.Refused, true, error.status, trace,
                )
                error.status == 403 -> problem({ machineForbids(machine) }, LinkPart.Machine, LinkTrouble.Refused, true, error.status, trace)
                else -> problem({ machineError(machine) }, LinkPart.Machine, LinkTrouble.Other, false, error.status, trace)
            }
        }
        is SocketClosedException ->
            if (error.httpStatus == 401 || error.httpStatus == 403) {
                problem({ machineRefuses(machine) }, LinkPart.Machine, LinkTrouble.Refused, true, error.httpStatus)
            } else if (error.httpStatus == 500) {
                // Only T3 Code itself says that. What stands in between has numbers of its own for a computer that is silent.
                problem({ machineError(machine) }, LinkPart.Machine, LinkTrouble.Other, status = error.httpStatus)
            } else {
                problem({ machineLost(machine) }, far, LinkTrouble.Network, status = error.httpStatus)
            }
        is SocketTimeoutException -> problem({ machineSlow(machine) }, far, LinkTrouble.Timeout)
        is SSLException -> problem({ machineNotSecure(machine) }, far, LinkTrouble.Network)
        else -> problem({ machineSilent(machine) }, far, LinkTrouble.Network)
    }
}

private fun relayProblem(error: RelayException): LinkProblem {
    val failure = error.body?.get("endpointFailure").str()
    val part = when (error.tag) {
        "RelayEnvironmentEndpointUnavailableError" ->
            if (failure == "origin_unreachable" || failure == "invalid_response" || error.reason == "endpoint_response_invalid") LinkPart.Machine else LinkPart.Tunnel
        "RelayEnvironmentEndpointTimedOutError", "RelayEnvironmentLinkUnavailableError" -> LinkPart.Tunnel
        "RelayEnvironmentConnectNotAuthorizedError" ->
            if (error.reason == "managed_endpoint_allocation_not_ready" || error.reason == "endpoint_provider_not_managed") LinkPart.Tunnel else LinkPart.Relay
        else -> LinkPart.Relay
    }
    val clock = error.body?.get("dpopFailureReason").str() == "time_window"
    val trouble = when {
        clock -> LinkTrouble.Clock
        error.tag == "RelayAuthInvalidError" -> LinkTrouble.SignIn
        error.tag == "RelayEnvironmentConnectNotAuthorizedError" -> LinkTrouble.Permission
        error.tag == "RelayEnvironmentEndpointTimedOutError" -> LinkTrouble.Timeout
        else -> LinkTrouble.Other
    }
    val lasting = error.tag == "RelayAuthInvalidError" ||
        (error.tag == "RelayEnvironmentConnectNotAuthorizedError" && error.reason != "managed_endpoint_allocation_not_ready")
    return LinkProblem({ relayRefusal(error.tag, error.reason, error.status) }, part, trouble, lasting, true, error.status, error.traceId)
}
