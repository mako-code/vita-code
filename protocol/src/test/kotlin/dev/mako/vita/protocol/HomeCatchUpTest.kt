package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val Now = 1_800_000_000_000L

class HomeCatchUpTest {
    /** Threads by their id, each with its title and its project. */
    private fun found(query: String, vararg threads: Triple<String, String, String>, computer: String? = null): List<FoundThread> {
        val projects = threads.associate { (id, _, project) -> id to project }
        return findThreads(threads.map { (id, title) -> row(id) { copy(title = title) } }, query, SearchNames({ projects[it.id] }, { computer }), Now)
    }

    private fun message(id: String, quality: Double = 1.0) = MessageMatch("a", id, "words", null, false, quality, 1, "")
    private fun FoundThread.id() = thread.id

    @Test
    fun `a thread is found by name only when nothing in it says so`() {
        val all = found("redis", Triple("t1", "Add caching", "redis"), Triple("t2", "Upgrade redis", "ops"), Triple("t3", "Redis alerts", "redis"))
        assertEquals(mapOf("t1" to true, "t2" to false, "t3" to false), all.associate { it.id() to it.byName })
        assertEquals("the ones that say it come first", "t1", all.last().id())
        // One word from the project and one from the title is about the thread.
        assertEquals(listOf(false), found("redis caching", Triple("t1", "Add caching", "redis")).map { it.byName })
        assertEquals(listOf(true), found("studio redis", Triple("t1", "Add caching", "redis"), computer = "Studio").map { it.byName })
        assertEquals(listOf(true), found("\"redis\"", Triple("t1", "Add caching", "redis")).map { it.byName })
    }

    @Test
    fun `the best message stands above threads that only a project's name found`() {
        val byName = found("redis", Triple("t1", "Add caching", "redis"))
        fun lead(vararg ranked: MessageMatch, open: String? = null, settled: Boolean = false, held: String? = null, found: List<FoundThread> = byName) = leadingMessage(found, ranked.toList(), open, settled, held)
        assertEquals("a:t2", lead(message("t2"), message("t3")))
        assertEquals("a part of a word is not enough", "a:t3", lead(message("t2", 0.5), message("t3")))
        assertEquals("the open thread is before the eyes already", "a:t3", lead(message("t2"), message("t3"), open = "a:t2"))
        assertNull("one that is listed stays where it is", lead(message("t1")))
        assertNull("nothing to stand above", lead(message("t2"), found = found("redis", Triple("t1", "Upgrade redis", "ops"))))
        // Read already: the one that is there stays, and none comes in above the rows.
        assertEquals("a:t3", lead(message("t2"), message("t3"), settled = true, held = "a:t3"))
        assertNull(lead(message("t2"), settled = true))
    }

    @Test
    fun `an issue is told apart by its repository only when there are several`() {
        fun issue(scope: String, key: String) = IssueLink("github", scope = scope, key = key, projectId = "p")
        val shop = issue("acme/shop", "#12")
        assertEquals("#12", shop.keyAmong(listOf(shop, issue("acme/shop", "#14"))))
        assertEquals("acme/shop #12", shop.keyAmong(listOf(shop, issue("acme/web", "#12"))))
        val team = issue("ABC", "ABC-7")
        assertEquals("ABC-7", team.keyAmong(listOf(shop, team)))
    }
}
