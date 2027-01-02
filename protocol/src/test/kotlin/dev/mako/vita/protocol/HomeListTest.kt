package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Now = 1_800_000_000_000L

class HomeListTest {
    @Test
    fun `small chat menus match a stable sort and omit only the open copy`() {
        val many = List(10_000) { i ->
            row("t${i / 2}", environment = if (i % 2 == 0) "home" else "office") {
                copy(updatedAt = (i * 3L) % 40, lastVisitedAt = if (i % 4 == 0) (i * 7L) % 32 else null)
            }
        }
        val ordered = many.sortedByDescending { it.shell.lastVisitedAt ?: it.shell.updatedAt }
        for (limit in listOf(0, 1, 7, 8)) {
            assertEquals(ordered.take(limit), recentChats(many, limit))
            assertEquals(ordered.drop(1).take(limit), recentChats(many, limit, ordered.first().copy()))
        }
        assertEquals(many[1], recentChats(many.take(2), 8, many[0]).single())
    }

    private val group = ThreadGroup("g", "Release")

    @Test
    fun `closed headings retain their selectable members without stealing live rows`() {
        val threads = listOf(
            row("p") { copy(pinnedAt = 1, group = this@HomeListTest.group) },
            row("m") { copy(group = this@HomeListTest.group) }, row("live"), row("rest"),
            row("old") { copy(settledOverride = "settled", settledAt = 9) },
        )
        val input = HomeListInput(threads, Now, live = setOf("a:live"), closedSections = setOf("label:Active"), toggledGroups = setOf("g"), unloadedSettled = 20)
        val list = homeList(input)
        assertTrue(list.entries.none { it is HomeEntry.Row })
        assertEquals(setOf("a:p", "a:m"), list.members.getValue("label:Pinned").toSet())
        assertEquals(setOf("a:p", "a:m"), list.members.getValue("group:Pinned:g").toSet())
        assertEquals(listOf("a:old"), list.members["shelf:Settled"])
        assertEquals(listOf("a:rest"), list.members["label:Active"])
    }

    @Test
    fun `a key always fits between two others`() {
        assertEquals("n", OrderKeys.between(null, null))
        var low: String? = null
        var high: String? = "b"
        repeat(200) { step ->
            val key = OrderKeys.between(low, high)!!
            assertTrue((low == null || low!! < key) && (high == null || key < high!!) && !key.endsWith("a"))
            if (step % 2 == 0) high = key else low = key
        }
        assertNull(OrderKeys.between("c", "b"))
        assertNull(OrderKeys.between("ba", null))
    }

    @Test
    fun `spread keys are ordered and usable`() {
        val keys = OrderKeys.spread(500)
        assertEquals(keys.sorted(), keys)
        assertEquals(500, keys.toSet().size)
        assertTrue(keys.none { it.endsWith("a") })
    }

    @Test
    fun `threads nobody arranged list newest first above arranged ones`() {
        val sorted = sortActive(listOf(row("arranged") { copy(activeOrderKey = "b") }, row("old", 10), row("new", 20)))
        assertEquals(listOf("new", "old", "arranged"), sorted.map { it.id })
    }

    @Test
    fun `one move writes one key`() {
        val rows = listOf(row("1", 30), row("2", 20), row("3", 10))
        val writes = MovePlanner(rows, rows, pinned = false, now = Now) { true }.plan("a:3", Move.Up)!!
        assertEquals(listOf("a:3"), writes.map { it.key })
        val moved = rows.map { if (it.id == "3") it.copy(shell = it.shell.copy(activeOrderKey = writes[0].orderKey)) else it }
        assertEquals(listOf("1", "3", "2"), sortActive(moved).map { it.id })
    }

    @Test
    fun `a step passes a whole group and never splits it`() {
        val rows = listOf(row("1", 50), row("g1", 30) { copy(group = this@HomeListTest.group) }, row("g2", 40) { copy(group = this@HomeListTest.group) }, row("4", 10))
        val ordered = groupsTogether(sortActive(rows))
        assertEquals(listOf("1", "g1", "g2", "4"), ordered.map { it.id })
        val writes = MovePlanner(ordered, rows, pinned = false, now = Now) { true }.plan("a:4", Move.Up)!!
        val moved = rows.map { thread -> writes.find { it.key == thread.key }?.let { thread.copy(shell = thread.shell.copy(activeOrderKey = it.orderKey)) } ?: thread }
        assertEquals(listOf("1", "4", "g1", "g2"), groupsTogether(sortActive(moved)).map { it.id })
    }

    @Test
    fun `a place given by hand holds until the thread has worked again`() {
        val hour = 3_600_000L
        fun done(id: String, ago: Long) = row(id, created = 1) { copy(latestRunRequestedAt = Now - ago * hour, latestRunCompletedAt = Now - ago * hour, status = "completed", latestRunId = "r") }
        val inbox = InboxReturns()
        val rows = listOf(done("1", 1), done("2", 2), done("3", 3), done("4", 100))
        fun order(rows: List<HomeThread>, now: Long) = inbox.observe(rows, now).let { view -> sortActive(rows, view).map { it.id } }
        assertEquals(listOf("1", "2", "3", "4"), order(rows, Now))
        fun put(rows: List<HomeThread>, key: String, move: Move, now: Long): List<HomeThread> {
            val view = inbox.observe(rows, now)
            val writes = MovePlanner(sortActive(rows, view), rows, pinned = false, now = now, order = view) { true }.plan(key, move)!!
            assertEquals("one move writes one key", listOf(key), writes.map { it.key })
            return rows.map { if (it.key == key) it.copy(shell = it.shell.copy(activeOrderKey = writes[0].orderKey, activeOrderAt = now)) else it }
        }
        val between = put(rows, "a:4", Move.Beside("a:1", after = true), Now)
        assertEquals(listOf("1", "4", "2", "3"), order(between, Now + 1))
        val top = put(between, "a:3", Move.Beside(null, after = false), Now + 2)
        assertEquals(listOf("3", "1", "4", "2"), order(top, Now + 3))
        val again = top.map { if (it.id == "2") it.copy(shell = it.shell.copy(latestRunRequestedAt = Now + hour, latestRunCompletedAt = Now + hour)) else it }
        assertEquals("what has worked since then comes to the top, and the others keep their order", listOf("2", "3", "1", "4"), order(again, Now + hour + 1))
        val moved = again.map { if (it.id == "4") it.copy(shell = it.shell.copy(latestRunRequestedAt = Now + 2 * hour, latestRunCompletedAt = Now + 2 * hour)) else it }
        assertEquals("the place it had been given is over", listOf("4", "2", "3", "1"), order(moved, Now + 2 * hour + 1))
    }

    @Test
    fun `below the groups the first place is the first`() {
        val rows = listOf(row("g1", 30) { copy(group = this@HomeListTest.group) }, row("g2", 40) { copy(group = this@HomeListTest.group) }, row("1", 90), row("2", 80))
        fun planner() = MovePlanner(groupsTogether(sortActive(rows), groupsFirst = true), rows, pinned = false, now = Now) { true }
        val writes = planner().plan("a:2", Move.Beside("a:g2", after = true))!!
        assertEquals("nobody else is written", listOf("a:2"), writes.map { it.key })
        val moved = rows.map { if (it.id == "2") it.copy(shell = it.shell.copy(activeOrderKey = writes[0].orderKey)) else it }
        assertEquals(listOf("g1", "g2", "2", "1"), groupsTogether(sortActive(moved), groupsFirst = true).map { it.id })
        assertFalse("there is nothing above it but groups", planner().can("a:1", Move.Up))
    }

    @Test
    fun `an unpinned member follows its pinned group but has no pin order to move or overwrite`() {
        val pinned = row("pin") { copy(pinnedAt = 1, pinOrderKey = "g", group = this@HomeListTest.group) }
        val follows = row("follows") { copy(group = this@HomeListTest.group) }
        val next = row("next") { copy(pinnedAt = 2, pinOrderKey = "r") }
        val rows = listOf(pinned, follows, next)
        val planner = MovePlanner(rows, rows, pinned = true, now = Now) { true }
        assertFalse(planner.can(follows.key, Move.Beside(next.key, after = true)))
        assertFalse(planner.can(follows.key, Move.Up))
        assertFalse(planner.can(follows.key, Move.Down))
        val up = planner.plan(next.key, Move.Up)!!.single()
        assertEquals(next.key, up.key)
        assertTrue(up.orderKey < "g")
        val down = planner.plan(pinned.key, Move.Down)!!.single()
        assertTrue(down.key == next.key && down.orderKey < "g" || down.key == pinned.key && down.orderKey > "r")
    }

    @Test
    fun `a drag into a section acquires a place, even when its neighbours did not have keys`() {
        val first = row("first") { copy(pinnedAt = 1) }
        val last = row("last") { copy(pinnedAt = 2) }
        val arriving = row("new")
        val all = listOf(first, last, arriving)
        val pins = MovePlanner(listOf(first, last), all, pinned = true, now = Now) { true }
        assertFalse(pins.can(arriving.key, Move.Down))
        val writes = pins.plan(arriving.key, Move.Beside(first.key, after = true))!!
        assertEquals(listOf(first.key, arriving.key, last.key), writes.sortedBy { it.orderKey }.map { it.key })
        val active = MovePlanner(listOf(arriving), all, pinned = false, now = Now) { true }
        assertTrue(active.can(first.key, Move.Beside(arriving.key, after = false)))
        assertFalse(active.can("a:gone", Move.Beside(arriving.key, after = false)))
    }

    @Test
    fun `a draft follows the latest group name and preserves its icon after a restart`() {
        val draft = TaskPlace("a", "p", group = group)
        val read = WireJson.decodeFromString(TaskPlace.serializer(), WireJson.encodeToString(TaskPlace.serializer(), draft))
        assertEquals(draft, read)
        val renamed = group.copy(name = "Ship", icon = ProjectIcon("emoji", emoji = "🚢"))
        val member = row("other") { copy(group = renamed) }
        val current = checkNotNull(read.group)
        assertEquals(renamed, current.current(listOf(row("1").shell, member.shell)))
        assertEquals(group, current.current(emptyList()))
    }

    @Test
    fun `a move is refused when it needs a machine that cannot be written`() {
        val rows = listOf(row("1") { copy(pinnedAt = 1) }, row("2", environment = "b") { copy(pinnedAt = 1) })
        val planner = MovePlanner(rows, rows, pinned = true, now = Now) { it.environmentId == "b" }
        assertNull(planner.plan("a:1", Move.Down))
        // No pin has a key yet, so both would have to be written.
        assertNull(planner.plan("b:2", Move.Up))
    }

    @Test
    fun `new pins go on top in the order they were chosen`() {
        val keys = OrderKeys.topOfPinned(listOf("m", null), 3).map { it!! }
        assertEquals(keys.sorted(), keys)
        assertTrue(keys.last() < "m")
    }

    private fun layout(threads: List<HomeThread>, open: Set<ThreadSection> = emptySet(), toggled: Set<String> = emptySet(), limit: Int = SettledFirstCount) =
        homeList(HomeListInput(threads, Now, openShelves = open, toggledGroups = toggled, settledLimit = limit)).entries

    private fun List<HomeEntry>.brief() = map {
        when (it) {
            is HomeEntry.Label -> "[${it.section}]"
            is HomeEntry.Day -> "[${it.day}]"
            is HomeEntry.Shelf -> "[${it.section} ${it.count}]"
            is HomeEntry.Heading -> "<${it.heading.group.name} ${it.heading.members.size}${if (it.heading.partial) "+" else ""}>"
            is HomeEntry.Row -> it.thread.id
            is HomeEntry.MoreSettled -> "+${it.hidden}"
            is HomeEntry.Folder -> "/${it.scope.title} ${it.hidden}"
            is HomeEntry.FolderMore -> "more ${it.hidden}"
        }
    }

    @Test
    fun `sections come in order and closed shelves show a count`() {
        val threads = listOf(
            row("ready"), row("pin") { copy(pinnedAt = 1) }, row("busy") { copy(status = "running", latestRunId = "r") },
            row("sleep") { copy(snoozedUntil = Now + 5, settledOverride = "settled", pinnedAt = 1) }, row("done") { copy(settledOverride = "settled", settledAt = 9) },
        )
        assertEquals(listOf("[Pinned]", "pin", "[Active]", "busy", "ready", "[Snoozed 1]", "[Settled 1]"), layout(threads).brief())
    }

    @Test
    fun `the newest threads are parted by day, and what stands on the board is not listed again`() {
        val zone = java.time.ZoneId.of("Europe/Berlin")
        val now = java.time.ZonedDateTime.of(2026, 3, 10, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        val hour = 3_600_000L
        fun at(id: String, ago: Long, grouped: Boolean = false) = row(id, created = now - ago * hour) { copy(updatedAt = now - ago * hour, latestUserMessageAt = now - ago * hour, group = this@HomeListTest.group.takeIf { grouped }) }
        val threads = listOf(at("morning", 1), at("evening", 12), at("week", 24 * 7), at("works", 2), at("old", 24 * 9, grouped = true), at("new", 13, grouped = true))
        val list = homeList(HomeListInput(threads, now, live = setOf("a:works"), inbox = InboxReturns().observe(threads, now), zone = zone))
        assertEquals(listOf("[Today]", "morning", "[Yesterday]", "<Release 2>", "old", "new", "evening", "[Earlier]", "week"), list.entries.brief())
        assertTrue("to put in order there are all of them", list.sections.getValue(ThreadSection.Active).any { it.id == "works" })
    }

    @Test
    fun `a thread put among others stands under their day`() {
        val zone = java.time.ZoneId.of("Europe/Berlin")
        val now = java.time.ZonedDateTime.of(2026, 3, 10, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        fun at(id: String, ago: Long, key: String? = null) = row(id, created = now - ago * 3_600_000L) { copy(updatedAt = createdAt, latestUserMessageAt = createdAt, activeOrderKey = key, activeOrderAt = now.takeIf { key != null }) }
        fun before(id: String, all: List<HomeThread>) = MovePlanner(sortActive(all, InboxReturns().observe(all, now)), all, pinned = false, now = now, order = InboxReturns().observe(all, now)) { true }.plan("a:week", Move.Beside("a:$id", after = false))!!.single().orderKey
        val rows = listOf(at("morning", 1), at("noon", 2), at("evening", 12), at("week", 24 * 7), at("older", 24 * 8))
        fun list(rows: List<HomeThread>) = homeList(HomeListInput(rows, now, inbox = InboxReturns().observe(rows, now), zone = zone)).entries.brief()
        assertEquals(listOf("[Today]", "morning", "noon", "[Yesterday]", "evening", "[Earlier]", "week", "older"), list(rows))
        assertEquals(listOf("[Today]", "week", "morning", "noon", "[Yesterday]", "evening", "[Earlier]", "older"), list(rows.map { if (it.id == "week") at("week", 24 * 7, before("morning", rows)) else it }))
        assertEquals(listOf("[Today]", "morning", "week", "noon", "[Yesterday]", "evening", "[Earlier]", "older"), list(rows.map { if (it.id == "week") at("week", 24 * 7, before("noon", rows)) else it }))
    }

    @Test
    fun `a pinned member brings its group along`() {
        val threads = listOf(row("p") { copy(pinnedAt = 1, group = this@HomeListTest.group) }, row("m") { copy(group = this@HomeListTest.group) }, row("x"))
        assertEquals(listOf("[Pinned]", "<Release 2>", "m", "p", "[Active]", "x"), layout(threads).brief())
        assertEquals(listOf("[Pinned]", "<Release 2>", "[Active]", "x"), layout(threads, toggled = setOf("g")).brief())
    }

    @Test
    fun `a heading counts every member once even inside a closed group`() {
        val threads = listOf(
            row("ask") { copy(pendingRuntimeRequest = PendingRequest("q", "command", 1), group = this@HomeListTest.group) },
            row("child").copy(child = ChildRequest.Input),
            row("failed") { copy(status = "failed", latestRunId = "r") },
            row("new") { copy(status = "completed", latestRunId = "r", latestRunCompletedAt = 50, lastVisitedAt = 2) },
            row("live"),
        )
        val list = homeList(HomeListInput(threads, Now, live = setOf("a:live"), closedSections = setOf("label:Active"), toggledGroups = setOf("g")))
        val head = list.entries.single() as HomeEntry.Label
        assertFalse(head.open)
        assertEquals(SectionCount(4, waiting = 2, failed = 1, unread = 1), head.count)
        assertEquals("arranging keeps them all", 5, list.sections.getValue(ThreadSection.Active).size)
    }

    @Test
    fun `days and pins stay closed as threads arrive except for the one opened elsewhere`() {
        val pins = listOf(row("p") { copy(pinnedAt = 1) }, row("q") { copy(pinnedAt = 2) })
        fun list(extra: List<HomeThread>, open: String? = null) = homeList(HomeListInput(
            pins + row("first", Now) + row("old", 1) + extra, Now, zone = java.time.ZoneOffset.UTC,
            closedSections = setOf("label:Pinned", "day:Today"), openThread = open,
        )).entries
        val closed = listOf("[Pinned]", "[Today]", "[Earlier]", "old")
        assertEquals(closed, list(emptyList()).brief())
        assertEquals(closed, list(listOf(row("another", Now))).brief())
        assertEquals(listOf("[Pinned]", "p", "[Today]", "[Earlier]", "old"), list(emptyList(), "a:p").brief())
        assertEquals(listOf("[Pinned]", "[Today]", "first", "[Earlier]", "old"), list(emptyList(), "a:first").brief())
    }

    @Test
    fun `the count reaches beyond the preview and the settled page`() {
        val scope = projectScopes(listOf(ProjectMember("a", ProjectShell("p", "Shop", workspaceRoot = "/shop", createdAt = 1))), ProjectGroupMode.Repository).single()
        val rows = (1..15).map { n -> row("t$n", 100L - n) { if (n == 15) copy(status = "failed", latestRunId = "r") else this } }
        val folder = homeList(HomeListInput(rows, Now, folders = listOf(scope), closedFolders = setOf(scope.key), openThread = "a:t15")).entries
        assertEquals(SectionCount(15, failed = 1), (folder.first() as HomeEntry.Folder).count)
        assertEquals("t15", (folder.last() as HomeEntry.Row).thread.id)
        val settled = rows.map { it.copy(shell = it.shell.copy(settledOverride = "settled", settledAt = it.shell.createdAt)) }
        val shelf = homeList(HomeListInput(settled, Now, unloadedSettled = 5, openThread = "a:t15")).entries
        assertEquals(SectionCount(20, failed = 1), (shelf.first() as HomeEntry.Shelf).news)
        assertEquals("t15", (shelf.last() as HomeEntry.Row).thread.id)
    }

    @Test
    fun `settled shows a page and gathers its groups`() {
        val threads = (1..12).map { n -> row("s%02d".format(n)) { copy(settledOverride = "settled", settledAt = 100L - n, group = if (n == 1 || n == 12) this@HomeListTest.group else null) } }
        val brief = layout(threads, open = setOf(ThreadSection.Settled), toggled = setOf("settled:g")).brief()
        assertEquals(listOf("[Settled 12]", "<Release 1+>", "s01", "s02"), brief.take(4))
        assertEquals("+2", brief.last())
    }

    @Test
    fun `a low count on one computer cannot hide remaining threads on another`() {
        val cut = OlderSettled("1970-01-01T00:00:00.050Z", emptyMap())
        val loaded = row("old") { copy(settledOverride = "settled", settledAt = 10) }
        val cuts = mapOf("a" to cut, "b" to cut.copy(counts = mapOf("p" to 3)))
        assertEquals(3, unloadedSettled(cuts, listOf(loaded)) { _, _ -> true })
    }

    @Test
    fun `the settled shelf stops where a machine may still send more`() {
        val cut = SettledCursor("1970-01-01T00:00:00.050Z")
        val pages = mapOf("a" to OlderPages(frontier = cut), "b" to OlderPages(frontier = SettledCursor("1970-01-01T00:00:00.020Z", "x")), "c" to OlderPages(frontier = null))
        assertEquals(cut, settledFrontier(pages.values))
        assertEquals(listOf("a"), machinesToPage(pages, listed = 3, wanted = 10))
        assertEquals(emptyList<String>(), machinesToPage(pages, listed = 10, wanted = 10))
        assertFalse(shell("t") { copy(settledAt = 49) }.isAbove(cut))
        assertTrue(shell("t") { copy(settledAt = 50) }.isAbove(cut))
    }

    @Test
    fun `a folder previews six threads and signals what it hides`() {
        val project = ProjectShell("p", "Shop", workspaceRoot = "/shop", createdAt = 1)
        val scope = projectScopes(listOf(ProjectMember("a", project)), ProjectGroupMode.Repository).single()
        val threads = (1..8).map { n -> row("t$n", created = 100L - n) { if (n == 8) copy(pendingRuntimeRequest = PendingRequest("q", "command", 1)) else this } }
        val entries = homeList(HomeListInput(threads, Now, folders = listOf(scope))).entries
        assertEquals(HiddenSignal.NeedsYou, (entries[0] as HomeEntry.Folder).signal)
        assertEquals(listOf("/Shop 2", "t1", "t2", "t3", "t4", "t5", "t6", "more 2"), entries.brief())
    }

    @Test
    fun `scratch projects of all machines are one scope`() {
        fun scratch(id: String) = ProjectShell(id, "Scratch", workspaceRoot = "/$id", createdAt = 1, isScratch = true)
        val scopes = projectScopes(listOf(ProjectMember("a", scratch("1")), ProjectMember("b", scratch("2"))), ProjectGroupMode.Repository)
        assertEquals(listOf("No project"), scopes.map { it.title })
        assertEquals(setOf("a:1", "b:2"), scopes[0].projectKeys)
    }

    @Test
    fun `a thread that stops working stays for two seconds and returns to the top`() {
        val inbox = InboxReturns()
        fun busy(state: String, completed: Long? = null) = row("t", created = 5) { copy(status = state, latestRunId = "r", latestRunCompletedAt = completed) }
        val other = row("o", created = Now - 1_000)
        assertTrue(inbox.observe(listOf(busy("running"), other), Now).isWorking(busy("running")))
        val ended = busy("completed", Now)
        val grace = inbox.observe(listOf(ended, other), Now + 10)
        assertTrue(grace.isWorking(ended))
        assertEquals(Now + 2_010, grace.nextAt)
        val after = inbox.observe(listOf(ended, other), Now + 2_010)
        assertFalse(after.isWorking(ended))
        assertEquals(listOf("t", "o"), sortActive(listOf(other, ended), after).map { it.id })
    }

    private val names = SearchNames({ "Demo shop" }, { null })
    private fun search(query: String, vararg titles: String) =
        searchThreads(titles.mapIndexed { index, title -> row("id-$index") { copy(title = title, branch = "t3/checkout-fix") } }, query, names, Now).map { it.shell.title }

    @Test
    fun `search ranks whole names, then word starts, then the rest`() {
        assertEquals(listOf("Login", "Login page", "Loginname form"), search("login", "Loginname form", "Login page", "Login", "Payments"))
        assertEquals(listOf("GitHub sync"), search("githbu", "GitHub sync", "Other"))
        assertEquals(listOf("Go mod tidy"), search("gomod", "Go mod tidy", "Other"))
        assertEquals(emptyList<String>(), search("del", "The model"))
        assertEquals(listOf("Café menu"), search("cafe", "Café menu", "Other"))
        assertEquals(listOf("Fix the sidebar"), search("\"the sidebar\"", "Fix the sidebar", "sidebar for the win"))
    }

    @Test
    fun `search finds a thread by its pull request`() {
        val pull = PullRequestLink(repository = "acme/shop", number = 42, url = "https://github.com/acme/shop/pull/42")
        val threads = listOf(row("a") { copy(title = "42 bottles") }, row("b") { copy(title = "Checkout", pullRequests = listOf(pull)) })
        fun first(query: String) = searchThreads(threads, query, names, Now).firstOrNull()?.id
        assertEquals("b", first("#42"))
        assertEquals("b", first("https://github.com/acme/shop/pull/42/files"))
        assertEquals("b", first("acme/shop#42"))
    }

    @Test
    fun `exact phrases keep word boundaries, whitespace and source offsets across rows`() {
        val phrase = SearchTerms(foldQuery("\"new task\""))
        assertNull(phrase.range(SearchField.of("renew task")))
        assertNull(phrase.range(SearchField.of("New tasklist")))
        assertEquals(5..14, phrase.range(SearchField.of("Open New\t  Task here")))
        assertEquals(listOf(0..7), markedRanges("\"new task\"", "New Task, new task"))
        val fields = listOf(WeightedField("", 1.0), WeightedField("A new task", 0.5))
        assertEquals(0.5, matchFields(phrase, fields, false)!!.quality, 0.0)
        assertFalse(matchFields(phrase, fields, true)!!.inFirst)
        assertNull(matchFields("\"\"", fields, false))
    }

    @Test
    fun `search retains recent fields within both limits and lets go under memory pressure`() {
        val cache = SearchFieldCache(entries = 3, characters = 9)
        val a = cache["aa"]
        val b = cache["bb"]
        val c = cache["ccc"]
        assertTrue(cache["aa"] === a)
        val large = cache["1234567890"]
        assertFalse(cache["1234567890"] === large)
        assertTrue(cache["aa"] === a)
        cache["ffff"]
        assertTrue(cache["aa"] === a)
        assertTrue(cache["ccc"] === c)
        assertFalse(cache["bb"] === b)
        cache.clear()
        assertFalse(cache["aa"] === a)
        val short = SearchFieldCache(entries = 1, characters = 100)
        val first = short["a"]
        short["b"]
        assertFalse(short["a"] === first)
    }

    @Test
    fun `results on screen keep their place`() {
        assertEquals(listOf("b", "a", "c"), keepPlaces(listOf("b", "gone", "a"), listOf("a", "c", "b")))
        assertEquals(listOf("x", "a"), rememberSearch(listOf("a", "x"), " x "))
        assertEquals(listOf(0 until 3, 8 until 11), markedRanges("fix", "Fix the fix"))
    }

    @Test
    fun `the project for threads without one is known by its folder`() {
        val shop = ProjectShell("s", "Shop", workspaceRoot = "/code/shop", createdAt = 1)
        val none = ProjectShell("n", "No project", workspaceRoot = "/home/scratch/", createdAt = 1)
        val shell = Shell(projects = mapOf("s" to shop, "n" to none))
        val marked = shell.markScratch("/home/scratch")
        assertEquals(listOf(false, true), listOf(marked.projects.getValue("s").isScratch, marked.projects.getValue("n").isScratch))
        assertTrue(marked.markScratch("/home/scratch") === marked)
        assertTrue(shell.markScratch(null) === shell)
    }
}
