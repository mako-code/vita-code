package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The working day with all that lies below it: pinned, by day, asleep and settled. */
private fun manyDays() = workday().apply {
    val now = Instant.now()
    val yesterday = LocalDate.now().minusDays(1).atTime(0, 30).atZone(ZoneId.systemDefault()).toInstant()
    fun rests(id: String, title: String, at: Instant, project: String = "p", more: String = "") =
        thread(id, """{"title":"$title","projectId":"$project","status":"completed","latestRunId":"$id-r","latestRunRequestedAt":"$at","latestRunStartedAt":"$at","latestRunCompletedAt":"$at","latestUserMessageAt":"$at","createdAt":"$at","updatedAt":"$at","lastVisitedAt":"$now"$more}""")
    rests("plan", "Checkout plan", now.minusSeconds(3 * 86_400), "p", ""","pinnedAt":"$now"""")
    rests("footer", "Colours of the footer", yesterday, "q")
    rests("guide", "Guide for new people", yesterday.minusSeconds(60))
    listOf("Pictures load late", "Receipt as PDF", "Shipping for islands", "Search by colour", "Emails in dark mode").forEachIndexed { index, title -> rests("early$index", title, now.minusSeconds((index + 3) * 86_400L), if (index % 2 == 0) "q" else "p") }
    rests("sleep", "Clean the old tables", now.minusSeconds(4 * 86_400), "p", ""","snoozedAt":"$now","snoozedUntil":"${now.plusSeconds(86_400)}"""")
    repeat(6) { rests("old$it", "Old errand $it", now.minusSeconds((20L + it) * 86_400), more = ""","settledOverride":"settled","settledAt":"${now.minusSeconds((20L + it) * 86_400)}"""") }
}

/** Draws Home in the whole app into VITA_PICTURES, to look at it without a phone. */
abstract class HomePagePictures(private val name: String, private val light: Boolean = false, private val font: Float = 1f) {
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    protected open fun Phone.more() = Unit
    protected fun Phone.take(part: String) = shot("$name-$part")

    @Test
    fun pictures() = manyDays().use { mac ->
        RuntimeEnvironment.setFontScale(font)
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = if (light) ThemeMode.Light else ThemeMode.Dark
            join(mac)
            until("what is asked") { sees("rm -rf build dist") }
            turn(1_500)
            take("top")
            follow("vitacode://threads")
            until("the threads below") { sees("Guide for new people") }
            turn(1_000)
            take("threads")
            more()
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomePageDarkPictures : HomePagePictures("dark") {
    override fun Phone.more() {
        tap("Filter and more", 900)
        take("filter")
        tap("Project", 900)
        tap("Website", 1_500)
        take("narrowed")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "de-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomePageGermanPictures : HomePagePictures("light-de", light = true)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomePageLargePictures : HomePagePictures("large-320", font = 2f)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "ja-w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomePageJapanesePictures : HomePagePictures("ja")
