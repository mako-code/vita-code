package dev.mako.vita.code.push

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import dev.mako.vita.code.VitaApp
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.Keep
import dev.mako.vita.code.connect.PushDelivery
import dev.mako.vita.code.connect.PushOffer
import dev.mako.vita.code.connect.RelayDesk
import dev.mako.vita.code.connect.RelayNow
import dev.mako.vita.code.connect.RelayTrouble
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Kept
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.watch.hurry
import dev.mako.vita.code.watch.quietNow
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.isPrivateWay
import dev.mako.vita.protocol.relayAddress
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException

/**
 * Has the user's computers wake this phone instead of staying connected to them. A push says only that one of them has
 * news. What it is, the phone asks that computer over its own connection. The relay between them is one the user has
 * put up and entered. Without it nobody is asked for anything.
 */
class Push(
    private val app: Context,
    private val graph: Graph,
    private val scope: CoroutineScope,
    private val messenger: Messenger,
    private val ask: suspend (address: String, password: String) -> RelayAnswer,
    private val now: () -> Long = System::currentTimeMillis,
    /** As long as Android lets a message be worked on, less the time to say what was found. */
    private val lookMs: Long = 18_000,
    /** Bound each connection separately so a sleeping laptop cannot hold up the others. */
    private val tendMs: Long = 9_000,
    /** Has [tend] called again as soon as there is a network, also when the app has ended by then. */
    private val tryLater: () -> Unit = { GiveUpWork.start(app) },
    /** Has [look] called where Android gives it the time, after so many milliseconds. */
    private val startLook: (Long) -> Unit = { wait -> LookWork.start(app, wait) },
) : RelayDesk {
    private val prefs = graph.prefs
    private val offer = PushOffer.of(graph)
    private val _book = MutableStateFlow(PushBook())
    val book: StateFlow<PushBook> = _book.asStateFlow()
    /** Null until the book was looked for, false while it is there and cannot be read. */
    private val read = MutableStateFlow<Boolean?>(null)
    private val saving = Mutex()

    /**
     * Pushes that came while the book could not be read, by their word, since when. Firebase says each only once. Whose
     * word it is only the book knows, and a word belongs into no other file, so they are kept for as long as the app lives.
     */
    private val unread = LinkedHashMap<String?, Long>()

    /** One renewal at a time, so that two never make two sign-ins. */
    private val tending = Mutex()
    private var lastRegistration: Long? = null
    private val restart = MutableStateFlow<FirebaseProject?>(null)

    /** How often each computer's list was read for news it had. Whoever looks sees by it that one was reached, whatever has come since. */
    private val heardOut = MutableStateFlow(emptyMap<String, Int>())

    /** Why the relay lets this phone in no more. */
    private val trouble = MutableStateFlow<RelayTrouble?>(null)
    private val askingRelay = Mutex()

    private val on: Flow<Boolean> = combine(_book.map { it.relay != null }.distinctUntilChanged(), prefs.flow(AlertPrefs.alerts), prefs.flow(AlertPrefs.push)) { relay, alerts, push -> relay && alerts && push && messenger.here }.distinctUntilChanged()

    /** Those that did not answer when they were asked last, such as a laptop that is closed. */
    private val away = MutableStateFlow(emptySet<String>())

    /**
     * Whether every computer in use would wake this phone. If only one can't, the phone has to stay connected as before.
     * One that is away does not count, since a connection would not reach it either.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val pushed: Flow<Boolean> = combine(on, _book, inUse(), away) { on, book, used, away ->
        // Unregister can succeed even when deleting the installation fails. The old
        // addresses then look valid on disk but cannot wake the phone.
        Triple(book.takeIf { on && !it.leaving && !it.moves }, used, away)
    }.transformLatest { (book, used, away) ->
        while (true) {
            val time = now()
            val reaching = book?.reaching(time).orEmpty()
            emit(used.any { it in reaching } && used.all { it in reaching || it in away })
            // A promise that ran out is noticed when the phone is awake, and by the alarm when it sleeps.
            delay((book?.nextEnd(time) ?: return@transformLatest) - now() + 1)
        }
    }.distinctUntilChanged()

    private data class Coverage(
        val book: PushBook, val used: Set<String>, val away: Set<String>,
        val deferred: FirebaseProject?, val failed: Boolean,
    )

    // Checked only while the status page is visible. A closed laptop will be
    // asked again when it returns. There is nothing for the user to repair.
    @OptIn(ExperimentalCoroutinesApi::class)
    override val delivery: Flow<PushDelivery> = combine(
        _book, inUse(), away, restart, messenger.failures, ::Coverage,
    ).transformLatest { (book, used, away, deferred, failed) ->
        while (true) {
            val time = now()
            val reached = book.reaching(time)
            val state = when {
                deferred != null && book.relay?.firebase == deferred -> PushDelivery.Restart
                book.givingUp > 0L || (failed && book.installation == null && !book.moves) -> PushDelivery.Failed
                used.isEmpty() -> PushDelivery.NoComputer
                book.installation == null || book.moves || book.leaving -> PushDelivery.Waiting
                reached.containsAll(used) -> PushDelivery.Ready
                used.all { it in reached || it in away } -> PushDelivery.Away
                used.any { it in reached } -> PushDelivery.Partial
                else -> PushDelivery.Waiting
            }
            emit(state)
            delay((book.nextEnd(time) ?: return@transformLatest) - time + 1)
        }
    }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun inUse(): Flow<Set<String>> = graph.environments.connections.filterNotNull().flatMapLatest { all ->
        if (all.isEmpty()) flowOf(emptySet()) else combine(all.map { it.record }) { saved -> saved.filter { it.enabled }.mapTo(HashSet()) { it.id } }
    }.distinctUntilChanged()

    /** Those of [away] that the phone is connected to again. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun back(): Flow<Set<String>> = combine(graph.environments.connections.filterNotNull().flatMapLatest { all ->
        if (all.isEmpty()) flowOf(emptySet()) else combine(all.map { one -> one.shell.map { it.live }.distinctUntilChanged().map { live -> one.id.takeIf { live } } }) { it.filterNotNullTo(HashSet()) }
    }, away) { here, away -> away.filterTo(HashSet()) { it in here } }.distinctUntilChanged()

    fun start() {
        scope.launch(Dispatchers.IO) {
            var kept = graph.vault.look(FileName, PushBook.serializer())
            if (kept is Kept.Unread) {
                // Begun anew, every computer would get a second sign-in and the ones it has would be forgotten. So this waits.
                read.value = false
                kept = graph.vault.await(FileName, PushBook.serializer())
            }
            // What came before this was read is newer and joins it.
            (kept as? Kept.Some)?.value?.let { old -> _book.update { early -> early.owed.entries.fold(old) { book, (id, owed) -> book.owes(id, owed.since) } } }
            if (_book.value.withoutBuiltIn() != _book.value) {
                messenger.clearOld()
                change { it.withoutBuiltIn() }
            }
            // Up to 0.12 pushes could be on without the user having a relay. They are off now, and whoever was told of all
            // work wherever it began goes on being told, over the connection.
            if (prefs[AlertPrefs.push] && _book.value.relay == null) {
                if (prefs[AlertPrefs.alerts]) prefs[AlertPrefs.keep] = Keep.Always
                prefs[AlertPrefs.push] = false
            }
            val early = synchronized(unread) { read.value = true; unread.toMap().also { unread.clear() } }
            if (early.isNotEmpty()) launch { early.forEach { (word, sent) -> heard(word, sent) } }
            launch {
                combine(_book.map { it.relay }.distinctUntilChanged(), trouble, ::Pair).collect { (relay, trouble) ->
                    offer.relay.value = relay?.let { RelayNow(it.address, it.password, trouble) }
                    offer.available.value = relay != null && messenger.here
                    offer.desk.value = this@Push
                }
            }
            launch { _book.map { it.nameGoes }.distinctUntilChanged().collect { offer.nameGoes.value = it } }
            launch { on.collect { if (it) tending.withLock { register() } else end() } }
            // Until it is asked, the phone would sleep without it and hear nothing of its agents.
            launch { back().collect { if (it.isNotEmpty()) tend() } }
            launch {
                combine(on, _book, inUse()) { on, book, used -> if (on) used.mapNotNull { id -> book.computers[id]?.takeIf { it.trouble != null || it.lost }?.let { id to (it.trouble == PushTrouble.OpenWay) } } else emptyList() }.distinctUntilChanged().collect { without ->
                    offer.without.value = labels(without.map { it.first })
                    offer.open.value = labels(without.filter { it.second }.map { it.first })
                }
            }
            combine(on, _book.map { it.installation to it.relay?.copy(asked = 0) }.distinctUntilChanged(), inUse(), prefs.flow(AlertPrefs.whenNeeded), prefs.flow(AlertPrefs.onlyWhenNeeded)) { on, _, _, _, _ -> on }.collect { if (it) tend() }
        }
    }

    private fun labels(ids: List<String>): List<String> = ids.mapNotNull { graph.environments.find(it)?.saved?.label }

    private suspend fun change(what: (PushBook) -> PushBook) {
        if (_book.getAndUpdate(what) == _book.value) return
        // Always the newest, however many wait here. What the phone does not take now, the vault writes as soon as it can.
        saving.withLock { withContext(Dispatchers.IO) { graph.vault.save(FileName, PushBook.serializer()) { _book.value } } }
    }

    /** Whether the book is known. False while it cannot be read, when nothing is agreed, given up or looked for on a guess. */
    private suspend fun known(): Boolean = read.filterNotNull().first()

    // The relay

    /**
     * Asks the relay at [text] whether it can be used, and goes on with it when it can. Pushes are then on, since that is
     * what it is entered for. What an earlier relay was given is taken back first, see [PushBook.moves]. It goes on when
     * the page that asked is closed.
     */
    override suspend fun use(text: String, password: String): RelayTrouble? = scope.async {
        if (!messenger.here) return@async RelayTrouble.NoGoogle
        val address = relayAddress(text) ?: return@async RelayTrouble.NoAddress
        if (!address.startsWith("https://")) return@async RelayTrouble.NotHttps
        if (password.trim().length > LongestPassword) return@async RelayTrouble.WrongPassword
        when (val answer = ask(address, password.trim())) {
            is RelayAnswer.Bad -> answer.trouble
            is RelayAnswer.Good -> {
                read.first { it == true }
                askingRelay.withLock {
                    trouble.value = null
                    change { it.copy(relay = answer.relay.copy(asked = now())) }
                }
                prefs[AlertPrefs.push] = true
                null
            }
        }
    }.await()

    /** No relay any more. All that was agreed on with the computers and Google is taken back, as when pushes are turned off. */
    override suspend fun remove() = scope.async {
        read.first { it == true }
        askingRelay.withLock {
            trouble.value = null
            change { it.copy(relay = null) }
        }
        prefs[AlertPrefs.push] = false
        // Also where pushes were off already and something was still to be given back.
        scope.launch { tend() }
        Unit
    }.await()

    /** Has the relay say again what it is. Its owner may have changed the key or the project. */
    private suspend fun askRelay() = askingRelay.withLock {
        val book = _book.value
        val relay = book.relay ?: return@withLock
        // Where it takes nothing from a computer the password may have changed, so that is looked at sooner.
        val holds = if (book.computers.values.any { it.trouble == PushTrouble.NoWay || it.lost }) RenewEveryMs / 2 else RelayGoodMs
        if (now() - relay.asked in 0..<holds) return@withLock
        when (val answer = ask(relay.address, relay.password)) {
            is RelayAnswer.Good -> {
                trouble.value = null
                change { it.heardFrom(answer.relay.copy(asked = now())) }
            }
            // One that has worked goes on as it was, unless its owner has changed the password. Only the user can mend that.
            is RelayAnswer.Bad -> trouble.value = answer.trouble.takeIf { it == RelayTrouble.NoPassword || it == RelayTrouble.WrongPassword }
        }
    }

    /** Asks Google for a name, unless an earlier one has to go first, which [tend] sees to. Only within [tending]. */
    private suspend fun register() {
        // Startup and renewal can both run after an offline relay switch. The mutex
        // serializes them, but the second caller must also recognize the first attempt.
        val last = lastRegistration
        if (last != null && (!messenger.registrationFailed || now() - last in 0..<RegisterAgainMs)) return
        change { if (it.moves || it.leaving) it else it.copy(named = it.relay) }
        _book.value.takeIf { !it.moves && !it.leaving }?.named?.firebase?.let { project ->
            lastRegistration = now()
            messenger.register(project)
            restart.value = project.takeIf { messenger.needsRestart }
        }
    }

    /** Firebase knows this phone as [installation]. */
    fun registered(installation: String) {
        scope.launch {
            read.first { it == true }
            tending.withLock {
                val relay = _book.value.relay
                val project = relay?.firebase
                if (project == null || !on.first() || _book.value.moves || !messenger.isCalled(installation, project)) return@launch
                // One that is just being given up is no name to go on with.
                change { if (it.leaving || it.moves || !relay.isSameAs(it.relay)) it else it.copy(installation = installation, named = it.relay) }
            }
        }
    }

    /**
     * Turned off: every computer is told that it need not send any more. One that can't be reached stops by itself within
     * the hour, and is told at a later start. What it was given leads nowhere from now on, see [giveUpName].
     */
    private suspend fun end() {
        app.alarms.cancel(alarm())
        if (!_book.value.idle) tend()
    }

    /**
     * Takes back whatever was sealed for this phone, at once and without the computers' help: the relay keeps no list to
     * strike an address from, so the phone gives up the name that all of them lead to. Those still in use get new ones as
     * soon as there is a new name. Without a network this waits for the next [tend], which comes with the network.
     *
     * Google may never let a name go. After [AddressLivesMs] every address that was sealed for it has ended, so nothing
     * is lost by going on without that.
     */
    private suspend fun giveUpName(on: Boolean, renewing: Boolean) {
        val book = _book.value
        // A relay switch during renewal queues another pass. Let that pass revoke the old
        // leases before we forget the installation and register with the new relay.
        if (renewing && book.moves) return
        if (!book.leaving && !book.moves) return
        val project = book.named?.firebase
        // A clock that was set back proves nothing.
        val since = book.givingUp.takeIf { it in 1..now() } ?: now()
        if (project != null && !messenger.forget(project) && now() - since < AddressLivesMs) {
            change { it.copy(givingUp = since) }
            return tryLater()
        }
        restart.value = null
        lastRegistration = null
        change { it.left() }
        if (on) register()
    }

    /** Asks every computer to go on telling, where that is due, and sets the alarm for the next time. */
    suspend fun tend() {
        if (!known()) return
        val enabled = tending.withLock {
            val on = on.first()
            if (on) setAlarm() else if (_book.value.idle) return
            val renewing = on && !_book.value.moves
            coroutineScope {
                val all = graph.environments.connections.filterNotNull().first()
                // A list that could not be read lacks computers that are still the user's.
                if (graph.environments.whole.value) change { it.without(all.mapTo(HashSet()) { one -> one.id }) }
                // A failed registration gets no Firebase callback. Retry on the next visit
                // or ordinary renewal without scheduling extra background work.
                if (renewing && !_book.value.leaving) register()
                all.forEach { connection -> launch {
                    val wanted = renewing && connection.saved.enabled
                    val done = withTimeoutOrNull(tendMs) { tend(connection, wanted); true }
                    // One that is switched off often gives no answer at all. One the phone hears is only slow.
                    if (done == null && wanted && !connection.shell.value.live) away.update { it + connection.id }
                } }
            }
            if (!on) change { it.copy(owed = emptyMap(), leaving = it.leaving || it.named != null) }
            giveUpName(on, renewing)
            on
        }
        seek()
        // Last, since an alarm gives little time and this can wait.
        if (enabled) askRelay()
    }

    /** Sees to a look at what was heard and not looked for yet. */
    private fun seek() { _book.value.nextLook(now())?.let(startLook) }

    private suspend fun tend(connection: EnvironmentConnection, wantedAtAll: Boolean) {
        val id = connection.id
        val mine = _book.value.computers[id]
        val installation = _book.value.installation
        try {
            if (!wantedAtAll) {
                away.update { it - id }
                // Before it is asked: one that is out of reach, or only says that it forgot, keeps what it was given.
                change { it.takenBack(id) }
                if (mine?.token != null && mine.tokenEnds > now()) atDesk(connection) { desk, _ -> desk.leave(mine) }
                change { it.with(id, null) }
                return
            }
            val relay = _book.value.relay
            val key = relay?.point
            if (installation == null || key == null || _book.value.moves) return
            val wanted = newsWanted(prefs[AlertPrefs.whenNeeded], prefs[AlertPrefs.onlyWhenNeeded])
            val sealedFor = mark(installation, relay)
            if (mine != null && !mine.due(now(), wanted, sealedFor)) return
            atDesk(connection) { desk, owner ->
                var next = if (mine == null || mine.sealedFor != sealedFor || !mine.sealed(now())) {
                    if (mine != null) desk.leaveNews(mine)
                    fresh(installation, relay, sealedFor).copy(token = mine?.token, tokenEnds = mine?.tokenEnds ?: 0)
                } else mine
                if (next.needsSignIn(now())) {
                    val old = next.token
                    // A sign-in that was made and forgotten would stand in the computer's list for a month.
                    next = withContext(NonCancellable) {
                        val signIn = desk.signIn(owner, "${graph.environments.client.label} · Push")
                        next.copy(token = signIn.token, tokenEnds = now() + signIn.seconds * 1_000, held = emptyMap()).also { signed -> change { it.agreed(id, signed) } }
                    }
                    if (old != null) runCatching { desk.signOut(old) }
                }
                val token = requireNotNull(next.token)
                val asked = now()
                next.held.filterKeys { name -> wanted.none { it.name == name && it.urgent == next.held[name] } }.forEach { (name, urgent) -> desk.drop(token, name, next.address(urgent), next.secret) }
                val gaps = wanted.map { news ->
                    val address = next.address(news.urgent)
                    when (desk.hold(token, news.name, address, next.secret)) {
                        // One that had been asked for just so and was forgotten may have had something to tell since.
                        Telling.New -> mine?.held?.get(news.name) == news.urgent
                        Telling.GoesOn -> false
                        Telling.Failing -> {
                            change { it.missed(id) }
                            // Asked for anew, it says next time only what went wrong from now on.
                            desk.drop(token, news.name, address, next.secret)
                            desk.hold(token, news.name, address, next.secret)
                            false
                        }
                    }
                }
                away.update { it - id }
                next = next.copy(held = wanted.associate { it.name to it.urgent }, asked = asked, trouble = null, troubleSince = 0)
                change { book -> book.agreed(id, next).answers(id).let { if (true in gaps) it.owes(id, requireNotNull(mine).asked) else it } }
                // Android can suspend us between accepting the subscriptions and saving them. Rotating
                // addresses after the lease expired would make the next check see uninterrupted delivery.
                val savedAt = now()
                if (savedAt >= next.ends) {
                    change { it.owes(id, asked) }
                } else if (next.needsSeal(savedAt)) {
                    // The new address is there before the old one goes, so nothing falls between them.
                    val renewed = next.sealed(installation, relay)
                    wanted.forEach { desk.hold(token, it.name, renewed.address(it.urgent), renewed.secret) }
                    change { it.agreed(id, renewed) }
                    desk.leaveNews(next)
                }
            }
        } catch (error: DeskRefusal) {
            away.update { it - id }
            if (wantedAtAll) trouble(id, error.trouble)
        } catch (_: SignInEnded) {
            val ended = _book.value.computers[id] ?: return
            // Before its time only somebody at the computer ends it, and that is meant.
            if (now() < ended.tokenEnds) trouble(id, PushTrouble.Refused) else change { it.with(id, ended.copy(token = null)) }
        } catch (_: IOException) {
            // Out of reach. The next renewal tries again.
            away.update { it + id }
        } catch (_: SerializationException) {
            // Something else answers at its address, such as the sign-in page of a hotel or of a proxy.
            away.update { it + id }
        }
    }

    /**
     * The only way to a computer's events, for asking, renewing and taking back alike. The sign-in for them is a password
     * for a month, and address and secret wake this phone, so all of it goes only where nobody else can read along. That
     * need not be the way the phone is connected by: at home that is mostly the plain one, with T3 Connect or Tailscale saved beside it.
     */
    private suspend fun <T : Any> atDesk(connection: EnvironmentConnection, ask: suspend (EventDesk, Credential) -> T): T {
        val vpn = graph.environments.vpn
        return connection.requestPrivately(vpn) { api, owner ->
            // Asked again at the address it really goes to, which T3 Connect names only now.
            if (!api.baseUrl.isPrivateWay(vpn)) throw DeskRefusal(PushTrouble.OpenWay)
            ask(EventDesk(api), owner)
        } ?: asking(connection) { api, _ ->
            // A private route can recover between probes, for example after a captive portal.
            // It is safe to retry. Do not mark the computer as having only public routes.
            if (api.baseUrl.isPrivateWay(vpn)) throw IOException("Private route changed during the check")
            api.descriptor()
            throw DeskRefusal(PushTrouble.OpenWay)
        }
    }

    /**
     * Sends a request to a computer although the phone holds no connection, over whichever way it has. One with a single
     * address is asked there. With several, only a connection finds out which of them answers from here.
     */
    private suspend fun <T> asking(connection: EnvironmentConnection, ask: suspend (EnvironmentApi, Credential) -> T): T {
        if (connection.shell.value.live || connection.saved.routes.size < 2) return connection.request(ask)
        return graph.environments.whileListeningTo(setOf(connection.id)) {
            connection.hurry()
            if (!connection.awaitOnline(ConnectMs)) throw IOException("out of reach")
            connection.request(ask)
        }
    }

    /** What was asked for is remembered when only the way was cut, so that the phone looks once it is back. */
    private suspend fun trouble(id: String, trouble: PushTrouble) = change { book ->
        val computer = book.computers[id] ?: PushComputer("", "", "", "", "")
        book.with(id, computer.copy(token = computer.token.takeIf { trouble != PushTrouble.Refused }, trouble = trouble, troubleSince = now(), held = computer.held.takeIf { trouble == PushTrouble.NoWay || trouble == PushTrouble.OpenWay }.orEmpty()))
    }

    private suspend fun EventDesk.leaveNews(computer: PushComputer) {
        val token = computer.token ?: return
        runCatching { computer.held.forEach { (name, urgent) -> drop(token, name, computer.address(urgent), computer.secret) } }
    }

    private suspend fun EventDesk.leave(computer: PushComputer) {
        // The news first, or the computer would use its last word to say that the sign-in ended.
        leaveNews(computer)
        computer.token?.let { signOut(it) }
    }

    private fun fresh(installation: String, relay: PushRelay, sealedFor: String): PushComputer =
        PushComputer(random(9), randomSecret(), sealedFor, "", "").sealed(installation, relay)

    /** The same agreement at new addresses, which end later. */
    private fun PushComputer.sealed(installation: String, relay: PushRelay): PushComputer {
        val until = now() + AddressLivesMs
        fun address(urgent: Boolean) = pushAddress(relay.address, requireNotNull(relay.point), Place(installation, secret, word, urgent, until, relay.password))
        return copy(urgent = address(true), calm = address(false), sealedUntil = until)
    }

    /** Changes with the phone's name, the relay, its key and its password, any of which makes an address useless. */
    private fun mark(installation: String, relay: PushRelay): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest("$installation ${relay.address} ".toByteArray() + requireNotNull(relay.point) + relay.password.toByteArray()))

    // What pushes bring

    /** A push came. It names a computer by the word this phone gave it, or none when Firebase had to throw some away. */
    suspend fun heard(word: String?, sent: Long) {
        if (!known()) synchronized(unread) {
            // It may have been read just now.
            if (read.value != true) {
                if (word in unread || unread.size < MostUnread) unread[word] = minOf(sent, unread[word] ?: sent)
                return
            }
        }
        if (!on.first()) return
        change { if (word == null) it.heardAny(sent) else it.heard(word, sent) }
        seek()
    }

    /** Since when there is news of [environmentId] that nobody has looked at, by the phone's clock. */
    fun newsSince(environmentId: String): Long? = _book.value.owed[environmentId]?.since

    /**
     * The list of [environmentId] was read. With [since], what was owed until then is told. [found] says whether something
     * had happened there that a push tells of, with an alert or without. It stays owed until all of [telling] is over, the
     * alerts that are not in the shade yet: if the app is ended before, the next look finds them.
     */
    fun told(environmentId: String, since: Long?, found: Boolean, telling: List<Job> = emptyList()) {
        val book = _book.value
        val owed = book.owed[environmentId]?.takeIf { since != null && it.since >= since }
        val spared = found && book.spared(environmentId) != book
        if (owed == null && !spared) return
        if (owed != null) heardOut.update { it + (environmentId to (it[environmentId] ?: 0) + 1) }
        if (owed == null || telling.isEmpty()) {
            scope.launch {
                change { now -> (if (owed == null) now else now.toldOf(environmentId, owed)).let { if (spared) it.spared(environmentId) else it } }
            }
            if (owed?.said == true) PushNotice(app).clear(environmentId)
        } else scope.launch {
            if (spared) change { it.spared(environmentId) }
            telling.joinAll()
            change { it.toldOf(environmentId, owed) }
            if (owed.said) PushNotice(app).clear(environmentId)
        }
    }

    /**
     * Connects to whoever has news and gives [tell] the time to say it. Where a computer can't be reached the user at
     * least hears that there is something, once. False when it is nobody's turn, and nothing was done then.
     */
    suspend fun look(tell: suspend () -> Unit): Boolean {
        if (!known()) return false
        val turn = _book.value.toLookAt(now())
        if (turn.isEmpty()) {
            seek()
            return false
        }
        val before = _book.value.owed.filterKeys { it in turn }
        val lists = heardOut.value
        fun reached(id: String, now: Map<String, Int> = heardOut.value) = now[id] != lists[id]
        change { it.looking(turn, now()) }
        graph.environments.whileListeningTo(turn) {
            graph.environments.wake(turn)
            // The timeout is for the connection. A slow vault write must not turn a live
            // connection into an unreachable-computer alert or cost it another wake.
            val connected = MutableStateFlow(emptySet<String>())
            withTimeoutOrNull(lookMs) {
                val listening = before.keys.map { id ->
                    launch {
                        if (graph.environments.find(id)?.listens() == true) connected.update { it + id }
                    }
                }
                combine(_book, heardOut, connected) { book, now, live ->
                    turn.all { it !in book.owed || it in live || reached(it, now) }
                }.first { it }
                listening.forEach { it.cancel() }
            }
            withTimeoutOrNull(TellMs) { tell() }
            // A real delivery owns its acknowledgement until its notification is posted.
            // Only account for the original push, even if another arrived during tell().
            val live = connected.value.filterNot { reached(it) }
            val silent = before.filterKeys { it !in live && !reached(it) }
            val unheard = _book.value.owed.filter { (id, owed) -> id in silent && owed.sure && !owed.said }.keys
            for (id in unheard) graph.environments.find(id)?.let { PushNotice(app).show(it.id, it.saved.label, (it.link.value as? Link.Retrying)?.reason ?: (it.link.value as? Link.Blocked)?.reason, silent = graph.quietNow()) }
            change { book ->
                live.fold(book.lookedFor(silent, unheard)) { next, id ->
                    next.spared(id).toldOf(id, before.getValue(id))
                }
            }
            for (id in live) if (before.getValue(id).said) PushNotice(app).clear(id)
        }
        return true
    }

    /**
     * Whether the phone is connected and was so all along, as while an agent works that the user sees in the ongoing
     * notification. Whatever the push was about has come over that connection then. A line that only seems to be up breaks when it is
     * woken, within a few seconds.
     */
    private suspend fun EnvironmentConnection.listens(): Boolean =
        shell.value.live && withTimeoutOrNull(lookMs / 3) { shell.first { !it.live } } == null

    // The alarm

    private val Context.alarms get() = getSystemService(AlarmManager::class.java)

    private fun alarm(): PendingIntent = PendingIntent.getBroadcast(app, 0, Intent(app, RenewReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Each renewal moves it, so a phone in use is not woken for this at all. */
    private fun setAlarm() = app.alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + RenewEveryMs, alarm())

    companion object {
        /** Made with the app's other parts, once per process. Tests put their own in its place before the app starts. */
        internal var make: (VitaApp) -> Push = { app -> Push(app, app.graph, app.scope, FirebaseMessenger(app), RelayDoor(app.graph.environments.http, app.packageName)::ask) }

        private const val FileName = "push"

        /** A phone has far fewer computers. More words than these are nobody's. */
        private const val MostUnread = 64

        /** What a relay has said of itself holds so long. */
        private const val RelayGoodMs = 24 * 60 * 60_000L
        private const val RegisterAgainMs = 60_000L

        /** An alarm gives the app about ten seconds. */
        private const val ConnectMs = 6_000L

        /** An alert stands at once. This is for the agent's last words, which can take a moment. */
        private const val TellMs = 25_000L
    }
}

val VitaApp.push: Push get() = graph.kept(Push::class.java) { Push.make(this) }
