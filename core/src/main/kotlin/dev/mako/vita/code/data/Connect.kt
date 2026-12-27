package dev.mako.vita.code.data

import dev.mako.vita.protocol.ConnectWords
import dev.mako.vita.protocol.ClerkApi
import dev.mako.vita.protocol.ClerkException
import dev.mako.vita.protocol.ClerkToken
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.ConnectAccount
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.DpopKey
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.HostRequest
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.LinkRegistration
import dev.mako.vita.protocol.RelayApi
import dev.mako.vita.protocol.RelayMachine
import dev.mako.vita.protocol.RelayStatus
import dev.mako.vita.protocol.RelayToken
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SignInStep
import dev.mako.vita.protocol.deviceVerificationCode
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.thumbprint
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Public addresses of the account service and the relay. */
data class ConnectConfig(
    val accountUrl: String = "https://clerk.t3.codes",
    val tokenTemplate: String = "t3-relay",
    val relayUrl: String = "https://relay.t3.codes",
)

/** A sign-in to one machine that the relay arranged. It lasts an hour and only the relay can replace it. */
@Serializable
data class MachineSession(val accountId: String, val baseUrl: String, val token: String, val expiresAtMs: Long, val thumbprint: String)

sealed interface AccountState {
    data object Loading : AccountState
    data object SignedOut : AccountState
    data class SignedIn(val account: ConnectAccount) : AccountState
}

/** A machine on the account and what the relay last said about it. */
data class ConnectMachine(val record: RelayMachine, val status: RelayStatus? = null, val problem: LinkProblem? = null) {
    val id: String get() = record.environmentId

    /** The relay keeps the name from the last link. The machine's own answer has the current one. */
    val label: String get() = status?.descriptor?.label ?: record.label
    val checking: Boolean get() = status == null && problem == null
}

data class ConnectMachines(
    val list: List<ConnectMachine> = emptyList(),
    /** False until the account has answered once, so "none" is never shown for "not yet". */
    val listed: Boolean = false,
    val refreshing: Boolean = false,
    val problem: LinkProblem? = null,
)

/** The T3 Connect account on this phone: who is signed in, their machines, and sign-ins to each of them. */
class Connect internal constructor(
    config: ConnectConfig,
    private val vault: Vault,
    private val http: OkHttpClient,
    private val key: () -> DpopKey,
    private val client: ClientIdentity,
    private val scope: CoroutineScope,
) {
    @Serializable
    private data class Stored(
        val clientToken: String? = null,
        val sessionId: String? = null,
        val account: ConnectAccount? = null,
        val sessions: Map<String, MachineSession> = emptyMap(),
        val relayTokens: List<RelayToken> = emptyList(),
        /** Machines the user took off this phone. They stay off until added again or signed out. */
        val removed: Set<String> = emptySet(),
    )

    private val stored = MutableStateFlow(Stored())
    private val ready = CompletableDeferred<Unit>()
    private val clerk = ClerkApi(http, config.accountUrl.toHttpUrl(), config.tokenTemplate, { stored.value.clientToken }) { token ->
        change { it.copy(clientToken = token) }
    }
    internal val relayOrigin = config.relayUrl.trimEnd('/')
    private val relay = RelayApi(http, config.relayUrl.toHttpUrl(), key, { stored.value.relayTokens }) { tokens ->
        change { it.copy(relayTokens = tokens) }
    }

    /** Goes up whenever the signed-in account changes, so work begun for the old one is thrown away. */
    @Volatile private var generation = 0
    internal val loginVersion: Int get() = generation
    private var accountToken: ClerkToken? = null
    private val tokenLock = Mutex()
    private val minting = ConcurrentHashMap<String, Mutex>()
    private val refreshing = Mutex()
    @Volatile private var checkedAt = 0L

    private val _account = MutableStateFlow<AccountState>(AccountState.Loading)
    val account: StateFlow<AccountState> = _account.asStateFlow()
    private val _machines = MutableStateFlow(ConnectMachines())
    val machines: StateFlow<ConnectMachines> = _machines.asStateFlow()

    /** Set by [Environments]. Runs to its end before another account can be used. */
    internal var onSignedOut: suspend () -> Unit = {}
    internal var onMachines: suspend (List<ConnectMachine>, current: () -> Boolean) -> Unit = { _, _ -> }

    internal fun start() {
        scope.launch(Dispatchers.IO) {
            var kept = vault.look(FileName, Stored.serializer())
            (kept as? Kept.Some)?.let { stored.value = it.value }
            ready.complete(Unit)
            if (kept is Kept.Unread) {
                // Who is signed in is not known yet, and stays unknown: taken for signed out, the account's machines would go.
                val started = generation
                kept = vault.await(FileName, Stored.serializer())
                // Whoever signed in or out meanwhile has decided anew.
                val late = (kept as? Kept.Some)?.value?.takeIf { started == generation }
                if (late != null) change { now -> late.copy(clientToken = now.clientToken ?: late.clientToken, removed = late.removed + now.removed) }
            }
            val account = stored.value.account
            if (account == null) {
                // A sign-in that is gone for good takes nothing along. Its machines say that it is needed again.
                if (kept !is Kept.Lost) onSignedOut()
                _account.value = AccountState.SignedOut
            } else {
                _account.value = AccountState.SignedIn(account)
                verify()
                refresh()
            }
        }
    }

    // Signing in

    suspend fun begin(email: String): SignInStep {
        ready.await()
        return clerk.begin(email).also { if (it is SignInStep.Done) finish() }
    }

    suspend fun resend(step: SignInStep.EmailCode) = clerk.resend(step)

    suspend fun confirm(step: SignInStep.EmailCode, code: String): SignInStep =
        clerk.confirm(step, code).also { if (it is SignInStep.Done) finish() }

    suspend fun confirm(step: SignInStep.SecondFactor, code: String, backup: Boolean): SignInStep =
        clerk.confirm(step, code, backup).also { if (it is SignInStep.Done) finish() }

    private suspend fun finish() {
        val session = clerk.session() ?: throw IOException(ConnectWords.current.accountIncomplete())
        if (stored.value.account.let { it != null && it.id != session.account.id }) forget()
        generation++
        accountToken = null
        change { it.copy(sessionId = session.sessionId, account = session.account) }
        _account.value = AccountState.SignedIn(session.account)
        scope.launch { refresh() }
    }

    suspend fun signOut() {
        ready.await()
        val sessionId = stored.value.sessionId
        forget()
        withTimeoutOrNull(5_000) { runCatching { if (sessionId != null) clerk.end(sessionId) } }
        change { it.copy(clientToken = null) }
    }

    /** Drops everything that belongs to the account, before anything else can use it. */
    private suspend fun forget() {
        generation++
        accountToken = null
        // A deliberate sign-out must also clear an account we couldn't read at startup.
        change(force = true) { Stored(clientToken = it.clientToken) }
        _machines.value = ConnectMachines()
        onSignedOut()
        _account.value = AccountState.SignedOut
    }

    /** Asks who is signed in. Being unable to ask changes nothing: only a clear answer signs the phone out. */
    private suspend fun verify() {
        val started = generation
        val session = try {
            clerk.session()
        } catch (_: IOException) {
            return
        }
        if (started != generation) return
        if (session == null) {
            forget()
        } else if (session.account.id != stored.value.account?.id) {
            finish()
        } else {
            change { it.copy(sessionId = session.sessionId, account = session.account) }
            _account.value = AccountState.SignedIn(session.account)
        }
    }

    private suspend fun accountToken(): String = tokenLock.withLock {
        ready.await()
        accountToken?.takeIf { it.expiresAtMs > System.currentTimeMillis() + 10_000 }?.let { return@withLock it.jwt }
        val started = generation
        val sessionId = stored.value.sessionId ?: throw LinkException(SignedOutProblem)
        try {
            val token = clerk.token(sessionId)
            if (started != generation) throw LinkException(SignedOutProblem)
            accountToken = token
            token.jwt
        } catch (error: ClerkException) {
            if (error.status != 401 && error.status != 404) throw LinkException(accountProblem(error), error)
            scope.launch { verify() }
            throw LinkException(SignedOutProblem, error)
        } catch (error: LinkException) {
            throw error
        } catch (error: IOException) {
            throw LinkException(accountProblem(error), error)
        }
    }

    // Signing in to a machine

    /**
     * A live sign-in to a machine, reused until a minute before it ends. [rejected] is one the machine turned down.
     * With [direct] a new one is redeemed at that address of the machine, so a tunnel that is down holds up nobody
     * who can reach the machine itself.
     */
    internal suspend fun session(environmentId: String, rejected: String? = null, direct: HttpUrl? = null): MachineSession {
        ready.await()
        val started = generation
        return minting.computeIfAbsent("$environmentId ${direct ?: ""}") { Mutex() }.withLock {
            val account = stored.value.account ?: throw LinkException(SignedOutProblem)
            val thumbprint = key().thumbprint()
            fun usable(session: MachineSession?) = session?.takeIf {
                it.accountId == account.id && it.thumbprint == thumbprint && it.token != rejected &&
                    it.expiresAtMs > System.currentTimeMillis() + SessionMarginMs
            }
            val before = stored.value.sessions[environmentId]
            usable(before)?.let { return@withLock it }
            val session = withTimeoutOrNull(MintTimeoutMs) { mint(environmentId, account.id, thumbprint, direct) }
                ?: throw LinkException(LinkProblem({ relaySlow() }, LinkPart.Relay, LinkTrouble.Timeout, overConnect = true))
            if (started != generation) throw LinkException(SignedOutProblem)
            change { state ->
                val now = state.sessions[environmentId]
                // One made meanwhile through the tunnel has also proved the tunnel, so it is the one to keep.
                if (direct != null && now != before && usable(now) != null) state else state.copy(sessions = state.sessions + (environmentId to session))
            }
            session
        }
    }

    private suspend fun mint(environmentId: String, accountId: String, thumbprint: String, direct: HttpUrl?): MachineSession {
        val bootstrap = relay.connect(accountToken(), environmentId)
        val api = EnvironmentApi(http, direct ?: bootstrap.endpoint.httpBaseUrl.toHttpUrl(), key())
        // A local address can have passed to another machine since it was learned, so it says who it is once more
        // before it gets anything.
        val descriptor = api.descriptor()
        if (bootstrap.environmentId != environmentId || descriptor.environmentId != environmentId) {
            throw LinkException(
                if (direct == null) LinkProblem({ relayOtherComputer() }, LinkPart.Tunnel, LinkTrouble.WrongMachine, true, true)
                else LinkProblem({ machineOther() }, LinkPart.Machine, LinkTrouble.WrongMachine, lasting = true, overConnect = true),
            )
        }
        val credential = try {
            api.redeem(bootstrap.credential, client, bindToKey = true)
        } catch (error: HttpStatusException) {
            if (error.errorTag != "EnvironmentConnectApprovalPendingError") throw LinkException(problemOf(error, if (direct == null) SavedRoute.Relay else null, descriptor.label), error)
            val code = deviceVerificationCode(thumbprint)
            throw LinkException(
                LinkProblem(
                    { machineApprove(descriptor.label, code) }, LinkPart.Machine, LinkTrouble.Approval,
                    overConnect = true, status = error.status, traceId = error.body.obj()?.get("traceId").str(), approvalCode = code,
                ),
                error,
            )
        }
        val expires = (credential as? Credential.Dpop)?.expiresAtMs ?: (System.currentTimeMillis() + 3_600_000)
        return MachineSession(accountId, bootstrap.endpoint.httpBaseUrl, credential.token, expires, thumbprint)
    }

    internal fun dropSession(environmentId: String) = change { it.copy(sessions = it.sessions - environmentId) }

    // Machines on the account

    internal fun isRemoved(environmentId: String) = environmentId in stored.value.removed
    internal fun setRemoved(environmentId: String, removed: Boolean) =
        change { it.copy(removed = if (removed) it.removed + environmentId else it.removed - environmentId) }

    /** Checks again after the app comes forward, but not on every glance at the phone. */
    internal fun wake() {
        if (_account.value !is AccountState.SignedIn || System.currentTimeMillis() - checkedAt < WakeCooldownMs) return
        scope.launch { refresh() }
    }

    suspend fun refresh() = refreshing.withLock {
        val started = generation
        if (stored.value.account == null) return@withLock
        checkedAt = System.currentTimeMillis()
        _machines.update { it.copy(refreshing = true) }
        try {
            val token = accountToken()
            val records = relay.machines(token)
            if (started != generation) return@withLock
            val before = _machines.value.list.associateBy { it.id }
            _machines.update { state -> state.copy(list = records.map { ConnectMachine(it, before[it.environmentId]?.status) }, listed = true, problem = null) }
            coroutineScope {
                records.filter { !it.publishesOnly }.map { record -> async { check(started, token, record) } }.awaitAll()
            }
            if (started == generation) onMachines(_machines.value.list) { started == generation }
        } catch (error: IOException) {
            if (started == generation) _machines.update { it.copy(problem = problemOf(error, SavedRoute.Relay, "T3 Connect")) }
            checkedAt = 0
        } finally {
            if (started == generation) _machines.update { it.copy(refreshing = false) }
        }
    }

    private suspend fun check(started: Int, token: String, record: RelayMachine) {
        val result = try {
            val status = relay.status(token, record.environmentId)
            // An answer about another machine or address is not an answer about this one.
            val same = status.environmentId == record.environmentId && status.endpoint == record.endpoint &&
                (status.descriptor == null || status.descriptor!!.environmentId == record.environmentId)
            if (same) ConnectMachine(record, status)
            else ConnectMachine(record, problem = LinkProblem({ relayOtherComputer() }, LinkPart.Relay, LinkTrouble.WrongMachine, true, true))
        } catch (error: IOException) {
            ConnectMachine(record, problem = problemOf(error, SavedRoute.Relay, record.label))
        }
        if (started == generation) _machines.update { state -> state.copy(list = state.list.map { if (it.id == result.id) result else it }) }
    }

    /** The phone authenticates to the relay, the computer signs the challenge. Never interchange the two. */
    internal suspend fun register(
        owner: String,
        environment: String,
        address: HttpUrl,
        managed: Boolean,
        prove: suspend (JsonObject) -> String,
        install: suspend (JsonObject) -> Unit,
        valid: () -> Boolean,
    ) {
        val started = generation
        fun verify() = check(started == generation && stored.value.account?.id == owner && valid())
        verify()
        val registration = LinkRegistration(environment, owner, address, relayOrigin, managed)
        val token = accountToken()
        verify()
        val challenge = relay.linkChallenge(token, registration)
        verify()
        val proof = prove(registration.challenge(challenge))
        verify()
        val configuration = relay.register(token, registration, proof)
        verify()
        install(configuration)
        dropSession(environment)
    }

    internal suspend fun removeLink(owner: String, environment: String, started: Int = generation) {
        check(started == generation && stored.value.account?.id == owner)
        val token = accountToken()
        check(started == generation && stored.value.account?.id == owner)
        relay.deregister(token, environment)
        check(started == generation)
        dropSession(environment)
        _machines.update { state -> state.copy(list = state.list.filter { it.id != environment }) }
    }

    suspend fun deregister(environmentId: String) {
        removeLink(stored.value.account?.id ?: throw LinkException(SignedOutProblem), environmentId)
    }

    suspend fun hostRequests(): List<HostRequest> = relay.hostRequests(accountToken())
    suspend fun approve(request: HostRequest) = relay.approve(accountToken(), request)
    suspend fun reject(request: HostRequest) = relay.reject(accountToken(), request)

    private fun change(force: Boolean = false, transform: (Stored) -> Stored) {
        stored.update { before ->
            val after = transform(before)
            if (!force && after == before) return
            after
        }
        // What the phone does not take now stays in [stored], and the vault writes it as soon as it can.
        scope.launch(Dispatchers.IO) { vault.save(FileName, Stored.serializer()) { stored.value } }
    }

    private fun accountProblem(error: IOException) = LinkProblem(
        { if (error is ClerkException) accountTrouble(error.status) else accountUnreachable() },
        LinkPart.Relay, LinkTrouble.Network, overConnect = true, status = (error as? ClerkException)?.status,
    )

    internal companion object {
        const val FileName = "connect"
        const val SessionMarginMs = 60_000L
        const val MintTimeoutMs = 30_000L
        const val WakeCooldownMs = 30_000L
        val SignedOutProblem = LinkProblem({ signInAgain() }, LinkPart.Relay, LinkTrouble.SignIn, lasting = true, overConnect = true)
    }
}
