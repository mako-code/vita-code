package dev.mako.vita.protocol

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rows, groups and folds may not depend on the language their words are in. */
class FeedLanguageTest {
    private val english = object : ThreadWords {}

    /** Every sentence in brackets, so that none of them reads like English anymore. */
    private val foreign = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ThreadWords::class.java)) { _, method, args ->
        val said = try {
            method.invoke(english, *(args ?: emptyArray()))
        } catch (error: InvocationTargetException) {
            throw error.targetException
        }
        if (said is String) "⟦${said.reversed()}⟧" else said
    } as ThreadWords

    /** The words belong to the whole process, so whatever was set before is put back, also when [read] fails. */
    private fun <T> speaking(words: ThreadWords, read: () -> T): T {
        val before = ThreadWords.current
        ThreadWords.current = words
        return try {
            read()
        } finally {
            ThreadWords.current = before
        }
    }

    private fun shape(entry: FeedEntry): String = when (entry) {
        is FeedEntry.Toggle -> "toggle ${entry.id} ${entry.kind} ${entry.failed} ${entry.live} ${entry.shimmer}"
        is FeedEntry.Fold -> "fold ${entry.id} ${entry.expanded} ${entry.deferred}"
        is FeedEntry.Group -> "group ${entry.id} " + entry.activities.joinToString { "${it.id} ${it.status} ${it.lifecycle} ${it.canExpand} ${it.fetchesDetail} ${toolGroupAction(it.entry)}" }
        else -> "${entry.javaClass.simpleName} ${entry.id}"
    }

    @Test
    fun `the same threads give the same rows in any language`() {
        val lines = GZIPInputStream(javaClass.getResourceAsStream("/feed-cases.ndjson.gz")!!).bufferedReader().readLines()
        var differing = 0
        for (line in lines) {
            val case = WireJson.parseToJsonElement(line) as JsonObject
            val state = threadStateOf(JsonObject(mapOf("snapshotSequence" to WireJson.parseToJsonElement("5"), "projection" to case["projection"]!!)))
            fun rows(words: ThreadWords): Pair<List<String>, List<String>> = speaking(words) {
                val feed = buildThreadFeed(state)
                val display = FeedDisplay(
                    ToolCallVisibility.from(case["visibility"].str()), case["open"].arr()!!.map { it.str()!! }.toSet(), case["groups"].arr()!!.map { it.str()!! }.toSet(),
                    hasAgents = case["agents"].bool()!!, environmentId = "env",
                )
                val shown = presentThreadFeed(feed, state.feedRun(), state.workingSince(), false, display)
                shown.map(::shape) to shown.mapNotNull { (it as? FeedEntry.Fold)?.label ?: (it as? FeedEntry.Toggle)?.summary }
            }
            val (own, words) = rows(english)
            val (other, otherWords) = rows(foreign)
            assertEquals(own, other)
            if (words != otherWords) differing++
        }
        assertTrue(lines.size > 300 && differing > 200)
    }
}
