package dev.mako.vita.protocol

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

const val RelayRouteId = "relay"
private const val ConnectHost = "t3coderelay.com"

/** One saved way to reach a machine. The order of a machine's routes is the order they are tried in. */
@Serializable
data class SavedRoute(
    val id: String,
    /** Null for the relay, whose address comes with every new session. */
    val address: String? = null,
    /** Only on a paired address. Every other route borrows one. */
    val credential: Credential? = null,
    /** Reported by the machine itself, not typed or paired by the user. */
    val learned: Boolean = false,
    /** A learned address that signs in with the T3 Connect session. */
    val connectSession: Boolean = false,
    /** The paired route whose credential a learned address uses. */
    val borrows: String? = null,
    /** The machine found this address on its Tailscale interface. */
    val tailscale: Boolean = false,
    /** Paired with a code made over T3 Connect, so it belongs to that account and leaves with it. */
    val pairedOverConnect: Boolean = false,
) {
    val isRelay: Boolean get() = id == RelayRouteId
    val isConnectLearned: Boolean get() = learned && connectSession

    /** Signs in through the T3 Connect account, whichever address it uses. */
    val signsInThroughConnect: Boolean get() = isRelay || isConnectLearned

    val url: HttpUrl? get() = address?.toHttpUrlOrNull()

    /** Goes through T3 Connect, also at one of the long addresses it gives out, which nobody can read. */
    val isOverConnect: Boolean get() = isRelay || url?.host?.let { it == ConnectHost || it.endsWith(".$ConnectHost") } == true

    companion object {
        val Relay = SavedRoute(RelayRouteId)

        fun paired(address: HttpUrl, credential: Credential, overConnect: Boolean = false, tailscale: Boolean = false) = SavedRoute(
            id = "paired:${address.originText()}", address = "${address.originText()}/", credential = credential,
            tailscale = tailscale, pairedOverConnect = overConnect,
        )
    }
}

enum class RouteKind(internal val rank: Int) { Loopback(0), Lan(1), Tailnet(2), Vpn(2), Public(3), Relay(5) }

val SavedRoute.kind: RouteKind
    get() {
        if (isRelay) return RouteKind.Relay
        val host = url?.host ?: return RouteKind.Public
        return when {
            Hosts.isLoopback(host) -> RouteKind.Loopback
            tailscale || Hosts.isTailnet(host) -> RouteKind.Tailnet
            Hosts.isSharedSpace(host) -> RouteKind.Vpn
            Hosts.isLan(host) -> RouteKind.Lan
            else -> RouteKind.Public
        }
    }

/** What a person would call this route. */
val SavedRoute.displayName: String
    get() = if (isOverConnect) "T3 Connect" else when (kind) {
        RouteKind.Relay -> "T3 Connect"
        RouteKind.Loopback -> ConnectWords.current.routeThisDevice()
        RouteKind.Lan -> "LAN"
        RouteKind.Tailnet -> if (url?.isHttps == true) "Tailscale HTTPS" else "Tailscale"
        RouteKind.Vpn -> "VPN"
        RouteKind.Public -> url?.host ?: ConnectWords.current.routeRemote()
    }

/** How the machine is connected while this route is in use, as a sentence. */
val SavedRoute.connectedWords: String
    get() = with(ConnectWords.current) {
        if (isOverConnect) overConnect() else when (kind) {
            RouteKind.Relay -> overConnect()
            RouteKind.Loopback -> overLoopback()
            RouteKind.Lan -> overLan()
            RouteKind.Tailnet -> overTailscale()
            RouteKind.Vpn -> overVpn()
            RouteKind.Public -> overAddress(url?.host.orEmpty())
        }
    }

/** Puts a new route where its kind belongs: this device, home network, Tailscale or VPN, public, relay. */
fun List<SavedRoute>.inserting(route: SavedRoute, aheadOfSameKind: Boolean = false): List<SavedRoute> {
    val kind = route.kind
    val at = indexOfFirst { it.kind.rank > kind.rank || (aheadOfSameKind && it.kind == kind) }
    return if (at < 0) this + route else take(at) + route + drop(at)
}

/** Replaces a route with the same id, or adds it ahead of its kind so its fresh credential is the one tried. */
fun List<SavedRoute>.upserting(route: SavedRoute): List<SavedRoute> =
    if (any { it.id == route.id }) map { if (it.id == route.id) route else it } else inserting(route, aheadOfSameKind = true)

fun List<SavedRoute>.sameAddress(address: HttpUrl): SavedRoute? = firstOrNull { it.url?.originText() == address.originText() }

/** Saves a paired address, taking the place of whatever was saved for that address before. */
fun List<SavedRoute>.pairing(route: SavedRoute): List<SavedRoute> {
    val same = route.url?.let(::sameAddress)
    return filter { it !== same || it.id == route.id }.upserting(route)
}

/** A borrowed credential cannot outlive the route it came from, so removing one takes its borrowers along. */
fun List<SavedRoute>.removing(id: String): List<SavedRoute> {
    val removed = firstOrNull { it.id == id } ?: return this
    return filter { route ->
        when {
            route === removed -> false
            !route.learned -> true
            route.connectSession -> !removed.isRelay
            else -> route.borrows != id
        }
    }
}

/** What signing out of T3 Connect leaves: nothing that came from that account. */
fun List<SavedRoute>.withoutConnect(): List<SavedRoute> =
    filter { it.isRelay || it.pairedOverConnect }.fold(this) { left, route -> left.removing(route.id) }

/** A learned route would only be learned again, and the last route is the machine itself. */
fun List<SavedRoute>.canRemove(route: SavedRoute): Boolean = !route.learned && removing(route.id).isNotEmpty()

/** Applies an order chosen by the user. Routes it does not name keep their place at the end. */
fun List<SavedRoute>.ordered(ids: List<String>): List<SavedRoute> {
    val byId = associateBy { it.id }
    return ids.distinct().mapNotNull(byId::get) + filter { it.id !in ids }
}

private fun List<SavedRoute>.allowsPlainHttp(credentialId: String): Boolean {
    val owner = firstOrNull { it.id == credentialId } ?: return false
    return owner.url?.isHttps == false && (owner.kind == RouteKind.Lan || owner.kind == RouteKind.Public)
}

/** Whether using [route] would send a paired token over plain HTTP that was not paired that way. */
fun List<SavedRoute>.sendsTokenInClear(route: SavedRoute, tailscale: Boolean = route.tailscale): Boolean {
    if (route.isRelay || route.connectSession || tailscale || route.url?.isHttps != false) return false
    val owner = route.borrows ?: return false
    return !allowsPlainHttp(owner)
}

fun List<SavedRoute>.usable(): List<SavedRoute> = filterNot { sendsTokenInClear(it) }

data class ReportedEndpoint(val address: String, val kind: String? = null)

/**
 * Folds in the addresses a connected machine reports about itself. Returns null when nothing changes.
 * A learned address the machine no longer reports is dropped; saved ones are never touched.
 */
fun List<SavedRoute>.learning(active: SavedRoute, reported: List<ReportedEndpoint>): List<SavedRoute>? {
    val overConnect = active.signsInThroughConnect
    val owner = if (overConnect) null else active.borrows ?: active.id
    val seen = LinkedHashMap<String, HttpUrl>()
    val tailscale = HashSet<String>()
    for (endpoint in reported) {
        val url = endpoint.address.toHttpUrlOrNull() ?: continue
        // A loopback address names whichever device opens it, never the machine.
        if (Hosts.isLoopback(url.host)) continue
        val origin = url.originText()
        seen[origin] = url
        if (endpoint.kind == "tailnet") tailscale += origin
    }
    val known = filter { !it.learned }.mapNotNullTo(HashSet()) { it.url?.originText() }
    val kept = mapNotNull { route ->
        val origin = route.url?.originText()
        if (!route.learned) return@mapNotNull if (origin == null || origin !in seen) route else route.copy(tailscale = origin in tailscale)
        if (origin == null || origin !in seen || origin in known) return@mapNotNull null
        if (sendsTokenInClear(route, origin in tailscale)) return@mapNotNull null
        known += origin
        route.copy(tailscale = origin in tailscale)
    }
    var next = kept
    for ((origin, url) in seen) {
        if (origin in known) continue
        if (!url.isHttps && owner != null && origin !in tailscale && !allowsPlainHttp(owner)) continue
        next = next.inserting(
            SavedRoute(
                id = if (owner == null) "learned:$origin" else "learned:$origin@$owner",
                address = "$origin/", learned = true, connectSession = overConnect, borrows = owner, tailscale = origin in tailscale,
            ),
        )
    }
    return next.takeIf { it != this }
}

/** Whether an address belongs to the network around the phone, which Android 17 guards with a permission. */
val HttpUrl.isOnLan: Boolean get() = !Hosts.isLoopback(host) && !Hosts.isTailnet(host) && !Hosts.isSharedSpace(host) && Hosts.isLan(host)

/** An address of a tailnet or of another VPN. It leads there only while a VPN runs on the phone. Without one, whatever network the phone is in answers for it. */
private val HttpUrl.needsVpn: Boolean get() = Hosts.isTailnet(host) || Hosts.isSharedSpace(host)

/**
 * Whether what is sent to this address stays between the phone and the machine: encrypted, or inside the tailnet while a [vpn] runs.
 * Anywhere else whoever answers only says which machine it is, so a code or a sign-in goes there only after a question.
 */
fun HttpUrl.isPrivateWay(vpn: Boolean): Boolean = isHttps || (vpn && needsVpn)

/**
 * Whether a sign-in that is not bound to this phone's key may be asked for at this address. Such a token is a
 * password sent with every request, so over plain HTTP it stays in the networks around the phone, and in the tailnet while a [vpn] runs.
 */
fun HttpUrl.keepsLastingToken(vpn: Boolean): Boolean = isHttps || Hosts.isLoopback(host) || if (needsVpn) vpn else Hosts.isLan(host)

/** What a touch on a computer found on the local network leads to. */
enum class NearbyTap {
    /** A new computer: its pairing. */
    Pair,

    /** A saved computer at an address it was not paired at. A code from the computer itself has to say that it is the same one. */
    AddAddress,

    /** A saved computer where it is known: its page. */
    Open,
}

/** [routes] are those of the saved computer with that id, or null when there is none. */
fun nearbyTap(routes: List<SavedRoute>?, address: HttpUrl): NearbyTap = when {
    routes == null -> NearbyTap.Pair
    routes.sameAddress(address) == null -> NearbyTap.AddAddress
    else -> NearbyTap.Open
}

fun HttpUrl.originText(): String {
    val name = if (':' in host) "[$host]" else host
    val plain = port == HttpUrl.defaultPort(scheme)
    return "$scheme://$name${if (plain) "" else ":$port"}"
}
