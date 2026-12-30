package dev.mako.vita.code.settings

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.google.zxing.RGBLuminanceSource
import dev.mako.vita.code.PicturesOnRequest
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.PushOffer
import dev.mako.vita.code.connect.RelayDesk
import dev.mako.vita.code.connect.RelayNow
import dev.mako.vita.code.connect.RelayTrouble
import dev.mako.vita.code.data.Graph
import dev.mako.vita.protocol.LinkTarget
import dev.mako.vita.protocol.relayAddress
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The app's side of the page, which takes every relay unless it has a [trouble]. */
internal class StandInDesk(private val offer: PushOffer, var trouble: RelayTrouble? = null, private val wait: CompletableDeferred<Unit>? = null) : RelayDesk {
    val asked = ArrayList<String>()
    override suspend fun use(text: String, password: String): RelayTrouble? {
        asked += listOf(text, password).filter { it.isNotEmpty() }.joinToString(" ")
        wait?.await()
        if (trouble == null) offer.relay.value = RelayNow(relayAddress(text)!!, password)
        return trouble
    }

    override suspend fun remove() { asked += "remove"; offer.relay.value = null }
}

private const val Address = "https://relay.example.com"

private fun Graph.desk(relay: RelayNow? = null, trouble: RelayTrouble? = null, wait: CompletableDeferred<Unit>? = null): StandInDesk {
    val offer = PushOffer.of(this)
    prefs[AlertPrefs.alerts] = true
    prefs[AlertPrefs.push] = relay != null
    offer.relay.value = relay
    offer.available.value = relay != null && relay.trouble == null
    return StandInDesk(offer, trouble, wait).also { offer.desk.value = it }
}

/** Entering, sharing and removing the relay for pushes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h1800dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RelayPageTest {
    private lateinit var desk: StandInDesk

    private fun page(link: String, prepare: Graph.() -> StandInDesk) = StrandPage(prepare = { desk = prepare() }) { Settings(link) }.apply { ready(); turn(30) }
    private fun StrandPage.field() = nodes().firstNotNullOf { it.config.getOrNull(SemanticsProperties.EditableText) }.text

    @Test fun `a link fills the field, and the relay is asked only after a touch`() {
        val page = page("${SettingsPages.Relay}/$Address") { desk() }
        assertEquals(Address, page.field())
        assertTrue(desk.asked.isEmpty())
        // Before anybody uses a relay that came as a link they read what it sees, and that it may not be this one.
        for (words in listOf("the ids of its project, thread and run", "how a run ended", "may run other software")) assertTrue(words, page.says(words))
        page.press("Use for pushes")
        page.await("it is used") { page.says("This phone uses this relay.") }
        assertEquals(listOf(Address), desk.asked)
        page.end()
    }

    @Test fun `a link never touches the relay that is set, and names what it would take the place of`() {
        val page = page("${SettingsPages.Relay}/https://other.example.com") { desk(RelayNow(Address)) }
        assertEquals("https://other.example.com", page.field())
        assertTrue(page.says("This takes the place of relay.example.com."))
        assertTrue(desk.asked.isEmpty())
        page.end()
    }

    @Test fun `the password a link has brought stands hidden in its field, and goes on with the touch`() {
        val page = page("${SettingsPages.Relay}/$Address") { PushOffer.of(this).bring(LinkTarget.Relay(Address, "a-password-of-ours")); desk() }
        assertFalse(page.spoken().any { "a-password" in it })
        assertFalse("a-password" in page.saved().toString(Charsets.ISO_8859_1).replace("\u0000", ""))
        page.press("Use for pushes")
        page.await("it is used") { desk.asked == listOf("$Address a-password-of-ours") }
        page.end()
        val other = page("${SettingsPages.Relay}/https://other.example.com") { PushOffer.of(this).bring(LinkTarget.Relay(Address, "a-password-of-ours")); desk() }
        other.press("Use for pushes")
        other.await("asked") { desk.asked.isNotEmpty() }
        assertEquals("it is for its own relay alone", listOf("https://other.example.com"), desk.asked)
        other.end()
    }

    @Test fun `what is no address never stands in the field`() {
        val page = page("${SettingsPages.Relay}/https://me:secret@relay.example.com") { desk() }
        assertEquals("", page.field())
        page.end()
    }

    @Test fun `while Google keeps the old name the page says until when, also without a relay`() {
        val end = java.time.LocalDate.of(2026, 12, 28).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val page = page(SettingsPages.Relay) { PushOffer.of(this).nameGoes.value = end; desk() }
        assertTrue(page.says("A new relay takes over on December 28 at the latest."))
        PushOffer.of(page.graph).nameGoes.value = null
        page.turn(20)
        assertFalse(page.says("old name"))
        page.end()
    }

    @Test fun `the page says that nobody needs a relay while the app is connected, and that everybody runs their own`() {
        val page = page(SettingsPages.Relay) { desk().also { prefs[AlertPrefs.push] = true } }
        for (words in listOf("Notifications work without a relay as long as the app is connected", "only needed to wake a phone that is not", "Everybody runs their own")) assertTrue(words, page.says(words))
        assertFalse("nor is anything missing", page.says("not set"))
        page.end()
    }

    @Test fun `each trouble has words of its own, and the address stays to be mended`() {
        val said = RelayTrouble.entries.map { trouble ->
            val page = page("${SettingsPages.Relay}/$Address") { desk(trouble = trouble) }
            val before = page.spoken().toSet()
            page.press("Use for pushes")
            page.turn(40)
            val new = (page.spoken().toSet() - before).filter { it.length > 20 }
            assertEquals("$trouble", 1, new.size)
            assertEquals(Address, page.field())
            page.end()
            new.single()
        }
        assertEquals(RelayTrouble.entries.size, said.toSet().size)
    }

    @Test fun `the shared code is read as the link that fills the field of another phone`() {
        val page = page(SettingsPages.Relay) { desk(RelayNow(Address, "a-password-of-ours")) }
        page.press("Share relay")
        page.turn(60)
        page.awaitCode("QR code with the address of the relay")
        assertFalse(page.says("a-password-of-ours"))
        val shot = page.picture().copy(Bitmap.Config.ARGB_8888, false)
        val pixels = IntArray(shot.width * shot.height).also { shot.getPixels(it, 0, shot.width, 0, 0, shot.width, shot.height) }
        assertEquals("vitacode://push?relay=https%3A%2F%2Frelay.example.com&password=a-password-of-ours", readQr(RGBLuminanceSource(shot.width, shot.height, pixels)))
        page.end()
    }

    @Test fun `it is removed only after a second touch`() {
        val page = page(SettingsPages.Relay) { desk(RelayNow(Address)) }
        page.press("Remove")
        page.turn(30)
        assertTrue(page.says("Remove this relay?") && desk.asked.isEmpty())
        page.press("Remove")
        page.await("it is gone") { desk.asked == listOf("remove") && page.field().isEmpty() }
        assertFalse(page.says("Share relay"))
        page.end()
    }

    @Test fun `the row says what there is`() {
        fun row(prepare: Graph.() -> StandInDesk) = page(SettingsPages.Notifications, prepare).run { spoken().single { it.startsWith("Relay") }.also { end() } }
        assertEquals("Relay Only needed to wake this phone while it is not connected to your computers., Not set up", row { desk() }.replace("Relay Not set up", "Relay"))
        assertTrue(row { desk(RelayNow(Address)) }.endsWith("relay.example.com"))
        assertTrue(row { desk(RelayNow(Address, trouble = RelayTrouble.TooOld)) }.contains("too old"))
        // As in the examples, where nobody can enter one.
        val page = StrandPage(prepare = { prefs[AlertPrefs.alerts] = true }) { Settings(SettingsPages.Notifications) }.apply { ready() }
        assertFalse(page.spoken().any { it.startsWith("Relay") })
        page.end()
    }
}

/** The same to look at, when VITA_PICTURES names a folder. */
@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RelayPictures {
    private fun shot(name: String, link: String = SettingsPages.Relay, font: Float = 1f, modes: List<Boolean> = listOf(true, false), then: StrandPage.() -> Unit = {}, prepare: Graph.() -> Unit) {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        for (dark in modes) StrandPage(dark, font, prepare = prepare) { Settings(link) }.run { ready(); turn(30); then(); turn(60); shot("$name-${if (dark) "dark" else "light"}"); end() }
    }

    @Test fun empty() = shot("1-empty") { desk() }
    @Test fun filled() = shot("2-from-a-link", "${SettingsPages.Relay}/$Address") { desk() }
    @Test fun checking() = shot("3-checking", "${SettingsPages.Relay}/$Address", then = { press("Use for pushes") }) { desk(wait = CompletableDeferred()) }
    @Test fun wrong() = shot("4-wrong", "${SettingsPages.Relay}/$Address", then = { press("Use for pushes") }) { desk(trouble = RelayTrouble.NotARelay) }
    @Test fun password() = shot("4-wrong-password", "${SettingsPages.Relay}/$Address", then = { press("Use for pushes") }) { PushOffer.of(this).bring(LinkTarget.Relay(Address, "a-wrong-password")); desk(trouble = RelayTrouble.WrongPassword) }
    @Test fun set() = shot("5-set") { desk(RelayNow(Address, "an-invented-password")) }
    @Test fun share() = shot("6-share", then = { press("Share relay") }) { desk(RelayNow(Address, "an-invented-password")) }
    @Test fun remove() = shot("7-remove", then = { press("Remove") }) { desk(RelayNow(Address)) }
    @Test fun old() = shot("8-too-old") { desk(RelayNow(Address, trouble = RelayTrouble.TooOld)) }
    @Test fun nameGoes() = shot("9-old-name-still-at-google") { desk(RelayNow(Address, "an-invented-password")); PushOffer.of(this).nameGoes.value = 1_798_459_200_000 }
    @Test @Config(qualifiers = "en-rUS-w411dp-h1500dp-420dpi") fun rows() { shot("row-not-set-up", SettingsPages.Notifications) { desk() }; shot("row-set", SettingsPages.Notifications) { desk(RelayNow(Address)) } }
    @Test fun large() = shot("large-text", "${SettingsPages.Relay}/$Address", 2f, listOf(true)) { desk() }
    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-420dpi") fun german() = shot("german", modes = listOf(false)) { desk(RelayNow(Address, trouble = RelayTrouble.NotReady)) }
}

/** The QR encoder runs on a worker. Wait for the labelled image before sampling its pixels. */
internal fun StrandPage.awaitCode(label: String) {
    repeat(200) {
        if (says(label)) return
        turn(2)
    }
    error("The QR image did not appear")
}
