package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.UsageAsk
import dev.mako.vita.code.data.MachineUsage
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.name
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.UsageSpan
import dev.mako.vita.protocol.collectLimitAccounts
import dev.mako.vita.protocol.usageAccounts
import dev.mako.vita.protocol.usageBook
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2600dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UsagePageTest {
    @Before fun english() = Locale.setDefault(Locale.US)

    private fun StrandPage.nodes(merged: Boolean = true): List<SemanticsNode> = semantics.semanticsOwner.getAllSemanticsNodes(merged)
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text } + " " + config.getOrNull(SemanticsProperties.StateDescription).orEmpty()
    private fun StrandPage.says(text: String) = nodes(false).any { text in it.words() }
    private fun StrandPage.chart(name: String) = nodes(false).first { it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { said -> name in said } == true && it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null }
    private fun StrandPage.touch(name: String, last: Boolean = false) {
        nodes().filter { name in it.words() && it.config.getOrNull(SemanticsActions.OnClick) != null }.let { if (last) it.last() else it.first() }.config[SemanticsActions.OnClick].action!!()
        ready()
    }
    /** A choice among some beside each other. */
    private fun StrandPage.press(name: String) { nodes().first { it.config.getOrNull(SemanticsProperties.Role) == androidx.compose.ui.semantics.Role.RadioButton && name in it.words() }.config[SemanticsActions.OnClick].action!!(); ready() }
    private fun StrandPage.chosen(name: String) = nodes().any { name in it.words() && it.config.getOrNull(SemanticsProperties.Selected) == true }

    @Test
    fun `it begins with every account, and the sentence is about the one that ends first`() {
        val page = StrandPage(prepare = { office() }) { Usage() }
        page.ready()
        assertTrue("Claude Work is empty", page.says("Claude Work is empty"))
        assertTrue(page.says("before it resets"))
        assertFalse("nobody is chosen yet", page.chosen("Claude Work"))
        val rows = page.nodes().map { it.words() }.filter { "% left" in it && "resets" in it }
        assertEquals(listOf("Claude Work", "Codex", "Claude Home"), rows.map { row -> listOf("Claude Work", "Claude Home", "Codex").first { it in row } })
        assertEquals("each has a strand, and the first gives the time", "Claude Work, Weekly, over time", page.chart("over time").config[SemanticsProperties.ContentDescription].single())
        page.end()
    }

    @Test
    fun `even the only limit of the only account has its name, number and reset`() {
        val page = StrandPage(prepare = {
            only(account("claude", "claudeAgent", "Claude", "/home/sam/.claude", "sam@example.com", "Pro",
                window("seven_day_fable", "weekly", "Fable weekly", 36, 10_080, 86_400_000)))
        }) { Usage() }
        page.ready()
        val rows = page.nodes().map { it.words() }
        assertTrue(rows.toString(), rows.any { "Fable · Weekly" in it && "64% left" in it && "Resets" in it })
        page.end()
    }

    /** Read the page in order, as TalkBack does. A number and a reset must belong to the right account and limit. */
    private fun allLimits(count: Int, used: Boolean) {
        val page = StrandPage(prepare = {
            limitAccounts(count)
            prefs[DevicePrefs.showUsageConsumed] = used
        }) { Usage() }
        page.ready()
        val hosts = page.graph.environments.connections.value!!
        val accounts = collectLimitAccounts(hosts.map { LimitSource(it.id, it.saved.label, it.config.value!!.limits) })
        assertEquals(count, accounts.size)
        val rows = page.nodes().filter { it.config.getOrNull(SemanticsProperties.Heading) == null }.map { it.words() }.filter { count == 1 || "%" in it }
        val resources = page.root.resources
        val now = System.currentTimeMillis()
        for (one in accounts) {
            val words = if (count == 1) rows.joinToString(" ") else rows.single { it.startsWith(one.name) }
            var start = 0
            for (window in one.limits.windows) {
                val name = window.name(resources)
                val value = leftOf(window.remainingPercent, used, resources)
                val at = words.indexOf(name, start)
                val end = words.indexOf(value, start)
                assertTrue("${one.name} needs $name and $value in $words", at >= start && end > at)
                window.resetMillis?.let { assertTrue(words, shortly(it, now) in words.substring(at, end)) }
                start = end + value.length
            }
        }
        if (count > 1) assertTrue(page.says("2 saved resets"))
        assertEquals("Claude Work, Fable · Weekly, over time", page.chart("over time").config[SemanticsProperties.ContentDescription].single())
        page.end()
    }

    @Test fun `one account shows every window in the same order, even when counting up`() = allLimits(1, used = true)
    @Test fun `all eight accounts on three computers show every window`() = allLimits(8, used = false)

    @Test
    fun `everything stands on the cards, so there is nothing to touch on them`() {
        for ((count, name) in listOf(1 to "Weekly", 3 to "Codex Work")) {
            val page = StrandPage(font = 2f, prepare = { limitAccounts(count) }) { Usage() }
            page.ready()
            val cards = page.nodes().filter { "% left" in it.words() && it.config.getOrNull(SemanticsProperties.Heading) == null }
            assertTrue("$name is there", cards.any { name in it.words() })
            assertEquals("$count accounts", emptyList<String>(), cards.filter { it.config.getOrNull(SemanticsActions.OnClick) != null || it.config.getOrNull(SemanticsProperties.Selected) != null }.map { it.words() })
            page.end()
        }
    }

    @Test
    fun `the page of one account goes with the time, too`() {
        val read = System.currentTimeMillis() - 58_000
        val account = account("claude", "claudeAgent", "Claude Work", "/Users/sam/.claude", "sam@example.com", "Max", window("seven_day", "weekly", "Weekly", 80, 10_080, 3 * 86_400_000L)).replace(Regex("\"checkedAt\":\"[^\"]+"), "\"checkedAt\":\"${Instant.ofEpochMilli(read)}")
        var key = ""
        val page = StrandPage(prepare = { key = dev.mako.vita.protocol.collectLimitAccounts(listOf(LimitSource("mac", "Tower Mac", only(account).config.value!!.limits))).single().key }) { UsageAccountPage(key, null) }
        page.ready()
        page.away { Thread.sleep((read + 61_000 - System.currentTimeMillis()).coerceAtLeast(0)) }
        assertTrue(page.says(since(read, System.currentTimeMillis())))
        page.end()
    }

    @Test
    fun `a finger on the strand asks for a moment, and the page below stays`() {
        val page = StrandPage(prepare = { office() }) { Usage() }
        page.ready()
        val before = page.nodes().first { "Codex" in it.words() }.boundsInRoot.top
        val line = page.chart("over time")
        val steps = line.config[SemanticsProperties.ProgressBarRangeInfo].range.endInclusive
        line.config[SemanticsActions.SetProgress].action!!(0f)
        page.ready()
        assertTrue(page.says("100% left"))
        assertEquals(before, page.nodes().first { "Codex" in it.words() }.boundsInRoot.top, 0.5f)
        page.chart("over time").config[SemanticsActions.SetProgress].action!!(steps * 0.2f)
        page.ready()
        assertTrue(page.says("estimated"))
        page.end()
    }

    /** A finger that comes down on the curve so far across it, and goes again. */
    private fun StrandPage.tap(share: Float) {
        val curve = chart("over time").boundsInRoot
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, curve.left + curve.width * share, curve.center.y, 0).let { root.dispatchTouchEvent(it); it.recycle() }
            turn(1)
        }
        ready()
    }

    @Test
    fun `the curve answers a finger, and a second touch gives the page back`() {
        val page = StrandPage(prepare = { office() }) { Usage() }
        page.ready()
        page.tap(0f)
        assertTrue(page.says("100% left"))
        page.tap(0f)
        assertFalse("a second touch gives the page back to now", page.says("100% left"))
        page.end()
    }

    @Test
    fun `what was read yesterday is not what today is about`() {
        val page = StrandPage(prepare = {
            studioMac(); spent()
            prefs[ChosenSpan] = UsageSpan.Today
            val store = UsageStore.of(this)
            val yesterday = System.currentTimeMillis() - 24 * 3_600_000L
            val hours = UsageAsk.Yesterday.window().slots.map { bucket(it, "claude", "claude-opus-5-6", "/Users/sam/.claude/projects", 5, hour = true) }
            // As it is after a start of the app, which does not know the stretch any more.
            store.set("_answers", store.answers.value + (("mac" to UsageAsk.Today) to MachineUsage(summary("mac", hours, yesterday), readAt = yesterday)))
            store.turn("mac").tryLock()
        }) { Usage() }
        page.ready()
        assertTrue("its turn has not come yet", page.says("Reading usage"))
        assertFalse(page.says("Nothing was used"))
        val mac = page.graph.environments.connections.value!!.single()
        val granted = mac.scopes.value
        mac.set<Set<String>?>("_scopes", null)
        page.ready()
        assertTrue("it has not said yet what may be read", page.says("Reading usage"))
        mac.set("_scopes", granted)
        page.ready()
        val store = UsageStore.of(page.graph)
        store.turn("mac").unlock()
        repeat(20) { if (store.answers.value["mac" to UsageAsk.Today]?.failed != true) page.ready() }
        page.ready()
        assertTrue("nobody answers", page.says("Couldn’t read Tower Mac."))
        assertFalse(page.says("Nothing was used"))
        store.set("_answers", store.answers.value + (("mac" to UsageAsk.Today) to MachineUsage(summary("mac", emptyList()), UsageAsk.Today.window(), readAt = System.currentTimeMillis())))
        page.ready()
        assertTrue("now it is known", page.says("Nothing was used in this time."))
        page.end()
    }

    /** Whoever has this keeps the computer called [id] from being asked. */
    private fun UsageStore.turn(id: String) = javaClass.getDeclaredMethod("lock", String::class.java).apply { isAccessible = true }.invoke(this, "usage:$id") as Mutex

    @Test
    fun `a computer that is gone does not stay in the filter`() {
        val page = StrandPage(prepare = { office() }) { Usage() }
        page.ready()
        val counted = UsageStore.of(page.graph).computers
        val (_, box) = page.graph.environments.connections.value!!
        counted.value = setOf("mac")
        page.ready()
        assertFalse(page.says("Codex"))
        page.graph.environments.set("_connections", listOf(box))
        page.ready()
        assertFalse(page.says("No computer connected"))
        assertTrue("what is left counts", page.says("Codex"))
        assertEquals("and so does one that comes later", null, counted.value)
        val four = page.graph.computers(Triple("a", "One", Link.Online), Triple("b", "Two", Link.Online), Triple("c", "Three", Link.Online), Triple("d", "Four", Link.Online))
        page.ready()
        counted.value = setOf("a", "b")
        page.graph.environments.set("_connections", four.drop(1))
        page.ready()
        assertEquals("what was turned off stays off", setOf("b"), counted.value)
        counted.value = emptySet()
        page.graph.environments.set("_connections", four.drop(2))
        page.ready()
        assertEquals("also when that is everything", emptySet<String>(), counted.value)
        assertTrue(page.says("No computer chosen"))
        page.touch("All computers")
        assertEquals("clearing the filter brings every computer back", null, counted.value)
        counted.value = emptySet()
        page.graph.environments.set("_connections", four.drop(3))
        page.ready()
        assertEquals("but one alone has no switch to turn it on again", null, counted.value)
        page.end()
    }

    @Test
    fun `only the account of the sentence is drawn, and a row says why it is amber`() {
        val page = StrandPage(prepare = { threeAccounts() }) { Usage() }
        page.ready()
        fun row(name: String) = page.nodes().map { it.words() }.first { name in it && "% left" in it }
        assertTrue("the sentence has said it already", "Weekly, resets" in row("Claude · Work"))
        assertTrue(row("Claude · Home"), Regex("Empty .+, resets ").containsMatchIn(row("Claude · Home")))
        assertTrue("it lasts", "Weekly, resets" in row("Codex"))
        fun curve() = page.chart("over time").config
        assertEquals("Claude · Work, Weekly, over time", curve()[SemanticsProperties.ContentDescription].single())
        // Shortly after midnight that is still today.
        assertTrue("and says the same in words", Regex("19% left\\. Empty (tomorrow at|in) .+").matches(curve()[SemanticsProperties.StateDescription]))
        page.end()
    }

    @Test
    fun `with animations off the picture stands at once`() {
        val resolver = org.robolectric.RuntimeEnvironment.getApplication().contentResolver
        android.provider.Settings.Global.putFloat(resolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val now = System.currentTimeMillis()
        val member = dev.mako.vita.protocol.LimitWindow("w", "weekly", "Weekly", 80.0, Instant.ofEpochMilli(now + 72 * 3_600_000L).toString(), 10_080)
        val report = dev.mako.vita.protocol.LimitReport(Instant.ofEpochMilli(now).toString(), listOf(member))
        val story = dev.mako.vita.protocol.LimitStory.of(dev.mako.vita.protocol.collectLimitPools(listOf(dev.mako.vita.protocol.LimitAccount("a", "codex", "a", null, null, null, emptyList(), null, null, report)), now).single().windows.single(), now)!!
        val page = StrandPage { UsageCurve(story, now, false, Asked(), "", "", { "" }) }
        page.turn(3)
        val first = page.picture()
        page.turn(60)
        assertTrue(first.sameAs(page.picture()))
        page.end()
        android.provider.Settings.Global.putFloat(resolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    @Test
    fun `numbers that are read twice while the curve comes do not stop it halfway`() {
        val now = System.currentTimeMillis()
        fun read(used: Double): dev.mako.vita.protocol.LimitStory {
            val window = dev.mako.vita.protocol.LimitWindow("w", "weekly", "Weekly", used, Instant.ofEpochMilli(now + 72 * 3_600_000L).toString(), 10_080)
            val account = dev.mako.vita.protocol.LimitAccount("a", "codex", "a", null, null, null, emptyList(), null, null, dev.mako.vita.protocol.LimitReport(Instant.ofEpochMilli(now).toString(), listOf(window)))
            return dev.mako.vita.protocol.LimitStory.of(dev.mako.vita.protocol.collectLimitPools(listOf(account), now).single().windows.single(), now)!!
        }
        var story by mutableStateOf(read(40.0))
        val page = StrandPage { UsageCurve(story, now, false, Asked(), "", "", { "" }) }
        page.turn(8)
        // The saved numbers give way to new ones, and those come once more.
        story = read(80.0); page.turn(4)
        story = read(80.0); page.turn(200)
        val seen = page.picture(); page.end()
        val calm = StrandPage { UsageCurve(read(80.0), now, false, Asked(), "", "", { "" }) }
        calm.turn(200)
        assertTrue("it arrives", seen.sameAs(calm.picture())); calm.end()
    }

    @Test
    fun `when nothing is used the page rests`() {
        val page = StrandPage(prepare = { office() }) { Usage() }
        page.ready(); page.turn(240)
        assertTrue("no frame is asked for", page.rests)
        page.end()
    }

    @Test
    fun `a finger on the columns asks for one day`() {
        val page = StrandPage(prepare = { office() }) { Usage() }
        page.ready()
        assertTrue(page.says("than the week before") && page.says("Worth $"))
        page.chart("Tokens over time").config[SemanticsActions.SetProgress].action!!(6f)
        page.ready()
        assertTrue(page.says(slotName(java.time.LocalDate.now().toString(), ZoneId.systemDefault(), long = true)))
        assertFalse("the week gives way", page.says("than the week before"))
        page.end()
    }

    @Test
    fun `one card lists models, projects, threads or accounts`() {
        Nowhere.opened.clear()
        val page = StrandPage(prepare = { office() }) { Usage() }
        page.ready()
        assertTrue(page.says("Opus 5.6") && !page.says("Move the checkout"))
        page.press("Threads")
        assertTrue(page.says("Move the checkout"))
        page.touch("Show all 6")
        assertTrue("what no thread accounts for is said as well", page.says("Outside these threads"))
        Nowhere.raised = null
        page.ready()
        page.touch("Move the checkout")
        assertEquals(Route.Thread("mac", "checkout", "Move the checkout to the new payment service"), Nowhere.opened.last())
        page.press("Projects")
        assertTrue(page.says("Shop") && page.says("Field notes"))
        page.press("Accounts")
        page.touch("Claude Home", last = true)
        val opened = Nowhere.opened.last() as Route.Settings
        assertTrue("its own page opens: $opened", "$opened".contains("${SettingsPages.UsageAccount}/"))
        assertTrue("and this one stays about all", page.says("before it resets"))
        page.end()
    }

    @Test
    fun `the last usage cards have a full section gap between their painted edges`() {
        val page = StrandPage(prepare = { office(); prefs[ChosenSpan] = UsageSpan.Today }) { Usage() }
        try {
            page.ready()
            fun row(label: String) = page.nodes().first { label in it.words() && SemanticsActions.OnClick in it.config }.boundsInRoot
            val more = row("More numbers")
            val recap = row("in review")
            val screen = page.picture()
            // Check the painted surfaces, including padding outside the clickable rows. This page runs at mdpi.
            val centre = screen.width / 2
            val gap = (more.bottom.toInt() until recap.top.toInt()).count { y -> screen.getPixel(centre, y) == screen.getPixel(0, y) }
            page.shot("usage-today")
            assertTrue("expected at least 12dp of background between cards, found $gap", gap >= 12)
        } finally {
            page.end()
        }
    }

    @Test
    fun `more numbers has the rest, with the sessions of the period`() {
        val page = StrandPage(prepare = { office() }) { UsageMorePage {} }
        page.ready()
        // Two folders on each of the two computers, with nine sessions each.
        for (words in listOf("36", "Sessions", "Longest turn", "Busiest day", "Saved by the cache", "Read from cache", "Thinking", "Show as a list", "LiteLLM", "Claude, all accounts", "Max")) assertTrue("$words is missing", page.says(words))
        page.end()
    }

    @Test
    fun `a model has its name from the computer, or its id in words`() {
        val names = mapOf("claude-opus-5-6" to "Claude Opus 5.6")
        assertEquals("Claude Opus 5.6", names.model("claude-opus-5-6"))
        assertEquals("Claude Opus 5.6", names.model("claude-opus-5-6-20261101"))
        assertEquals("Claude Mythos 5.2", names.model("claude-mythos-5-2"))
        assertEquals("GPT-6.3-Astra", names.model("gpt-6.3-astra"))
    }

    /** What the page shows of the made-up office, worked out beside the page. */
    @Test
    fun `all is the sum of its accounts, in every period and by every cut`() {
        val page = StrandPage(prepare = { office() }) { }
        page.ready()
        val state = SettingsScope.of(page.graph)
        val store = UsageStore.of(page.graph)
        val machines = page.graph.environments.connections.value!!.map { Machine(it, it.link.value, it.config.value, it.scopes.value, it.shell.value.projects) }
        fun book(ask: UsageAsk) = usageBook(reports(machines, store.answers.value, ask))
        val accounts = usageAccounts(machines.map { LimitSource(it.id, it.label, it.config?.limits) }, book(UsageAsk.Recent))
        assertEquals(listOf("Codex", "Claude Work", "Claude Home"), accounts.map { it.name })
        assertEquals("one account on two computers", 2, accounts[1].folders.size)
        for (span in UsageSpan.entries) for (measure in UsageMeasure.entries) {
            fun scene(at: Int?) = useScene(span, at?.let { accounts[it] }, measure, accounts, book(UsageAsk.Recent), book(UsageAsk.Today), book(UsageAsk.Yesterday), store.turns.value, state.state.value.groups, Instant.now(), ZoneId.systemDefault())
            val all = scene(null)
            val whole = all.totals.spent
            assertTrue(whole.tokens > 0)
            assertEquals("$span", whole.tokens, accounts.indices.sumOf { scene(it).totals.spent.tokens })
            assertEquals("$span", whole.cost, accounts.indices.sumOf { scene(it).totals.spent.cost }, 1e-6)
            assertEquals("the bars are all of it", whole.tokens, all.bars.sumOf { it.tokens })
            assertEquals("the owners are all of it", whole.cost, all.owners.sumOf { it.second.cost }, 1e-6)
            assertEquals("the models are all of it", whole.cost, all.models.sumOf { it.spent.cost }, 1e-6)
            assertEquals("the projects are the threads", all.threads.sumOf { it.spent.tokens }, all.projects.sumOf { it.spent.tokens })
        }
        page.end()
    }
}
