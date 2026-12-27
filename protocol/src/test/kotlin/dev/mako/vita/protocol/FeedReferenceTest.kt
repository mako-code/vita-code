package dev.mako.vita.protocol

import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Conversations made at random, with the rows the official client shows for each. */
class FeedReferenceTest {
    private fun norm(rows: List<FeedEntry>) = rows.map { r ->
        when (r) {
            is FeedEntry.Message -> listOf("msg", r.id, r.role)
            is FeedEntry.Group -> listOf("group", r.id, r.continues, r.agentToggle?.let { "${it.count},${it.expanded},${it.summary}" } ?: "") + r.activities.map { a ->
                listOf(a.id, a.status?.name?.lowercase() ?: "none", a.lifecycle, a.live, a.grouped, a.standIn?.label ?: "", rowLabel(a), a.canExpand, a.prominent).joinToString("~")
            }
            is FeedEntry.Toggle -> listOf("toggle", r.id, r.groupId, r.count, r.expanded, r.summary, r.failed, r.live, r.shimmer, r.thought ?: "", r.continues, r.endOrdinal)
            is FeedEntry.Fold -> listOf("fold", r.id, r.label, r.expanded, r.workingSince ?: "", r.agents?.let { "${it.active}/${it.total}" } ?: "", r.agentsOnly, r.deferred.joinToString(","), if (r.agentsOnly) "" else r.endOrdinal ?: "")
            is FeedEntry.Thinking -> listOf("thinking", r.label ?: "", r.waitsOnAgents, r.starting ?: "", r.continues)
            is FeedEntry.Images -> listOf("images", r.id, r.images.joinToString(",") { "${it.path}:${it.pending}" })
            is FeedEntry.Html -> listOf("html-render", r.id)
            is FeedEntry.Widget -> listOf("home-widget", r.id)
            is FeedEntry.Sent -> listOf("sent-message", r.id)
            is FeedEntry.App -> listOf("mcp-app", r.id)
            is FeedEntry.Turn -> error("Nothing was folded")
        }.joinToString("|")
    }

    @Test
    fun `shows the same rows as the official client`() {
        val cache = FeedCache()
        val lines = GZIPInputStream(javaClass.getResourceAsStream("/feed-cases.ndjson.gz")!!).bufferedReader().readLines()
        assertTrue(lines.size > 100)
        for (line in lines) {
            val case = Json.parseToJsonElement(line).obj()!!
            val state = threadStateOf(buildJsonObject { put("snapshotSequence", 1); put("projection", case["projection"]!!) })
            val display = FeedDisplay(
                ToolCallVisibility.from(case["visibility"].str()), case["open"].arr()!!.map { it.str()!! }.toSet(), names(buildThreadFeed(state), case["groups"].arr()!!.map { it.str()!! }),
                hasAgents = case["agents"].bool()!!, environmentId = "env",
            )
            // Keep the official rows and states, with the exact differences in wording listed below.
            val expected = case["expected"].arr()!!.map { row -> OurWords.fold(row.str()!!) { text, (theirs, ours) -> text.replace(theirs, ours) } }
            val actual = norm(presentThreadFeed(buildThreadFeed(state, cache), state.feedRun(), state.workingSince(), false, display, cache))
            // What a group is called is ours: by its first step, also when a setting hides that one, so that it stays open.
            fun shown(rows: List<String>) = rows.joinToString("\n").replace(GroupName, "work-group")
            assertEquals("case ${case["i"]} ${case["visibility"]}", shown(expected), shown(actual))
        }
    }

    /** What the groups that the official client opened by [theirs] are called here. */
    private fun names(feed: List<FeedEntry>, theirs: List<String>): Set<String> =
        theirs.toSet() + feed.filterIsInstance<FeedEntry.Group>().filter { group -> group.activities.any { "work-group:${it.id}" in theirs } }.map { "work-group:${it.id}" }

    private companion object {
        val GroupName = Regex("work-group:[^|\n]*?item-[0-9]+")
        val OurWords = listOf(
            // A lone command uses the same short text as its own row. The original input stays in the detail.
            "~/bin/zsh -lc 'ls -la'~ls -la~" to "~ls -la~ls -la~",
            // A row says what runs, without the setup before it.
            "cd app && npm test -- --watch" to "npm test -- --watch",
            // It draws a finished thought as Markdown, where we say what the thought is about, as while it went on.
            "**Looking at the code** I should check the parser." to "Looking at the code",
            "~t2~" to "~Thread created~", "~Context compacted~" to "~Summarized~", "~Context compacted " to "~Summarized, ", "~Compacting context~" to "~Summarizing~",
            "~Context compaction failed~" to "~The summary failed~", "~Context compaction stopped~" to "~The summary was stopped~",
        )
    }
}
