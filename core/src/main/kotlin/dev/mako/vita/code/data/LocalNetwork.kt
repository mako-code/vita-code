package dev.mako.vita.code.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import dev.mako.vita.protocol.DefaultServerPort
import dev.mako.vita.protocol.EnvironmentDescriptor
import dev.mako.vita.protocol.LanMachine
import dev.mako.vita.protocol.forStrangers
import dev.mako.vita.protocol.lanHosts
import dev.mako.vita.protocol.sweepLan
import java.net.Inet4Address
import java.net.SocketException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.withIndex
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/** A computer on this network that runs T3 Code, with every address it answered at. */
data class NearbyMachine(val descriptor: EnvironmentDescriptor, val addresses: List<HttpUrl>) {
    val id: String get() = descriptor.environmentId
}

/** What is known of the network around the phone. */
data class Nearby(
    val machines: List<NearbyMachine> = emptyList(),
    /** False without Wi-Fi or a cable, where there is nothing to search. */
    val connected: Boolean = true,
    /** Every address was asked once since the network was joined. */
    val complete: Boolean = false,
    /** A VPN on this phone does not let apps use the network beneath it. */
    val barred: Boolean = false,
)

/** The network around the phone: whether Android lets the app use it, and which computers are on it. */
class LocalNetwork(private val context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    /** Android guards the local network from version 17 on. Before, every app may use it. */
    private var guarded = Build.VERSION.SDK_INT >= 37
    val allowed: Boolean
        @SuppressLint("InlinedApi")
        get() = !guarded || context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    /** Whether a silent local address may be silent because of Android. Away from Wi-Fi it would be silent anyway. */
    fun blocks(): Boolean {
        if (allowed) return false
        val on = connectivity.getNetworkCapabilities(connectivity.activeNetwork ?: return false) ?: return false
        return on.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || on.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private data class Joined(val network: Network, val own: List<Pair<String, Int>>)

    /** Wi-Fi and Ethernet networks with this phone's addresses on them. Never mobile data and never a VPN. */
    private fun networks(): Flow<List<Joined>> = callbackFlow {
        val joined = LinkedHashMap<Network, Joined>()
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = synchronized(joined) {
                joined[network] = Joined(network, properties.linkAddresses.filter { it.address is Inet4Address && !it.address.isLoopbackAddress }.map { it.address.hostAddress.orEmpty() to it.prefixLength })
                trySend(joined.values.toList())
                Unit
            }

            override fun onLost(network: Network) = synchronized(joined) {
                joined.remove(network)
                trySend(joined.values.toList())
                Unit
            }
        }
        connectivity.registerNetworkCallback(request, callback)
        // Android only reports what is there, so silence means that nothing is.
        if (connectivity.allNetworksOf(request).isEmpty()) trySend(emptyList())
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    @Suppress("DEPRECATION")
    private fun ConnectivityManager.allNetworksOf(request: NetworkRequest) = allNetworks.filter { network -> getNetworkCapabilities(network)?.let(request::canBeSatisfiedBy) == true }

    /**
     * Looks for computers for as long as it is collected, and starts over on another network. [known] are
     * those found a moment ago, so that they stay in place when the page comes back.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun watch(known: List<NearbyMachine> = emptyList(), port: Int = DefaultServerPort): Flow<Nearby> = networks().withIndex().transformLatest { (turn, joined) ->
        val places = joined.filter { it.own.isNotEmpty() }
        if (places.isEmpty()) {
            emit(Nearby(connected = false))
            awaitCancellation()
        }
        val asked = places.map { place -> strangers(place.network) to place.own.flatMap { (own, prefix) -> lanHosts(own, prefix) }.distinct() }
        val barred = places.all { !usable(it.network) }
        emitAll(searching(barred, known.takeIf { turn == 0 }.orEmpty()) { merge(*asked.map { (http, hosts) -> sweepLan(http, hosts, port) }.toTypedArray()) })
    }.flowOn(Dispatchers.IO)

    private fun strangers(network: Network) = OkHttpClient.Builder().forStrangers().socketFactory(network.socketFactory)
        .dispatcher(Dispatcher().apply { maxRequests = 64 }).build()

    /** A VPN that lets nothing past it makes binding to the network beneath it fail at once. */
    private fun usable(network: Network): Boolean = try {
        java.net.Socket().use { network.bindSocket(it) }
        true
    } catch (_: SocketException) {
        false
    }
}

private const val PauseMs = 20_000L

/**
 * Sweeps again and again with a pause between. A computer keeps its place in the list, new ones come last,
 * and one that stayed silent through two whole sweeps is gone.
 */
internal fun searching(barred: Boolean = false, known: List<NearbyMachine> = emptyList(), pauseMs: Long = PauseMs, sweep: () -> Flow<LanMachine>): Flow<Nearby> = flow {
    val found = LinkedHashMap(known.associateBy { it.id })
    val seen = HashMap<HttpUrl, Int>()
    var round = 0
    emit(Nearby(known, barred = barred))
    while (true) {
        sweep().collect { answer ->
            seen[answer.address] = round
            val before = found[answer.descriptor.environmentId]
            val addresses = before?.addresses.orEmpty()
            val next = NearbyMachine(answer.descriptor, if (answer.address in addresses) addresses else addresses + answer.address)
            if (next == before) return@collect
            found[next.id] = next
            emit(Nearby(found.values.toList(), complete = round > 0, barred = barred))
        }
        for (machine in found.values.toList()) {
            val left = machine.addresses.filter { round - (seen[it] ?: 0) < 2 }
            if (left.isEmpty()) found.remove(machine.id) else if (left.size < machine.addresses.size) found[machine.id] = machine.copy(addresses = left)
        }
        emit(Nearby(found.values.toList(), complete = true, barred = barred))
        round++
        delay(pauseMs)
    }
}
