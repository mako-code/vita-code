package dev.mako.vita.code.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.play.Celebrations
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.care.CarePrefs
import dev.mako.vita.code.ui.play.grow.SeenForms
import dev.mako.vita.code.ui.play.grow.about
import dev.mako.vita.code.ui.play.grow.key
import dev.mako.vita.code.ui.play.grow.of
import dev.mako.vita.code.ui.play.grow.title
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.play.Badges
import dev.mako.vita.protocol.play.Count
import dev.mako.vita.protocol.play.Deed
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.Finds
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.play.Kept
import dev.mako.vita.protocol.play.Today
import dev.mako.vita.protocol.play.WearId
import dev.mako.vita.protocol.play.Wears
import dev.mako.vita.protocol.play.WishId
import dev.mako.vita.protocol.play.Wishes
import dev.mako.vita.protocol.play.experienceOf
import dev.mako.vita.protocol.play.rewarded
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page where a pet moves in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2200dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayPageTest {
    private fun StrandPage.nodes(): List<SemanticsNode> = semantics.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
    private fun SemanticsNode.says(): List<String> = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text.replace('\u00a0', ' ').filter { char -> char !in "\u2068\u2069" } }
    private fun StrandPage.tap(words: String) {
        val node = nodes().first { words in it.says() && it.config.getOrNull(SemanticsActions.OnClick) != null }
        node.config[SemanticsActions.OnClick].action!!()
        turn(30)
    }

    @Test
    fun `nothing is on until somebody turns it on`() {
        val page = StrandPage { Settings(SettingsPages.Play) }
        page.ready()
        with(page.graph.prefs) {
            assertNull(this[PlayPrefs.pet])
            assertEquals(Celebrations.Off, this[PlayPrefs.celebrations])
            assertFalse(this[PlayPrefs.othersWait] || this[PlayPrefs.snow])
        }
        val words = page.nodes().flatMap { it.says() }
        for (pet in Pet.entries) assertTrue(pet.title, pet.title in words)
        page.tap("Soot")
        assertEquals(Pet.Soot, page.graph.prefs[PlayPrefs.pet])
        assertTrue("the page says who that is", page.nodes().flatMap { it.says() }.any { it == "A cat that pushes things off the edge." })
        page.tap("Show who else waits")
        assertTrue(page.graph.prefs[PlayPrefs.othersWait])
        page.tap("Subtle")
        assertEquals(Celebrations.Subtle, page.graph.prefs[PlayPrefs.celebrations])
        page.tap("Pet")
        page.tap("None")
        assertNull(page.graph.prefs[PlayPrefs.pet])
        page.end()
    }

    private fun shot(name: String, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, pet: Pet? = null) {
        val page = StrandPage(dark, font, rtl, { prefs[PlayPrefs.pet] = pet; if (pet != null) { prefs[PlayPrefs.celebrations] = Celebrations.Full; prefs[PlayPrefs.snow] = true } }) { Settings(SettingsPages.Play) }
        page.ready()
        page.turn(90)
        page.shot("play-$name")
        page.end()
    }

    @Test fun `as it comes`() = shot("off")
    @Test fun `with a pet`() = shot("kelp", pet = Pet.Kelp)
    @Test fun `on light ground from right to left`() = shot("light-rtl", dark = false, rtl = true, pet = Pet.Tod)
    @Test @Config(qualifiers = "de-w360dp-h3400dp-420dpi") fun `in German with large words`() = shot("de-large", font = 2f, pet = Pet.Skiff)
    @Test @Config(qualifiers = "ja-w320dp-h2600dp-420dpi") fun `in Japanese on a small phone`() = shot("ja-small", pet = Pet.Cirrus)

    @Test
    fun `a name follows its pet and the album opens from the room`() {
        val page = StrandPage(prepare = { prefs[PlayPrefs.pet] = Pet.Soot }) { Settings(SettingsPages.Play) }
        page.ready()
        val edit = page.nodes().first { "Pet name" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
        edit.config[SemanticsActions.OnClick].action!!()
        page.turn(20)
        page.nodes().first { it.config.getOrNull(SemanticsActions.SetText) != null }.config[SemanticsActions.SetText].action!!(AnnotatedString("  Pebble  "))
        page.turn(10)
        page.shot("name")
        page.tap("Save")
        page.graph.until { it.of(Pet.Soot).name == "Pebble" }
        page.turn(5)
        assertEquals("Pebble", page.graph.growth.growth.value.of(Pet.Soot).name)
        assertTrue("Pebble · Level 1" in page.nodes().flatMap { it.says() })
        page.tap("Achievements")
        assertEquals(SettingsPages.Achievements, (Nowhere.opened.last() as Route.Settings).page)
        assertTrue("the other pets wait behind their row", page.nodes().none { "Kelp" in it.says() })
        page.tap("Pet")
        page.tap("Kelp")
        assertTrue("Kelp · Level 1" in page.nodes().flatMap { it.says() })
        page.tap("Soot")
        assertTrue("Pebble · Level 1" in page.nodes().flatMap { it.says() })
        page.end()
    }

    @Test
    @Config(qualifiers = "ja-w320dp-h1500dp-xhdpi")
    fun `the level stands in one line beside a name of any length`() {
        for (name in listOf("くも", "ふわふわのくも", "ふわふわのくもちゃん", "そらをとぶふわふわのくも", "とてもとてもながいなまえのくも")) {
            val page = StrandPage(prepare = { restore(Pet.Cirrus, Growth(pets = mapOf("cirrus" to Kept(experienceOf(12), name = name)))) }) { Settings(SettingsPages.Play) }
            page.ready()
            page.shot("ja-name-${name.length}")
            val head = page.nodes().first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith(name) } }
            val laid = ArrayList<TextLayoutResult>().also { head.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
            val words = laid.layoutInput.text.text
            assertEquals("$name: $words", laid.getLineForOffset(words.indexOf('レ')), laid.getLineForOffset(words.lastIndex))
            page.leave()
        }
    }

    private fun Graph.restore(pet: Pet, saved: Growth) {
        File(context.filesDir, "growth.json").writeText(WireJson.encodeToString(Growth.serializer(), saved))
        prefs[PlayPrefs.pet] = pet
        prefs[SeenForms] = Pet.entries.associate { it.key to saved.of(it).stage }
        until { it.pets == saved.pets }
    }

    /** Nobody has done anything yet. */
    private fun Graph.began() = restore(Pet.Kelp, Growth(pets = mapOf("kelp" to Kept())))

    /** Nearly everything there is. */
    private fun Graph.old() {
        val now = LocalDate.now().toEpochDay()
        val wishes = listOf("cuddle", "readthree", "review").map(::WishId)
        restore(Pet.Hush, Growth(
            pets = mapOf("hush" to Kept(experienceOf(50) + 2_000, now - 700, 400, "Madame Plume", listOf("scarf", "glasses", "strawhat", "rug", "satchel", "lights").map(::WearId))) +
                Pet.entries.filter { it != Pet.Hush }.associate { it.key to Kept(experienceOf(3 + it.ordinal * 2), now - 300, 12, null, listOf(WearId("beanie"), WearId("scarf"))) },
            counts = Count.entries.associate { it.name to 700 } + mapOf("Messages" to 4_321, "FullMoons" to 11, "NewYears" to 1, "LeapDays" to 0, "MonthSet" to 4095),
            today = Today(now, System.currentTimeMillis(), experience = 300, counts = mapOf("Strokes" to 3, "Reads" to 2, "Reviews" to 1), wishes = wishes, granted = listOf(wishes[0], wishes[2])),
            finds = Finds.all.dropLast(2).mapIndexed { i, find -> find.id to now - i }.toMap(),
        ).rewarded(now).growth)
    }

    /** Ends the page so that the next one of the same test begins without a pet. */
    private fun StrandPage.leave() {
        graph.prefs[PlayPrefs.pet] = null
        val kept = File(graph.context.filesDir, "prefs.json")
        until("the phone has kept that no pet is out") { kept.exists() && "\"playPet\":null" in kept.readText() }
        end()
    }

    private fun Graph.until(test: (Growth) -> Boolean) = runBlocking {
        withTimeout(10_000) { growth.growth.first(test) }
    }

    private fun Graph.grown(allFinds: Boolean = false) {
        val now = LocalDate.now().toEpochDay()
        val wishes = listOf("stroke", "readtwo", "hello").map(::WishId)
        restore(Pet.Soot, Growth(
            pets = mapOf("soot" to Kept(experienceOf(12) + 253, name = "Pebble")),
            counts = mapOf("Messages" to 243, "Plans" to 17, "Pictures" to 25, "Reads" to 120, "Answers" to 42, "Strokes" to 9, "Wishes" to 16),
            today = Today(now, System.currentTimeMillis(), experience = 75, counts = mapOf("Reads" to 1), wishes = wishes, granted = wishes.take(1)),
            finds = if (allFinds) Finds.all.mapIndexed { i, find -> find.id to 20000L - i }.toMap()
            else listOf("seaglass", "acorn", "feather", "button").mapIndexed { i, key -> FindId(key) to now - i }.toMap(),
        ).rewarded(now).growth)
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-420dpi")
    fun `what grew today`() {
        val page = StrandPage(prepare = { grown() }) { Settings(SettingsPages.Play) }
        page.ready()
        val texts = page.nodes().flatMap { it.says() }
        assertTrue("Pebble · Level 12" in texts)
        assertTrue(texts.containsAll(listOf("137 XP", "To level 13", "75 XP", "Today", "Level 25", "Next growth spurt", "Today’s wishes")))
        assertTrue("nothing is numbered that has no meaning", texts.none { "Form" in it || it.startsWith("+") || " · +" in it })
        assertTrue(texts.containsAll(listOf("A stroke", "See you read two results", "A message from you")))
        page.shot("room")
        page.tap("Finds")
        assertEquals(SettingsPages.Finds, (Nowhere.opened.last() as Route.Settings).page)
        page.tap("What to wear")
        assertEquals(SettingsPages.Outfits, (Nowhere.opened.last() as Route.Settings).page)
        page.end()
    }

    @Test
    fun `the last level never asks for more`() {
        val page = StrandPage(prepare = {
            restore(Pet.Lume, Growth(pets = mapOf("lume" to Kept(experienceOf(50)))))
        }) { Settings(SettingsPages.Play) }
        page.ready()
        val texts = page.nodes().flatMap { it.says() }
        assertTrue("Lume · Level 50" in texts)
        assertTrue(texts.containsAll(listOf("Fully grown", "Last level", "0 XP", "Today")))
        assertTrue(texts.none { "level 51" in it.lowercase() })
        page.end()
    }

    @Test
    fun `settings says which pet and opens the room`() {
        val page = StrandPage(prepare = { grown() }) { SettingsList(null, null) }
        page.ready()
        val row = page.nodes().first { "Pets and celebrations" in it.says() }
        assertEquals("Pebble · Level 12", row.config[SemanticsProperties.StateDescription].replace('\u00a0', ' '))
        page.shot("entry")
        page.tap("Pets and celebrations")
        assertEquals(SettingsPages.Play, (Nowhere.opened.last() as Route.Settings).page)
        page.end()
    }

    @Test
    fun `every wish and achievement says how to earn it`() {
        for (badge in Badges.all) assertTrue(badge.id.key, badge.title != 0 && badge.about != 0)
        for (wish in Wishes.all) assertTrue(wish.id.key, wish.title != 0)
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun `achievements begin with the nearest and the latest, and a family opens by a touch`() {
        val page = StrandPage(prepare = { grown() }) { Settings(SettingsPages.Achievements) }
        page.ready()
        fun shown() = page.nodes().flatMap { it.says() }
        val first = shown()
        assertTrue("$first", first.indexOf("Next up") in 0 until first.indexOf("Somebody asked"))
        assertTrue("${first.indexOf("Latest")}", first.indexOf("Somebody asked") < first.indexOf("Latest"))
        fun list() = page.nodes().first { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null }
        val high = list().size.height.toFloat()
        // One screen further is the end of it.
        list().config[SemanticsActions.ScrollBy].action!!(0f, high)
        page.ready()
        val folded = shown()
        assertTrue("$folded", "Oddities" in folded && "Messages" in folded)
        assertTrue("what a family holds is folded", "Second draft" !in folded)
        val row = page.nodes().first { "Messages" in it.says() && it.config.getOrNull(SemanticsActions.OnClick) != null }
        assertEquals("Closed", row.config[SemanticsProperties.StateDescription].substringAfter(", "))
        page.tap("Messages")
        assertTrue("Second draft" in shown())
        page.shot("achievements-open")
        page.tap("Messages")
        page.ready()
        assertTrue("Second draft" !in shown())
        page.end()
    }

    @Test
    fun `all finds and things to wear have names`() {
        val page = StrandPage(prepare = {
            grown(allFinds = true)
        }) { Settings(SettingsPages.Finds) }
        page.ready()
        val words = page.nodes().flatMap { it.says() }
        assertTrue("Loose thread" in words)
        assertTrue("Sea glass" in words)
        assertTrue(Wears.all.all { it.title != 0 })
        page.shot("finds")
        page.end()
    }

    @Test
    fun `clothes stay with the pet, and only what suits it is offered`() {
        val page = StrandPage(prepare = { grown() }) { Settings(SettingsPages.Outfits) }
        page.ready()
        fun shown() = page.nodes().flatMap { it.says() }
        assertTrue(shown().containsAll(listOf("Scarf", "Glasses", "Cushion", "Woolly hat", "Satchel")))
        assertTrue(shown().containsAll(listOf("Little bell", "When a pet reaches level 15")))
        assertTrue("only the next one is told", "Straw hat" !in shown())
        fun on(words: String) = page.nodes().first { words in it.says() }.config[SemanticsProperties.ToggleableState] == ToggleableState.On
        assertFalse(on("Scarf"))
        page.tap("Scarf")
        page.tap("Glasses")
        page.tap("Woolly hat")
        page.graph.until { it.of(Pet.Soot).wear.size == 3 }
        page.turn(5)
        assertTrue(on("Scarf") && on("Glasses") && !on("Satchel"))
        assertTrue(page.graph.growth.growth.value.of(Pet.Kelp).wear.isEmpty())
        page.turn(40)
        page.shot("outfits")
        page.tap("Scarf")
        page.graph.until { it.of(Pet.Soot).wear.size == 2 }
        page.leave()
        // A lighthouse has no head for a hat, whatever another pet has reached.
        val other = StrandPage(prepare = { grown(); prefs[PlayPrefs.pet] = Pet.Skerry }) { Settings(SettingsPages.Outfits) }
        other.ready()
        val offered = other.nodes().flatMap { it.says() }
        assertTrue("$offered", "Scarf" in offered && "Glasses" in offered && "Woolly hat" !in offered && "Cushion" !in offered)
        other.end()
    }

    @Test
    @Config(qualifiers = "w390dp-h420dp-xhdpi")
    fun `a pet that has grown does so once before its owner's eyes`() {
        val page = StrandPage(prepare = { grown(); prefs[SeenForms] = emptyMap() }) { Settings(SettingsPages.Play) }
        val frames = ArrayList<Bitmap>()
        fun pet() = page.picture().let { Bitmap.createBitmap(it, 0, 120, it.width, 380) }
        page.turn(20)
        assertEquals(null, page.graph.prefs[SeenForms]["soot"])
        repeat(15) { frames += pet(); page.turn(12) }
        assertEquals(1, page.graph.prefs[SeenForms]["soot"])
        System.getenv("VITA_PICTURES")?.let { folder ->
            val sheet = Bitmap.createBitmap(frames[0].width * 5, frames[0].height * 3, Bitmap.Config.ARGB_8888)
            frames.forEachIndexed { i, one -> Canvas(sheet).drawBitmap(one, (i % 5 * one.width).toFloat(), (i / 5 * one.height).toFloat(), null) }
            File(folder).mkdirs()
            File(folder, "growing.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        page.end()

        fun form(prepare: Graph.() -> Unit): List<Float> {
            val seen = ArrayList<Float>()
            val one = StrandPage(prepare = prepare) { val form = rememberForm(Pet.Soot, 1); androidx.compose.runtime.LaunchedEffect(Unit) { androidx.compose.runtime.snapshotFlow { form.floatValue }.collect { seen += it } } }
            one.turn(240)
            one.end()
            return seen
        }
        val first = form { prefs[SeenForms] = emptyMap(); prefs[CarePrefs.forms] = emptyMap() }
        assertEquals(0f, first.first())
        assertEquals(1f, first.last())
        assertTrue("two seconds at 60 frames, and never back", first.size in 110..130 && first == first.sorted())
        assertEquals("the next time it simply is what it is", listOf(1f), form { prefs[SeenForms] = mapOf("soot" to 1) })
    }

    private fun places(name: String, dark: Boolean, font: Float = 1f, rtl: Boolean = false) {
        if (System.getenv("VITA_PICTURES") == null) return
        for ((age, prepare) in listOf<Pair<String, Graph.() -> Unit>>("1" to { began() }, "12" to { grown() }, "50" to { old() })) {
            var route by mutableStateOf(SettingsPages.Play)
            val page = StrandPage(dark, font, rtl, { prepare() }) {
                key(route) { if (route == "entry") SettingsList(null, null) else Settings(route) }
            }
            for (next in listOf(SettingsPages.Play, SettingsPages.Achievements, SettingsPages.Finds, SettingsPages.Outfits, "entry")) {
                route = next
                page.ready()
                page.shot("$name-$age-${next.substringAfterLast('/')}")
            }
            page.leave()
        }
    }

    @Test @Config(qualifiers = "w390dp-h1500dp-xhdpi") fun `everything in the dark`() = places("dark", dark = true)
    @Test @Config(qualifiers = "w390dp-h1500dp-xhdpi") fun `everything on paper`() = places("light", dark = false)
    @Test @Config(qualifiers = "de-w320dp-h2600dp-xhdpi") fun `everything with large words`() = places("de-200", dark = true, font = 2f)
    @Test @Config(qualifiers = "de-w360dp-h1500dp-xhdpi") fun `everything in German`() = places("de", dark = false)
    @Test @Config(qualifiers = "ja-w320dp-h1500dp-xhdpi") fun `everything on a narrow phone`() = places("ja", dark = true)
    @Test @Config(qualifiers = "w390dp-h1500dp-xhdpi") fun `everything from right to left`() = places("rtl", dark = false, rtl = true)

    /** What somebody would type to get here, in the words of their language. */
    private fun found(vararg words: String) {
        val page = StrandPage { SettingsList(null, null) }
        page.ready()
        val field = page.nodes().first { it.config.getOrNull(SemanticsActions.SetText) != null }
        val name = page.root.resources.getString(R.string.settings_page_play)
        for (word in words) {
            field.config[SemanticsActions.SetText].action!!(AnnotatedString(word))
            page.turn(10)
            assertTrue("“$word” finds ${page.nodes().flatMap { it.says() }}", page.nodes().any { name in it.says() })
        }
        page.end()
    }

    @Test fun `the search finds the page`() = found("pet", "level", "achievements", "clothes", "finds", "wishes", "wardrobe", "scarf")
    @Test @Config(qualifiers = "de") fun `the search finds the page in German`() = found("Haustier", "Level", "Erfolge", "Kleidung", "Fundstücke", "Wünsche", "clothes")
    @Test @Config(qualifiers = "ja") fun `the search finds the page in Japanese`() = found("ペット", "レベル", "実績", "着せ替え", "拾いもの", "お願い")
    @Test @Config(qualifiers = "ru") fun `the search finds the page in Russian`() = found("питомец", "уровень", "достижения", "одежда", "находки", "желания")

    @Test
    @Config(qualifiers = "w390dp-h960dp-xhdpi")
    fun `a secret only gives itself away when earned`() {
        val page = StrandPage(prepare = { prefs[PlayPrefs.pet] = Pet.Soot }) { Settings(SettingsPages.Achievements) }
        page.ready()
        val hidden = Badges.all.filter { it.hidden }
        val end = page.nodes().first { it.config.getOrNull(SemanticsActions.ScrollBy) != null }
        fun toEnd() { repeat(3) { end.config[SemanticsActions.ScrollBy].action!!(0f, 4_000f); page.ready() } }
        toEnd()
        page.tap("Oddities")
        toEnd()
        fun shown() = page.nodes().flatMap { it.says() }
        val secrets = hidden.map { page.root.resources.getString(it.title) }
        assertTrue("Oddities" in shown())
        assertTrue(shown().none { it in secrets })
        val tickled = hidden.single { it.id.key == "tickled" }
        val noon = LocalDate.of(2026, 1, 6).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        repeat(10) { page.graph.growth.did(Deed.Care, "stroke-$it", How.Stroke, at = noon + it) }
        page.graph.until { tickled.id in it.earned }
        page.ready()
        assertEquals(setOf(page.root.resources.getString(tickled.title)), shown().filter { it in secrets }.toSet())
        toEnd()
        page.shot("secrets")
        page.end()
    }
}
