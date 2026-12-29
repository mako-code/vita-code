package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Title = "Notification settings"
private const val First = "Question 1 of 3"
private const val Second = "Question 2 of 3"
private const val Third = "Question 3 of 3"
private const val Answer = "Only in the morning"
private const val Short = """{"id":"format","header":"Export","question":"Which file should I write?","options":[{"label":"CSV"},{"label":"JSON"}]}"""
private const val Questions = """{"id":"alerts","header":"Notifications","question":"You can get alerts when a task ends or when an agent needs you. Check Settings → Notifications. Which alerts are on now?","options":[
    {"label":"Questions and approvals","description":"Only when the agent needs me"},{"label":"Finished tasks","description":"Whenever the work is done"},{"label":"Both","description":"I get both kinds of alerts"},{"label":"Neither","description":"All alerts are off"}]},
    {"id":"time","header":"Schedule","question":"The phone can stay quiet at night. Check your schedule in Settings. When do you want to hear from me?","options":[
    {"label":"All day","description":"Even at night"},{"label":"Working hours","description":"Between 9 and 5"},{"label":"Weekdays","description":"Monday to Friday"},{"label":"Never","description":"Keep alerts silent"}]},
    {"id":"lock","header":"Lock screen","question":"The lock screen can show what I asked. Anyone nearby can read it. How much should each alert show?","options":[
    {"label":"All the text","description":"Include a preview"},{"label":"The chat title","description":"Hide the message"},{"label":"The app name","description":"Hide the chat title too"},{"label":"Nothing","description":"Hide the whole alert"}]}"""

private fun Talk.ask(kind: String, request: String, fields: String) {
    val secret = kind == "secret"
    val type = if (kind == "command") "approval" else kind
    val about = """"id":"$request","kind":"$kind","createdAt":"${StandInMac.Then}""""
    val key = if (secret) """"secretStatus":"pending"""" else """"requestId":"$request""""
    add("${type}_request", "in_progress", json("""{$key,$fields}"""), key = "request")
    tell(
        if (secret) "{}" else """{"runtimeRequests":[{$about,"status":"pending","responseCapability":{"type":"live"}}]}""",
        if (secret) "" else ""","pendingRuntimeRequest":{$about}""",
    )
}

private fun Talk.questions(request: String = "questions", questions: String = Questions) = ask("user_input", request, """"questions":[$questions]""")
private fun Talk.approval() {
    val command = "./gradlew testDebugUnitTest --continue" + (1..25).joinToString("") { "\n    --tests '*Alerts${it}Test' " }
    ask("command", "tests", """"requestKind":"command","reason":"Check each of the notification settings.","prompt":${JsonPrimitive(command)}""")
}
private fun Talk.secret() = ask("secret", "secret", """"label":"Service key","reason":"To test the notification service.","delivery":"file"""")

private fun StandInMac.conversation(id: String = "t", title: String = Title) = Talk(this, id, title).apply {
    turn("Can we check the alert settings?", "There are two switches. One controls alerts for finished tasks. The other lets you know when a question or approval needs your attention.")
    starts()
    said("Check which ones are working, then run the tests and export the results.")
    answers("I found the settings. I can check the delivery rules here, but the phone keeps its own preferences.")
}

private fun Phone.write(text: String) {
    val fields = stops().filter { it.config.getOrNull(SemanticsActions.SetText) != null }
    assertEquals("one field on screen, ${fields.map { it.says() }}", 1, fields.size)
    val field = fields.single().config
    field.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
    field[SemanticsActions.SetText].action!!(AnnotatedString(text))
    turn(400)
}

private fun Phone.reader() = stops().last { node ->
    val range = node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
    range != null && range.maxValue() > 0 && node.config.getOrNull(SemanticsActions.ScrollBy) != null
}

private fun Phone.readMore() {
    val scroll = reader()
    scroll.config[SemanticsActions.ScrollBy].action!!(0f, scroll.size.height * 0.72f)
    turn(650)
}

private fun Phone.button(label: String) = stops().any { it.says() == label && it.config.getOrNull(SemanticsProperties.Disabled) == null }

private fun Phone.wholeLine(vararg labels: String, omitted: String? = null) {
    val nodes = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
    if (omitted != null) {
        val link = stops().last { it.says() == "Back to ${labels.first()} in $omitted" }.boundsInRoot
        val titles = nodes.filter { it.layoutInfo.isPlaced && it.says() == omitted }.map { it.boundsInRoot }
        assertFalse("no partial title in $link, found $titles", titles.any { !it.isEmpty && it.overlaps(link) })
    }
    val bounds = labels.map { label ->
        val node = nodes.last { it.says() == label && it.layoutInfo.isPlaced }
        val text = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(text)
        val result = text.single()
        assertEquals("one line for $label", 1, result.lineCount)
        assertFalse("no ellipsis for $label", result.isLineEllipsized(0))
        assertEquals("the whole of $label", label.length, result.getLineEnd(0, visibleEnd = true))
        assertTrue("last glyph inside $label", result.getLineRight(0) <= result.size.width + 1f)
        assertEquals("nothing clipped from $label", result.size.width.toFloat(), node.boundsInRoot.width, 1f)
        node.boundsInRoot
    }
    bounds.zipWithNext { a, b ->
        assertTrue("separate labels", a.right <= b.left)
        assertEquals("on the same line", a.center.y, b.center.y, 1f)
    }
}

/** Open, reading, typing, put aside, away from the chat and back. The keyboard occupies the space the system reports. */
abstract class RequestPictures(private val name: String, private val light: Boolean = false, private val font: Float = 1f) {
    @Test fun requests() = writer().use { mac ->
        RuntimeEnvironment.setFontScale(font)
        val chat = mac.conversation()
        chat.questions("export", Short)
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = if (light) ThemeMode.Light else ThemeMode.Dark
            val host = join(mac)
            fun picture(label: String) { turn(650); shot("$name-$label") }
            follow("vitacode://threads/${host.id}/t")
            until("short question") { hears("Which file") }
            keyboard(0)
            picture("short")
            write("A spreadsheet")
            keyboard(900)
            picture("short-typing")
            write("")
            keyboard(0)
            chat.questions()
            until("the questions") { hears(First) }
            picture("first")
            assertTrue(stops().any { it.says().contains(First) && it.boundsInRoot.top > activity.window.decorView.height / 2 })
            fun bounds(text: String) = stops().lastOrNull { text in it.says() }?.boundsInRoot ?: androidx.compose.ui.geometry.Rect.Zero
            val top = bounds("Which alerts are on now?")
            val last = bounds("Neither")
            val next = bounds("Next")
            repeat(4) {
                val range = reader().config[SemanticsProperties.VerticalScrollAxisRange]
                if (range.value() < range.maxValue()) readMore()
            }
            picture("scrolled")
            assertTrue("the question scrolls with the choices", bounds("Which alerts are on now?").height < top.height)
            assertTrue("more of the last choice is in view", bounds("Neither").height > last.height || bounds("Neither").top < last.top)
            assertEquals("the button stays put", next, bounds("Next"))
            tap("Both"); until("next") { hears(Second) }
            picture("second")
            write(Answer)
            keyboard(900)
            picture("typing")
            assertTrue("the button is above the keyboard", stops().any { it.says() == "Next" && it.boundsInRoot.bottom <= activity.window.decorView.height - 900 })
            keyboard(0)
            tap(Second)
            picture("folded")
            assertFalse(hears("Next"))
            write("Please keep the current settings.")
            keyboard(900)
            picture("folded-typing")
            keyboard(0)
            tap(Second)
            picture("reopened")
            assertTrue(hears(Answer))
            assertFalse(hears("Please keep the current settings."))
            tap("Next")
            picture("third")
            if (bounds("All the text").isEmpty) readMore()
            tap("All the text")
            picture("chosen")
            assertTrue(mac.asked("runtime-request.respond").isEmpty())
            tap("Back")
            until("the answer remains") { hears(Answer) }
            turn(500)
            write("")
            chat.approval()
            until("approval") { hears("Allow once") }
            picture("approval")
            assertFalse(button("Allow once"))
            tap("Approval")
            picture("approval-folded")
            write("Use only the first test")
            keyboard(900)
            picture("approval-typing")
            keyboard(0)
            tap("Approval")
            turn(800)
            repeat(24) { if (!button("Allow once")) readMore() }
            assertTrue("the whole request was seen", button("Allow once"))
            picture("approval-read")
            chat.secret()
            until("secret") { hears("Service key") }
            picture("secret")
            write("sample")
            keyboard(900)
            picture("secret-typing")
            keyboard(0)
            tap("Secret")
            picture("secret-folded")
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DarkRequestPictures : RequestPictures("dark")

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LightRequestPictures : RequestPictures("light", light = true)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeRequestPictures : RequestPictures("large", font = 1.3f)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargestRequestPictures : RequestPictures("largest", light = true, font = 2f)

/** The original trip. Leave the chat entirely, look something up, then answer in one tap. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReturnToRequestTest {
    @Test fun settings() = writer().use { mac ->
        val chat = mac.conversation().apply { questions() }
        val other = mac.conversation("other", "Run tests").apply { approval() }
        with(Phone()) {
            val host = join(mac)
            val way = "Back to Question in $Title"
            val allow = "Back to Approval in Run tests"
            fun phonePage() {
                follow("vitacode://settings/notifications")
                until("the settings") { hears("Quiet hours") }
                turn(900)
            }
            follow("vitacode://threads/${host.id}/t"); until("the question") { hears(First) }; turn(850)
            tap("Questions and approvals"); turn(450)
            write(Answer)
            tap(Second); turn(600)
            back(950)
            until("return in the bar") { hears(way) }
            shot("home")
            workspace.fromOutside.open(Route.Pair(addTo = host.id))
            until("pairing steps") { hears(word(SettingsR.string.settings_pair_type)) }
            turn(700)
            assertFalse("a return must not cover the pairing buttons", hears(way))
            assertTrue(wrongs().joinToString("\n"), wrongs().isEmpty())
            back(750)
            until("return restored") { hears(way) }
            tap("Filter and more", 650)
            tap("Select threads", 650)
            assertFalse("a pending question must not cover selection actions", hears(way))
            assertFalse("no empty menu", stops().any { it.says() == "More actions" && it.clicks })
            tap("Select visible")
            val more = stops().single { it.says() == "More actions" && it.clicks }
            shot("selection-with-waiting-chat")
            Hand(this).tap(more.boundsInRoot.center)
            until("selection menu") { hears("Pin") }
            back(850)
            tap("Stop selecting", 850)
            assertTrue("the question returns with the dock", hears(way))
            follow("vitacode://settings/about")
            val tour = word(SettingsR.string.settings_tour)
            val leaveTour = word(CoreR.string.core_tour_leave)
            until("about") { hears(tour) }
            tap(tour, 1_200)
            until("tour") { hears(leaveTour) }
            assertFalse("a live request cannot cover the sample bar", hears(way))
            assertTrue("the sample bar is reachable", wrongs().none { "is read at" in it })
            tap(leaveTour, 1_200)
            until("about with the live request") { hears(tour) && hears(way) }
            back(850)
            phonePage()
            shot("notifications")
            assertTrue(hears(way))
            tap(way); turn(1000)
            assertTrue(hears(Second) && hears(Answer))
            assertFalse(hears(way))
            assertEquals("the first choice", listOf("Questions and approvals"), graph.drafts.open(Drafts.question(host.id, "t", "questions", "alerts")).chosen.toList())
            shot("returned")
            follow("vitacode://threads/${host.id}/other"); until("the other request") { hears("Allow once") }; turn(800)
            readMore()
            val position = reader().config[SemanticsProperties.VerticalScrollAxisRange].value()
            assertTrue(position > 0f)
            phonePage()
            assertTrue(hears(allow) && hears("1 more"))
            assertFalse(hears(way))
            shot("several")
            wholeLine("Approval", "Run tests", "1 more")
            tap("1 more"); turn(700)
            assertTrue(hears("Waiting for you") && hears("Run tests") && hears(Title))
            shot("waiting")
            tap("Run tests"); turn(950)
            assertEquals(other.id, (workspace.front as Route.Thread).threadId)
            assertEquals("the same line of the command", position, reader().config[SemanticsProperties.VerticalScrollAxisRange].value(), 1f)
            assertFalse("there is more to read", button("Allow once"))
            shot("returned-approval")
            other.secret()
            until("the secret") { hears("Service key") }
            turn(700)
            write("sample")
            phonePage()
            val secret = "Back to Secret in Run tests"
            until("the secret in the bar") { hears(secret) }
            shot("return-secret")
            tap(secret); turn(900)
            assertTrue("still filled", button("Save"))
            assertTrue("never in the message", graph.drafts.open(Drafts.thread(host.id, "other")).blank)
            phonePage()
            chat.ends(); chat.tell()
            until("answered elsewhere") { !hears("1 more") && hears(secret) }
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaitingListPictures {
    @Test fun longTitles() = writer().use { mac ->
        val long = "Check which notification settings are used when the phone is locked"
        mac.conversation().questions()
        val other = mac.conversation("other", "Export results").apply { questions("export", Short) }
        mac.conversation("long", long).approval()
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            val host = join(mac)
            fun visit(id: String, request: String) {
                follow("vitacode://threads/${host.id}/$id")
                until("open $id") { hears(request) }
                turn(800)
            }
            visit("t", First)
            tap("Questions and approvals"); turn(450)
            write(Answer)
            visit("other", "Which file")
            visit("long", "Allow once")
            follow("vitacode://settings/notifications")
            val way = "Back to Approval in $long"
            until("the latest chat and the count") { hears(way) && hears("2 more") }
            turn(900)
            shot("long-title")
            wholeLine("Approval", "2 more", omitted = long)
            text(2f); turn(850)
            assertTrue(hears(way))
            shot("several-large")
            wholeLine("Approval", "2 more", omitted = long)
            tap("2 more"); turn(700)
            assertTrue(hears(long) && hears("Export results") && hears(Title))
            shot("waiting-large")
            back(850)
            fold("w344dp-h812dp-port-420dpi")
            text(2f); turn(850)
            assertTrue(hears(way))
            wholeLine("Approval", "2 more", omitted = long)
            shot("waiting-cover")
            tap("2 more"); turn(700)
            assertTrue(hears("Export results"))
            other.ends(); other.tell()
            until("remove the answered request while the list is open") { !hears("Export results") && hears(Title) }
            tap(Title); turn(950)
            assertEquals("t", (workspace.front as Route.Thread).threadId)
            assertTrue(hears(Second) && hears(Answer))
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WindowRequestPictures {
    @Test fun resize() = writer().use { mac ->
        mac.conversation().questions()
        mac.answers["server.getUsageSummary"] = {
            val today = java.time.LocalDate.now()
            val days = (0..6).joinToString { day ->
                """{"day":"${today.minusDays(day.toLong())}","provider":"codex","model":"standard","sourcePath":"/demo",
                    "totals":{"uncachedInputTokens":${4800 + day * 730},"outputTokens":2300},"records":4,"sessions":2,"costUsd":0.18,"costSource":"modelPriced"}"""
            }
            json("""{"contractVersion":6,"readAt":"${java.time.Instant.now()}","buckets":[$days],
                "sources":[{"fingerprint":{"hostId":"demo","provider":"codex","resolvedHomePath":"/demo","volumeId":"1"},"status":"ok","distinctSessions":14}]}""")
        }
        with(Phone()) {
            val host = join(mac)
            follow("vitacode://threads/${host.id}/t"); until("question") { hears(First) }; turn(850)
            write(Answer)
            fun size(name: String, config: String) {
                fold(config)
                turn(1250)
                until("still answering on $name") { hears(First) && hears(Answer) && button("Next") }
                shot(name)
                val head = stops().last { First in it.says() }.boundsInRoot
                assertTrue("the chat is readable on $name", head.top >= activity.window.decorView.height * 0.47f)
            }
            size("landscape", "w891dp-h411dp-land-420dpi")
            keyboard(435); turn(750); shot("landscape-keyboard")
            assertTrue(button("Next"))
            val top = stops().last { First in it.says() }.boundsInRoot.top
            assertTrue("the chat stays in sight above the keyboard", top >= (activity.window.decorView.height - 435) * 0.5f)
            keyboard(0)
            size("unfolded", "w850dp-h790dp-land-420dpi")
            follow("vitacode://settings/notifications"); turn(1100)
            val way = "Back to Question in $Title"
            until("a way back on the wide screen") { hears(way) }
            shot("unfolded-notifications")
            tap(way); turn(950)
            workspace.choose(Place.Usage); turn(1500)
            until("a way back beside the rail") { hears(way) }
            shot("unfolded-usage")
            tap(way); turn(1100)
            assertTrue(hears(Answer))
            size("cover", "w344dp-h812dp-port-420dpi")
            text(2f); turn(700)
            shot("cover-large")
            assertTrue("the answer still belongs to the question", button("Next"))
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SeveralChoicesPictures {
    @Test fun days() = writer().use { mac ->
        val chat = mac.conversation()
        chat.questions("days", """{"id":"week","header":"Test days","question":"Which two days should I test the alerts?","multiSelect":true,"allowCustomAnswer":false,"required":true,"minSelections":2,
            "options":[{"label":"Monday"},{"label":"Wednesday"},{"label":"Friday"}]},
            {"id":"start","header":"Time","question":"What time should I start?","options":[]}""")
        with(Phone()) {
            val host = join(mac)
            follow("vitacode://threads/${host.id}/t"); until("days") { hears("Wednesday") }; turn(850)
            assertFalse("a first choice is required", button("Next"))
            shot("required-empty")
            tap("Monday"); turn(400)
            assertFalse("a second choice is required", button("Next"))
            shot("one-of-two")
            val root = activity.window.decorView
            val pixels = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(pixels))
            fun highlighted(day: String): Boolean {
                val y = stops().last { it.says() == day }.boundsInRoot.center.y.toInt()
                // Sample the card margin and the space between the words and the check mark.
                return pixels.getPixel(root.width / 24, y) != pixels.getPixel(root.width * 2 / 3, y)
            }
            assertTrue("only the chosen row has a background", highlighted("Monday") && !highlighted("Wednesday"))
            pixels.recycle()
            tap("Friday"); turn(400)
            assertTrue("choose several without moving on", button("Next"))
            shot("two-of-two")
            tap("Next"); turn(500)
            write("After 10 in the morning")
            shot("free-answer")
            tap("Back"); turn(500)
            assertTrue(button("Next"))
            tap("Next"); turn(500)
            assertTrue(hears("After 10 in the morning"))
            assertTrue(mac.asked("runtime-request.respond").isEmpty())
            tap("Send answer")
            until("sent once") { mac.asked("runtime-request.respond").size == 1 }
            chat.answers("I’ll start after 10 on Monday and Friday.", key = "request")
            chat.ends(); chat.tell()
            until("the message box is back") { !hears("Send answer") && hears("on Monday and Friday") }
            turn(900)
            shot("answered")
            assertTrue(graph.drafts.open(Drafts.thread(host.id, "t")).blank)
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OptionalChoicesPictures {
    @Test fun emptyAnswer() = writer().use { mac ->
        mac.conversation().questions("alerts", """{"id":"quiet","header":"Quiet days","question":"Which days should stay quiet?","multiSelect":true,"options":[{"label":"Saturday"},{"label":"Sunday"}]},
            {"id":"tests","header":"Tests","question":"Which alerts should I test?","multiSelect":true,"required":true,"allowCustomAnswer":false,"options":[{"label":"Questions"},{"label":"Approvals"}]}""")
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            val host = join(mac)
            follow("vitacode://threads/${host.id}/t")
            until("choosing none is allowed") { hears("quiet? (optional)") && button("Skip") }
            turn(800)
            shot("optional-empty")
            tap("Sunday"); turn(350)
            assertTrue(button("Next") && !hears("Skip"))
            tap("Sunday"); turn(350)
            tap("Skip"); turn(500)
            assertFalse(button("Send answer"))
            assertTrue(mac.asked("runtime-request.respond").isEmpty())
            tap("Approvals"); turn(500)
            tap("Send answer")
            until("sent once") { mac.asked("runtime-request.respond").size == 1 }
            val answers = mac.asked("runtime-request.respond").single()["answers"].obj()!!
            assertTrue(answers["quiet"].arr()!!.isEmpty())
            assertEquals(listOf(JsonPrimitive("Approvals")), answers["tests"].arr()!!.toList())
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectRoomTest {
    @Test fun `returning to a question does not cover the action on a new project`() = writer().use { mac ->
        mac.conversation().questions()
        with(Phone()) {
            try {
                val host = join(mac)
                follow("vitacode://threads/${host.id}/t")
                until("a question") { hears(First) }
                turn(650)
                workspace.fromOutside.open(Route.AddProject(host.id))
                until("folder choice") { hears("Folder") }
                turn(700)
                tap("Folder")
                until("both actions") { hears("Add this folder") && hears("Back to Question") }
                turn(750)
                shot("folder-return")
                val problems = wrongs()
                assertTrue(problems.joinToString("\n"), problems.isEmpty())
                val question = stops().single { it.says().startsWith("Back to Question") && it.clicks }
                Hand(this).tap(question.boundsInRoot.center)
                until("back in the question") { hears(First) }
            } finally { end() }
        }
    }
}

/** Editing the second field must leave its label, reveal control and action row clear of the keyboard. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SecretKeyboardTest {
    @Test fun `a tall keyboard leaves the entire active field above the fixed actions`() = writer().use { mac ->
        val label = "Test password"
        mac.conversation().ask("secret", "keys", """"label":"Temporary test account","fields":[
            {"name":"user","label":"Test user","secret":false},
            {"name":"pass","label":"$label","secret":true}]""")
        with(Phone()) {
            try {
                graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
                val host = join(mac)
                follow("vitacode://threads/${host.id}/t")
                until("the two fields") { hears(label) && hears("Show") }
                turn(650)
                fun fields() = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
                    .filter { it.layoutInfo.isPlaced && it.config.getOrNull(SemanticsActions.SetText) != null }
                fun write(index: Int, words: String) {
                    val field = fields()[index].config
                    field[SemanticsActions.OnClick].action!!.invoke()
                    field[SemanticsActions.SetText].action!!.invoke(AnnotatedString(words))
                    turn(360)
                }
                write(0, "Example")
                shot("secret-two-fields")
                assertTrue(fields()[0].config[SemanticsActions.OnImeAction].action!!.invoke())
                turn(350)
                assertTrue("Next focuses the password", fields()[1].config.getOrNull(SemanticsProperties.Focused) == true)
                fields()[1].config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Sample"))
                val ime = (activity.window.decorView.height * 0.46f).toInt()
                keyboard(ime)
                turn(850)
                shot("secret-two-typing")
                assertTrue(fields().last().config.getOrNull(SemanticsProperties.Focused) == true)
                tap("Show")
                turn(360)
                shot("secret-two-revealed")
                val input = fields().last()
                val title = places(label).last()
                val hide = places("Hide").last()
                val save = places("Save").last()
                val decline = places("Decline").last()
                val topic = places("Temporary test account").single()
                val first = places("Test user").lastOrNull()
                assertTrue("both labels should fit above the keyboard, got $first and $title", first != null && first.top > topic.bottom)
                assertTrue("header $topic, field label $title", title.top > topic.bottom)
                assertTrue("full input ${input.boundsInRoot} of ${input.size}", input.boundsInRoot.height >= input.size.height - 1f)
                assertTrue("reveal $hide and input ${input.boundsInRoot}", hide.center.y in input.boundsInRoot.top..input.boundsInRoot.bottom)
                assertTrue("actions $save $decline clear the field ${input.boundsInRoot}", minOf(save.top, decline.top) > input.boundsInRoot.bottom)
                assertTrue("actions clear the IME", maxOf(save.bottom, decline.bottom) <= activity.window.decorView.height - ime)
                tap("Hide")
                assertTrue(hears("Show"))
                tap("Show")
                keyboard(0)
                tap("Secret", wait = 850)
                tap("Secret", wait = 850)
                assertTrue("opening the form again masks the value", hears("Show") && !hears("Hide"))
                assertTrue("folding preserves the entered values", button("Save"))
                tap("Show")
                assertTrue(hears("Hide"))
                leave()
                come()
                assertTrue("returning to the app masks the value", hears("Show") && !hears("Hide"))
                assertTrue("returning to the app keeps the values", button("Save"))
                // Shrink the available height well past the point where both fields fit.
                val short = (activity.window.decorView.height * .63f).toInt()
                write(1, "Sample")
                keyboard(short)
                turn(900)
                shot("secret-two-short")
                val active = fields().last()
                val keyboardTop = activity.window.decorView.height - short
                val clear = places("Save").last()
                val above = places("Secret").last()
                val caption = places(label).last()
                assertTrue("the active field is intact in a short window", active.boundsInRoot.height >= active.size.height - 1f)
                assertTrue("a whole label $caption below $above", caption.top >= above.bottom && caption.bottom <= active.boundsInRoot.top)
                assertTrue("clear of $clear and keyboard", active.boundsInRoot.bottom < clear.top && clear.bottom <= keyboardTop)
                assertTrue(mac.asked("secrets.answerRequest").isEmpty())
            } finally { end() }
        }
    }
}

/** A second chat can offer a way back above a menu that already takes most of a short window. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CommandRoomTest {
    @Test fun `a pending question and the Commands menu leave the chat header usable`() = writer().use { mac ->
        mac.conversation().questions()
        mac.conversation("other", "Run tests")
        with(Phone()) {
            try {
                val host = join(mac)
                follow("vitacode://threads/${host.id}/t")
                until("a question") { hears(First) }
                turn(650)
                workspace.fromOutside.open(Route.Thread(host.id, "other"))
                until("the composer and a way back") { hears("Add photos or files") && hears("Back to Question") }
                turn(650)
                tap("Add photos or files", 500)
                fold("w716dp-h340dp-land-mdpi")
                turn(650)
                tap("Commands")
                until("the list of commands") { hears("/model") }
                turn(750)
                shot("commands-short")
                val problems = wrongs()
                assertTrue(problems.joinToString("\n"), problems.isEmpty())
                val back = stops().single { it.says() == "Back" && it.clicks }
                Hand(this).tap(back.boundsInRoot.center)
                until("leaves the second chat") { (workspace.front as? Route.Thread)?.threadId != "other" }
            } finally { end() }
        }
    }
}
