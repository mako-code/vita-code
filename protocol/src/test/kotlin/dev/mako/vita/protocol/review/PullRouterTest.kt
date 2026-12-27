package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.SocketClosedException
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRouterTest {
    private class Machine(override val id: String, override var trust: RouteTrust = RouteTrust.Act, var account: String? = "42", override var local: Boolean = false, var answer: suspend (String) -> JsonElement = { ok }) : RoutePeer {
        override var online = true
        override val session = Any()
        val heard = ArrayList<Pair<String, JsonObject>>()
        val methods get() = heard.map { it.first }
        override fun serves(method: String) = true
        override suspend fun call(method: String, payload: JsonElement): JsonElement {
            val short = method.removePrefix("pullRequests.")
            heard += short to payload.obj()!!
            return when (short) {
                "routing", "routingIdentity" -> buildJsonObject {
                    put("accountId", account ?: throw refusal("PullRequestUnavailableError", "provider-unsupported")); put("host", "github.com"); put("provider", "github"); put("viewer", "octo")
                    if (short == "routing") { put("projectTitle", "Mine"); put("workspaceRoot", "/mine") }
                }
                "invalidate", "reportState" -> JsonObject(emptyMap())
                else -> answer(short)
            }
        }
    }

    private val ref = PullRef("p1", null, "acme/app", 7)

    @Test
    fun `an other computer answers and the pull request stays in its own project`() = runTest {
        val here = Machine("a")
        val there = Machine("b") { buildJsonObject { put("projectId", "p9"); put("projectTitle", "Theirs"); put("workspaceRoot", "/theirs"); put("state", "open") } }
        val answer = PullRouter(backgroundScope) { listOf(here, there) }.call(here, "pullRequests.detail", ref.json()).obj()!!
        assertEquals(listOf("p1", "Mine", "/mine"), listOf("projectId", "projectTitle", "workspaceRoot").map { answer[it].str() })
        val sent = there.heard.last { it.first == "detail" }.second
        assertEquals("42", sent["expectedAccountId"].str())
        assertEquals("github.com", sent["host"].str())
        assertFalse("detail" in here.methods)
        testScheduler.runCurrent()
        assertTrue("reportState" in here.methods)
    }

    @Test
    fun `nothing leaves without trust on both sides or with another account`() = runTest {
        for ((mine, theirs, account) in listOf(Triple(RouteTrust.Off, RouteTrust.Act, "42"), Triple(RouteTrust.Act, RouteTrust.Off, "42"), Triple(RouteTrust.Act, RouteTrust.Act, "43"))) {
            val here = Machine("a", mine)
            // Nearer than the first computer, so a change would go there first if it might.
            val there = Machine("b", theirs, account, local = true)
            val router = PullRouter(backgroundScope) { listOf(here, there) }
            router.call(here, "pullRequests.activity", ref.json())
            router.call(here, "pullRequests.comment", ref.json())
            // With trust on both sides it is asked who it is, once for the read and once for the change, and nothing more.
            val asked = if (mine == RouteTrust.Act && theirs == RouteTrust.Act) 2 else 0
            assertEquals("$mine, $theirs, $account", List(asked) { "routingIdentity" }, there.methods)
            assertEquals(listOf("activity", "comment"), here.methods.filter { it in setOf("activity", "comment") })
        }
        val here = Machine("a", RouteTrust.Read)
        val there = Machine("b", RouteTrust.Act, local = true)
        val router = PullRouter(backgroundScope) { listOf(here, there) }
        router.call(here, "pullRequests.activity", ref.json())
        router.call(here, "pullRequests.comment", ref.json())
        assertTrue("activity" in there.methods)
        assertFalse("comment" in there.methods)
        assertTrue("comment" in here.methods)
    }

    @Test
    fun `a change needs full trust on both sides to go to a nearer computer`() = runTest {
        for ((mine, theirs) in listOf(RouteTrust.Act to RouteTrust.Act, RouteTrust.Act to RouteTrust.Read, RouteTrust.Read to RouteTrust.Act)) {
            val here = Machine("a", mine)
            val there = Machine("b", theirs, local = true)
            PullRouter(backgroundScope) { listOf(here, there) }.call(here, "pullRequests.comment", ref.json())
            val trusted = mine == RouteTrust.Act && theirs == RouteTrust.Act
            val (does, leaves) = if (trusted) there to here else here to there
            assertEquals("$mine, $theirs", 1, does.methods.count { it == "comment" })
            assertFalse("$mine, $theirs", "comment" in leaves.methods)
            if (trusted) assertEquals("42", there.heard.single { it.first == "comment" }.second["expectedAccountId"].str())
        }
    }

    @Test
    fun `a read falls back, a change is never sent twice`() = runTest {
        val here = Machine("a")
        val there = Machine("b", local = true) { throw SocketClosedException("gone") }
        val router = PullRouter(backgroundScope) { listOf(here, there) }
        router.call(here, "pullRequests.activity", ref.json())
        assertTrue("activity" in here.methods)
        assertThrows(SocketClosedException::class.java) { kotlinx.coroutines.runBlocking { router.call(here, "pullRequests.runAction", ref.json()) } }
        assertFalse("runAction" in here.methods)
    }

    @Test
    fun `a change goes on when a computer refused before doing anything`() = runTest {
        val here = Machine("a")
        val there = Machine("b", local = true) { throw refusal("PullRequestOperationError", null, "routeIdentity") }
        PullRouter(backgroundScope) { listOf(here, there) }.call(here, "pullRequests.runAction", ref.json())
        assertEquals("42", here.heard.single { it.first == "runAction" }.second["expectedAccountId"].str())
    }

    @Test
    fun `a silent computer is given up on`() = runTest {
        val here = Machine("a")
        val there = Machine("b") { delay(3_600_000); ok }
        assertEquals(ok, PullRouter(backgroundScope) { listOf(here, there) }.call(here, "pullRequests.stack", ref.json()))
        assertTrue(testScheduler.currentTime in 30_000..31_000)
    }

    @Test
    fun `a change makes every computer that answered forget`() = runTest {
        val here = Machine("a")
        val there = Machine("b")
        val router = PullRouter(backgroundScope) { listOf(here, there) }
        router.call(here, "pullRequests.activity", ref.json())
        there.heard.clear()
        router.call(here, "pullRequests.comment", ref.json())
        assertTrue("invalidate" in there.methods)
        there.heard.clear()
        router.call(here, "pullRequests.invalidate", buildJsonObject { put("reference", ref.json()) })
        assertEquals(listOf("invalidate"), there.methods)
    }

    @Test
    fun `reads that start together ask who is signed in once`() = runTest {
        val here = Machine("a")
        val there = Machine("b")
        val router = PullRouter(backgroundScope) { listOf(here, there) }
        listOf("activity", "stack", "checks").map { async { router.call(here, "pullRequests.$it", ref.json()) } }.awaitAll()
        assertEquals(1, here.methods.count { it == "routing" })
        assertEquals(1, there.methods.count { it == "routingIdentity" })
    }

    @Test
    fun `a host without accounts is asked about once`() = runTest {
        val here = Machine("a", account = null)
        val router = PullRouter(backgroundScope) { listOf(here, Machine("b")) }
        repeat(3) { router.call(here, "pullRequests.activity", ref.json()) }
        assertEquals(1, here.methods.count { it == "routing" })
        assertFalse(here.heard.last().second.containsKey("allowStale"))
    }

    @Test
    fun `guides and lists stay where they are`() = runTest {
        val here = Machine("a")
        val there = Machine("b")
        val router = PullRouter(backgroundScope) { listOf(here, there) }
        router.call(here, "pullRequests.reviewGuide", ref.json())
        router.call(here, "pullRequests.list", JsonObject(emptyMap()))
        assertTrue(there.heard.isEmpty())
    }
}

private val ok = buildJsonObject { put("done", true) }

private fun refusal(tag: String, reason: String?, operation: String? = null) = RpcException("x", tag, "no", buildJsonObject { put("_tag", tag); if (reason != null) put("reason", reason); if (operation != null) put("operation", operation) })
