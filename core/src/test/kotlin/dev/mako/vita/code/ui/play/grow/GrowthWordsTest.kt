package dev.mako.vita.code.ui.play.grow

import dev.mako.vita.protocol.play.Badges
import dev.mako.vita.protocol.play.Family
import dev.mako.vita.protocol.play.Finds
import dev.mako.vita.protocol.play.Wears
import dev.mako.vita.protocol.play.Wishes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GrowthWordsTest {
    private fun say(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun everything() {
        val titles = Badges.all.map { it.title } + Finds.all.map { it.title } + Wishes.all.map { it.title } + Wears.all.map { it.title } + Family.entries.map { it.title }
        val texts = (Badges.all.map { it.about } + Finds.all.map { it.about }).map(::say)
        assertEquals(titles.size, titles.distinct().size)
        for (word in titles.map(::say) + texts) assertTrue(word, word.isNotBlank() && '!' !in word)
        // No two achievements have the same name, or nobody could tell them apart.
        assertEquals(Badges.all.size, Badges.all.map { say(it.title) }.distinct().size)
        for (title in titles.map(::say)) assertTrue("$title is too long for a row", title.length <= 60)
    }

    @Test fun `everything has words`() = everything()

    @Test @Config(qualifiers = "de") fun `everything has words in German`() = everything()

    @Test @Config(qualifiers = "ja") fun `everything has words in Japanese`() = everything()
}
