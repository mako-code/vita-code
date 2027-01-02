package dev.mako.vita.code.home

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settled threads that a computer leaves out of its list until somebody asks for them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class OlderShelfTest {
    private val cut = Instant.now().minusSeconds(30 * 86_400)
    private fun elder(n: Int) = cut.minusSeconds(n * 3_600L).let { at -> StandInMac.row("elder$n", """{"title":"Elder $n","status":"completed","latestRunId":"r","settledOverride":"settled","settledAt":"$at","createdAt":"$at","updatedAt":"$at","latestUserMessageAt":"$at"}""") }

    private fun mac() = StandInMac("""{"threadSettlement":true}""").apply {
        thread("t", """{"title":"Errand one"}""")
        older = """{"before":"$cut","counts":[{"projectId":"p","count":60}]}"""
    }

    private fun HomeStore.elders() = state.value.items.count { it is HomeItem.Row && it.row.title.startsWith("Elder") }

    @Test
    fun `a removal outside the shell refreshes the closed count without loading pages`() = mac().use { mac ->
        mac.answers["orchestration.getOlderSettledThreads"] = { json("""{"counts":[],"threads":[]}""") }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            val store = HomeStore.of(stage.graph)
            fun shelf() = store.state.value.items.filterIsInstance<HomeItem.Shelf>().find { it.section == ThreadSection.Settled }
            stage.until("the original count") { shelf()?.count == 60 }
            mac.remove("elder1")
            stage.until("the corrected count") { shelf() == null }
            assertEquals(listOf(0L), mac.asked("orchestration.getOlderSettledThreads").map { it["limit"].long() })
        }
    }

    @Test
    fun `an empty last page overrides stale counts and removes the shelf`() = mac().use { mac ->
        mac.answers["orchestration.getOlderSettledThreads"] = { json("""{"threads":[]}""") }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            val store = HomeStore.of(stage.graph)
            stage.graph.prefs[HomePrefs.openShelves] = setOf(ThreadSection.Settled)
            stage.until("the end of the list") { store.older.shown.value[mac.id]?.let { !it.away && it.pages.frontier == null } == true && mac.asked("orchestration.getOlderSettledThreads").isNotEmpty() }
            stage.until("no phantom count or next page") {
                store.state.value.items.none { it is HomeItem.MoreSettled || it is HomeItem.Shelf && it.section == ThreadSection.Settled }
            }
        }
    }

    @Test
    fun `remote archives and deletions remove already paged threads without reconnecting`() = mac().use { mac ->
        val there = CopyOnWriteArrayList(listOf(1, 2, 3))
        mac.answers["orchestration.getOlderSettledThreads"] = {
            json("""{"counts":[{"projectId":"p","count":${there.size}}],"threads":[${there.joinToString { elder(it) }}]}""")
        }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            val store = HomeStore.of(stage.graph)
            stage.graph.prefs[HomePrefs.openShelves] = setOf(ThreadSection.Settled)
            stage.until("three threads") { store.elders() == 3 }
            there -= 1
            mac.remove("elder1")
            stage.until("archive reflected") { store.elders() == 2 }
            there -= 2
            mac.remove("elder2", deleted = true)
            stage.until("only the surviving thread") {
                store.elders() == 1 && store.state.value.items.any { it is HomeItem.Row && it.row.title == "Elder 3" } &&
                    store.state.value.items.any { it is HomeItem.Shelf && it.section == ThreadSection.Settled && it.count == 1 }
            }
        }
    }

    @Test
    fun `those that were read stay while the line is down, and those deleted meanwhile go after`() = mac().use { mac ->
        val pages = CopyOnWriteArrayList<Int>()
        val there = CopyOnWriteArrayList((1..60).toList())
        mac.answers["orchestration.getOlderSettledThreads"] = { asked ->
            if (asked["limit"].long() == 0L) json("""{"counts":[{"projectId":"p","count":${there.size}}],"threads":[]}""")
            else (asked["before"].obj()?.get("threadId").str()?.removePrefix("elder")?.toInt() ?: 0).let { last ->
                pages += last
                json("""{"threads":[${there.filter { it > last }.take(25).joinToString { elder(it) }}]}""")
            }
        }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            val store = HomeStore.of(stage.graph)
            stage.graph.prefs[HomePrefs.openShelves] = setOf(ThreadSection.Settled)
            store.settledLimit.value = 35
            stage.until("two pages of them") { store.elders() == 35 }
            mac.away = true
            stage.until("the computer is gone") { !stage.online }
            stage.watch(1_500) { assertEquals(35, store.elders()) }
            there -= 3
            mac.away = false
            stage.until("it is back", 60_000) { stage.online }
            stage.watch(1_500) { assertEquals(35, store.elders()) }
            stage.until("the deleted one is gone") { store.state.value.items.none { it is HomeItem.Row && it.row.title == "Elder 3" } }
            store.settledLimit.value = 60
            stage.until("the last page") { store.elders() == 59 }
            stage.until("and nothing more is promised") { store.state.value.items.none { it is HomeItem.MoreSettled } }
            assertEquals("as much as was there is read once more", listOf(0, 25, 0, 26, 51), pages.toList())
        }
    }

    @Test
    fun `a list built before a page arrived cannot request the next one`() = mac().use { mac ->
        val pages = CopyOnWriteArrayList<Int>()
        mac.answers["orchestration.getOlderSettledThreads"] = { asked ->
            val start = asked["before"].obj()?.get("threadId").str()?.removePrefix("elder")?.toInt() ?: 0
            pages += start
            json("""{"threads":[${(start + 1..start + 25).joinToString { elder(it) }}]}""")
        }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            val store = HomeStore.of(stage.graph)
            stage.until("the computer") { store.snapshot.machines[mac.id]?.let { it.online && it.shell.olderSettled != null } == true }
            val machines = store.snapshot.machines.values.toList()
            val shelf = OlderShelf(store)
            fun request(snapshot: Map<String, OlderShelf.Shown>, listed: Int, wanted: Int) = shelf.want(
                open = true, machines = machines, listedFrom = snapshot, listed = listed, wanted = wanted, projects = null, only = null,
            )
            val before = shelf.shown.value
            request(before, 0, 10)
            stage.until("the first page") { shelf.shown.value[mac.id]?.rows?.size == 25 }
            val loaded = shelf.shown.value
            // A second list calculation started before these 25 rows arrived and finished just after.
            request(before, 0, 10)
            assertSame("the first page covers the ten requested rows", loaded, shelf.shown.value)
            request(loaded, 25, 35)
            stage.until("the next page") { shelf.shown.value[mac.id]?.rows?.size == 50 }
            assertEquals(listOf(0, 25), pages.toList())
        }
    }

    @Test
    fun `a page that was cut off by the line is read once it is back`() = mac().use { mac ->
        val pages = AtomicInteger()
        mac.answers["orchestration.getOlderSettledThreads"] = { if (pages.incrementAndGet() == 1) mac.away = true; json("""{"threads":[${(1..20).joinToString { elder(it) }}]}""") }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            val store = HomeStore.of(stage.graph)
            stage.graph.prefs[HomePrefs.openShelves] = setOf(ThreadSection.Settled)
            stage.until("the line drops") { !stage.online }
            stage.watch(500)
            mac.away = false
            stage.until("the threads", 60_000) { store.elders() == 10 }
        }
    }

    @Test
    fun `a page that arrives while the list is narrowed stays out of the new one`() = mac().use { mac ->
        val answer = CountDownLatch(1)
        mac.answers["orchestration.getOlderSettledThreads"] = { asked ->
            if (asked["projectIds"] != null) json("""{"threads":[${elder(40)}]}""")
            else {
                if (asked["limit"].long() != 0L) answer.await(10, TimeUnit.SECONDS)
                json("""{"counts":[{"projectId":"p","count":60}],"threads":[${(1..25).joinToString { elder(it) }}]}""")
            }
        }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            val store = HomeStore.of(stage.graph)
            stage.until("the computer") { store.snapshot.machines[mac.id]?.let { it.online && it.shell.olderSettled != null } == true }
            val machines = store.snapshot.machines.values.toList()
            // One of its own, which no build of the list asks for anything.
            val shelf = OlderShelf(store)
            shelf.want(open = true, machines = machines, listedFrom = shelf.shown.value, listed = 0, wanted = 10, projects = null, only = null)
            stage.until("the first request") { mac.asked("orchestration.getOlderSettledThreads").any { it["limit"].long() != 0L } }
            synchronized(shelf) {
                // The answer is in, and waits only for its turn to be put on the shelf.
                answer.countDown()
                Thread.sleep(500)
                shelf.want(open = true, machines = machines, listedFrom = shelf.shown.value, listed = 0, wanted = 10, projects = mapOf(mac.id to listOf("p")), only = null)
            }
            fun shown() = shelf.shown.value.getValue(mac.id).rows.map { it.id }
            stage.until("the narrowed page") { "elder40" in shown() }
            stage.watch(300)
            assertEquals(listOf("elder40"), shown())
        }
    }
}
