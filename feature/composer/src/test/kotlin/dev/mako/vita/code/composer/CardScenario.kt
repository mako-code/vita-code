package dev.mako.vita.code.composer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.File
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun levels(vararg all: String) = all.joinToString { """{"id":"$it","label":"${it.replaceFirstChar(Char::uppercase)}"${if (it == "high") ""","isDefault":true""" else ""}}""" }
private val four = """{"id":"effort","label":"Reasoning","type":"select","options":[${levels("low", "medium", "high", "max")}]}"""
private val two = """{"id":"effort","label":"Reasoning","type":"select","options":[${levels("low", "high")}]}"""

private fun model(slug: String, name: String, options: String = four, more: String = "") =
    """{"slug":"$slug","name":"$name","isCustom":false,"capabilities":{"optionDescriptors":[$options${if (options.isEmpty()) "" else ","}{"id":"fastMode","label":"Fast mode","type":"boolean"}]}$more}"""

private fun limits(used: Int, days: Long) = """"usageLimits":{"windows":[{"id":"seven_day","label":"Week","usedPercent":$used,"resetsAt":"${Instant.now().plusSeconds(days * 86_400)}"}]}"""

private val claude = StandInMac.provider("claude", "claudeAgent", "Claude", """"models":[${model("opus", "Claude Opus 5.6", more = ""","isDefault":true""")},${model("haiku", "Claude Haiku 5.5", options = "")},${model("sonnet", "Claude Sonnet 5.6")}],${limits(44, 2)}""")
private val codex = StandInMac.provider(
    "codex", "codex", "Codex",
    """"models":[${model("astra", "GPT-6.3-Astra", more = ""","isDefault":true""")},${model("sol", "GPT-6.2-Sol", two)},${model("terra", "GPT-6.1 Terra")},${model("luna", "GPT-6-Luna")},${(1..6).joinToString { model("old$it", "GPT-5.$it", more = ""","isLegacy":true""") }}],${limits(29, 3)}""",
)
private val neon = StandInMac.provider("neon", "gemini", "Gemini", """"models":[${model("neon", "Gemini 4 Neon", more = ""","isDefault":true""")}],${limits(91, 1)}""")

/** What the computer offers, with [favorites] in this order. */
private fun offers(favorites: String, vararg agents: String = arrayOf(claude, codex, neon)) = json(
    """{"settings":{"favorites":[${favorites.split(' ').filter { it.isNotEmpty() }.joinToString { """{"provider":"${it.substringBefore(':')}","model":"${it.substringAfter(':')}"}""" }}]},"providers":[${agents.joinToString()}]}""",
)

internal const val Three = "claude:opus codex:astra neon:neon"
private const val Session = """{"modelSelection":{"instanceId":"claude","model":"opus"},"providerInstanceId":"claude"}"""

/** Everything the cards over the message box are tried with: a finger, the back gesture, and pictures of the way. */
internal abstract class CardTest(look: String = "") : WritingTest(look = look) {

    val now = NowState()

    fun open(thread: String = Session, parts: String = "{}", chip: String = "Opus 5.6") = with(stage) {
        mac.thread("t", thread, parts)
        show {
            Box(Modifier.fillMaxSize()) {
                Text((1..12).joinToString("\n\n") { "Both come from the same place: the tax is rounded for each line and once more for the sum." }, Vita.type.body, Modifier.padding(24.dp))
                Box(Modifier.align(Alignment.BottomCenter)) { ChatDock(host.id, "t", host.thread("t"), now) }
            }
        }
        until("the chip") { words().any { chip in it } }; turn(400)
    }

    fun offer(favorites: String, vararg agents: String = arrayOf(claude, codex, neon)) { mac.config = offers(favorites, *agents); stage.turn(500) }
    fun card() = with(stage) { tap("Model:", exact = false); until("the card") { sees("All models") }; turn(700) }
    fun shut() = with(stage) { tap("Close"); until("closed") { !sees("All models") }; turn(300) }
    fun saved() = mac.asked("thread.model-selection.set").map { it["modelSelection"].obj()!!["model"].str() }

    /** A quick touch on [text], after which nothing is waited for. */
    fun touched(text: String) = stage.place(text).center.let { at ->
        finger(MotionEvent.ACTION_DOWN, at.x, at.y); stage.turn(1)
        finger(MotionEvent.ACTION_UP, at.x, at.y)
    }

    private fun picture(size: Float, share: Float): Bitmap = stage.window().let { root ->
        val high = root.height * share
        Bitmap.createBitmap((root.width * size).toInt(), (high * size).toInt(), Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it).apply { scale(size, size); translate(0f, high - root.height) }) }
    }

    /** Every second picture of what [act] begins, or all of them, beside each other. Only the lower [share] of the screen. */
    fun strip(name: String, count: Int = 32, during: (Int) -> Unit = {}, all: Boolean = false, size: Float = Small, share: Float = 1f, act: () -> Unit) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File)
        val film = ArrayList<Bitmap>()
        act()
        repeat(count) { during(it); stage.turn(1); if (folder != null && (all || it % 2 == 0)) film += picture(size, share) }
        if (folder == null) return
        val (wide, high) = film.first().run { width + 6 to height + 6 }
        val across = if (size > Small) 5 else 8
        val sheet = Bitmap.createBitmap(wide * across, high * ((film.size + across - 1) / across), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { if (all) drawColor(0xFFFF00FF.toInt()) }
        film.forEachIndexed { index, one -> canvas.drawBitmap(one, index % across * wide.toFloat(), index / across * high.toFloat(), null) }
        folder.mkdirs()
        File(folder, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private var down = 0L
    fun finger(action: Int, x: Float, y: Float) {
        if (action == MotionEvent.ACTION_DOWN) down = SystemClock.uptimeMillis()
        activity.dispatchTouchEvent(MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0))
    }

    val activity: ComponentActivity get() = generateSequence(stage.window().context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<ComponentActivity>().firstOrNull()
        ?: Stage::class.java.getDeclaredField("activity").apply { isAccessible = true }.get(stage) as ComponentActivity

    fun holdBack(progress: Float) = activity.onBackPressedDispatcher.run {
        dispatchOnBackStarted(BackEventCompat(0f, 900f, 0f, BackEventCompat.EDGE_LEFT)); stage.turn(40)
        dispatchOnBackProgressed(BackEventCompat(300f, 900f, progress, BackEventCompat.EDGE_LEFT)); stage.turn(80)
    }

    private companion object { const val Small = 0.3f }
}

/** One card for the model, its effort and its rights, and everything a touch in it does. */
internal class ModelCardTest : CardTest() {
    @Test
    fun `choosing a model`() = with(stage) {
        offer(Three); open()
        type("Now the same for the settings page"); turn(300)
        strip("glide-open") { touched("Model:") }; turn(500)
        assertTrue("the favorites and nothing else: ${words()}", listOf("Opus 5.6", "GPT-6.3-Astra", "Gemini 4 Neon").all { "$it" in words().joinToString() } && !sees("Haiku") && !sees("Sol"))
        assertTrue("what is left is said once for each", sees("Claude Opus 5.6, 56% left") && sees("Gemini 4 Neon, 9% left"))

        // A choice counts at once, and nothing below the scene moves.
        val before = place("All models")
        strip("glide-choose") { touched("GPT-6.3-Astra") }
        until("it is chosen") { sees("Model: GPT-6.3-Astra") }; turn(500); assertEquals(before, place("All models")); assertTrue(sees("What the agent may do"))
        // The effort goes for a model that has none, and the tiles stay where they are.
        offer("$Three claude:haiku"); turn(500); val tile = place("Claude Opus 5.6, 56% left")
        strip("effort-goes") { touched("Claude Haiku 5.5, 56% left") }; turn(500)
        assertEquals("the tiles stay under the finger", tile, place("Claude Opus 5.6, 56% left"))

        // A finger slides along and chooses where it lets go. One that only passes by chooses nothing.
        val from = place("Claude Haiku 5.5, 56% left").center; val to = place("GPT-6.3-Astra, 71% left").center; 
        finger(MotionEvent.ACTION_DOWN, from.x, from.y); turn(20)
        for (step in 1..10) { finger(MotionEvent.ACTION_MOVE, from.x + (to.x - from.x) * step / 10, from.y); turn(16) }
        finger(MotionEvent.ACTION_UP, to.x, to.y); turn(700); assertTrue(sees("Model: GPT-6.3-Astra"))
        finger("Claude Opus 5.6, 56% left", 2f, -60f); assertTrue("a finger that scrolls", sees("Model: GPT-6.3-Astra"))
        shut(); assertTrue("the message is still there", sees("Now the same for the settings page"))
    }
}

/** Only the next message can switch the account, even where the model stays the same. */
internal class AccountSelectionTest : CardTest("+w380dp-h806dp-420dpi") {
    private val chat = StandInMac.provider("managed", "codex", "ChatGPT - Work", """"models":[${model("astra", "GPT-6.3-Astra")}]""")
    private val work = StandInMac.provider("work", "codex", "Work CLI", """"models":[${model("astra", "GPT-6.3-Astra")}],${limits(36, 3)}""")
    private val row = """{"modelSelection":{"instanceId":"codex","model":"astra"},"providerInstanceId":"work"}"""

    /** Sample the ribbon beside or above the level, away from the words and the slider. */
    private fun checkWave(last: String) = with(stage) {
        val slider = place("Reasoning")
        assertEquals("the whole slider clears the keyboard", lies("Reasoning").height, slider.height, 1f)
        val top = place(last).bottom
        val left = slider.center.x
        assertTrue("the wave has room between the account and slider", top < slider.top)
        val waveHeight = (slider.top - top).toInt()
        val pixels = Bitmap.createBitmap((slider.width * 0.4f).toInt(), (slider.bottom - top).toInt(), Bitmap.Config.ARGB_8888)
        try {
            window().draw(Canvas(pixels).apply { translate(-left, -top) })
            val samples = IntArray(pixels.width * waveHeight)
            pixels.getPixels(samples, 0, pixels.width, 0, 0, pixels.width, waveHeight)
            val lit = samples.count { android.graphics.Color.green(it) - android.graphics.Color.red(it) > 20 }
            assertTrue("there is a wave above the slider, found $lit lit pixels", lit > samples.size / 100)
            // At High the white thumb sits in the right half. The scroll fade must not dim its lower edge.
            val low = waveHeight + (slider.height * 0.76f).toInt()
            val brightest = (0 until pixels.width).maxOf { android.graphics.Color.red(pixels.getPixel(it, low)) }
            assertTrue("the slider thumb is clear of the fade, brightest red channel was $brightest", brightest >= 250)
        } finally {
            pixels.recycle()
        }
    }

    @Test fun `a slow drag only saves the reasoning level where it ends`() = with(stage) {
        offer("codex:astra managed:astra", codex, chat, work)
        open(row, "{${StandInMac.Finished}}", "GPT-6.3-Astra")
        card()
        val bar = place("Reasoning")
        fun point(action: Int, x: Float) = finger(action, bar.left + x * bar.width, bar.center.y)
        point(MotionEvent.ACTION_DOWN, 0.63f)
        point(MotionEvent.ACTION_MOVE, 0.13f)
        turn(100)
        point(MotionEvent.ACTION_CANCEL, 0.13f)
        turn(550)
        assertTrue("an interrupted slide saves nothing", saved().isEmpty())
        point(MotionEvent.ACTION_DOWN, 0.63f)
        point(MotionEvent.ACTION_MOVE, 0.4f)
        turn(600)
        assertTrue("a pause in the middle must not change the chat", saved().isEmpty())
        point(MotionEvent.ACTION_MOVE, 0.13f)
        turn(600)
        assertTrue("the choice waits for release", saved().isEmpty())
        point(MotionEvent.ACTION_UP, 0.13f)
        until("the final choice") { saved().isNotEmpty() }
        val model = mac.asked("thread.model-selection.set").single()["modelSelection"].obj()!!
        assertEquals("codex", model["instanceId"].str())
        assertEquals("low", model["options"].arr()!!.first { it.obj()!!["id"].str() == "effort" }.obj()!!["value"].str())
    }

    @Test fun `the model chip previews effort and a cancelled slide changes nothing`() = with(stage) {
        offer("codex:astra managed:astra", codex, chat, work)
        open(row, "{${StandInMac.Finished}}", "GPT-6.3-Astra")
        val chip = place("Model:").center
        fun drag(end: Int) {
            finger(MotionEvent.ACTION_DOWN, chip.x, chip.y)
            turn(750)
            finger(MotionEvent.ACTION_MOVE, chip.x + 185f, chip.y)
            turn(600)
            assertTrue("the chip follows the finger: ${spoken()}", sees("Model: GPT-6.3-Astra, Max"))
            assertTrue("no update while held", saved().isEmpty())
            finger(end, chip.x + 185f, chip.y)
            turn(650)
        }
        drag(MotionEvent.ACTION_CANCEL)
        assertTrue("cancelled", saved().isEmpty() && sees("Model: GPT-6.3-Astra, High"))
        drag(MotionEvent.ACTION_UP)
        until("the released value is saved") { saved().isNotEmpty() }
        assertEquals(listOf("astra"), saved())
        assertTrue(sees("Model: GPT-6.3-Astra, Max"))
    }

    @Test fun `a different account waits for send even when the previous session had that account`() = with(stage) {
        val failed = """{
            "runs":[{"id":"r","ordinal":1,"status":"failed","providerInstanceId":"codex","requestedAt":"${StandInMac.Then}"}],
            "turnItems":[{"id":"e","type":"error","threadId":"t","runId":"r","ordinal":2,"status":"failed",
                "updatedAt":"${StandInMac.Then}","failure":{"class":"usage_limit","message":"Limit reached"}}]
        }"""
        offer("codex:astra managed:astra", codex, chat, work)
        open(row, failed, "GPT-6.3-Astra")
        until("limit") { sees("Codex reached its limit") }
        keyboard(true)
        turn(350)
        card()
        val personal = place("GPT-6.3-Astra, Codex")
        val managed = place("GPT-6.3-Astra, ChatGPT - Work")
        val cli = place("GPT-6.3-Astra, Work CLI")
        assertTrue("accounts stay in separate rows", personal.height > 0 && personal.bottom <= managed.top && managed.bottom <= cli.top)
        assertEquals("the CLI account clears the keyboard", personal.height, cli.height, 1f)
        touched("GPT-6.3-Astra, Work CLI, 64% left")
        turn(700)
        assertEquals("work", draft().model?.instanceId)
        checkWave("GPT-6.3-Astra, Work CLI")
        shot("account-wave")
        val bar = place("Reasoning")
        finger(MotionEvent.ACTION_DOWN, bar.right - 20f, bar.center.y)
        turn(20)
        finger(MotionEvent.ACTION_UP, bar.right - 20f, bar.center.y)
        turn(500)
        assertTrue("the live session must not change", saved().isEmpty())
        assertFalse("limit controls stay out of the picker", sees("Codex reached its limit"))
        shut()
        type("Continue")
        assertTrue("the chosen account stays visible", sees("Work CLI"))
        assertTrue("the old limit belongs to the old account", sees("Codex reached its limit"))
        tap("Send")
        until("delivered") { mac.asked("message.dispatch").isNotEmpty() }
        val sent = mac.asked("message.dispatch").single()
        assertEquals("Continue", sent["text"].str())
        val model = sent["modelSelection"].obj()!!
        assertEquals("work", model["instanceId"].str())
        assertEquals("astra", model["model"].str())
        assertEquals("max", model["options"].arr()!!.first { it.obj()!!["id"].str() == "effort" }.obj()!!["value"].str())
    }

    @Test fun `choosing an account before typing keeps the picker in view until send`() = with(stage) {
        offer("codex:astra managed:astra", codex, chat, work)
        open(row, "{${StandInMac.Finished}}", "GPT-6.3-Astra")
        card()
        val account = "GPT-6.3-Astra, Work CLI"
        touched("$account, 64% left")
        turn(350)
        val heading = place("All models").height
        val height = place(account).height
        assertTrue("the account is visible before typing", height > 0 && heading > 0)
        type("Continue")
        keyboard(true)
        turn(600)
        assertEquals("All models stays above the account rows", heading, place("All models").height, 1f)
        assertEquals("the first choice stays on screen", height, place("GPT-6.3-Astra, Codex").height, 1f)
        assertEquals("the whole selected row stays on screen", height, place(account).height, 1f)
        assertEquals("work", draft().model?.instanceId)
        tap("Send")
        until("the message leaves and the picker closes") { mac.asked("message.dispatch").isNotEmpty() && !sees("All models") }
        val sent = mac.asked("message.dispatch").single()
        assertEquals("Continue", sent["text"].str())
        assertEquals("work", sent["modelSelection"].obj()!!["instanceId"].str())
    }

    @Test fun `typing keeps the lower controls visible after scrolling to them`() = with(stage) {
        offer("neon:neon codex:astra managed:astra", neon, codex, chat, work)
        val active = row.dropLast(1) + ""","activeProviderThreadId":"pt"}"""
        val linked = """{"id":"pt","appThreadId":"t","instanceId":"codex","supportsProviderSwitchingViaHandoff":true}"""
        open(active, """{${StandInMac.Finished},"providerThreads":[$linked]}""", "GPT-6.3-Astra")
        card()
        val account = "GPT-6.3-Astra, Work CLI"
        val end = "Plan first"
        assertTrue("with an empty draft both ends fit", place("All models").height > 0 && place(end).height == lies(end).height)
        type("Check the layout.\nCheck the spacing.\nTry a narrow phone.\nTest the keyboard.\nReport any problems.")
        turn(450)
        assertTrue("the longer draft requires scrolling", place(end).height == 0f)
        drag(account, -290f)
        turn(350)
        val height = place(end).height
        assertTrue("scrolled to the bottom", height > 0 && place("All models").height == 0f)
        type("Continue")
        keyboard(true)
        turn(600)
        assertEquals("the bottom stays visible", height, place(end).height, 1f)
        drag(end, 420f)
        turn(400)
        assertTrue("can scroll back to the model list", place("All models").height > 0)
        checkWave(account)
        shot("mixed-wave")
    }

    @Test fun `a sign out while waiting returns the message without trying either account`() = with(stage) {
        offer("codex:astra work:astra", codex, work)
        open(row, "{${StandInMac.Finished}}", "GPT-6.3-Astra")
        val message = OutgoingMessage(text = "Continue", model = ModelSelection("work", "astra"), compactFirst = true)
        val entry = wait { graph.outbox.send(host.id, "t", message, held = true) }
        offer("codex:astra work:astra", codex, work.replace("\"authenticated\"", "\"unauthenticated\""))
        until("sign out") { host.config.value?.providers?.last()?.auth?.status == "unauthenticated" }
        wait { graph.outbox.hold(entry.id, false) }
        until("delivery resolved") { graph.outbox.entries.value.none { it.id == entry.id } }
        assertTrue(mac.asked("message.dispatch").isEmpty())
        assertEquals(message.text, draft().string)
        assertEquals(message.model, draft().model)
        val issue = "Work CLI is signed out."
        assertEquals(issue, graph.outbox.refusalOf(entry.id))
        until("the reason and the recovery action") { sees(issue) && sees("Choose a model") }
        assertEquals(1, words().count { it == issue })
        assertFalse(sees("Message not sent. Draft saved."))
        assertFalse(canTap("Send"))
        offer("codex:astra work:astra", codex, work)
        until("the account is ready again") { canTap("Send") }
        assertFalse(sees(issue))
        assertTrue(sees("Message not sent. Draft saved."))
        assertEquals(message.text, draft().string)
        assertTrue(mac.asked("message.dispatch").isEmpty())
        tap("Send")
        until("the explicit retry") { mac.asked("message.dispatch").isNotEmpty() }
        val sent = mac.asked("message.dispatch").single()
        assertEquals("work", sent["modelSelection"].obj()!!["instanceId"].str())
        assertEquals(message.text, sent["text"].str())
        until("the saved draft notice leaves") { !sees("Message not sent. Draft saved.") }
    }

    @Test fun `a sign out during compaction keeps the actual message on the phone`() = with(stage) {
        offer("codex:astra work:astra", codex, work)
        open(row, "{${StandInMac.Finished}}", "GPT-6.3-Astra")
        val held = java.util.concurrent.CountDownLatch(1)
        mac.answers["message.dispatch"] = {
            if (it["text"].str() == "/compact") held.await(10, java.util.concurrent.TimeUnit.SECONDS)
            json("""{"sequence":2}""")
        }
        try {
            val message = OutgoingMessage(text = "Continue", model = ModelSelection("work", "astra"), compactFirst = true)
            val queued = wait { graph.outbox.send(host.id, "t", message) }
            until("first compact command") { mac.asked("message.dispatch").isNotEmpty() }
            offer("codex:astra work:astra", codex, work.replace("\"authenticated\"", "\"unauthenticated\""))
            until("sign out") { host.config.value?.providers?.last()?.auth?.status == "unauthenticated" }
            held.countDown()
            until("delivery resolved") { graph.outbox.entries.value.none { it.id == queued.id } }
            assertEquals(listOf("/compact"), mac.asked("message.dispatch").map { it["text"].str() })
            assertEquals(message.text, draft().string)
            assertEquals(message.model, draft().model)

            until("the recovery action") { canTap("Choose a model") }
            tap("Choose a model")
            until("the other account") { words().any { "GPT-6.3-Astra, Codex" in it } }
            tap("GPT-6.3-Astra, Codex", exact = false)
            shut()
            until("ready to retry") { canTap("Send") }
            assertFalse(sees("Work CLI is signed out."))
            assertEquals(1, mac.asked("message.dispatch").size)
            tap("Send")
            until("retry on Codex") { mac.asked("message.dispatch").size > 1 }
            val retry = mac.asked("message.dispatch").drop(1).single()
            assertEquals(message.text, retry["text"].str())
            assertEquals("codex", retry["modelSelection"].obj()!!["instanceId"].str())
        } finally { held.countDown() }
    }
}

internal class CompactSettingsTest : CardTest("+w320dp-h640dp-320dpi") {
    @Test fun `secondary choices share two rows and opening a provider option does not change it`() = with(stage) {
        val options = """
            $four,
            {"id":"serviceTier","label":"Service tier","type":"select","options":[
                {"id":"default","label":"Standard","isDefault":true},{"id":"flex","label":"Flexible"}]},
            {"id":"cyberAccess","label":"Cyber access","description":"Available with this account.","type":"boolean"}
        """
        val personal = StandInMac.provider(
            "codex", "codex", "Codex",
            """"models":[{"slug":"astra","name":"GPT-6.3-Astra","capabilities":{"optionDescriptors":[$options]}}]""",
        )
        offer("codex:astra", personal)
        val row = """{"modelSelection":{"instanceId":"codex","model":"astra"},"providerInstanceId":"codex","runtimeMode":"approval-required"}"""
        open(row, "{${StandInMac.Finished}}", "GPT-6.3-Astra")
        card()
        val tier = place("Service tier")
        val access = place("Cyber access")
        val permissions = place("What the agent may do")
        val plan = place("Plan first")
        assertTrue("the full picker fits", place("All models").height > 0 && plan.height > 0)
        assertTrue("the provider choices share a row", tier.right < access.left && tier.top == access.top)
        assertTrue("the chat choices share a row below them", tier.bottom < permissions.top && permissions.right < plan.left && plan.center.y in permissions.top..permissions.bottom)
        assertTrue("Standard" in states() && "Off" in states())
        shot("model-buttons")
        val before = draft().model
        tap("Cyber access"); turn(450)
        assertTrue("the provider explains the choice", sees("Available with this account."))
        assertEquals("opening the control cannot grant access", before, draft().model)
        tap("Off"); turn(800)
        tap("Service tier"); turn(450)
        tap("Flexible"); turn(800)
        assertTrue("the tier shows its override: ${states()}", "Flexible, Changed from Standard" in states() && canTap("Reset overrides"))
        assertEquals("the adjacent control stays put", access, place("Cyber access"))
        assertEquals("the reset action must not push planning out of view", plan, place("Plan first"))
        tap("Reset overrides"); turn(500)
        assertTrue("Standard" in states() && "Off" in states() && !sees("Reset overrides"))
        tap("Plan first"); turn(450)
        assertEquals(true, draft().plan)
        assertEquals("the toggle stays under the finger", plan, place("Plan first"))
        shot("planning-on")
    }
}

/** As many tiles as there are favorites. */
internal class ModelTilesTest : CardTest() {
    @Test
    fun `one to seven favorites`() = with(stage) {
        val counts = mapOf(1 to "claude:opus", 2 to "claude:opus codex:astra", 3 to Three, 4 to "$Three codex:sol", 7 to "codex:astra neon:neon codex:sol codex:terra codex:luna claude:haiku claude:opus")
        offer(Three); open()
        for ((count, favorites) in counts) {
            offer(favorites); card(); shot("tiles-$count")
            assertEquals("$count tiles", count, spoken().count { "% left" in it })
            val chosen = place("Claude Opus 5.6"); assertTrue("the chosen one is in sight: $chosen", chosen.left >= 0f && chosen.right <= window().width)
            shut()
        }
        // No favorite at all: three. One in use that is none stands first.
        offer(""); card(); shot("tiles-none"); assertEquals(3, spoken().count { "% left" in it }); shut()
        offer("codex:astra neon:neon"); card(); shot("tiles-in-use"); assertTrue(place("Claude Opus 5.6").left < place("GPT-6.3-Astra").left); shut()
        // Two accounts, one of them signed out, an old agent without limits.
        val work = claude.replace("\"instanceId\":\"claude\"", "\"instanceId\":\"work\"").replace("\"displayName\":\"Claude\"", "\"displayName\":\"Claude Work\"")
        offer("claude:opus work:opus codex:astra", claude, work, codex.replace("\"authenticated\"", "\"unauthenticated\"")); card(); shot("tiles-accounts")
        assertTrue(sees("Claude Work")); 
        tap("GPT-6.3-Astra", exact = false); assertTrue("it can't be chosen", sees("Model: Claude Opus 5.6")); turn(400); shot("tiles-why"); assertTrue("and says why: ${words()}", words().any { "Codex" in it && "GPT" !in it }); shut()
        offer("claude:opus codex:astra", claude.replace(Regex(",\"usageLimits\":\\{.*?]}"), ""), codex); card(); shot("tiles-no-limit"); shut()
        println("rows ${words()}")
    }
}

/** Every model there is, one level further in the same card. */
internal class AllModelsTest : CardTest() {
    @Test
    fun `all of them, and what can be done with them`() = with(stage) {
        offer(Three); open(); mac.answers["server.refreshProviders"] = { JsonObject(emptyMap()) }; mac.answers["server.updateSettings"] = { JsonObject(emptyMap()) }
        card(); strip("all-in") { touched("All models") }; turn(500); shot("all-claude")
        assertTrue(sees("Haiku 5.5") && sees("Default")); assertTrue("nothing that stands on the first level", !hearsOnce("What the agent may do") && !hearsOnce("Fast mode"))
        tap("Codex"); turn(500); shot("all-codex"); assertTrue(sees("71% left") && sees("Show 6 older models") && !sees("GPT-5.1"))
        tap("Show 6 older models"); until("the old ones") { sees("GPT-5.1") }; turn(300); shot("all-older"); readCard(); tap("Show fewer"); turn(300)

        // A star is there at once, and goes again when the computer says no.
        tap("Add GPT-6.2-Sol to favorites"); assertTrue(sees("Remove GPT-6.2-Sol from favorites"))
        assertEquals("true", mac.asked("server.updateSettings").last()["patch"].obj()!!["setModelFavorites"].arr()!!.single().obj()!!["favorite"].toString())
        shot("all-star")
        val no = java.util.concurrent.CountDownLatch(1)
        mac.answers["server.updateSettings"] = { no.await(20, java.util.concurrent.TimeUnit.SECONDS); throw Refusal("ServerSettingsError", "This computer keeps its settings.") }
        tap("Add GPT-6.1 Terra to favorites"); assertTrue("at once", sees("Remove GPT-6.1 Terra from favorites")); no.countDown()
        until("it is taken back") { sees("Add GPT-6.1 Terra to favorites") }; assertTrue("$toasts", toasts.any { "keeps its settings" in it })

        // The back gesture can be held, let go of and finished.
        holdBack(0.6f); shot("all-held"); activity.onBackPressedDispatcher.dispatchOnBackCancelled(); turn(500); assertTrue(sees("Show 6 older models"))
        strip("all-out") { activity.onBackPressedDispatcher.onBackPressed() }; turn(400); assertTrue(hearsOnce("What the agent may do")); shot("first-with-star")
        assertTrue("the new favorite stands with the others", sees("GPT-6.2-Sol, 71% left"))
        tap("All models"); turn(500); tap("Codex"); turn(400); strip("all-choose", 48) { place("Add GPT-6-Luna to favorites").center.let { row -> finger(MotionEvent.ACTION_DOWN, window().width * 0.4f, row.y); turn(1); finger(MotionEvent.ACTION_UP, window().width * 0.4f, row.y) } }; until("chosen") { sees("Model: GPT-6-Luna") }; turn(400)
        assertTrue("back at the first level", hearsOnce("What the agent may do") && sees("GPT-6-Luna, 71% left")); shot("first-with-luna")

        // Search looks through all agents, and the card keeps its height for as long.
        tap("All models"); turn(500); tap("Codex"); turn(500); tap("Find a model"); turn(300); keyboard(true); shot("search-empty")
        type("ne", into = "Find a model"); until("found") { sees("Gemini 4 Neon") }; shot("search"); assertTrue(!sees("GPT-6.1 Terra"))
        type("zebra", into = "Find a model"); until("nothing") { sees("No model matches “zebra”.") }; shot("search-nothing")
        keyboard(false); pressBack(); turn(400); assertTrue("Back ends the search first", sees("Show 6 older models"))
        tap("Refresh models"); until("asked") { mac.asked("server.refreshProviders").any { "refreshModels" in it } }
        shut()

        // Notes, backends, a plan, hidden ones and those that wait for an update.
        val rich = StandInMac.provider("codex", "codex", "Codex", """"models":[${model("sol", "GPT-6.2-Sol", more = ""","subProvider":"OpenAI"""")},${model("fx", "FX One", more = ""","subProvider":"Fx"""")},${model("next", "GPT-7", more = ""","subProvider":"Fx"""")}],"updateRequiredModels":[{"slug":"next","name":"GPT-7"}],"subProviders":[{"id":"fx","name":"Fx","unavailableReason":"Sign in to Fx on the computer."}]""")
            .replace("\"status\":\"authenticated\"", "\"status\":\"authenticated\",\"subscriptionSharing\":true,\"email\":\"sam@example.com\"")
        offer("codex:sol", claude, rich, neon.replace("\"authenticated\"", "\"unauthenticated\"")); card(); tap("All models"); turn(400); tap("Codex"); turn(500); shot("all-rich")
        assertTrue("${words()}", sees("Sign in to Fx on the computer.") && sees("Uses your ChatGPT plan") && sees("GPT-7"))
        assertTrue("said once: ${words()}", sees("Update Codex on that computer") && !sees("Update Codex on Studio Mac"))
        tap("Gemini"); turn(400); shot("all-signed-out"); shut()

        // More agents than fit.
        val more = (1..4).map { StandInMac.provider("more$it", "other", "Agent number $it", """"models":[${model("m$it", "Model $it")}]""") }
        offer(Three, claude, codex, neon, *more.toTypedArray()); card(); tap("All models"); turn(500); shot("all-many"); tap("Agent number 4"); turn(700); shot("all-many-last"); assertTrue(sees("Model 4"))
        shut()
        // The command opens the same card at this level, and Back closes it there.
        type("/model"); until("the command") { sees("/model") }; tap("/model", first = true); until("all of them") { sees("Agent number 1") }; turn(500); shot("by-command")
        pressBack(); assertFalse(sees("Agent number 1")); assertFalse(sees("What the agent may do"))
    }

    private fun hearsOnce(row: String) = stage.spoken().any { it == row || it.startsWith("$row, ") }
}

/** An agent with several backends, whose models the computer sends by name and not by backend. */
internal class BackendsTest : CardTest() {
    @Test
    fun `each backend has one heading, wherever its models stand`() = with(stage) {
        fun of(slug: String, name: String, backend: String?) = model(slug, name, more = backend?.let { ""","subProvider":"$it"""" }.orEmpty())
        val open = StandInMac.provider("open", "opencode", "OpenCode", """"models":[${of("a", "Aster", "North")},${of("b", "Birch", "South")},${of("c", "Cedar", "North")},${of("d", "Dune", null)},${of("e", "Elm", "South")}]""")
        offer(Three, claude, open); open(); card(); tap("All models"); turn(500); tap("OpenCode"); turn(500); shot("all-backends")
        assertEquals("${words()}", listOf(1, 1), listOf("North", "South").map { name -> words().count { it == name } })
        val rows = listOf("Dune", "North", "Aster", "Cedar", "South", "Birch", "Elm")
        assertEquals("each model under its own backend", rows, rows.sortedBy { place(it).top })
    }
}

/** What is typed changes the rows, and the best of them stand first. */
internal class BestFirstTest : CardTest() {
    @Test
    fun `with other words the list begins at its first row again`() = with(stage) {
        val many = ('A'..'Z').map { "Alpha $it" } + "Beta"
        offer(Three, claude.dropLast(1) + ""","slashCommands":[${('a'..'h').joinToString { """{"name":"other-$it"}""" }}]}""", StandInMac.provider("neon", "gemini", "Gemini", """"models":[${many.joinToString { model(it.replace(' ', '-').lowercase(), it) }}]""")); open()
        type("/other"); until("what begins with it") { sees("/other-a") && !sees("/model") }; turn(300)
        type("/"); until("more commands") { sees("/other-a") || sees("/secret") }; turn(500); shot("menu-after-less")
        assertTrue("the first command is in sight: ${words()}", sees("/model"))
        draft().clear(); turn(300)

        card(); tap("All models"); turn(500); tap("Find a model"); turn(300)
        type("beta", into = "Find a model"); until("one") { sees("Beta") && !sees("Alpha") }; turn(200)
        type("a", into = "Find a model"); until("many") { sees("Alpha") }; turn(400); shot("search-after-less")
        assertTrue("the first model is in sight: ${words()}", sees("Alpha A"))
    }
}

/** A small phone, where the card has too little room beside a keyboard. */
internal class SearchEndsTest : CardTest("+w360dp-h640dp-xhdpi") {
    @Test
    fun `the card stays when its field goes, and closes for whoever writes below it`() = with(stage) {
        offer(Three); open(); card(); tap("All models"); turn(500)
        fun find(words: String) { tap("Find a model"); turn(300); keyboard(true); type(words, into = "Find a model"); until("found") { sees("Gemini 4 Neon") } }
        find("ne"); tap("Close"); turn(900); shot("search-closed")
        assertTrue("still in the card: ${words()}", sees("Haiku 5.5")); assertFalse("nobody writes any more", asksForKeyboard); keyboard(false)

        find("ne"); tap("Gemini 4 Neon"); turn(1_200)
        assertTrue("back at the first level: ${words()}", sees("What the agent may do") && sees("Model: Gemini 4 Neon")); assertFalse(asksForKeyboard); keyboard(false)
        assertTrue(sees("What the agent may do"))

        type("Now the words"); keyboard(true); until("the room is for the words") { !sees("What the agent may do") }
        assertTrue("and the keyboard stays", asksForKeyboard)
    }
}

/** The plus opens everything it has at once, over the box. */
internal class PlusCardTest : CardTest() {
    private val full = """{"runs":[{"id":"r1","ordinal":1,"status":"completed","requestedAt":"${StandInMac.Then}","startedAt":"${StandInMac.Then}","completedAt":"${StandInMac.Then}"}],"messages":[{"id":"u1","role":"user","text":"Round the totals once","createdBy":"user","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}],"providerThreads":[{"id":"pt","appThreadId":"t","contextUsage":{"usedTokens":86000,"maxTokens":200000}}]}"""

    @Test
    fun `everything at once, and only one card at a time`() = with(stage) {
        offer(Three); open(Session.dropLast(1) + ""","activeProviderThreadId":"pt"}""", full); fun plus() = tap("Add photos or files")
        strip("plus-open") { touched("Add photos or files") }; turn(400); shot("plus")
        for (name in listOf("Camera", "Photos", "Mention", "Commands", "Earlier messages", "Memory, 43% used")) assertTrue("$name in ${words()}", name in words())
        assertFalse("the microphone and the rights have places of their own", spoken().any { it == "Dictate" && place(it).top < place("Camera").top } || "What may the agent do?" in words())
        assertTrue("the chip stays", sees("Model:"))

        // The chip changes it into the other card, in its place, and back again.
        strip("plus-to-model", 40) { touched("Model:") }; turn(400); assertTrue(sees("All models")); assertFalse("Camera" in spoken())
        strip("model-to-plus", 40) { touched("Add photos or files") }; turn(400); assertTrue("Camera" in spoken()); assertFalse(sees("All models"))
        holdBack(0.7f); shot("plus-held"); activity.onBackPressedDispatcher.dispatchOnBackCancelled(); turn(400)
        pressBack(); assertFalse("Camera" in words())

        // A sign goes to the cursor, with a space before it where one is needed.
        type("Look at"); plus(); tap("Mention"); turn(500); assertEquals("Look at @", draft().string); assertFalse("Camera" in words()); assertTrue(asksForKeyboard)
        draft().clear(); turn(300); plus(); tap("Commands"); until("what there is") { sees("/model") }; assertEquals("/", draft().string); draft().clear(); turn(300)

        // The keyboard stays, and the card stands above the box.
        type("Some words"); keyboard(true); strip("plus-keyboard-way") { touched("Add photos or files") }; turn(400); shot("plus-keyboard")
        assertTrue(place("Camera").bottom < place("Some words").top); assertTrue("the words are still there", sees("Some words"))
        pressBack(); keyboard(false); draft().clear(); turn(400)

        // A finger that comes down on the plus slides on to a tile and chooses it there.
        plus(); val aim = place("Mention").center; pressBack()
        val from = place("Add photos or files").center
        finger(MotionEvent.ACTION_DOWN, from.x, from.y); turn(30)
        for (step in 1..14) { finger(MotionEvent.ACTION_MOVE, from.x + (aim.x - from.x) * step / 14, from.y + (aim.y - from.y) * step / 14); turn(16) }
        turn(250); shot("plus-slid"); assertTrue("Camera" in words())
        finger(MotionEvent.ACTION_UP, aim.x, aim.y); turn(600); assertEquals("@", draft().string); assertFalse("Camera" in words()); draft().clear(); turn(300)
        finger(MotionEvent.ACTION_DOWN, from.x, from.y); turn(30); finger(MotionEvent.ACTION_UP, from.x, from.y); turn(600); assertTrue("a touch opens it", "Camera" in words())
        touch(60f, 60f); assertFalse("a touch beside it closes it", "Camera" in words())

        type("No attachment")
        plus()
        until("the attachment menu") { sees("Camera") }
        tap("Send")
        until("the message leaves and the menu closes") { mac.asked("message.dispatch").isNotEmpty() && !sees("Camera") }
        assertEquals("No attachment", mac.asked("message.dispatch").single()["text"].str())
    }
}

/** What brings something in stands first behind the plus, and what is there is spread evenly. */
internal class PlusTilesTest : CardTest() {
    @Test
    fun `each missing in turn`() = with(stage) {
        assertEquals(listOf(2, 2), spread((1..4).toList()).map { it.size }); assertEquals(listOf(2, 3), spread((1..5).toList()).map { it.size }); assertEquals(listOf(2, 2, 3), spread((1..7).toList()).map { it.size }); assertEquals(listOf(3, 3), spread((1..6).toList()).map { it.size })
        val names = listOf("Mention", "Commands", "Secret", "Camera", "Photos", "Files")
        fun item(name: String, value: String? = null) = PlusItem(name, ComposerIcons.At, value) { }
        for (gone in listOf(null, "Secret", "Files", "rows")) {
            val (tools, first) = names.filter { it != gone }.partition { it in names.take(3) }
            val plus = PlusCard()
            show {
                Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
                    ChatDock(host.id, "t", host.thread("t"), now)
                    PlusCardHost(plus, first.map { item(it) }, listOf(PlusGroup("Prompt", tools.map { item(it) }, if (gone == "rows") emptyList() else listOf(item("Earlier messages"))), PlusGroup("Conversation", rows = if (gone == "rows") emptyList() else listOf(item("Memory", "43% used")))))
                }
            }
            plus.open(); turn(700); shot("plus-without-${gone ?: "nothing"}")
            val lines = (first + tools).map { place(it) }.groupBy { it.top }.values
            assertTrue("without $gone: $lines", lines.all { it.size in 2..3 && kotlin.math.abs(it.first().center.x + it.last().center.x - window().width) < 4f })
            assertTrue("files and pictures first", first.all { place(it).bottom < place("Mention").top })
            assertEquals("a name only where there are several", gone != "rows", sees("Conversation"))
            if (gone != "rows") assertTrue(place("Earlier messages").bottom < place("Conversation").top && place("Conversation").bottom <= place("Memory").top)
        }
    }
}

/** The cards on another phone, in other words, in other light. */
internal abstract class CardLook(private val name: String, look: String) : CardTest(look) {
    @Test
    fun `the cards`() = with(stage) {
        offer("$Three codex:sol"); open()
        fun ids(id: Int) = dev.mako.vita.code.data.Language.resources.getString(id)
        shot("look-$name-0-box")
        tap(ids(R.string.composer_add_photos_or_files)); turn(800); shot("look-$name-1-plus")
        tap(words().last { "Opus 5.6" in it }); until("the card") { sees(ids(R.string.composer_all_models)) }; turn(800); shot("look-$name-2-model")
        assertTrue("the source label fits", entireTextVisible("Claude · ${host.saved.label}") || entireTextVisible("Claude"))
        tap(ids(R.string.composer_all_models)); turn(700); tap("Codex"); turn(700); shot("look-$name-3-all")
        if (!sees("GPT-6-Luna")) readCard()
        assertTrue(sees("GPT-6-Luna"))
        for (part in listOf("Codex", "GPT-6-Luna")) place(part).let { assertTrue("$part is cut: $it", it.left >= 0f && it.right <= window().width) }
    }
}

internal class CardSmallLook : CardLook("320", "+w320dp-h640dp-320dpi")
internal class CardWideLook : CardLook("448", "+w448dp-h997dp-480dpi")
internal class CardLightLook : CardLook("light", "light")
internal class CardLargeLook : CardLook("large", "2.0")
internal class CardRtlLook : CardLook("rtl", "rtl")
internal class CardGermanLook : CardLook("german", "+de,language=de")
internal class CardGermanLargeLook : CardLook("german-large", "+de,language=de,2.0")
internal class CardGermanSmallLook : CardLook("german-small", "+de-w320dp-h640dp-320dpi,language=de,2.0")
internal class CardJapaneseLook : CardLook("japanese", "+ja,language=ja")
internal class CardStillLook : CardLook("still", "still")
