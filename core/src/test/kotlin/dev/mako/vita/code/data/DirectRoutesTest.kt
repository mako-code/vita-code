package dev.mako.vita.code.data

import android.app.Application
import android.os.Build
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.RouteKind
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SignInStep
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.connectedWords
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.thumbprint
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.file.Files
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

/** One way to a computer. It can be shut, or fall silent as a home address does from far away, and it keeps all that came in. */
internal class Gate(private val target: () -> Int) : AutoCloseable {
    @Volatile private var connected = false
    @Volatile var silent = false
        set(value) { field = value; if (!value) hangUp() }
    private val open = CopyOnWriteArrayList<Socket>()

    /** What comes in now is taken and never answered, also later on, as where Android or a network drops everything without a word. */
    @Volatile var deaf = false
    private val lost = ConcurrentHashMap.newKeySet<Socket>()
    private val heard = ByteArrayOutputStream()

    /** How often something was taken that gets no answer, see [deaf]. */
    val swallowed = AtomicInteger()

    /** How many connections are passed on now. At zero, nothing more is added to [text]. */
    val carrying = AtomicInteger()

    // Keep ownership across outages so another test cannot claim this route.
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port = server.localPort

    /** Everything the phone sent this way. Nothing here is encrypted, so it can be read. */
    val text get() = synchronized(heard) { heard.toString("ISO-8859-1") }
    fun forget() = synchronized(heard) { heard.reset() }

    fun open(silent: Boolean = false) = apply {
        this.silent = silent
        connected = true
    }

    init {
        thread(isDaemon = true) {
            while (true) {
                val phone = try { server.accept() } catch (_: Exception) { return@thread }
                open += phone
                if (!connected) {
                    open.remove(phone)
                    phone.close()
                    continue
                }
                if (deaf) lost += phone
                carrying.incrementAndGet()
                thread(isDaemon = true) {
                    try { runCatching { pass(phone) }; phone.close() } finally { carrying.decrementAndGet() }
                }
            }
        }
    }

    private fun pass(phone: Socket) {
        val mac = Socket("127.0.0.1", target()).also(open::add)
        thread(isDaemon = true) { runCatching { copy(mac, phone, false) }; runCatching { phone.close() } }
        try { copy(phone, mac, true) } finally { mac.close() }
    }

    private fun copy(from: Socket, to: Socket, inbound: Boolean) {
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = from.getInputStream().read(buffer)
            if (read < 0) return
            if (from in lost) { swallowed.incrementAndGet(); continue }
            if (inbound) synchronized(heard) { heard.write(buffer, 0, minOf(read, 4096)) }
            // A silent route drops traffic in both directions. Keep reading so closing the gate
            // also stops this worker. Reopening the route always starts a new connection.
            if (silent) continue
            to.getOutputStream().apply { write(buffer, 0, read); flush() }
        }
    }

    private fun hangUp() = open.forEach { runCatching { it.close() } }.also { open.clear() }

    /** The way is gone: what was open breaks and nothing new gets through. */
    fun disconnect() { connected = false; hangUp() }

    override fun close() { server.close(); disconnect() }
}

/** A computer with several ways to it, a relay with an account service, and a phone. All of it is made up. */
internal class Roads(val mac: StandInMac = StandInMac(Capabilities)) : AutoCloseable {
    private val macPort = mac.url.toHttpUrl().port
    @Volatile var lanLeadsTo = macPort
    val lan = Gate { lanLeadsTo }
    val tail = Gate { macPort }
    val tunnel = Gate { macPort }
    private val account = MockWebServer()
    val accountHeard = CopyOnWriteArrayList<String>()
    @Volatile var linkHandler: ((String, String) -> MockResponse?)? = null
    @Volatile private var signedIn = false

    val folder: File = Files.createTempDirectory("vita").toFile()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> println("background: $error") })
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByAddress(hostname, byteArrayOf(127, 0, 0, 1))) }).build()
    val key = SoftwareDpopKey.generate()
    private val client = ClientIdentity("Vita Code on ${Build.MODEL}", "0.0.1", false)
    val connect: Connect

    val overLan = SavedRoute.paired("http://studio.lan:${lan.port}/".toHttpUrl(), Credential.Bearer("paired"))
    val overTail = SavedRoute.paired("http://studio.tail1.ts.net:${tail.port}/".toHttpUrl(), Credential.Bearer("paired"), tailscale = true)
    val learnedLan = SavedRoute("learned:http://studio.lan:${lan.port}", "http://studio.lan:${lan.port}/", learned = true, connectSession = true)
    val learnedTail = SavedRoute("learned:http://studio.tail1.ts.net:${tail.port}", "http://studio.tail1.ts.net:${tail.port}/", learned = true, connectSession = true, tailscale = true)

    private fun jwt() = "e30." + Base64.getUrlEncoder().withoutPadding().encodeToString("""{"sub":"user_1","exp":${System.currentTimeMillis() / 1000 + 600},"iat":${System.currentTimeMillis() / 1000}}""".toByteArray()) + "." + AccountSecret

    /** Whoever brings a client of their own finds everything on this computer by its number. */
    @Volatile var tunnelHost = "relay-tunnel.example"
    val config get() = ConnectConfig("http://127.0.0.1:${account.port}", "t3-relay", "http://127.0.0.1:${account.port}")
    /** The computer is on the account's list. */
    @Volatile var listed = false

    private val endpoint get() = """{"httpBaseUrl":"http://$tunnelHost:${tunnel.port}/","wsBaseUrl":"ws://x/","providerKind":"cloudflare_tunnel"}"""

    private fun answer(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        val body = request.body?.utf8().orEmpty()
        accountHeard += "${request.method} ${request.url} ${request.headers.toMultimap()} $body"
        linkHandler?.invoke(path, body)?.let { return it }
        fun ok(text: String) = MockResponse.Builder().code(200).setHeader("Authorization", DeviceSecret).body(text).build()
        val session = """{"id":"sess_1","status":"active","user":{"id":"user_1","first_name":"Sam","last_name":"Example","primary_email_address_id":"idn_1","email_addresses":[{"id":"idn_1","email_address":"sam@example.com"}]}}"""
        return when {
            path.endsWith("/client/sign_ins") -> ok("""{"response":{"id":"sia_1","status":"needs_first_factor","supported_first_factors":[{"strategy":"email_code","email_address_id":"idn_1"}]}}""")
            path.endsWith("/prepare_first_factor") -> ok("""{"response":{"id":"sia_1","status":"needs_first_factor"}}""")
            path.endsWith("/attempt_first_factor") -> ok("""{"response":{"id":"sia_1","status":"complete","created_session_id":"sess_1"}}""").also { signedIn = true }
            "/tokens" in path -> ok("""{"jwt":"${jwt()}"}""")
            path.endsWith("/client") -> ok("""{"response":{"object":"client","sessions":[${if (signedIn) session else ""}],"last_active_session_id":"sess_1"}}""")
            path == "/v1/client/dpop-token" -> ok("""{"access_token":"$RelaySecret","token_type":"DPoP","expires_in":300,"scope":"${URLDecoder.decode(Regex("scope=([^&]*)").find(body)!!.groupValues[1], "UTF-8")}"}""")
            path == "/v1/environments" -> ok(if (!listed) """{"environments":[]}""" else """{"environments":[{"environmentId":"${mac.id}","label":"Studio Mac","endpoint":$endpoint,"linkedAt":"2026-12-01T10:00:00Z"}]}""")
            path == "/v1/environments/${mac.id}/status" -> ok("""{"environmentId":"${mac.id}","endpoint":$endpoint,"status":"online","checkedAt":"${Instant.now()}"}""")
            path == "/v1/environments/${mac.id}/connect" -> ok("""{"environmentId":"${mac.id}","endpoint":$endpoint,"credential":"$OneTimeCode","expiresAt":"${Instant.now().plusSeconds(600)}"}""")
            else -> MockResponse(code = 404, body = "{}")
        }
    }

    init {
        PhoneKeys.install()
        account.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = answer(request) }
        account.start()
        val base = "http://account.example:${account.port}"
        connect = Connect(ConnectConfig(base, "t3-relay", base), Vault(folder), http, { key }, client, scope)
        // A computer that knows its own sign-ins: they are bound to the phone's key.
        mac.pages["/oauth/token"] = { MockResponse(body = """{"access_token":"$MachineToken","token_type":"DPoP","expires_in":3600}""") }
        for (use in listOf("rpc", "media")) mac.pages["/api/auth/websocket-ticket/$use"] = { MockResponse(body = """{"ticket":"ticket-$use"}""") }
    }

    suspend fun signIn() {
        connect.start()
        val step = connect.begin("sam@example.com") as SignInStep.EmailCode
        connect.confirm(step, "424242")
    }

    /** What the computer says about itself once connected. */
    fun report(vararg endpoints: SavedRoute, limit: Long? = null, peer: Boolean = false) {
        val list = endpoints.joinToString(",") { """{"httpBaseUrl":"${it.address!!.trimEnd('/')}","kind":"${if (it.tailscale) "tailnet" else "lan"}"}""" }
        val files = if (limit == null) "" else ""","environment":{"capabilities":{"fileAttachments":{"maxUploadBytes":$limit,"tailscalePeer":$peer}}}"""
        mac.config = json("""{"settings":{},"providers":[],"directEndpoints":[$list]$files}""")
    }

    private val made = ArrayList<EnvironmentConnection>()

    fun phone(vararg routes: SavedRoute, last: SavedRoute? = null, blocked: Boolean = false, online: () -> Boolean = { true }): EnvironmentConnection = EnvironmentConnection(
        SavedEnvironment(mac.id, "Studio Mac", routes.toList(), lastRoute = last?.id), http, http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(), key, client,
        connect, online, ShellCache(File(folder, "shells${made.size}").apply { mkdirs() }, scope), scope,
    ) { }.also { it.localBlocked = { blocked }; made += it }

    override fun close() {
        made.forEach { it.stop() }
        scope.cancel()
        listOf(lan, tail, tunnel).forEach { it.close() }
        account.close()
        mac.close()
        folder.deleteRecursively()
    }

    companion object {
        const val Capabilities = """{"attachmentUploads":true,"fileAttachments":{"maxUploadBytes":52428800}}"""
        const val DeviceSecret = "clerk-device-secret"
        const val AccountSecret = "clerk-session-secret"
        const val RelaySecret = "relay-access-secret"
        const val OneTimeCode = "one-time-code"
        const val MachineToken = "machine-token"
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DirectRoutesTest {
    private lateinit var roads: Roads

    @Before fun start() {
        ShadowBuild.setModel(PhoneModel)
        val app = RuntimeEnvironment.getApplication()
        Language.start(app, Prefs(File(app.filesDir, "prefs"), CoroutineScope(Dispatchers.Default)))
        roads = Roads()
    }

    @After fun stop() = roads.close()

    private fun run(block: suspend Roads.() -> Unit) = runBlocking(Dispatchers.Default) { roads.block() }

    private suspend fun until(what: String, withinMs: Long = 10_000, check: () -> Boolean): Long {
        val started = System.nanoTime()
        assertNotNull("not in $withinMs ms: $what", withTimeoutOrNull(withinMs) { while (!check()) delay(5) })
        return ((System.nanoTime() - started) / 1_000_000).also { println("$what: $it ms") }
    }

    private suspend fun EnvironmentConnection.online(kind: RouteKind, withinMs: Long = 10_000) = until("over $kind", withinMs) { link.value == Link.Online && route.value?.kind == kind }

    private fun proofs(text: String) = Regex("(?im)^dpop: (\\S+)").findAll(text).map { json(String(Base64.getUrlDecoder().decode(it.groupValues[1].split('.')[1]))) }.toList()

    @Test
    fun `a paired computer renews once and reuses the saved sign-in on the next connection`() = run {
        lan.open()
        val expiring = overLan.copy(credential = Credential.Dpop("test-session", System.currentTimeMillis() + 1_000))
        val first = phone(expiring)
        first.start()
        first.online(RouteKind.Lan)
        val routes = first.saved.routes
        val renewed = routes.single { it.id == expiring.id }.credential as Credential.Dpop
        assertEquals(Roads.MachineToken, renewed.token)
        assertTrue(renewed.expiresAtMs > System.currentTimeMillis() + 60_000)
        first.stop()

        val again = phone(*routes.toTypedArray())
        again.start()
        again.online(RouteKind.Lan)
        assertEquals("reuse the renewed sign-in", 1, mac.visits.count { it.url.encodedPath == "/oauth/token" })
    }

    @Test
    fun `a computer added through T3 Connect finds its direct ways, and signs in there itself`() = run {
        signIn()
        tunnel.open(); lan.open(); tail.open()
        report(learnedLan, learnedTail)
        val phone = phone(SavedRoute.Relay)
        phone.start()
        phone.online(RouteKind.Lan)
        assertEquals("the relay stays as the last resort", listOf(RouteKind.Lan, RouteKind.Tailnet, RouteKind.Relay), phone.saved.routes.map { it.kind })
        phone.stop()

        // Later the sign-in has ended and the tunnel is down. The computer itself is enough.
        connect.dropSession(mac.id)
        tunnel.disconnect(); lan.forget()
        val again = phone(*phone.saved.routes.toTypedArray())
        again.start()
        again.online(RouteKind.Lan)
        val sent = lan.text
        assertTrue("the one-time code goes to the computer itself", "POST /oauth/token" in sent && "subject_token=${Roads.OneTimeCode}" in sent)
        assertEquals("the proof is for that address", "http://studio.lan:${lan.port}/oauth/token", proofs(sent).first()["htu"].str())
        assertTrue("the code only works with this phone's key", accountHeard.any { "/connect " in it && key.thumbprint() in it })
        for (gate in listOf(lan, tail)) for (secret in listOf(Roads.DeviceSecret, Roads.AccountSecret, Roads.RelaySecret, "sam@example.com")) assertFalse(secret, secret in gate.text)
        // The computer is told who it is once more before anything is given to it.
        assertTrue(sent.indexOf("GET /.well-known/t3/environment") in 0 until sent.indexOf("POST /oauth/token"))
    }

    @Test
    fun `another computer at a learned address gets nothing`() = run {
        signIn()
        StandInMac(id = "stranger", label = "Stranger").use { stranger ->
            lanLeadsTo = stranger.url.toHttpUrl().port
            tunnel.open(); lan.open()
            report(learnedLan)
            val phone = phone(learnedLan, SavedRoute.Relay)
            phone.start()
            phone.online(RouteKind.Relay)
            delay(2_500)
            assertEquals(RouteKind.Relay, phone.route.value?.kind)
            assertTrue("GET /.well-known/t3/environment" in lan.text)
            for (word in listOf("authorization", "dpop", "oauth", "ticket", "/ws", Roads.OneTimeCode, Roads.MachineToken)) assertFalse(word, word in lan.text.lowercase())
        }
        // Even when it is the only way.
        lan.disconnect()
        StandInMac(id = "stranger", label = "Stranger").use { stranger ->
            lanLeadsTo = stranger.url.toHttpUrl().port
            lan.forget(); lan.open()
            val phone = phone(learnedLan)
            phone.start()
            until("told") { (phone.link.value as? Link.Blocked)?.problem?.trouble == LinkTrouble.WrongMachine }
            assertFalse("authorization" in lan.text.lowercase() || "oauth" in lan.text)
        }
    }

    @Test
    fun `a request without a connection gives the sign-in to nobody else at the paired address`() = run {
        mac.pages["/api/read"] = { MockResponse(body = """{"read":true}""") }
        lan.open(); tail.open()
        // A phone that sleeps holds no connection, and still reads from its computer.
        assertEquals("true", phone(overLan).get("/api/read").obj()!!["read"].toString())
        assertTrue("authorization: bearer paired" in lan.text.lowercase())

        // In another network the same address is somebody else's.
        StandInMac(id = "stranger", label = "Stranger").use { stranger ->
            lanLeadsTo = stranger.url.toHttpUrl().port
            lan.disconnect(); lan.forget(); lan.open()
            val phone = phone(overLan)
            phone.start()
            until("told") { (phone.link.value as? Link.Blocked)?.problem?.trouble == LinkTrouble.WrongMachine }
            assertNotNull("nothing is read there", runCatching { phone.get("/api/read") }.exceptionOrNull())
            assertFalse(lan.text, "authorization" in lan.text.lowercase())
            // With a way that does lead home, the page is read over that one.
            assertEquals("true", phone(overLan, overTail).get("/api/read").obj()!!["read"].toString())
            assertFalse(lan.text, "authorization" in lan.text.lowercase())
            assertTrue("authorization: bearer paired" in tail.text.lowercase())
        }
    }

    @Test
    fun `a better way opens beside the live one, and what is under way comes to its end`() = run {
        // Both replies belong to the old route. Release them only after the new stream works.
        val reply = CountDownLatch(1)
        mac.answers["git.commit"] = { check(reply.await(30, TimeUnit.SECONDS)); json("""{"done":true}""") }
        mac.answers["terminal.attach"] = { json("""{"text":"$ "}""") }
        mac.answers["subscribeTerminal"] = { json("""{"text":"$ "}""") }
        mac.pages["/api/read"] = { check(reply.await(30, TimeUnit.SECONDS)); MockResponse(body = """{"read":true}""") }
        mac.thread("t", parts = "{${StandInMac.Running}}")
        tail.open()
        val phone = phone(overLan, overTail)
        phone.start()
        phone.online(RouteKind.Tailnet)
        val links = CopyOnWriteArrayList<Link>()
        scope.launch { phone.link.collect { links += it } }
        val gaps = CopyOnWriteArrayList<Boolean>()
        scope.launch { phone.thread("t").collect { gaps += it.live } }
        val terminal = CopyOnWriteArrayList<String?>()
        scope.launch { phone.stream("subscribeTerminal").collect { terminal += it.obj()?.get("text").str() } }
        val commit = scope.async { phone.call("git.commit") }
        val read = scope.async { phone.get("/api/read") }
        val before: Int
        try {
            until("the turn is on screen and both requests have reached the computer") {
                gaps.lastOrNull() == true && terminal.size == 1 && mac.asked("git.commit").size == 1 &&
                    mac.visits.any { it.url.encodedPath == "/api/read" }
            }
            before = gaps.size
            lan.open()
            phone.wake()
            phone.online(RouteKind.Lan)
            assertFalse("still running", commit.isCompleted || read.isCompleted)
            mac.push("subscribeTerminal", json("""{"text":"ls"}"""))
            until("the stream reads on") { terminal.lastOrNull() == "ls" }
        } finally {
            reply.countDown()
        }
        assertEquals("true", withTimeout(8_000) { commit.await() }.obj()!!["done"].toString())
        assertEquals("true", withTimeout(8_000) { read.await() }.obj()!!["read"].toString())
        assertEquals("nothing was sent twice", 1, mac.asked("git.commit").size)
        assertEquals(1, mac.visits.count { it.url.encodedPath == "/api/read" })
        assertEquals("nothing showed on screen", listOf<Link>(Link.Online), links.distinct())
        assertTrue("the thread never went stale: $gaps", gaps.drop(before - 1).all { it })
    }

    @Test
    fun `one that answers but does not hold is not moved to`() = run {
        tail.open()
        val phone = phone(overLan, overTail)
        phone.start()
        phone.online(RouteKind.Tailnet)
        // It says who it is, and its socket then stays silent.
        StandInMac(Roads.Capabilities).use { half ->
            half.pages["/ws"] = { MockResponse(code = 503, body = "{}") }
            lanLeadsTo = half.url.toHttpUrl().port
            lan.open()
            phone.wake()
            until("it was tried") { "GET /ws" in lan.text }
            delay(500)
            assertEquals(Link.Online, phone.link.value)
            assertEquals(RouteKind.Tailnet, phone.route.value?.kind)
        }
    }

    @Test
    fun `every way says how long a word takes over it, and a silent one says nothing`() = run {
        lan.open(); tail.open()
        val phone = phone(overLan, overTail, SavedRoute.Relay)
        phone.start()
        phone.online(RouteKind.Lan)
        for (route in listOf(overLan, overTail)) {
            val ms = phone.delayOver(route)
            assertTrue("${route.kind}: $ms ms", ms != null && ms in 1..1_000)
        }
        assertNull("the relay has no address before a session", phone.delayOver(SavedRoute.Relay))
        tail.disconnect()
        assertNull(phone.delayOver(overTail))
        lan.silent = true
        assertNull(phone.delayOver(overLan))
    }

    @Test
    fun `a settings page cannot probe a disabled, removed or replaced address`() = run {
        mac.pages["/.well-known/t3/environment"] = { MockResponse(body = mac.descriptor.toString()) }
        lan.open()
        val phone = phone(overLan)
        phone.setEnabled(false)
        assertNull(phone.delayOver(overLan))
        assertTrue("switching off must stop route checks", mac.visits.isEmpty())

        phone.setEnabled(true)
        phone.online(RouteKind.Lan)
        assertNotNull(phone.delayOver(overLan))
        assertNull("an old row with the same id", phone.delayOver(overLan.copy(address = overTail.address)))
        phone.forget()
        val before = mac.visits.size
        assertNull(phone.delayOver(overLan))
        assertEquals("a late probe must ignore a removed computer", before, mac.visits.size)
    }

    @Test
    fun `a silent home address holds up nobody`() = run {
        lan.open(silent = true); tail.open()
        val fresh = phone(overLan, overTail)
        fresh.start()
        assertTrue(fresh.online(RouteKind.Tailnet) < 1_500)
        assertEquals("what worked is remembered", overTail.id, fresh.saved.lastRoute)
        fresh.stop()

        lan.forget()
        val again = phone(overLan, overTail, last = overTail)
        again.start()
        assertTrue(again.online(RouteKind.Tailnet) < 1_000)

        // Back home: it moves up by itself.
        lan.silent = false
        again.wake()
        again.online(RouteKind.Lan)
        assertEquals(overLan.id, again.saved.lastRoute)
    }

    @Test
    fun `a route change publishes the new socket and remembered address together`() = run {
        // Same computer, distinct endpoints so a request on the old socket cannot pass.
        StandInMac(Roads.Capabilities).use { home ->
            lanLeadsTo = home.url.toHttpUrl().port
            home.answers["git.status"] = { json("""{"via":"lan"}""") }
            tail.open()
            val phone = phone(overLan, overTail)
            phone.start()
            phone.online(RouteKind.Tailnet)
            val login = phone.assetLogin
            // Read at publication, without giving the connection time to catch up on another dispatcher.
            val observed = scope.async(Dispatchers.Unconfined) {
                phone.route.first { it?.kind == RouteKind.Lan }
                val remembered = phone.saved.lastRoute
                val signing = phone.assetLogin
                val via = phone.call("git.status").obj()!!["via"].str()
                assertEquals(overLan.id, remembered)
                assertTrue("the signing session changed", signing !== login)
                via
            }
            lan.open()
            phone.wake()
            assertEquals("lan", withTimeout(10_000) { observed.await() })
            assertTrue(mac.asked("git.status").isEmpty())
            assertEquals(1, home.asked("git.status").size)
            phone.stop()
        }
    }

    @Test
    fun `the way dies during a turn and the turn goes on over another`() = run {
        mac.thread("t", parts = "{${StandInMac.Running}}")
        lan.open(); tail.open()
        val phone = phone(overLan, overTail)
        phone.start()
        phone.online(RouteKind.Lan)
        val states = CopyOnWriteArrayList<dev.mako.vita.protocol.ThreadState>()
        scope.launch { phone.thread("t").collect { states += it } }
        until("the turn is on screen") { states.lastOrNull()?.live == true }
        phone.dispatch("message.dispatch", "c1") { }

        lan.disconnect()
        assertTrue(phone.online(RouteKind.Tailnet) < 3_000)
        until("the thread is live again") { states.last().live }
        assertTrue("it never emptied", states.dropWhile { !it.live }.none { it.sequence < 0 })
        mac.thread("t", parts = "{${StandInMac.Finished}}")
        until("and shows how the turn ended") { "completed" in states.last().toString() }
        assertEquals("nothing was sent twice", 1, mac.asked("message.dispatch").size)
    }

    @Test
    fun `a way that falls silent is left as soon as the network changes`() = run {
        lan.open(); tail.open()
        val phone = phone(overLan, overTail)
        phone.start()
        phone.online(RouteKind.Lan)
        lan.silent = true
        phone.wake()
        assertTrue(phone.online(RouteKind.Tailnet) < 7_000)
        lan.disconnect()
        until("the silent route released its connections") { lan.carrying.get() == 0 }
    }

    @Test
    fun `large files need a direct way, and are moved to one`() = run {
        signIn()
        tunnel.open()
        val most = DirectFileBytes
        report(learnedLan, limit = most)
        val phone = phone(SavedRoute.Relay)
        phone.start()
        phone.online(RouteKind.Relay)
        until("the limit is known") { phone.config.value != null }
        assertEquals(UploadLimit(UsualFileBytes, direct = false, overConnect = true), phone.uploadLimit())

        val attachments = AttachmentFiles(File(folder, "files").apply { mkdirs() })
        val uploads = Uploads({ phone }, OkHttpClient.Builder().dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByAddress(hostname, byteArrayOf(127, 0, 0, 1))) }).build(), attachments, scope)
        val copy = attachments.create("mov")
        RandomAccessFile(copy, "rw").use { it.setLength(UsualFileBytes + 1) }
        val film = DraftFile(name = "film.mov", mimeType = "video/quicktime", sizeBytes = copy.length(), file = copy.name)
        val refused = runCatching { uploads.upload(mac.id, film) }.exceptionOrNull()
        println(refused?.message)
        assertTrue("it says which limit applies", refused!!.message!!.let { "film.mov" in it && "50 MB" in it && "2 GB" in it && "T3 Connect" in it })
        assertEquals("nothing was sent", 0, mac.uploadTries.get())

        // At home it goes the direct way, without a tap.
        val waiting = scope.async { uploads.upload(mac.id, film) }
        delay(300)
        lan.open()
        withTimeout(30_000) { waiting.await() }
        assertEquals(RouteKind.Lan, phone.route.value?.kind)
        assertEquals(UploadLimit(most), phone.uploadLimit())
        assertEquals(UsualFileBytes + 1, mac.stored.values.single().bytes.size.toLong())
        assertTrue("POST /api/attachments/upload/" in lan.text && "/api/attachments/upload/" !in tunnel.text)
    }

    @Test
    fun `without the local network permission everything goes on through T3 Connect`() = run {
        signIn()
        tunnel.open(); lan.open(silent = true)
        report(learnedLan)
        val phone = phone(learnedLan, SavedRoute.Relay, blocked = true)
        phone.start()
        assertTrue(phone.online(RouteKind.Relay) < 4_000)
        mac.answers["git.status"] = { json("""{"ok":true}""") }
        assertEquals("true", phone.call("git.status").obj()!!["ok"].toString())
        assertEquals("Through T3 Connect", phone.route.value!!.connectedWords)
    }

    @Test
    fun `no request says more about the phone than its name in the computer's list`() = run {
        signIn()
        tunnel.open(); lan.open()
        report(learnedLan)
        val phone = phone(SavedRoute.Relay)
        phone.start()
        phone.online(RouteKind.Lan)
        phone.dispatch("message.dispatch", "c1") { }
        phone.mediaTicket()
        delay(300)
        val name = "client_label=" + "Vita Code on $PhoneModel".replace(' ', '+')
        val heard = (accountHeard + tunnel.text + lan.text).joinToString("\n")
        assertTrue("the list shows the name", name in heard)
        val rest = listOf(name, "client_device_type=mobile", "client_os=Android").fold(heard) { left, said -> left.replace(said, "") }
        for (word in listOf("Loud", PhoneModel, "Android", "clientSurface", "clientAppVersion", "clientDevice", "clientOs", "connectionMethod", "0.0.1", Build.VERSION.RELEASE + "\"", Build.FINGERPRINT, Build.MANUFACTURER)) {
            assertFalse("a request names \"$word\": ${rest.lines().firstOrNull { word in it }?.take(300)}", word in rest)
        }
        // Every name a socket is opened with has a use, and a new one has to be added here on purpose.
        val opened = Regex("GET /ws\\?(\\S+)").findAll(tunnel.text + lan.text).flatMap { it.groupValues[1].split('&') }.map { it.substringBefore('=') }.toSet()
        assertEquals(setOf("orchestrationProtocol", "clientCapabilities", "wsTicket", "dpop", "frameParts", "ackWindow"), opened)
        val headers = Regex("(?m)^([A-Za-z0-9-]+): ").findAll(tunnel.text + lan.text).map { it.groupValues[1].lowercase() }.toSet()
        println(headers)
        assertEquals(emptySet<String>(), headers - setOf(
            "host", "connection", "accept-encoding", "user-agent", "content-type", "content-length", "authorization", "dpop", "x-t3-orchestration-protocol",
            "upgrade", "sec-websocket-key", "sec-websocket-version", "sec-websocket-extensions",
        ))
        assertTrue("the library names itself, not the app or the phone", Regex("(?im)^user-agent: (.*)$").findAll(heard).all { it.groupValues[1].startsWith("okhttp/") })
    }

    private companion object {
        const val PhoneModel = "Loud Phone 9"
    }
}
