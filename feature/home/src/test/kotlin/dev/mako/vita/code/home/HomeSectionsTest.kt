package dev.mako.vita.code.home

import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.HomeWish
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun HomeStage.checkHead(name: String, open: Boolean) {
    val node = heading(name)
    assertTrue("$name: ${node.size}", node.size.height >= 48 * density)
    assertTrue("$name: ${node.size}", node.size.width >= 300 * density)
    assertEquals(if (open) "Expanded" else "Collapsed", node.config[SemanticsProperties.StateDescription])
    assertEquals(if (open) "Collapse" else "Expand", node.config[SemanticsActions.OnClick].label)
    assertTrue((if (open) SemanticsActions.Collapse else SemanticsActions.Expand) in node.config)
}

private fun HomeStage.all(open: Boolean) {
    press("Filter and more")
    rest(550)
    press(if (open) "Expand all" else "Collapse all")
    watch(950)
}

/** Touches a heading. The store has to hear of it first, and what then moves is only frames. */
internal fun HomeStage.fold(name: String, open: Boolean) {
    press(name)
    folds(name, open)
}

internal fun HomeStage.folds(name: String, open: Boolean) {
    until("$name ${if (open) "opens" else "closes"}") { (if (open) SemanticsActions.Collapse else SemanticsActions.Expand) in heading(name).config }
    rest(650)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1580dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeSectionsTest {
    @Test
    fun `whole heading by finger and keyboard then new work and an urgent change`() = StandInMac().use { mac ->
        val now = Instant.now()
        fun work(id: String, more: String = "") = mac.thread(id, """{"title":"Build $id","status":"running","activityRunStatus":"running","latestRunId":"run","activeRunId":"run","activityRunStartedAt":"$now"$more}""")
        work("one")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("work") { stage.sees("Build one") }
            stage.rest(600)
            stage.checkHead("Working", true)
            stage.tap(Offset(397f, stage.heading("Working").boundsInRoot.center.y / stage.density))
            stage.until("closed") { !stage.sees("Build one") }
            stage.checkHead("Working", false)
            work("two")
            work("one", ""","pendingRuntimeRequest":{"id":"a","kind":"command","createdAt":"$now"}""")
            stage.until("one of two needs an answer") { stage.sees("1 waiting") && "2" in stage.words() }
            stage.checkHead("Working", false)
            assertFalse(stage.sees("Build two"))
            assertFalse(stage.sees("Allow one"))
            work("two", ""","pendingRuntimeRequest":{"id":"b","kind":"user_input","createdAt":"$now"}""")
            stage.until("both") { stage.sees("2 waiting") }
            stage.checkHead("Needs you", false)
            stage.keyboard()
            assertTrue(stage.heading("Needs you").config[SemanticsActions.RequestFocus].action!!())
            stage.frame()
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) stage.root.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ENTER))
            stage.until("answered from a keyboard, one at a time") { stage.sees("Allow one") != stage.sees("Allow two") && stage.sees("Build one") && stage.sees("Build two") }
            stage.checkHead("Needs you", true)
        }
    }

    @Test
    fun `independent days survive a filter, selecting only visible rows, search and a restart`() = Shop().use { shop ->
        val hidden = "Move payments to the new API"
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.until("the list") { stage.sees(hidden) }
            stage.rest(700)
            stage.fold("Earlier", open = false)
            stage.checkHead("Yesterday", true)
            stage.checkHead("Earlier", false)
            stage.frame.wish = HomeWish.Only(shop.mac.id, "q")
            stage.until("filtered") { stage.sees("Only Website") }
            stage.press("Show all")
            stage.until("days again") { stage.sees("Earlier") }
            stage.watch(600)
            assertFalse(stage.sees(hidden))
            stage.press("Filter and more")
            stage.rest(600)
            stage.press("Select threads")
            stage.rest(500)
            stage.press("Select visible")
            stage.until("five") { stage.sees("5 selected") }
            stage.press("Pinned")
            stage.until("the two pinned ones leave the choice") { stage.sees("3 selected") }
            stage.back.onBackPressed()
            stage.rest(600)
            stage.press("Search threads")
            stage.type("payments")
            stage.until("search ignores collapse") { stage.sees(hidden) }
            stage.rest(500)
            stage.press(hidden)
            assertEquals("week", stage.opened.last())
            stage.press("Cancel")
            stage.watch(700)
            assertTrue("the way back", stage.sees(hidden))
            stage.checkHead("Earlier", false)
        }
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.until("the saved list") { stage.sees("Earlier") }
            stage.checkHead("Earlier", false)
            stage.checkHead("Pinned", true)
            stage.checkHead("Yesterday", true)
            assertFalse(stage.sees(hidden))
            stage.all(true)
            assertTrue(stage.sees(hidden))
            stage.all(false)
            assertFalse(stage.sees(hidden))
            assertTrue(HomePage.of(HomeStore.of(stage.graph).state.value).keys.isEmpty())
            stage.all(true)
            assertTrue(stage.sees(hidden))
        }
    }

    @Test
    fun `a search can be the only source of the thread on the way back`() = StandInMac().use { mac ->
        val cut = Instant.now().minusSeconds(10 * 86_400L)
        val old = cut.minusSeconds(3_600)
        val row = StandInMac.row("elder", """{"title":"Older purchase","settledOverride":"settled","settledAt":"$old","createdAt":"$old","updatedAt":"$old","latestUserMessageAt":"$old"}""")
        mac.thread("first", """{"title":"Shopping list"}""")
        mac.older = """{"before":"$cut","counts":[{"projectId":"p","count":12}]}"""
        mac.answers["orchestration.searchThreads"] = { json("""{"threads":[$row],"matches":[]}""") }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("the closed shelf") { stage.sees("Settled") && stage.sees("Shopping list") }
            stage.press("Search threads")
            stage.type("purchase")
            stage.until("a result from the server") { stage.sees("Older purchase") }
            stage.press("Older purchase")
            stage.press("Cancel")
            stage.watch(850)
            stage.checkHead("Settled", false)
            assertTrue(stage.sees("Older purchase"))
            assertTrue(mac.asked("orchestration.getOlderSettledThreads").isEmpty())
            stage.frame.returnTo = null
            stage.until("the one exception goes") { !stage.sees("Older purchase") }
            stage.checkHead("Settled", false)
        }
    }

    @Test
    fun `groups and folders retain separate choices and just the open thread can peek through`() = Shop().use { shop ->
        val week = Instant.now().minusSeconds(10 * 86_400L)
        for (i in 1..2) shop.rests("group$i", "Design $i", week, more = ""","group":{"id":"g","name":"Designs"}""")
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.graph.prefs[DevicePrefs.workingSection] = false
            stage.until("Recent") { stage.sees("Recent") && stage.sees("Design 1") }
            stage.fold("Designs", open = false)
            stage.checkHead("Designs", false)
            stage.fold("Recent", open = false)
            stage.frame.openThread = "${shop.mac.id}:group1"
            stage.until("beside it") { stage.sees("Design 1") }
            assertFalse(stage.sees("Design 2"))
            stage.frame.openThread = null
            stage.fold("Recent", open = true)
            stage.checkHead("Designs", false)
            stage.graph.prefs[DevicePrefs.groupByProject] = true
            stage.until("two folders") { stage.sees("Design 2") && stage.sees("Website") }
            stage.rest(550)
            assertTrue(stage.heading("Shop").config[SemanticsActions.Collapse].action!!())
            stage.folds("Shop", open = false)
            stage.checkHead("Shop", false)
            stage.checkHead("Website", true)
            shop.rests("late", "New design", week.plusSeconds(60))
            stage.watch(700)
            assertFalse(stage.sees("New design"))
            stage.frame.wish = HomeWish.Only(shop.mac.id, "q")
            stage.until("other project") { stage.sees("Only Website") }
            stage.frame.returnTo = "${shop.mac.id}:late"
            stage.until("from a link") { stage.sees("New design") }
            stage.checkHead("Shop", false)
            assertFalse(stage.sees("Design 1"))
            stage.frame.returnTo = null
            stage.until("filter restored") { stage.sees("Only Website") }
            stage.press("Show all")
            stage.until("both") { stage.sees("Shop") && stage.sees("Website") }
            stage.rest(600)
            stage.all(true)
            assertTrue(stage.sees("Design 1"))
            stage.all(false)
            stage.checkHead("Shop", false)
            stage.checkHead("Website", false)
        }
    }
}

internal fun Shop.sections() {
    val now = Instant.now()
    // Older runs count minutes, so their seconds are never caught between two digits in a still.
    works("works", "Rounding of totals", "q", ""","pinnedAt":"$now"""", now.minusSeconds(4_200))
    works("asks", "Clean up the build folder", since = now.minusSeconds(3_900))
    works("build", "Check the payment form", since = now.minusSeconds(4_620))
    rests("fresh", "Layout on tablets", now.minusSeconds(240), more = ""","lastVisitedAt":"${now.minusSeconds(600)}"""")
    mac.thread("failed", """{"title":"Run the tests","status":"failed","latestRunId":"r","latestRunCompletedAt":"$now"}""")
    mac.thread("later", """{"title":"Update the help page","snoozedAt":"$now","snoozedUntil":"${now.plusSeconds(86400)}"}""")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h3400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeSectionPictures {
    @Test
    fun `headings at three sizes in light and dark`() = Shop().use { shop ->
        shop.sections()
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.graph.prefs[DevicePrefs.groupByProject] = true
            stage.graph.drafts.open(Drafts.task()).setText("Write release notes")
            stage.until("draft and shelves") { stage.sees("Write release notes") && stage.sees("Snoozed") && stage.sees("Earlier").not() }
            stage.rest(600)
            val heads = listOf("Pinned", "Working", "Finished recently", "Not sent", "Shop", "Website", "Snoozed", "Settled")
            fun picture(name: String, closed: Set<String>) {
                for (font in listOf(1f, 1.3f, 2f)) {
                    stage.font = font
                    stage.rest(650)
                    for (title in heads) stage.checkHead(title, title !in closed)
                    if ("Settled" !in closed) assertTrue(stage.whole("Old errand 2"))
                    if ("Working" in closed) assertTrue(stage.whole("1 waiting"))
                    if ("Finished recently" in closed) assertTrue(stage.whole("1 failed") && stage.whole("1 unread"))
                    if (System.getenv("VITA_PICTURES") != null) for (dark in listOf(true, false)) {
                        stage.dark = dark
                        stage.watch(500)
                        stage.shot("$name-${if (dark) "dark" else "light"}-${(font * 100).toInt()}", fit = true)
                    }
                }
                stage.font = 1f
                stage.rest(600)
            }
            stage.all(true)
            picture("open", emptySet())
            stage.fold("Working", open = false)
            shop.asks()
            stage.until("an agent asks") { stage.sees("1 waiting") }
            picture("waiting", setOf("Working"))
            shop.works("asks", "Clean up the build folder", since = Instant.now().minusSeconds(3_900))
            stage.until("nobody asks") { !stage.sees("1 waiting") }
            stage.rest(700)
            stage.fold("Working", open = true)
            val some = setOf("Pinned", "Finished recently", "Not sent", "Website", "Settled")
            for (name in some) {
                assertTrue(stage.heading(name).config[SemanticsActions.Collapse].action!!())
                stage.folds(name, open = false)
            }
            picture("some", some)
            stage.all(false)
            shop.asks()
            stage.until("a new question") { stage.sees("1 waiting") }
            picture("closed", heads.toSet())
        }
    }
}
