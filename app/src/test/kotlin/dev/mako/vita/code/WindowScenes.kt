package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.memory.MemoryCache
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.sign.TilePrefs
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.time.Instant
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home with projects of every kind, whose own icons come from their computer, to look at beside the drawing of the window. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class WindowScenes(private val name: String, private val show: TileShow, private val dark: Boolean) {
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    private fun ago(minutes: Long) = Instant.now().minusSeconds(minutes * 60).toString()

    private fun icon(draw: Canvas.(Paint) -> Unit): Bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also { Canvas(it).draw(Paint(Paint.ANTI_ALIAS_FLAG)) }

    private fun Canvas.square(paint: Paint, color: Int) { paint.color = color; drawRoundRect(RectF(0f, 0f, 128f, 128f), 32f, 32f, paint) }

    private val icons = mapOf(
        "settings" to icon { square(it, Color.rgb(14, 138, 125)); it.color = Color.WHITE; it.textSize = 84f; it.isFakeBoldText = true; it.textAlign = Paint.Align.CENTER; drawText("S", 64f, 94f, it) },
        "tax" to icon { square(it, Color.rgb(23, 23, 27)); it.color = Color.rgb(255, 211, 78); drawPath(Path().apply { moveTo(72f, 20f); lineTo(35f, 72f); lineTo(62f, 72f); lineTo(55f, 109f); lineTo(93f, 55f); lineTo(66f, 55f); close() }, it) },
        "islands" to icon { it.color = Color.rgb(255, 122, 69); it.style = Paint.Style.STROKE; it.strokeWidth = 24f; it.strokeCap = Paint.Cap.ROUND; drawArc(RectF(20f, 20f, 108f, 108f), -30f, 270f, false, it); it.style = Paint.Style.FILL; drawCircle(64f, 64f, 16f, it) },
        "night" to icon { it.color = Color.rgb(20, 20, 24); drawCircle(64f, 64f, 56f, it) },
    )

    private fun mac() = StandInMac().apply {
        projects = listOf("settings" to "", "website" to "", "print" to ""","projectIcon":{"kind":"emoji","emoji":"🧾"}""", "tax" to "", "footer" to "", "islands" to "", "night" to "").map { (id, more) -> """{"id":"$id","title":"$id","workspaceRoot":"/Users/sam/$id","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"$more}""" }
        answers["assets.createUrl"] = { asked ->
            val file = icons.keys.firstOrNull { "/$it\"" in asked.toString() } ?: throw Refusal("AssetWorkspaceAssetNotFoundError", "Not found")
            json("""{"relativeUrl":"/api/assets/key/$file.png","expiresAt":${System.currentTimeMillis() + 3_000_000},"fileRevision":"1"}""")
        }
        works("one", "Faster settings page", "settings", 14)
        works("two", "New start page", "website", 3, ""","pendingRuntimeRequest":{"id":"two-q","kind":"command","createdAt":"${ago(1)}"}""")
        works("three", "Receipt as PDF", "print", 2)
        rests("four", "Round the tax once", "tax", 125, "Rounded only at the end")
        rests("five", "Colours of the footer", "footer", 245, "The contrast holds everywhere", "codex")
        thread("six", """{"title":"Shipping for islands","projectId":"islands","status":"failed","lastError":"The price list could not be read","latestRunId":"six-r","latestRunRequestedAt":"${ago(309)}","latestRunStartedAt":"${ago(309)}","latestRunCompletedAt":"${ago(300)}","latestUserMessageAt":"${ago(309)}","updatedAt":"${ago(300)}","lastVisitedAt":"${ago(305)}"}""")
        rests("seven", "A dark round sign", "night", 420, "It can be seen in both looks", "codex")
    }

    private fun StandInMac.works(id: String, title: String, project: String, minutes: Long, more: String = "") =
        thread(id, """{"title":"$title","projectId":"$project","status":"running","activityRunStatus":"running","activeRunId":"$id-r","latestRunId":"$id-r","activityRunStartedAt":"${ago(minutes)}","latestRunStartedAt":"${ago(minutes)}","updatedAt":"${ago(0)}","latestVisibleMessage":{"id":"$id-m","role":"assistant","text":"Running the tests","updatedAt":"${ago(0)}"}$more}""", """{"runs":[{"id":"$id-r","ordinal":1,"status":"running","requestedAt":"${ago(minutes)}","startedAt":"${ago(minutes)}"}]}""")

    private fun StandInMac.rests(id: String, title: String, project: String, minutes: Long, said: String, agent: String = "claudeAgent") =
        thread(id, """{"title":"$title","projectId":"$project","providerInstanceId":"$agent","status":"completed","latestRunId":"$id-r","latestRunRequestedAt":"${ago(minutes + 9)}","latestRunStartedAt":"${ago(minutes + 9)}","latestRunCompletedAt":"${ago(minutes)}","latestUserMessageAt":"${ago(minutes + 9)}","updatedAt":"${ago(minutes)}","lastVisitedAt":"${ago(0)}","latestVisibleMessage":{"id":"$id-m","role":"assistant","text":"$said","updatedAt":"${ago(minutes)}"}}""", """{"runs":[{"id":"$id-r","ordinal":1,"status":"completed","requestedAt":"${ago(minutes + 9)}","startedAt":"${ago(minutes + 9)}","completedAt":"${ago(minutes)}"}]}""")

    @Test
    fun picture() = mac().use { mac ->
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = if (dark) ThemeMode.Dark else ThemeMode.Light
            graph.prefs[TilePrefs.show] = show
            val computer = join(mac)
            // As if they had been seen before. Robolectric cannot decode a picture on the thread that loads them.
            icons.forEach { (file, picture) -> SingletonImageLoader.get(activity).memoryCache!![MemoryCache.Key("${AssetRef.projectIcon(computer.id, "/Users/sam/$file", null)}1")] = MemoryCache.Value(picture.asImage()) }
            until("the threads") { sees("A dark round sign") }
            turn(3_000)
            shot("window-$name")
            more(mac)
            end()
        }
    }

    internal open fun Phone.more(mac: StandInMac) = Unit
}

class WindowSceneDark : WindowScenes("list-dark", TileShow.SignProgress, true) {
    /** The menu comes out of the first row, frame by frame. */
    override fun Phone.more(mac: StandInMac) {
        val hand = Hand(this)
        val at = Offset(500f, 640f)
        hand.down(at)
        repeat(28) { frame() }
        repeat(10) { shot("window-menu-$it"); repeat(4) { frame() } }
        hand.up(at)
    }
}

class WindowSceneLight : WindowScenes("list-light", TileShow.SignProgress, false)

class WindowSceneAgentDark : WindowScenes("agent-dark", TileShow.Agent, true) {
    override fun Phone.more(mac: StandInMac) {
        for ((id, what) in listOf("one" to "works", "two" to "waits", "six" to "failed", "five" to "rests")) { follow("vitacode://threads/${mac.id}/$id"); turn(2_500); shot("window-head-$what") }
    }
}

class WindowSceneAgentLight : WindowScenes("agent-light", TileShow.Agent, false)
