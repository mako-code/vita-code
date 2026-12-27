package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetAsideTest {
    private val note = formatReference("file", "f1", "note.txt")
    private val picture = formatReference("image", "f2", "a.png")

    @Test
    fun `chips come back whole wherever the answer put them`() {
        val aside = setAside("look at $picture and fix $note pls")
        assertEquals("look at ⟦1: a.png⟧ and fix ⟦2: note.txt⟧ pls", aside.text)
        assertEquals("Fix $note as shown in $picture.", aside.restore("Fix ⟦2: note.txt⟧ as shown in ⟦1: a.png⟧."))
        assertEquals("a name was changed on the way", "Fix $note, see $picture", aside.restore("Fix ⟦2⟧, see ⟦ 1 : the picture⟧"))
    }

    @Test
    fun `no chip is lost, doubled or made up`() {
        val aside = setAside("fix $note")
        assertEquals("Fix the note. $note ", aside.restore("Fix the note.\n"))
        assertEquals("Fix $note, then note.txt again", aside.restore("Fix ⟦1: note.txt⟧, then ⟦1: note.txt⟧ again"))
        assertEquals("Fix other. $note ", aside.restore("Fix ⟦7: other⟧."))
        assertEquals("Plain", setAside("plain").restore("Plain"))
    }

    @Test
    fun `skills and quotes are set aside as well`() {
        val aside = setAside("run \$deploy now", skills = mapOf("deploy" to "Deploy"))
        assertEquals("run ⟦1: Deploy⟧ now", aside.text)
        assertEquals("Please run \$deploy now.", aside.restore("Please run ⟦1: Deploy⟧ now."))
    }

    @Test
    fun `only words can be polished`() {
        assertTrue(hasWords("fix it $note"))
        assertFalse(hasWords(" $note $picture "))
        assertFalse(hasWords("/review everything"))
        assertFalse(hasWords("  "))
    }

    @Test
    fun `what is still open is set aside with its question and its answers`() {
        val open = readGaps("Send it to [Which customer? | Miller | Novak] with $note, as [CSV | Which format? | JSON].")
        val aside = setAside(open.text, gaps = open.gaps)
        assertEquals("Send it to ⟦1: Which customer?⟧ with ⟦2: note.txt⟧, as ⟦3: CSV⟧.", aside.text)
        val back = readGaps(aside.restore("As ⟦3: CSV⟧, please send ⟦2: note.txt⟧ to ⟦1: Which customer?⟧"))
        assertEquals("As CSV, please send $note to Which customer?", back.text)
        assertEquals(listOf(listOf("CSV", "JSON"), listOf("Miller", "Novak")), back.gaps.map { it.answers })
        assertEquals(listOf(true, false), back.gaps.map { it.proposes })
        assertEquals("one that the answer has no place for goes", "Send $note.", aside.restore("Send ⟦2⟧."))
    }

    @Test
    fun `kept words are found in order`() {
        val before = "fix the login bug pls"
        val after = "Please fix the bug in the login."
        assertEquals(listOf("fix", "the", "bug"), keptWords(before, after).map { before.substring(it.before, it.beforeEnd) })
        keptWords(before, after).forEach { assertEquals(before.substring(it.before, it.beforeEnd), after.substring(it.after, it.afterEnd)) }
        assertTrue(keptWords("", "a").isEmpty())
        assertTrue(keptWords("a ".repeat(2_000), "a ".repeat(2_000)).isEmpty())
    }
}
