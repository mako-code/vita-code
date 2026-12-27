package dev.mako.vita.protocol

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The chats in tools/gaps, by which a change of the prompts is judged. With VITA_GAPS set to a folder it writes there
 * what a model is asked for each of them, once with the rules as they were and once as they are, and reads the answers
 * that tools/gaps/ask.py puts beside them. Without it that part is skipped, and only the set and the rules are checked.
 */
class GapSetTest {
    @Serializable
    private data class Chat(
        val id: String, val kind: String, val language: String, val title: String = "", val chat: List<List<String>> = emptyList(), val raw: String = "",
        val min: Int, val max: Int, val answers: List<String> = emptyList(), val why: String = "",
    ) {
        val words: String get() = chat.joinToString("\n") { it[1] } + "\n" + raw
    }

    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "tools/gaps").isDirectory }
    private val set = (WireJson.parseToJsonElement(File(root, "tools/gaps/chats.json").readText()).obj()!!["chats"] as JsonArray).map { WireJson.decodeFromJsonElement(Chat.serializer(), it) }

    private fun prompt(chat: Chat): WritingPrompt = when (chat.kind) {
        "draft" -> WritingPrompts.nextMessage(chat.title, "Shop", Transcripts.build(chat.chat.map { it[0] to it[1] }))
        "polish" -> WritingPrompts.polish(chat.raw, "Shop", emptyList())
        else -> WritingPrompts.polishReply(chat.raw, chat.title, "Shop", Transcripts.build(chat.chat.map { it[0] to it[1] }))
    }

    /** The rules a prompt was made with, as the computer's own text model gets them: all that follows the fence. */
    private fun rules(chat: Chat): String = prompt(chat).instructions.substringAfter(PromptFence.Rule + "\n\n", "")

    private fun before(kind: String): String = File(root, "tools/gaps/before/$kind.txt").readText()

    private fun folded(words: String) = words.lowercase().filter { it.isLetterOrDigit() }

    @Test
    fun `every answer the set expects is named in its chat, and half of it asks nothing`() {
        assertEquals(30, set.size)
        assertTrue("most messages have none", set.count { it.max == 0 } >= set.size / 2)
        for (chat in set) {
            assertTrue(chat.id, chat.min <= chat.max && chat.max <= if (chat.kind == "draft") 2 else 1)
            for (answer in chat.answers) assertTrue("${chat.id}: $answer", folded(answer) in folded(chat.words))
        }
    }

    @Test
    fun `every chat is asked by the rules of its kind, which are not the ones from before`() {
        val limits = mapOf("draft" to "No more than two such places", "polish" to "Never more than one gap", "reply" to "Never more than one gap")
        assertEquals(limits.keys, set.map { it.kind }.toSet())
        for ((kind, limit) in limits) {
            val chats = set.filter { it.kind == kind }
            val rules = chats.map(::rules).distinct().single()
            assertTrue(kind, rules.startsWith("You are ") && rules.endsWith("</examples>"))
            assertTrue("$kind: $limit", limit in rules.replace(Regex("\\s+"), " "))
            for (chat in chats) {
                val whole = prompt(chat).whole
                assertEquals("${chat.id} holds the rules once", 2, whole.split(rules).size)
                assertTrue("${chat.id} is asked the same", whole.replace(rules, before(kind)) != whole)
            }
        }
        assertEquals("each kind has rules of its own", limits.size, set.map(::rules).distinct().size)
    }

    private class Score { var gaps = 0; var needless = 0; var missing = 0; var many = 0; var answers = 0; var invented = 0; var raw = 0; var read = 0 }

    @Test
    fun `writes out what is asked, and reads what came back`() {
        val path = System.getenv("VITA_GAPS")
        assumeTrue("VITA_GAPS names no folder", !path.isNullOrBlank())
        val folder = File(path!!)
        val table = StringBuilder("| | before | now |\n| --- | --- | --- |\n")
        val notes = StringBuilder()
        val scores = listOf("before", "now").associateWith { Score() }
        for ((time, score) in scores) for (chat in set) {
            val whole = prompt(chat).whole
            val asked = File(folder, "$time/${chat.id}.prompt.txt").apply { parentFile.mkdirs() }
            asked.writeText(if (time == "now") whole else whole.replace(rules(chat), before(chat.kind)).also { assertTrue("${chat.id} is asked the same", it != whole) })
            for (file in asked.parentFile.listFiles { _, name -> name.startsWith("${chat.id}.answer") }.orEmpty().sorted()) {
                val written = cleanMessage(file.readText())
                val read = readGaps(written, bracketsIn(prompt(chat).material))
                score.read++
                score.gaps += read.gaps.size
                if (chat.max == 0) score.needless += read.gaps.size else score.many += (read.gaps.size - chat.max).coerceAtLeast(0)
                if (read.gaps.size < chat.min) score.missing++
                val offered = read.gaps.flatMap { it.answers }
                score.answers += offered.size
                val invented = offered.filter { folded(it) !in folded(chat.words) }
                score.invented += invented.size
                if (read.text.any { it in "|｜" }) score.raw++
                val wrong = read.gaps.size > chat.max || read.gaps.size < chat.min || invented.isNotEmpty()
                notes.append("${if (wrong) "- **" else "- "}$time ${chat.id}${if (wrong) "**" else ""}: ").append(written.replace("\n", " ")).append(if (invented.isEmpty()) "\n" else "  (not in the chat: ${invented.joinToString()})\n")
            }
        }
        fun row(name: String, value: (Score) -> Int) = table.append("| $name | ${value(scores.getValue("before"))} | ${value(scores.getValue("now"))} |\n")
        row("Messages read") { it.read }; row("Gaps") { it.gaps }; row("Gaps where nothing was to be asked") { it.needless }; row("More gaps than there were questions") { it.many }
        row("Questions that were left out") { it.missing }; row("Suggestions") { it.answers }; row("Suggestions whose words are not in the chat") { it.invented }; row("A bar left in what is shown") { it.raw }
        File(folder, "table.md").writeText("$table\n$notes")
    }
}
