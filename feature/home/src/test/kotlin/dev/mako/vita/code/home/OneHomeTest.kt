package dev.mako.vita.code.home

import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.PullBadge
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.code.ui.HomeWish
import dev.mako.vita.code.ui.Route
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Field = "Search all threads"

/** A computer with threads in every part of the page. */
internal class Shop(more: Int = 0) : AutoCloseable {
    val mac = StandInMac("""{"threadSettlement":true,"threadSnooze":true,"threadPinReorder":true,"threadActiveReorder":true}""")
    private val now = Instant.now()

    init {
        mac.projects = listOf("p" to "Shop", "q" to "Website").map { (id, name) -> """{"id":"$id","title":"$name","workspaceRoot":"/Users/sam/${name.lowercase()}","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""" }
        asks()
        works("works", "Rounding of totals", "q", ""","pinnedAt":"$now"""")
        rests("done", "Receipt as PDF", now.minusSeconds(600))
        rests("plan", "Checkout plan", now.minusSeconds(9 * 86_400), "p", ""","pinnedAt":"$now"""")
        // This row belongs under Yesterday even just after midnight or on a short DST day.
        // Quiet completions never enter the rolling 24-hour Finished recently section.
        val yesterday = LocalDate.now().minusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant()
        rests("yesterday", "Colours of the footer", yesterday, "q", ""","latestRunQuiet":true""")
        rests("week", "Move payments to the new API", now.minusSeconds(8 * 86_400))
        repeat(more) { rests("more$it", "Errand $it", now.minusSeconds((10L + it) * 86_400)) }
        repeat(3) { rests("old$it", "Old errand $it", now.minusSeconds((20L + it) * 86_400), more = ""","settledOverride":"settled","settledAt":"${now.minusSeconds((20L + it) * 86_400)}"""") }
    }

    fun asks() = mac.thread("asks", """{"title":"Clean up the build folder","status":"running","activityRunStatus":"running","latestRunId":"r","activeRunId":"r","activityRunStartedAt":"$now","pendingRuntimeRequest":{"id":"q","kind":"command","createdAt":"$now"}}""")
    fun works(id: String, title: String, project: String = "p", more: String = "", since: Instant = Instant.now()) = mac.thread(id, """{"title":"$title","projectId":"$project","status":"running","activityRunStatus":"running","latestRunId":"r-$id","activeRunId":"r-$id","latestRunRequestedAt":"$since","activityRunStartedAt":"$since"$more}""")
    fun rests(id: String, title: String, at: Instant, project: String = "p", more: String = "") =
        mac.thread(id, """{"title":"$title","projectId":"$project","status":"completed","latestRunId":"r-$id","latestRunRequestedAt":"$at","latestRunStartedAt":"$at","latestRunCompletedAt":"$at","latestUserMessageAt":"$at","createdAt":"$at","updatedAt":"$at"$more}""")

    override fun close() = mac.close()
}

private fun HomeStage.y(words: String) = places(Regex("^" + Regex.escape(words) + "(?=$|,)")).values.singleOrNull()

private fun HomeStage.drag(from: Float, by: Float, each: () -> Unit = {}) {
    finger(MotionEvent.ACTION_DOWN, Offset(200f, from))
    repeat(12) { finger(MotionEvent.ACTION_MOVE, Offset(200f, from + by * (it + 1) / 12)); each() }
    repeat(6) { finger(MotionEvent.ACTION_MOVE, Offset(200f, from + by)); each() }
    finger(MotionEvent.ACTION_UP, Offset(200f, from + by))
}

/** Home as one page: what goes on now, and every other thread below it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OneHomeTest {
    private val titles = listOf("Clean up the build folder", "Rounding of totals", "Receipt as PDF", "Checkout plan", "Colours of the footer", "Move payments to the new API")

    @Test
    fun `every thread stands once, and a filter says what it shows and whom it hides`() = Shop().use { shop ->
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.until("the last of them") { stage.sees(titles.last()) }
            stage.watch(800)
            stage.shot("one-home")
            val order = listOf("Pinned", titles[3], "Needs you", titles[0], "Finished recently", titles[2], Field, "Yesterday", titles[4], "Earlier", titles[5], "Settled")
            val places = order.map { words -> checkNotNull(stage.y(words)) { "$words in ${stage.words()}" } }
            assertEquals("from top to bottom", places.sorted(), places)
            assertTrue("a pinned one stays there while it works", stage.y(titles[1])!! in stage.y("Pinned")!!..stage.y("Needs you")!!)
            assertTrue(stage.sees("For you"))
            for (title in titles) assertEquals("$title stands there once", 1, stage.words().count { it == title })

            // Somebody goes on with one from yesterday: it leaves its day, which goes with it.
            shop.works("yesterday", titles[4], "q")
            stage.until("it is among those that work") { (stage.y(titles[4]) ?: 2_000f) < stage.y(Field)!! }
            stage.watch(1_500)
            assertEquals(1, stage.words().count { it == titles[4] })
            assertFalse(stage.sees("Yesterday"))

            // Narrowed to a project, the page is about that project. The headline is about everything.
            val headline = "Approval requested"
            assertTrue("the visible card already names the thread", headline in stage.words())
            stage.press("Filter and more"); stage.rest(500); stage.press("Project"); stage.rest(500); stage.press("Website")
            stage.until("the page says what it shows") { stage.sees("Only Website") }
            stage.watch(1_200)
            stage.shot("one-home-filtered")
            assertTrue("the heading identifies the hidden request", stage.sees("$headline\n${titles.first()}"))
            assertTrue("who needs the user is not hidden without a word", stage.sees("One hidden thread needs you"))
            assertFalse(stage.words().any { it.startsWith("Receipt") || it == "For you" })
            assertTrue("the headline is about all, so the card says what it is", stage.sees("Working"))
            assertTrue(stage.sees(titles[1]) && stage.sees(titles[4]))
            assertEquals("a new thread starts there", Route.NewThread(shop.mac.id, "q"), stage.frame.newThread)
            stage.press("Show all")
            stage.until("all of them again") { stage.sees("For you") && stage.sees("Receipt") }
            stage.frame.wish = HomeWish.Only(shop.mac.id, "q")
            stage.until("one project") { stage.sees("Only Website") }
            stage.rest(500)
            stage.press("Filter and more, on"); stage.rest(500); stage.press("Reset filters")
            stage.until("all of them once more") { stage.sees("For you") && !stage.sees("Only Website") }
        }
    }

    @Test
    fun `threads are chosen on the board and below it, and a question can't be answered meanwhile`() = Shop().use { shop ->
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.until("the last of them") { stage.sees(titles.last()) }
            stage.watch(800)
            val before = titles.map { stage.y(it) }
            stage.press("Filter and more"); stage.rest(500); stage.press("Select threads"); stage.rest(1_000)
            assertEquals("nothing moves because of it", before, titles.map { stage.y(it) })
            assertTrue(stage.frame.busy)
            stage.tap(Offset(200f, stage.y(titles[0])!! + 110f))
            stage.tap(Offset(200f, stage.y(titles[5])!! + 6f))
            stage.until("two are chosen") { stage.sees("2 selected") }
            assertEquals("nothing was allowed", emptyList<String>(), stage.answered)
            stage.rest(500)
            stage.shot("one-home-select")
            stage.press("Select visible")
            stage.until("all of the page") { stage.sees("${titles.size} selected") }
            stage.back.onBackPressed()
            stage.until("it is over") { !stage.frame.busy }
            assertEquals(emptyList<String>(), stage.opened)
        }
    }

    @Test
    fun `in the user's own order there are no days`() = Shop().use { shop ->
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.graph.prefs[DevicePrefs.workingSection] = false
            stage.until("the last of them") { stage.sees(titles.last()) }
            stage.until("no days") { !stage.sees("Yesterday") && !stage.sees("Earlier") }
            assertTrue("who works still stands on top", stage.y(titles[1])!! < stage.y(Field)!!)
        }
    }
}

/** The same page on a phone, longer than its screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeFieldTest {
    @Test
    fun `the search stays at the upper edge, and other pages lead to what they mean`() = Shop(more = 30).use { shop ->
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.until("the threads") { stage.sees("Rounding of totals") }
            stage.rest(800)
            assertTrue("Gallery should sit by the headline, even with a full board", (stage.y("Gallery") ?: Float.MAX_VALUE) in 0f..180f)
            assertEquals("one Gallery shortcut", 1, stage.words().count { it == "Gallery" })
            stage.shot("gallery-board")
            val way = mutableListOf<Float>()
            repeat(3) { stage.drag(700f, -500f) { stage.y(Field)?.let(way::add) } }
            stage.rest(1_200) { stage.y(Field)?.let(way::add) }
            assertTrue("it only goes up, and then stands still: $way", way.zipWithNext().all { (before, after) -> after <= before + 0.5f })
            stage.shot("field-stays")
            assertEquals("Gallery travels with search when the headline leaves", 1, stage.words().count { it == "Gallery" })
            assertTrue("Gallery at the top", (stage.y("Gallery") ?: Float.MAX_VALUE) in 0f..60f)
            val top = stage.y(Field)!!
            assertTrue("at the upper edge: $top", top in 0f..40f)
            stage.drag(700f, -300f) { assertEquals("and stays there", top, stage.y(Field)!!, 0.5f) }
            stage.rest(600) { assertEquals("and stays there", top, stage.y(Field)!!, 0.5f) }
            stage.tap(Offset(150f, top + 10f))
            stage.until("the search") { stage.sees("Cancel") }
            assertEquals("nothing below it was touched", emptyList<String>(), stage.opened)
            stage.rest(600)
            stage.shot("field-search")
            stage.press("Cancel")
            stage.rest(600)

            fun wish(wish: HomeWish, what: String, there: () -> Boolean) {
                stage.frame.wish = wish
                stage.until(what) { stage.frame.wish == null && there() }
                stage.rest(500)
            }
            wish(HomeWish.Settled, "what is settled") { stage.sees("Old errand 0") }
            stage.shot("wish-settled")
            assertTrue("below the field: ${stage.y("Settled")}", stage.y("Settled")!! > stage.y(Field)!! + 20f)
            wish(HomeWish.Threads, "the list of threads") { stage.sees("Yesterday") && !stage.sees("Pinned") }
            assertEquals("right below the field", top, stage.y(Field)!!, 1f)
            wish(HomeWish.Only(shop.mac.id, "q"), "one project") { stage.sees("Only Website") }
            wish(HomeWish.Only(), "everything") { !stage.sees("Only Website") }
            wish(HomeWish.Search("errand 7"), "the search") { stage.words().any { it.startsWith("Errand 7") } && stage.sees("Cancel") }
        }
    }
}

/** What stands there when there is nothing to stand there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EmptyHomeTest {
    @Test
    fun `with everything settled it offers what comes next`() = StandInMac("""{"threadSettlement":true}""").use { mac ->
        val at = Instant.now().minusSeconds(86_400)
        repeat(4) { mac.thread("old$it", """{"title":"Old errand $it","settledOverride":"settled","settledAt":"$at","status":"completed","latestRunId":"r","latestRunCompletedAt":"$at","latestUserMessageAt":"${at.plusSeconds(it.toLong())}"}""") }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("what comes next") { stage.sees("Continue where you left off") && stage.sees("Start a new thread") }
            stage.rest(600)
            stage.shot("empty-settled")
            assertTrue(stage.sees("Old errand 3") && stage.y("Settled")!! > stage.y("Shop")!!)
            stage.press("Next")
            stage.until("the offers have closed") { !stage.sees("Continue where you left off") && !stage.sees("Start a new thread") }
            assertTrue(stage.sees("Settled"))
            stage.press("Next")
            stage.until("the offers are back") { stage.sees("Continue where you left off") && stage.sees("Start a new thread") }
            stage.rest(600)
            stage.press("Settled")
            stage.until("they are open") { stage.sees("Old errand 0") }
            assertEquals("the last one is not said twice", 1, stage.words().count { it == "Old errand 3" })
        }
    }

    @Test
    fun `without a project, a thread or a computer there is one thing to do`() = StandInMac().use { mac ->
        mac.projects = emptyList()
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("no projects") { stage.sees("No projects yet") }
            stage.rest(600)
            stage.shot("empty-project")
            stage.press("Add a project")
            assertEquals(1, stage.opened.size)
        }
        HomeStage { HomePane(it) }.use { stage ->
            stage.until("no computer") { stage.sees("Add a computer") }
            stage.rest(600)
            stage.shot("empty-computer")
        }
    }

    @Test
    fun `branch badges use their computer and host and coalesce repeated requests`() =
        StandInMac("""{"pullRequests":true}""").use { mac ->
            val summary = "pullRequests.summary"
            val link = PullRequestLink("p", "a/cart", 7, "https://git.example/a/cart/pull/7", host = "git.example")
            mac.answers[summary] = { json("""{"state":"open","isDraft":true}""") }
            HomeStage(mac) { HomePane(it) }.use { stage ->
                val store = HomeStore.of(stage.graph)
                stage.until("the connected project") { store.snapshot.machines[mac.id]?.online == true }
                val pulls = store.pullStates
                repeat(3) { pulls.want(mac.id, link) }
                val badge = PullBadge(link, 1, stack = false, state = "open")
                stage.until("the draft") { badge.with(pulls.known.value, mac.id).state == "draft" }
                assertEquals(json("""{"projectId":"p","host":"git.example","repository":"a/cart","number":7}"""), mac.asked(summary).single())
                assertEquals(badge, badge.with(pulls.known.value, "other"))
                val closed = link.copy(host = "forge.example", url = "https://forge.example/a/cart/pull/7")
                mac.answers[summary] = { json("""{"state":"closed","isDraft":true}""") }
                pulls.want(mac.id, closed)
                stage.until("closed on a different host") { badge.copy(link = closed).with(pulls.known.value, mac.id).state == "closed" }
                assertEquals("draft", badge.with(pulls.known.value, mac.id).state)
                assertEquals(2, mac.asked(summary).size)
            }
        }

    @Test
    fun `a card says what its agent is at, in the agent's own words`() = StandInMac().use { mac ->
        val now = Instant.now()
        mac.thread(
            "w", """{"title":"Fix the cart","status":"running","activityRunStatus":"running","activeRunId":"r","latestRunId":"r","activityRunStartedAt":"$now","latestRunStartedAt":"$now","updatedAt":"$now","itemCount":1}"""
        )
        mac.pages["/api/orchestration/threads/w/bounded"] = {
            MockResponse.Builder().code(200).body(
                """{"snapshotSequence":1,"turnItemsOmitLocalVisible":true,"projection":{"thread":{"id":"w","projectId":"p","title":"Fix the cart"},"runs":[{"id":"r","ordinal":1,"status":"running","requestedAt":"$now","startedAt":"$now"}],
                "visibleTurnItems":[{"visibility":"local","sourceThreadId":"w","sourceItemId":"m","item":{"id":"m","threadId":"w","runId":"r","ordinal":1,"type":"assistant_message","status":"completed","updatedAt":"$now","text":"The sum is right. Now I will look at the discounts."}}]}}""",
            ).build()
        }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("its words") { stage.sees("Now I will look at the discounts") }
            stage.rest(600); stage.shot("own-words")
            assertTrue("only the last sentence: ${stage.words()}", !stage.sees("The sum is right"))
        }
    }

    @Test
    fun `with no computer at hand nobody says that all is quiet`() {
        val mac = StandInMac()
        val at = Instant.now().minusSeconds(3_600)
        mac.thread("old", """{"title":"Old errand","status":"completed","latestRunId":"r","latestRunCompletedAt":"$at","latestUserMessageAt":"$at"}""")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("connected") { stage.sees("All quiet") }
            mac.close()
            stage.until("it says so") { stage.words().any { "reach" in it && StandInMac.Label in it } && !stage.sees("All quiet") }
            stage.watch(600); stage.shot("own-unreachable")
            assertTrue("the thread is still there", stage.sees("Old errand"))
            assertEquals("said once: ${stage.words()}", 1, stage.words().distinct().count { "reach" in it && StandInMac.Label in it })
        }
    }
}
