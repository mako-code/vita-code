package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.UsageAsk
import dev.mako.vita.code.data.MachineUsage
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.UsageFiles
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Usage when there is nothing, too much, or only what was true long ago. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h2600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UsageStatesTest {
    private val hour = 3_600_000L
    private fun at(hours: Double) = Instant.ofEpochMilli(System.currentTimeMillis() + (hours * hour).toLong()).toString()
    private fun window(used: String, reset: String?, minutes: Int? = 10_080, label: String = "Weekly", id: String = "w") =
        """{"id":"$id","kind":"${if (minutes != null && minutes <= 1_440) "session" else "weekly"}","label":"$label","usedPercent":$used${reset?.let { ",\"resetsAt\":\"$it\"" }.orEmpty()}${minutes?.let { ",\"windowDurationMins\":$it" }.orEmpty()}}"""
    private fun account(id: String, driver: String, windows: String, checked: String = at(0.0), email: String = "$id@example.com") =
        """{"instanceId":"$id","driver":"$driver","enabled":true,"installed":true,"displayName":"$id","auth":{"status":"authenticated","email":"$email","label":"Max"},"usageLimits":{"checkedAt":"$checked","windows":[$windows]}}"""

    private fun Graph.has(vararg accounts: String, link: Link = Link.Online) {
        val mac = studioMac(link, seen = false)
        mac.set("_config", dev.mako.vita.protocol.ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[${accounts.joinToString(",")}]}""").obj()!!))
    }

    /** The words of the page in this state, after checking that none of them is nonsense. */
    private fun state(name: String, dark: Boolean = true, view: UsageView = UsageView.Limits, font: Float = 1f, more: Boolean = false, prepare: Graph.() -> Unit): String {
        val page = StrandPage(dark, font, prepare = {
            UsageFiles.forget(context, "mac")
            prepare()
        }) { if (more) UsageMorePage {} else UsageContent(PaddingValues(top = 40.dp, bottom = 96.dp), view) }
        page.ready(); page.turn(90)
        val words = page.semantics.semanticsOwner.getAllSemanticsNodes(false).flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } + listOfNotNull(it.config.getOrNull(SemanticsProperties.StateDescription)) }.joinToString(" | ")
        page.shot("usage-$name")
        page.end()
        println("~~ $name: $words")
        for (wrong in listOf("NaN", "∞", "null", "-1%", "−", "1970")) assertFalse("$name says $wrong: $words", wrong in words)
        return words
    }

    @Test
    fun `an empty period on the details page explains the gap and offers another period`() {
        val empty = state("details-empty", more = true) { has(); unused() }
        assertTrue(empty, "Nothing was used in this time." in empty)
        val failed = state("details-failed", more = true) {
            has()
            UsageStore.of(this).set("_answers", mapOf(("mac" to UsageAsk.Recent) to MachineUsage(null, UsageAsk.Recent.window(), failed = true)))
        }
        assertFalse(failed, "Nothing was used" in failed)
        assertTrue(failed, "Couldn’t read" in failed && "Try again" in failed)
    }

    @Test
    fun `nothing to show, and nothing to reach`() {
        val nobody = """ {"instanceId":"codex","driver":"codex","enabled":true,"installed":true,"auth":{"status":"unauthenticated"}} """
        val away = state("unread-all") { has(nobody) }
        assertTrue(away, "Couldn’t read usage" in away && "No limits to show" !in away)
        assertTrue(away, "Try again" in away)
        val none = state("none") {
            has(nobody)
            UsageStore.of(this).set("_answers", mapOf(("mac" to UsageAsk.Recent) to MachineUsage(summary("mac", emptyList()), UsageAsk.Recent.window(), readAt = System.currentTimeMillis())))
        }
        assertTrue(none, "No limits to show" in none)
        assertFalse(none, "Try again" in none)
        val off = state("off", dark = false) { has(link = Link.Off) }
        assertFalse("nothing is known, so nothing was the last known: $off", "last known" in off)
        assertTrue(off, "Try again" in off)
        val unpaired = state("unpaired") { installTestComputers(emptyList()) }
        assertTrue(unpaired, "Add a computer" in unpaired && "Try again" !in unpaired)
        val excluded = state("no-choice") { twoComputers(); UsageStore.of(this).computers.value = emptySet() }
        assertTrue(excluded, "No computer chosen" in excluded && "All computers" in excluded && "No computer connected" !in excluded)
        val failed = state("cost-failed", view = UsageView.Cost) {
            has(account("codex", "codex", window("20", at(80.0))))
            UsageStore.of(this).set("_answers", mapOf(("mac" to UsageAsk.Recent) to MachineUsage(null, UsageAsk.Recent.window(), failed = true)))
        }
        assertTrue(failed, "Couldn’t read Tower Mac" in failed)
        assertFalse("not having read it is not the same as nothing: $failed", "Nothing was used" in failed || "$0.00" in failed)
        assertTrue("the only account has its line without being chosen: $failed", "Codex has room" in failed)
        val unread = state("unread") { has(); UsageStore.of(this).set("_limitsFailed", setOf("mac")) }
        assertFalse(unread, "last known" in unread)
    }

    @Test
    fun `what was read long ago, and what makes no sense`() {
        val old = state("old") { has(account("codex", "codex", window("64", at(-24.0 * 35)), checked = at(-24.0 * 40)), account("claudeAgent", "claudeAgent", window("12", at(-2.0), 300, "5 hours"), checked = at(-9.0))) }
        assertTrue(old, "Reset 35 days ago and not read since" in old)
        assertFalse("nobody has a pace in a time that is over: $old", "Pace" in old || "Resets now" in old)
        state("endless", dark = false) { has(account("codex", "codex", window("30", null, null))) }
        state("over") { has(account("codex", "codex", window("140", at(20.0)), checked = at(-1.0)), account("claudeAgent", "claudeAgent", window("-5", at(90.0)))) }
        state("same-moment") { has(account("codex", "codex", window("50", at(0.0), 1))) }
        state("future") { has(account("codex", "codex", window("50", at(24.0 * 400)))) }
    }

    @Test
    fun `many accounts and long names`() {
        val many = (1..14).map { account("claude_$it", "claudeAgent", window("${it * 7}", at(10.0 * it)) + "," + window("${100 - it * 6}", at(0.3 * it), 300, "5 hours", "s"), email = "somebody.with.a.very.long.address.$it@a-company-with-a-long-name.example.com") }
        val all = state("many") { has(*many.toTypedArray()) }
        assertFalse("Show all 14" in all)
        val names = all.split(" | ").toSet()
        for (i in 1..14) assertTrue("account $i is missing", "claude_$i" in names)
        assertTrue("the one that ends first has the sentence: $all", Regex("claude_\\d+ is empty").containsMatchIn(all))
        state("many-large", dark = false, font = 2f) { has(*many.take(3).toTypedArray()) }
        val spent = state("cost") { studioMac(); spent() }
        assertTrue(spent, "$" in spent)
    }

    @Test
    fun `use without a price, a new month, and very much of it`() {
        val today = java.time.LocalDate.now()
        fun Graph.used(vararg buckets: dev.mako.vita.protocol.UsageBucket) = UsageStore.of(this).set("_answers", mapOf(("mac" to UsageAsk.Recent) to MachineUsage(summary("mac", buckets.toList()), UsageAsk.Recent.window(), readAt = System.currentTimeMillis())))
        val free = bucket(today.toString(), "pi", "gpt-6.3-mini", "/p", 1).copy(costUsd = 0.0, categoryCostUsd = null, costSource = "unpriced", unpricedRecords = 10, unpricedTokens = 940, cacheSavingsUsd = 0.0, pricedCachedInputTokens = 0)
        val unpriced = state("unpriced") { has(account("pi", "pi", "")); used(free) }
        assertTrue(unpriced, "No price" in unpriced)
        val notes = state("unpriced-more", more = true) { has(account("pi", "pi", "")); used(free) }
        assertTrue(notes, "100% of the tokens have no known price" in notes)
        assertFalse("nothing was saved that anybody knows: $notes", "Saved by the cache" in notes)
        val huge = state("huge", dark = false) { has(account("codex", "codex", window("20", at(80.0)))); used(bucket(today.toString(), "codex", "gpt-6.3-astra", "/c", 98_000_000)) }
        assertTrue(huge, "92.1B" in huge && "$52,136" in huge)
        val tiny = state("tiny") { has(account("codex", "codex", window("20", at(80.0)))); used(bucket(today.toString(), "codex", "gpt-6.3-mini", "/c", 1).copy(totals = dev.mako.vita.protocol.TokenCounts(outputTokens = 3), costUsd = 0.000007, categoryCostUsd = null)) }
        assertTrue(tiny, "<$0.01" in tiny)
        // The first day anything is known of: nothing to compare with, and no average over one day.
        assertFalse(tiny, "than the 7 days before" in tiny || "Busiest day" in tiny)
    }

    @Test
    fun `a computer that is away says since when, and its numbers stay`() {
        val words = state("away") { office(box = away, boxReadAt = System.currentTimeMillis() - 26 * hour) }
        assertTrue(words, "Studio is offline. Its numbers are from" in words && ("1 day ago" in words || "Yesterday" in words || "2 days ago" in words || "26 hours ago" in words))
        assertTrue("Codex is only on the one that is away", "GPT-6.3 Astra" in words)
    }
}
