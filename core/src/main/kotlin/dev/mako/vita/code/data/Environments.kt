package dev.mako.vita.code.data

import dev.mako.vita.protocol.ConnectWords
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.EnvironmentDescriptor
import dev.mako.vita.protocol.OrchestrationProtocolVersion
import dev.mako.vita.protocol.PairingTarget
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.canRemove
import dev.mako.vita.protocol.inserting
import dev.mako.vita.protocol.isOnLan
import dev.mako.vita.protocol.keepsLastingToken
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.ordered
import dev.mako.vita.protocol.origin
import dev.mako.vita.protocol.pairing
import dev.mako.vita.protocol.removing
import dev.mako.vita.protocol.sameAddress
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.withoutConnect
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/** Every machine this phone knows, and one live connection to each. */
class Environments(
    private val context: Context,
    private val vault: Vault,
    private val scope: CoroutineScope,
    connectConfig: ConnectConfig = ConnectConfig(),
    private val example: ExampleWorld? = null,
    onThreadDeleted: (String, String) -> Unit = { _, _ -> },
) {
    val pictures by lazy { PictureIndex(context, examples = example != null) }
    private val cache = ShellCache(ShellCache.folder(context), scope) { id, thread ->
        onThreadDeleted(id, thread)
        if (example == null) {
            ThreadCache.of(context).delete(id, thread)
            pictures.forget(ThreadKey(id, thread))
        }
    }
    val http: OkHttpClient = example?.http ?: ConnectionPool().let { lines ->
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .connectionPool(lines).addInterceptor(FreshLines(lines, SystemClock::elapsedRealtime))
            .build()
    }
    // Liveness is the RPC layer's job, so the socket itself never times out on silence.
    private val socketHttp = example?.sockets ?: http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()
    val key by lazy { KeystoreDpopKey.loadOrCreate() }
    private val writes = Mutex()
    val client = ClientIdentity(
        label = "Vita Code on ${Build.MODEL}",
        appVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0",
        tablet = context.resources.configuration.smallestScreenWidthDp >= 600,
    )
    // Whoever waits for an account behind a line that is dead holds up all others, so none waits for long.
    val connect = Connect(connectConfig, vault, http.newBuilder().callTimeout(10, TimeUnit.SECONDS).build(), { key }, client, scope)

    val localNetwork = LocalNetwork(context)

    private val _connections = MutableStateFlow<List<EnvironmentConnection>?>(null)

    /** Null until the saved machines have been read, so the app can tell "none" from "not yet". */
    val connections: StateFlow<List<EnvironmentConnection>?> = _connections.asStateFlow()

    /** Toggling a computer updates its record without replacing the connection list. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val enabledIds: Flow<Set<String>?> = connections.flatMapLatest { all ->
        if (all.isNullOrEmpty()) flowOf(all?.let { emptySet<String>() })
        else combine(all.map { it.record }) { saved -> saved.filter { it.enabled }.mapTo(HashSet()) { it.id } }
    }.distinctUntilChanged()

    private val _whole = MutableStateFlow(example != null)

    /**
     * False while the saved machines could not be read. The list then has only what was paired since, and nothing
     * may be cleared away for a machine that is missing from it.
     */
    val whole: StateFlow<Boolean> = _whole.asStateFlow()

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val _online = MutableStateFlow(connectivity.activeNetwork != null)

    /** Whether the phone has any network at all. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    /** Whether what this app sends goes through a VPN. An address of a tailnet leads into it only then. */
    val vpn: Boolean get() = connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

    // A push check and a relay renewal can overlap for the same computer. Neither
    // should wake the others or put the line to sleep before the last request ends.
    private val listening = mutableMapOf<String, Int>()

    /** How awake the app needs every connection to be, before individual requests. */
    @Volatile var alertness = Alertness.Awake
        set(value) {
            synchronized(listening) {
                field = value
                _connections.value.orEmpty().forEach { it.alertness = level(it.id) }
            }
        }

    private fun level(id: String) =
        if (alertness == Alertness.Asleep && id in listening) Alertness.Listening else alertness

    private fun hold(ids: Set<String>, change: Int) = synchronized(listening) {
        for (id in ids) {
            val count = (listening[id] ?: 0) + change
            if (count == 0) listening.remove(id) else listening[id] = count
            find(id)?.alertness = level(id)
        }
    }

    /** Keep just the named connections available, including ones still being restored. */
    suspend fun <T> whileListeningTo(ids: Set<String>, work: suspend () -> T): T {
        hold(ids, 1)
        try { return work() } finally { hold(ids, -1) }
    }

    private fun add(new: List<EnvironmentConnection>, first: Boolean) {
        synchronized(listening) {
            new.forEach { it.alertness = level(it.id) }
            val known = _connections.value.orEmpty()
            _connections.value = if (first) new + known else known + new
        }
        new.forEach { it.start() }
    }

    init {
        if (example != null) {
            _online.value = true
            add(listOf(connection(example.saved)), first = true)
        } else begin()
    }

    private fun begin() {
        connect.onSignedOut = ::leaveConnect
        connect.onMachines = ::adopt
        scope.launch(Dispatchers.IO) {
            val reader = ListSerializer(SavedEnvironmentReader)
            val first = vault.look(FileName, reader)
            take((first as? Kept.Some)?.value.orEmpty(), whole = first !is Kept.Unread, late = false)
            connect.start()
            // The app goes on with what is paired from now on, and the saved machines join it when they can be read.
            if (first is Kept.Unread) take((vault.await(FileName, reader) as? Kept.Some)?.value.orEmpty(), whole = true, late = true)
        }
        connectivity.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _online.value = true
                    wakeAll(refreshAccount = alertness == Alertness.Awake)
                }

                override fun onLost(network: Network) {
                    _online.value = false
                }
            },
        )
    }

    fun find(id: String): EnvironmentConnection? = _connections.value?.find { it.id == id }

    /** The same for whoever may come before the saved machines were read. Null only once it is sure that there is none. */
    suspend fun await(id: String): EnvironmentConnection? = find(id)
        // The list is there before it is called whole, so it is looked at only once that is known.
        ?: combine(connections, whole) { _, whole -> find(id) to whole }.first { (found, whole) -> found != null || whole }.first

    fun wakeAll(refreshAccount: Boolean = true) {
        vault.retry()
        _connections.value.orEmpty().forEach { it.rouse() }
        if (refreshAccount) connect.wake()
    }

    fun wake(ids: Set<String>) {
        vault.retry()
        ids.forEach { find(it)?.rouse() }
    }

    /**
     * Pairs with the machine at [target]. With [expected] the address is added as a route of that saved
     * machine. Everything that could be wrong is checked before the one-time code is spent.
     */
    suspend fun pair(target: PairingTarget, expected: String? = null): EnvironmentConnection = withContext(Dispatchers.IO) {
        val api = EnvironmentApi(http, target.httpBaseUrl, key)
        val descriptor = try {
            api.descriptor()
        } catch (error: IOException) {
            if (error is HttpStatusException || !target.httpBaseUrl.isOnLan || !localNetwork.blocks()) throw error
            throw LinkException(LinkProblem({ localNetworkBlocked(target.httpBaseUrl.host) }, LinkPart.Phone, LinkTrouble.LocalNetwork), error)
        }
        checkPairing(descriptor, target.httpBaseUrl, expected)
        // A machine that can't renew a sign-in hands out one that lasts and is not bound to this phone's key.
        val bound = descriptor.has("accessTokenRenewal")
        val exposed = { IllegalStateException(ConnectWords.current.pairNeedsEncryption(descriptor.label)) }
        if (!bound && !target.httpBaseUrl.keepsLastingToken(vpn)) throw exposed()
        // The code works once. What it bought is kept even when nobody waits for it any more.
        withContext(NonCancellable) {
            val credential = api.redeem(target.code, client, bound)
            if (credential is Credential.Bearer && !target.httpBaseUrl.keepsLastingToken(vpn)) throw exposed()
            savePaired(descriptor, SavedRoute.paired(target.httpBaseUrl.origin(), credential))
        }
    }

    private fun checkPairing(descriptor: EnvironmentDescriptor, address: HttpUrl, expected: String?) {
        if (expected != null && descriptor.environmentId != expected) {
            throw IllegalStateException(ConnectWords.current.pairOther(descriptor.label))
        }
        val known = find(descriptor.environmentId)
        if (expected == null && known != null && known.saved.routes.sameAddress(address) == null) {
            throw IllegalStateException(ConnectWords.current.pairKnown(known.saved.label))
        }
        // An outdated machine is still saved, so it can be updated from this phone.
        if (descriptor.orchestrationProtocolVersion > OrchestrationProtocolVersion) {
            throw IllegalStateException(ConnectWords.current.machineNewer(descriptor.label))
        }
    }

    private suspend fun savePaired(descriptor: EnvironmentDescriptor, route: SavedRoute): EnvironmentConnection = writes.withLock {
        val known = find(descriptor.environmentId)
        connect.setRemoved(descriptor.environmentId, false)
        if (known == null) {
            install(SavedEnvironment(descriptor.environmentId, descriptor.label, listOf(route)))
        } else {
            known.setRoutes(known.saved.routes.pairing(route))
            known.setEnabled(true)
            known
        }.also { persist() }
    }

    /**
     * Turns an address found through T3 Connect into one this phone is paired with, so it works without
     * the relay. The machine makes a code that only this phone's key can spend.
     */
    suspend fun pairDirectly(id: String, routeId: String) = withContext(Dispatchers.IO) {
        val connection = find(id) ?: throw IllegalStateException(ConnectWords.current.computerGone())
        val found = connection.saved.routes.firstOrNull { it.id == routeId && it.isConnectLearned }
            ?: throw IllegalStateException(ConnectWords.current.directOnlyFound())
        if (connection.route.value?.signsInThroughConnect != true) {
            throw IllegalStateException(ConnectWords.current.directConnectFirst(connection.saved.label))
        }
        val descriptor = connection.descriptor.value
        if (descriptor?.has("sessionKeyPairing") != true || !descriptor.has("accessTokenRenewal")) {
            throw IllegalStateException(ConnectWords.current.directUpdate(connection.saved.label))
        }
        val issued = connection.post("/api/auth/pairing-token", buildJsonObject { put("bindToSessionKey", true) }).obj()
        val code = issued?.get("credential").str() ?: throw IOException(ConnectWords.current.directNoCode(connection.saved.label))
        val address = requireNotNull(found.url)
        try {
            val api = EnvironmentApi(http, address, key)
            checkPairing(api.descriptor(), address, id)
            val credential = api.redeem(code, client, bindToKey = true)
            check(credential is Credential.Dpop) { ConnectWords.current.directNoSignature() }
            writes.withLock {
                val routes = connection.saved.routes
                // Signing out, or removing the route, while this ran wins.
                check(routes.any { it.id == routeId && it.isConnectLearned }) { ConnectWords.current.directChanged() }
                connection.setRoutes(routes.pairing(SavedRoute.paired(address, credential, overConnect = true, tailscale = found.tailscale)))
                persist()
            }
        } catch (error: Exception) {
            issued?.get("id").str()?.let { unused ->
                runCatching { connection.post("/api/auth/pairing-links/revoke", buildJsonObject { put("id", unused) }) }
            }
            throw error
        }
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = writes.withLock { find(id)?.setEnabled(enabled) }

    suspend fun setPinned(id: String, pinned: Boolean) = writes.withLock { find(id)?.save { it.copy(pinned = pinned) } }

    suspend fun orderRoutes(id: String, routeIds: List<String>) =
        writes.withLock { find(id)?.run { setRoutes(saved.routes.ordered(routeIds)) } }

    suspend fun removeRoute(id: String, routeId: String) = writes.withLock {
        val connection = find(id) ?: return@withLock
        val route = connection.saved.routes.firstOrNull { it.id == routeId } ?: return@withLock
        if (!connection.saved.routes.canRemove(route)) return@withLock
        // Otherwise the account would bring it back with its next answer.
        if (route.isRelay) connect.setRemoved(id, true)
        connection.setRoutes(connection.saved.routes.removing(routeId))
    }

    /** Moves the first paired address, keeping its sign-in. */
    suspend fun changeAddress(id: String, address: HttpUrl) = writes.withLock {
        val connection = find(id) ?: return@withLock
        val route = connection.saved.routes.firstOrNull { it.credential != null } ?: throw IllegalStateException(ConnectWords.current.addressManaged())
        val moved = SavedRoute.paired(address.origin(), requireNotNull(route.credential), route.pairedOverConnect)
        // Addresses that borrowed the old one's sign-in are learned again from the new one.
        connection.setRoutes(connection.saved.routes.removing(route.id).pairing(moved))
    }

    suspend fun remove(id: String) = withContext(Dispatchers.IO) { writes.withLock { forget(id, byUser = true) } }

    /** Saves a machine on the account that this phone doesn't have yet, or adds the relay to one it has. */
    suspend fun addFromConnect(id: String) = writes.withLock {
        val machine = connect.machines.value.list.firstOrNull { it.id == id } ?: return@withLock
        connect.setRemoved(id, false)
        find(id)?.reachOverConnect() ?: install(SavedEnvironment(id, machine.label, listOf(SavedRoute.Relay)))
        persist()
    }

    /** One that was paired with a code can be reached from anywhere as well. Its own addresses stay before the relay. */
    private fun EnvironmentConnection.reachOverConnect(): Boolean {
        val routes = saved.routes
        if (routes.any { it.isRelay }) return false
        setRoutes(routes.inserting(SavedRoute.Relay))
        return true
    }

    /** A signed-in phone reaches every machine on the account through it, those it has already too, except what it was told to leave out. */
    private suspend fun adopt(machines: List<ConnectMachine>, current: () -> Boolean) = writes.withLock {
        if (!current()) return@withLock
        var changed = false
        for (machine in machines) {
            val known = find(machine.id)
            if (known != null) {
                if (!machine.record.publishesOnly && !connect.isRemoved(machine.id) && known.reachOverConnect()) changed = true
                if (machine.status?.online == true && known.link.value is Link.Retrying) known.wake()
                continue
            }
            val version = machine.status?.descriptor?.orchestrationProtocolVersion
            if (machine.record.publishesOnly || connect.isRemoved(machine.id) || (version != null && version != OrchestrationProtocolVersion)) continue
            install(SavedEnvironment(machine.id, machine.label, listOf(SavedRoute.Relay)))
            changed = true
        }
        if (changed) persist()
    }

    /** What came from the account goes with it. Addresses paired by hand stay. */
    private suspend fun leaveConnect() = writes.withLock {
        var changed = false
        for (connection in _connections.value.orEmpty()) {
            val routes = connection.saved.routes
            val left = routes.withoutConnect()
            if (left.size == routes.size) continue
            if (left.isEmpty()) {
                forget(connection.id, byUser = false)
                // Removing a computer also saves any routes changed so far.
                changed = false
            } else {
                connection.setRoutes(left)
                changed = true
            }
        }
        if (changed) persist()
    }

    /**
     * Puts what was saved into the list. A machine that was paired again while the list could not be read keeps its
     * new sign-in, and gets back what was saved for it besides.
     */
    private suspend fun take(saved: List<SavedEnvironment>, whole: Boolean, late: Boolean) = writes.withLock {
        val now = _connections.value.orEmpty()
        for (old in saved) now.find { it.id == old.id }?.let { known ->
            val mine = known.saved.routes.filter { !it.learned }
            known.setRoutes(mine.fold(old.routes) { routes, route -> if (route.credential != null) routes.pairing(route) else if (route.isRelay && routes.none { it.isRelay }) routes.inserting(route) else routes })
            if (old.pinned) known.save { it.copy(pinned = true) }
        }
        add(saved.filter { old -> now.none { it.id == old.id } }.map(::connection), first = true)
        _whole.value = whole
        if (!whole) return@withLock
        if (late) persist()
        dropOriginal()
    }

    /**
     * An earlier version kept the last list it could still read beside the new one, with the sign-ins of machines that
     * were removed since. It goes once the new list has been written and read back.
     */
    private fun dropOriginal() {
        if (!vault.exists(Original) || !persist()) return
        val back = (vault.look(FileName, ListSerializer(SavedEnvironment.serializer())) as? Kept.Some)?.value ?: return
        if (back.map { it.id } == _connections.value.orEmpty().map { it.id }) vault.delete(Original)
    }

    private suspend fun forget(id: String, byUser: Boolean) = withContext(NonCancellable + Dispatchers.IO) {
        val connection = find(id) ?: return@withContext
        connection.forget()
        if (byUser && (connection.saved.routes.any { it.isRelay } || connect.account.value is AccountState.SignedIn)) connect.setRemoved(id, true)
        connect.dropSession(id)
        _connections.value = _connections.value.orEmpty().filter { it.id != id }
        cache.delete(id)
        // Stay under the pairing lock until cleanup ends. A new pairing can have the same id.
        ThreadCache.of(context).deleteAll(id)
        pictures.forget(id)
        UsageFiles.forget(context, id)
        persist()
        // Nobody can read an old copy or what was put aside to see who is in it, so none of that stays.
        vault.deleteOld(Original)
    }

    private fun install(saved: SavedEnvironment): EnvironmentConnection =
        connection(saved.copy(mediaKey = UUID.randomUUID().toString())).also { add(listOf(it), first = false) }

    private fun connection(saved: SavedEnvironment) =
        EnvironmentConnection(saved, http, socketHttp, key, client, connect, _online::value, cache, scope) {
            scope.launch(Dispatchers.IO) { persist() }
        }.also { it.localBlocked = localNetwork::blocks }

    /**
     * Saves the list as it is when it is written. False when the phone did not take it: it stays in memory, and the
     * vault writes it as soon as it can.
     */
    private fun persist(): Boolean =
        example != null || vault.save(FileName, ListSerializer(SavedEnvironment.serializer())) { _connections.value.orEmpty().map { it.saved } }

    private companion object {
        const val FileName = "environments"
        const val Original = "$FileName.v1"
    }
}
