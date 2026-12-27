package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.io.File
import java.time.Instant
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Dp = 2.625f
private const val Clock = 44

/** The header of a chat and the card of the wave, to be looked at beside their drawing. The clock is drawn in, since no phone is there to show one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class HeaderPictures {
    private val folder get() = File(System.getenv("VITA_PICTURES")!!)
    private var count = 0
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    private fun Phone.picture(scale: Float): Bitmap {
        val root = activity.window.decorView
        val one = Bitmap.createBitmap((root.width * scale).toInt(), (root.height * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(one).apply { scale(scale, scale) }
        root.draw(canvas)
        val dark = graph.prefs[AppearancePrefs.mode] == ThemeMode.Dark
        val ink = Paint().apply { isAntiAlias = true; color = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(); textSize = 14.5f * Dp; typeface = Typeface.create(Typeface.DEFAULT, 500, false) }
        canvas.drawText("9:41", 28 * Dp, 28 * Dp, ink)
        canvas.drawText("100", root.width - 28 * Dp - ink.measureText("100"), 28 * Dp, ink)
        return one
    }

    internal fun Phone.look(name: String) = File(folder, "$name.png").outputStream().use { picture(1f).compress(Bitmap.CompressFormat.PNG, 90, it) }.let { }
    internal fun Phone.film() { File(folder, "film").mkdirs(); File(folder, "film/%04d.jpg".format(count++)).outputStream().use { picture(0.5f).compress(Bitmap.CompressFormat.JPEG, 92, it) } }

    internal fun chats(font: Float = 1f, mode: ThemeMode = ThemeMode.Dark, language: String? = null, use: Phone.(StandInMac) -> Unit) = StandInMac(label = "Studio").use { mac ->
        fun ago(minutes: Long) = Instant.now().minusSeconds(minutes * 60).toString()
        mac.projects = listOf("p" to "Shop", "q" to "Website").map { (id, name) -> """{"id":"$id","title":"$name","workspaceRoot":"/Users/sam/${name.lowercase()}","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""" }
        // The one that asks, as Home has it.
        val run = """"id":"w-r","ordinal":1,"status":"running","userMessageId":"u1","requestedAt":"${ago(6)}","startedAt":"${ago(6)}""""
        fun item(id: String, at: Int, more: String) = """{"visibility":"local","sourceThreadId":"w","sourceItemId":"$id","item":{"id":"$id","threadId":"w","runId":"w-r","ordinal":$at,"status":"completed","startedAt":"${ago(5)}","updatedAt":"${ago(5)}","completedAt":"${ago(5)}",$more}}"""
        mac.thread(
            "w", """{"title":"New start page","projectId":"q","status":"running","activityRunStatus":"running","activeRunId":"w-r","latestRunId":"w-r","activityRunStartedAt":"${ago(6)}","latestRunStartedAt":"${ago(6)}","updatedAt":"${ago(0)}","pendingRuntimeRequest":{"id":"w-q","kind":"command","createdAt":"${ago(2)}"}}""",
            """{"runs":[{$run}],"runtimeRequests":[{"id":"w-q","kind":"command","status":"pending","createdAt":"${ago(2)}","responseCapability":{"type":"live"}}],"visibleTurnItems":[${item("w-1", 1, """"type":"user_message","messageId":"u1","text":"Bring the new start page online","createdBy":"user","inputIntent":"turn_start","attachments":[]""")},${item("w-2", 2, """"type":"assistant_message","messageId":"m2","text":"The new page is in place and loads in 0.8 seconds. Two old pictures are left. May I delete them?","streaming":false""")},{"visibility":"local","sourceThreadId":"w","sourceItemId":"w-q","item":{"id":"w-q","threadId":"w","runId":"w-r","ordinal":3,"status":"in_progress","updatedAt":"${ago(2)}","requestId":"w-q","type":"approval_request","requestKind":"command","prompt":"rm public/start-old-1.png public/start-old-2.png"}}]}""",
        )
        val talk = Talk(mac, "s", "Faster settings page").apply {
            turn("Make the settings page as fast", "The page opens in 60 ms now, down from 240. All 212 tests pass.\n\nThe list is drawn once and every page keeps its own state, so nothing is made twice.\n\nOne thing is left for you: pictures load after the words. I'd leave it.")
            turn("Why does the list stutter?", "Two rows of the list were drawn again for every new message. Each keeps its own state now.\n\nI measured it on the phone: 0 of 1,900 frames were late.\n\nThe same rows stand in the search, so that is smooth as well.")
            starts(); said("Do the same for issues")
            answers("Issues and pull requests share the same rows, so both are done. The largest list opens in 74 ms.")
            ran("npm test", "running", key = "test"); tell(row = ""","activityRunStartedAt":"${ago(14)}","latestRunStartedAt":"${ago(14)}"""")
        }
        Talk(mac, "r", "Round the tax once").apply { turn("Round the tax once", "It is rounded once now, at the end."); tell() }
        finish = { talk.ran("npm test", key = "test"); talk.answers("All 212 tests pass. It stands under “Speed” in the notes, with the numbers before and after."); talk.ends(); talk.tell() }
        RuntimeEnvironment.setFontScale(font)
        if (language != null) (RuntimeEnvironment.getApplication() as VitaApp).graph.prefs[DevicePrefs.language] = language
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = mode
            join(mac)
            bars()
            until("the chats") { graph.environments.connections.value!!.first().shell.value.threads.size == 3 }; turn(900)
            use(mac)
            end()
        }
    }

    internal var finish: () -> Unit = {}
    internal fun Phone.bars() = ViewCompat.dispatchApplyWindowInsets(activity.window.decorView, WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (Clock * Dp).toInt(), 0, 0)).setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (20 * Dp).toInt())).build()).let { }
    internal fun Phone.chat(mac: StandInMac, id: String) { follow("vitacode://threads/${mac.id}/$id"); until("the chat") { (workspace.main.top as? Route.Thread)?.threadId == id }; bars(); turn(2_500) }
}

class HeaderPicturesDark : HeaderPictures() {
    @Test fun pictures() = chats { mac ->
        val hand = Hand(this)
        go("Pull requests"); bars(); turn(1_200); look("place")
        val water = Offset(600f, 100 * Dp)
        repeat(24) { frame(33); film() }
        hand.down(water); repeat(5) { frame(33); film() }; hand.up(water)
        repeat(40) { frame(16); if (it % 2 == 0) film() }; turn(500); look("card"); repeat(20) { frame(33); film() }
        back(0); repeat(20) { frame(33); film() }; go("Home"); turn(600)

        chat(mac, "s"); look("works")
        repeat(40) { frame(33); film() }
        val high = (Clock + 30) * Dp
        hand.down(Offset(840f, high)); repeat(3) { frame() }
        repeat(24) { at -> hand.move(Offset(840f - 25f * (at + 1), high)); frame(25); film(); if (at == 5 || at == 11 || at == 17 || at == 23) look("between-$at") }
        hand.up(Offset(240f, high)); repeat(34) { frame(16); if (it % 2 == 0) film() }; turn(1_200); look("waits")
        repeat(30) { frame(33); film() }
        hand.down(Offset(240f, high)); repeat(20) { hand.move(Offset(240f + 38f * (it + 1), high)); frame(25); film() }; hand.up(Offset(1_000f, high))
        repeat(34) { frame(16); if (it % 2 == 0) film() }; turn(900)

        val middle = Offset(540f, 800f)
        hand.down(middle); repeat(30) { at -> hand.move(middle + Offset(0f, 9f * (at + 1))); frame(25); film() }; repeat(12) { hand.move(middle + Offset(0f, 270f)) }; hand.up(middle + Offset(0f, 270f)); repeat(14) { frame(33); film() }
        turn(900); look("reads"); repeat(12) { frame(33); film() }
        repeat(3) { hand.swipe(Offset(540f, 1_300f), Offset(540f, 500f), 10); repeat(8) { frame(33); film() } }
        finish(); repeat(110) { frame(33); film() }; turn(900); look("rest")
    }
}

class HeaderPicturesLight : HeaderPictures() {
    @Test fun pictures() = chats(mode = ThemeMode.Light) { mac -> go("Pull requests"); bars(); turn(1_200); Hand(this).tap(Offset(600f, 100 * Dp)); turn(900); look("light-card"); back(700); chat(mac, "s"); look("light-works"); chat(mac, "w"); look("light-waits") }
}

@Config(sdk = [32], qualifiers = "w320dp-h640dp-420dpi")
class HeaderPicturesSmall : HeaderPictures() {
    @Test fun pictures() = chats(font = 2f) { mac ->
        go("Pull requests"); bars(); turn(1_200); Hand(this).tap(Offset(400f, 100 * Dp)); turn(900); look("small-card"); back(700)
        chat(mac, "s"); look("small-works")
        repeat(2) { Hand(this).swipe(Offset(400f, 500f), Offset(400f, 900f), 12); turn(500) }; turn(900); look("small-reads")
    }
}

class HeaderPicturesGerman : HeaderPictures() {
    @Test fun pictures() = chats(language = "de") { mac ->
        chat(mac, "s"); Hand(this).run { val from = Offset(540f, 800f); down(from); repeat(30) { move(from + Offset(0f, 9f * (it + 1))) }; repeat(12) { move(from + Offset(0f, 270f)) }; up(from + Offset(0f, 270f)) }; turn(900); look("german-reads")
        follow("vitacode://settings"); bars(); turn(1_500); Hand(this).tap(Offset(600f, 100 * Dp)); turn(900); look("german-card")
    }
}

@Config(sdk = [32], qualifiers = "w1000dp-h800dp-420dpi")
class HeaderPicturesTablet : HeaderPictures() {
    @Test fun pictures() = chats { mac -> chat(mac, "s"); look("tablet") }
}
