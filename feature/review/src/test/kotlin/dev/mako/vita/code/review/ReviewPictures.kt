package dev.mako.vita.code.review

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.review.file.PasswordPrompt
import dev.mako.vita.code.review.file.TableView
import dev.mako.vita.code.review.file.ZipView
import dev.mako.vita.code.review.issue.IssueRow
import dev.mako.vita.code.review.issue.IssueScreen
import dev.mako.vita.code.review.pull.EditSheet
import dev.mako.vita.code.review.pull.EditWhat
import dev.mako.vita.code.review.pull.GuideModel
import dev.mako.vita.code.review.pull.PaneHead
import dev.mako.vita.code.review.pull.PullListModel
import dev.mako.vita.code.review.pull.PullModel
import dev.mako.vita.code.review.pull.PullPage
import dev.mako.vita.code.review.pull.PullRefine
import dev.mako.vita.code.review.pull.PullRequestDiffScreen
import dev.mako.vita.code.review.pull.PullRequestScreen
import dev.mako.vita.code.review.pull.PullRow
import dev.mako.vita.code.review.pull.PullSkeletons
import dev.mako.vita.code.review.pull.PullTarget
import dev.mako.vita.code.review.pull.ReviewSheet
import dev.mako.vita.code.review.pull.discussion
import dev.mako.vita.code.review.pull.guide
import dev.mako.vita.code.review.pull.rememberPullViews
import dev.mako.vita.code.review.pull.stop
import dev.mako.vita.code.review.start.Listed
import dev.mako.vita.code.review.start.Named
import dev.mako.vita.code.review.start.StartFrame
import dev.mako.vita.code.review.start.StartRowData
import dev.mako.vita.code.review.start.StartScope
import dev.mako.vita.code.review.start.startRows
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.PullPart
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.StartKind
import dev.mako.vita.code.ui.Tab
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.DockHost
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.dock.PlacesNow
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.review.*
import java.io.File
import java.time.Duration
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** Draws the screens into VITA_PICTURES from saved answers, to look at them without a phone or a host. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewPictures {
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    @Before fun wanted() = assumeTrue(folder != null)

    private class Stub(val sheets: SheetStack) : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private val now = System.currentTimeMillis()
    private fun ago(minutes: Int) = now - minutes * 60_000L
    private val ref = PullRef("p", null, "acme/shop", 218)
    private val all = listOf("merge", "ready", "draft", "close", "reopen", "enable-auto-merge", "revert", "delete-branch", "update-branch")
    private val pull = PullDetail(
        "github",
        PullCapabilities(comment = true, actions = all, mergeMethods = listOf("squash", "merge", "rebase"), updateMethods = listOf("merge"), reactions = true, labels = true, edit = EditAbility(true, true, true), review = ReviewAbility(true, null, true, true, listOf("comment", "approve", "request-changes")), reviewers = ReviewerAbility(true, true, true)),
        PullPermissions(actions = all, comment = true, resolve = true, verdicts = listOf("comment", "approve", "request-changes"), requestReviewers = true, updateMethods = listOf("merge"), labels = true, editChangeRequest = true, maintainerEdits = true),
        "p", "Shop", "", "acme/shop", 218, "Move the payment form to the new checkout API",
        "Moves the form off the old endpoint.\n\n## Why\nThe old one goes away in **March**. See #190.\n\n- [x] Card payments\n- [ ] Refunds\n\n```kotlin\nval total = cart.total()\n```\n",
        "https://github.com/acme/shop/pull/218", Actor("lena"), "open", mergeability = "mergeable", additions = 412, deletions = 96, changedFiles = 3, headBranch = "lena/checkout-api", headSha = "a1b2c3d4e5", baseBranch = "main",
        createdAt = ago(4_000), updatedAt = ago(95), reviewers = listOf(Actor("omar")), labels = listOf(ForgeLabel("payments", "1f883d"), ForgeLabel("needs docs", "bf8700")),
        checks = listOf(PullCheck("build", "success"), PullCheck("unit tests", "success"), PullCheck("screenshots", "failure", url = "https://x"), PullCheck("deploy preview", "pending")),
        mergeCapabilities = MergeAllowed(true, true, true), viewer = "me", baseComparison = "behind", behindBy = 3, autoMergeEnabled = false, maintainerCanModify = false,
    )
    private val activity = PullActivity(
        reviewers = listOf(Actor("omar")),
        comments = listOf(
            PullComment("c1", "review", Actor("ivy"), "Looks right to me. One question about rounding below.", ago(60), reviewState = "APPROVED", reactions = listOf(Reaction("heart", 2), Reaction("rocket", 1, viewerHasReacted = true))),
            PullComment("c2", "issue-comment", Actor("coverage", isBot = true), "Coverage went up", ago(50)),
        ),
        reviewThreads = listOf(Discussion("t1", "src/cart/Total.kt", 3, comments = listOf(ThreadComment("x", Actor("ivy"), "Should this round half up?", ago(58)), ThreadComment("y", Actor("lena"), "Yes, fixed.", ago(40))))),
        commits = listOf(PullCommit("a1b2c3d4e5", "Round totals half up", ago(90), 12, 4)),
    )
    private val patch = """
        diff --git a/src/cart/Total.kt b/src/cart/Total.kt
        --- a/src/cart/Total.kt
        +++ b/src/cart/Total.kt
        @@ -1,6 +1,8 @@ class Cart
         class Cart(private val lines: List<Line>) {
        -    fun total(): Long = lines.sumOf { it.price * it.count }
        +    fun total(rounding: RoundingMode = RoundingMode.HALF_UP): Money = lines.sumOf { it.price * it.count }.rounded(rounding)
        +
        +    fun isEmpty() = lines.isEmpty()
             // Discounts come later.
             fun count() = lines.size
        -    val currency = "EUR"
        +    val currency = "USD"
         }
        diff --git a/src/cart/Legacy.kt b/src/cart/Legacy.kt
        deleted file mode 100644
        --- a/src/cart/Legacy.kt
        +++ /dev/null
        @@ -1,2 +0,0 @@
        -fun old() = Unit
        -fun older() = Unit
        diff --git a/test/TotalTest.kt b/test/TotalTest.kt
        new file mode 100644
        --- /dev/null
        +++ b/test/TotalTest.kt
        @@ -0,0 +1,2 @@
        +@Test fun rounds() = assertEquals(2, Cart(listOf()).total())
        +@Test fun empty() = assertTrue(Cart(listOf()).isEmpty())
    """.trimIndent() + "\n"
    private val issueRef = IssueRef("p", "github", null, "acme/shop", "190")
    private val issue = IssueDetail(
        "p", "Shop", "github", "github.com", "acme/shop", "190", "#190", "Old checkout endpoint goes away in March", "https://github.com/acme/shop/issues/190", Actor("omar"), IssueState("open", "Open"), ago(9_000), ago(300),
        assignees = listOf(Actor("lena")), labels = listOf(ForgeLabel("payments", "1f883d")), writable = true, capabilities = IssueCapabilities(true, true, true, true, true, true, events = true),
        viewerPermissions = IssuePermissions(true, true, true, true, true), states = listOf(IssueState("open", "Open"), IssueState("closed", "Closed")), body = "The provider turns the old endpoint off.",
        comments = listOf(IssueComment("i1", Actor("ivy"), "I can take the refunds part.", ago(200))),
        events = listOf(IssueEvent("e1", "labeled", Actor("omar"), ago(8_000), "payments"), IssueEvent("e2", "assigned", Actor("omar"), ago(7_000), "lena"), IssueEvent("e3", "state-changed", Actor("lena"), ago(100))),
        linkedPullRequests = listOf(IssuePull("acme/shop", 218, pull.title, pull.url, "open", closesIssue = true)),
    )

    private fun entry(number: Int, title: String, change: PullEntry.() -> PullEntry = { this }) =
        PullEntry(provider = "github", host = "github.com", projectId = "p", repository = "acme/shop", number = number, title = title, url = "u", author = Actor("lena"), state = "open", additions = 412, deletions = 96, createdAt = ago(900), updatedAt = ago(12)).change()

    private val entries = listOf(
        entry(218, pull.title) { copy(viewerReviewRequested = true, checksState = "failing", labels = pull.labels) },
        entry(221, "Fix the race between saving a draft and sending it when the phone comes back online") { copy(isDraft = true, visibility = "private", stack = StackPlace(1, 2, 3, "main")) },
        entry(190, "Tidy up settings") { copy(state = "merged") }, entry(207, "Upgrade the image pipeline") { copy(reviewDecision = "approved", mergeability = "conflicting") },
    )

    private class Scene(val graph: Graph, val navigator: Navigator, val sheets: SheetStack)

    private fun seed(store: ReviewStore) = runBlocking {
        // The store outlives a picture, and a draft in it changes what the bar offers.
        store.editDraft(ReviewStore.key("a", ref)) { ReviewDraft() }
        store.cache.write("null\npullRequests.detail\n${ref.json()}", WireJson.encodeToJsonElement(PullDetail.serializer(), pull))
        store.cache.write("null\npullRequests.activity\n${ref.json()}", WireJson.encodeToJsonElement(PullActivity.serializer(), activity))
        store.cache.write("a\ndiff\n${ref.json()}\nnull\nnull", WireJson.encodeToJsonElement(DiffPage.serializer(), DiffPage(patch)))
        store.cache.write("null\nissues.detail\n${issueRef.json()}", WireJson.encodeToJsonElement(IssueDetail.serializer(), issue))
    }

    /** Only names that match are drawn, so that looking at one screen takes seconds. */
    private val only = System.getenv("VITA_PICTURES_ONLY")?.ifBlank { null }?.let(::Regex)

    /** Draws [content] as a page on the app's own stage, with the bar and the menus, after [act] has touched something. */
    private fun shoot(name: String, dark: Boolean = true, font: Float = 1f, act: (() -> Unit)? = null, rest: Int = 55, content: @Composable (Scene) -> Unit) {
        if (only?.containsMatchIn(name) == false) return
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val graph = Graph(activity, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        seed(ReviewStore.of(graph))
        val sheets = SheetStack()
        val scene = Scene(graph, Stub(sheets), sheets)
        activity.actionBar?.hide()
        activity.setTestContent {
            VitaTheme(dark) {
                CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides scene.navigator, LocalDensity provides Density(LocalDensity.current.density, font), LocalLayoutDirection provides if (name.endsWith("-rtl")) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                        SheetHost(sheets) {
                            val stage = rememberStage<Int>()
                            DockHost(stage) { StageHost(stage, root = { content(scene) }) { } }
                        }
                    }
                }
            }
        }
        val root = activity.window.decorView
        settle(70)
        act?.let { it(); settle(rest) }
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        windows().forEach { it.draw(canvas) }
        folder!!.mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        controller.pause().stop().destroy()
    }

    private fun settle(frames: Int) = repeat(frames) { step ->
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        roots().forEach { it.measureAndLayoutForTest() }
        // Saved answers come from the disk, on threads of their own.
        if (step < 24) Thread.sleep(8)
    }

    @Suppress("UNCHECKED_CAST")
    private fun windows(): List<View> {
        val type = Class.forName("android.view.WindowManagerGlobal")
        return (type.getDeclaredField("mViews").apply { isAccessible = true }.get(type.getMethod("getInstance").invoke(null)) as List<View>).toList()
    }

    private fun roots(): List<RootForTest> {
        fun of(view: View): List<RootForTest> = (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { of(view.getChildAt(it)) } else emptyList()
        return windows().flatMap(::of)
    }

    /** Touches what says [name], as TalkBack does. */
    private fun tap(name: String, long: Boolean = false) {
        val key = if (long) SemanticsActions.OnLongClick else SemanticsActions.OnClick
        val nodes = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
        fun SemanticsNode.says() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        val node = nodes.lastOrNull { it.config.getOrNull(key) != null && it.says().any { words -> words == name || long && name in words } }
            ?: error("nothing says $name, only ${nodes.filter { it.config.getOrNull(key) != null }.flatMap { it.says() }}")
        node.config[key].action!!()
        settle(40)
    }

    /** Lays a finger on the row that says [name]. */
    private fun lay(name: String) {
        val root = roots().first { root -> root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).any { name in it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } } }
        val at = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).first { name in it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }.boundsInRoot.center
        val now = android.os.SystemClock.uptimeMillis()
        android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, at.x, at.y, 0).let { (root as View).dispatchTouchEvent(it); it.recycle() }
    }

    /** A model that may do everything, which no saved answer allows by itself. */
    @Composable
    private fun able(scene: Scene, pull: PullDetail = this.pull.copy(checks = this.pull.checks.take(2), reviewDecision = "approved")): PullModel {
        val scope = rememberCoroutineScope()
        return remember {
            PullModel(
                PullTarget("a", ref), null, true, true, true, Answer<PullDetail>().also { it.fresh = true }, Answer<PullActivity>().also { it.value = activity }, Answer(), Answer(), pull, null,
                false, true, mutableStateListOf(), scene.graph, scene.navigator, scope,
            )
        }
    }

    private val tour = ReviewGuide("a1b2c3d4e5", ago(20), listOf(
        GuideStop("Totals are rounded in one place", "The cart now rounds **once**, at the end.", GuideAttention("contract", "Callers got a `Long` before and get `Money` now."), listOf(GuideExcerpt("src/cart/Total.kt", "new", 1, 4, "The new signature")), notes = listOf(GuideNote("src/cart/Total.kt", 2, "Half up", "As the invoices do.")), files = listOf(GuideFile("test/TotalTest.kt", "Covers the rounding")), questions = listOf("Do refunds round the same way?")),
        GuideStop("What went away", "Nothing calls these any more.", files = listOf(GuideFile("src/cart/Legacy.kt"))),
    ))

    private fun startRow(number: Int, title: String, state: Pair<String, Tone>? = null, kind: StartKind = StartKind.PullRequest) =
        StartRowData("$number", kind, "a", title, "shop #$number", Actor("lena"), ago(number), state) { error("not picked here") }

    private fun starts(tail: String, dark: Boolean = true, font: Float = 1f) {
        fun rows() = listOf(startRow(218, pull.title), startRow(221, "Fix the race between saving a draft and sending it when the phone comes back online", say(R.string.review_draft) to Tone.Plain), startRow(207, "Upgrade the image pipeline"), startRow(190, "Tidy up settings", say(R.string.review_merged) to Tone.Plain))
        fun sheet(name: String, typed: String, named: () -> Named, listed: () -> Listed, busy: String? = null) = shoot("start-$name$tail", dark, font) { scene ->
            remember {
                scene.sheets.show {
                    StartFrame(say(R.string.review_start_pull), typed, {}, choices = {
                        Segments(listOf(R.string.review_seg_all, R.string.review_seg_to_review, R.string.review_seg_yours).map { say(it) }, 0) { }
                        StartScope("Shop", true) { }
                    }) { startRows(named(), listed(), busy, "Shop", false, {}, {}) }
                }
            }
        }
        fun listed(rows: List<StartRowData>, claim: ListClaim, problem: String? = null) = Listed(rows, claim, problem, {}, {})
        sheet("list", "", { Named() }, { listed(rows(), ListClaim.Exactly) })
        sheet("none", "", { Named() }, { listed(emptyList(), ListClaim.Nothing) })
        if (tail.isEmpty()) {
            sheet("busy", "", { Named() }, { listed(rows(), ListClaim.Exactly) }, "221")
            sheet("looking", "", { Named() }, { listed(emptyList(), ListClaim.Looking) })
            sheet("foreign", "https://github.com/else/where/pull/1", { Named(note = say(R.string.review_start_foreign)) }, { listed(emptyList(), ListClaim.Nothing) })
            sheet("trouble", "", { Named() }, { listed(emptyList(), ListClaim.Unsure, say(R.string.review_connection_lost)) })
        }
    }

    private fun labels() = shoot("labels") { scene ->
        remember {
            val said = listOf("API مفتاح الوصول إلى الخدمة.", "مرحبا is the login screen label", "Something is broken", "مفتاح الوصول إلى الخدمة.")
            scene.sheets.show { PickSheet("Labels", "Search", "", {}, said.mapIndexed { index, text -> PickItem("$index", "label $index", text, index == 1) { } }, true, false, null, "") { } }
        }
    }

    private fun guides() {
        fun told(result: GuideResult) = GuideModel(true, Answer<GuideResult>().also { it.value = result }, true, false, null) { }
        val states = listOf(
            "none" to GuideResult(currentHeadSha = "a1b2c3d4e5"), "writing" to GuideResult(run = GuideRun("Running", "a1b2c3d4e5", ago(2)), currentHeadSha = "a1b2c3d4e5"),
            "failed" to GuideResult(run = GuideRun("Failed", "a1b2c3d4e5", failedAt = ago(1), detail = "The agent stopped early."), currentHeadSha = "a1b2c3d4e5"),
            "ready" to GuideResult(tour, currentHeadSha = "a1b2c3d4e5"), "old" to GuideResult(tour, currentHeadSha = "ffff"),
        )
        shoot("guide-states") { scene -> val model = able(scene); Column { states.forEach { (_, result) -> androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 260.dp)) { guide(model, told(result)) } } } }
        shoot("guide-stop") { scene -> val model = able(scene); remember { scene.navigator.stop(model, told(GuideResult(tour, currentHeadSha = "a1b2c3d4e5")), 0) } }
        shoot("texts", dark = false) { ForgeText("| Before | After |\n| --- | --- |\n| ![old](https://x/a.png) | ![new](https://x/b.png) |\n\n<table><tr><td>Left</td><td>Right</td></tr></table>\n\n<img src=\"https://x/c.png\" width=\"300\">\n\nDone :tada:", ForgePlace("a", Forge.of("github"), pull.url, null, "acme/shop"), Modifier.padding(24.dp)) }
    }

    private fun pullRoute(part: PullPart? = null, url: String? = null) = Route.PullRequest("a", "p", "acme/shop", 218, url = url, part = part)

    private fun screens(tail: String, dark: Boolean = true, font: Float = 1f) {
        shoot("pull$tail", dark, font) { scene -> val model = able(scene); PullPage(pullRoute(), model, model.pull!!.title) { } }
        shoot("pull-offline$tail", dark, font) { PullRequestScreen(pullRoute()) }
        shoot("activity$tail", dark, font) { PullRequestScreen(pullRoute(PullPart.Activity)) }
        shoot("diff$tail", dark, font) { PullRequestDiffScreen(Route.PullRequestDiff("a", "p", "acme/shop", 218)) }
        shoot("issue$tail", dark, font) { IssueScreen(Route.Issue("a", "p", "github", "acme/shop", "190")) }
        shoot("list$tail", dark, font) { scene -> Lists(scene) }
        if (font == 1f) shoot("held-pulls$tail", dark, rest = 12, act = { lay("Tidy up settings") }) { Lists(it) }
        shoot("review$tail", dark, font) { scene ->
            val model = able(scene)
            remember { ReviewStore.of(scene.graph).editDraft(model.draftKey) { ReviewDraft(comments = listOf(LineDraft("d", "older", "src/cart/Total.kt", null, LinePosition.of(parsePatch(patch).files[0].lines[2])!!, "x", "Name the rounding."))) } }
            remember { scene.sheets.show { ReviewSheet(model, it) } }
        }
        shoot("merge$tail", dark, font, { tap("Merge") }) { scene -> val model = able(scene); PullPage(pullRoute(), model, model.pull!!.title) { } }
        shoot("menu-pull$tail", dark, font, { tap(say(R.string.review_more)) }) { scene -> val model = able(scene); PullPage(pullRoute(), model, model.pull!!.title) { } }
        shoot("menu-filters$tail", dark, font, { tap(say(R.string.review_filters)) }) { scene -> Lists(scene) }
        val zip = File(folder, "sample.zip").also { file -> folder!!.mkdirs(); ZipOutputStream(file.outputStream()).use { out -> listOf("src/a.kt", "src/deep/b.kt", "readme.md").forEach { out.putNextEntry(ZipEntry(it)); out.write(ByteArray(1_400)); out.closeEntry() } } }
        shoot("zip$tail", dark, font) { ZipView("z", { "" }, zip, "sample.zip", null, null, null) { } }
        zip.delete()
        shoot("parts$tail", dark, font) {
            Column {
                PasswordPrompt(say(R.string.review_pdf_locked), say(R.string.review_wrong_password), onDone = {})
                Trouble(say(R.string.review_connection_lost))
                TableView(parseTable("Name,Price,Count\nTea,3.20,4\nCoffee with a long name,4.10,12\n", false))
            }
        }
    }

    /** Every state a pull request can be in, and changes of every kind. */
    private fun states(tail: String, dark: Boolean) {
        val long = "Give every row of the list its own state, so that one new message no longer draws all of them again on a phone with a slow processor and a great many conversations"
        val names = listOf("build", "unit tests", "lint", "screenshots", "deploy preview with a name that is far too long for one line of a phone")
        val many = List(200) { PullCheck("${names[it % 5]} ${it + 1}", if (it % 40 == 3) "failure" else if (it % 30 == 7) "pending" else "success", url = "https://x") }
        val each = listOf(
            "merged" to pull.copy(state = "merged", mergedAt = ago(60)), "closed" to pull.copy(state = "closed", closedAt = ago(60)), "draft" to pull.copy(isDraft = true, author = Actor("me")),
            "conflicts" to pull.copy(mergeability = "conflicting", author = Actor("me")), "long" to pull.copy(title = long, checks = emptyList(), body = "", labels = emptyList(), headBranch = "somebody/with-a-very-long-name/and-a-branch-that-goes-on-and-on"), "checks" to pull.copy(checks = many, author = Actor("me")),
        )
        for ((name, state) in each) shoot("state-$name$tail", dark) { scene -> val model = able(scene, state); PullPage(pullRoute(), model, state.title) { } }
        shoot("state-checks-menu$tail", dark, act = { tap("Checks failing") }) { scene -> val model = able(scene, each.last().second); PullPage(pullRoute(), model, pull.title) { } }
        shoot("state-checks-all$tail", dark, act = { tap("Checks failing"); tap("Checks") }) { scene -> val model = able(scene, each.last().second); PullPage(pullRoute(), model, pull.title) { } }
        shoot("sure-ready$tail", dark, act = { tap("Mark ready") }) { scene -> val model = able(scene, each[2].second); PullPage(pullRoute(), model, pull.title) { } }
        shoot("sure-rebase$tail", dark, act = { tap("Branch"); tap("Update with a merge") }) { scene -> val model = able(scene, pull); PullPage(pullRoute(), model, pull.title) { } }
        shoot("sure-tick$tail", dark, act = { tap("Refunds") }) { scene -> val model = able(scene, pull); PullPage(pullRoute(), model, pull.title) { } }
        shoot("pick-people$tail", dark) { scene ->
            val sending = rememberSending("pictures")
            remember { scene.sheets.show { PickSheet("Request review", "Search people and teams", "", {}, listOf("ivy", "omar", "lena").map { PickItem(it, it, null, it == "omar") { Avatar(Actor(it), 28.dp) } }, true, false, null, "", commit = PickCommit("Request review", "Asks omar for a review.", sending) { }) { } } }
        }
        for (font in listOf(1f, 2f)) shoot("discussion${if (font > 1f) "-large" else ""}$tail", dark, font) { scene -> val model = able(scene); remember { scene.navigator.discussion(model, "t1") } }
        val kinds = """
            diff --git a/logo.png b/logo.png
            index 1..2 100644
            Binary files a/logo.png and b/logo.png differ
            diff --git a/src/a/very/deep/folder/with/a/long/name/OldName.kt b/src/a/very/deep/folder/with/a/long/name/NewName.kt
            similarity index 100%
            rename from src/a/very/deep/folder/with/a/long/name/OldName.kt
            rename to src/a/very/deep/folder/with/a/long/name/NewName.kt
            diff --git a/run.sh b/run.sh
            old mode 100644
            new mode 100755
            diff --git a/space.kt b/space.kt
            --- a/space.kt
            +++ b/space.kt
            @@ -40,3 +40,3 @@ class Space
             val a = 1
            -val b = 2
            +val b = 2${"  "}
             val c = 3
        """.trimIndent() + "\n"
        shoot("kinds$tail", dark) { scene ->
            runBlocking { ReviewStore.of(scene.graph).cache.write("a\ndiff\n${ref.json()}\nnull\nnull", WireJson.encodeToJsonElement(DiffPage.serializer(), DiffPage(kinds))) }
            PullRequestDiffScreen(Route.PullRequestDiff("a", "p", "acme/shop", 218))
        }
    }

    /** Approvals that came and went, as GitLab tells them, and workflows that wait for a person. */
    private fun now(tail: String, dark: Boolean = true, font: Float = 1f) {
        val merge = pull.copy(
            provider = "gitlab", url = "https://gitlab.com/acme/shop/-/merge_requests/218", mergeability = "mergeable", baseComparison = "up-to-date", workflowApprovalsRequired = 2,
            capabilities = pull.capabilities.copy(actions = all + "approve-workflows"), viewerPermissions = pull.viewerPermissions.copy(actions = all + "approve-workflows"),
            checks = listOf(PullCheck("lint", "success"), PullCheck("CI / build and test", "action-required"), PullCheck("CI / screenshots", "action-required"), PullCheck("deploy preview", "pending")),
        )
        val told = PullActivity(
            reviewers = listOf(Actor("omar")), commits = listOf(PullCommit("a1b2c3d4e5", "Round totals half up", ago(90), 12, 4)),
            comments = listOf(
                PullComment("1", "review", Actor("ivy"), "", ago(150), reviewState = "APPROVED", approvalConfirmed = false), PullComment("2", "review", Actor("ivy"), "", ago(120), reviewState = "DISMISSED"),
                PullComment("3", "review", Actor("omar-of-the-payments-team"), "", ago(100), reviewState = "APPROVED", approvalConfirmed = false), PullComment("4", "review", Actor("lena"), "Good to go.", ago(40), reviewState = "APPROVED", approvalConfirmed = true),
            ),
        )
        @Composable fun Page(scene: Scene) {
            val scope = rememberCoroutineScope()
            val model = remember {
                PullModel(PullTarget("a", ref), null, true, true, true, Answer(), Answer<PullActivity>().also { it.value = told }, Answer(), Answer(), merge, null, false, true, mutableStateListOf(), scene.graph, scene.navigator, scope)
            }
            PullPage(pullRoute(), model, merge.title) { }
        }
        shoot("now-pull$tail", dark, font) { Page(it) }
        shoot("now-checks$tail", dark, font, { tap(say(R.string.review_checks_blocked)) }) { Page(it) }
        shoot("now-reviews$tail", dark, font, { tap(say(R.string.review_approved)) }) { Page(it) }
        shoot("now-activity$tail", dark, font) { scene ->
            runBlocking {
                ReviewStore.of(scene.graph).cache.write("null\npullRequests.detail\n${ref.json()}", WireJson.encodeToJsonElement(PullDetail.serializer(), merge))
                ReviewStore.of(scene.graph).cache.write("null\npullRequests.activity\n${ref.json()}", WireJson.encodeToJsonElement(PullActivity.serializer(), told))
            }
            PullRequestScreen(pullRoute(PullPart.Activity))
        }
    }

    /** What opens out of what is touched. */
    private fun menus() {
        fun page(scene: Scene): @Composable () -> Unit = { val model = able(scene); PullPage(pullRoute(), model, model.pull!!.title) { } }
        shoot("menu-checks", act = { tap("Checks passed") }) { page(it)() }
        shoot("menu-reviews", act = { tap("Approved") }) { page(it)() }
        shoot("menu-branch", act = { tap("Branch") }) { page(it)() }
        shoot("menu-ask", act = { tap("More"); tap("Close pull request") }) { page(it)() }
        shoot("menu-agent", act = { tap("More"); tap("Ask the agent") }) { page(it)() }
        shoot("menu-more", act = { tap("More") }) { page(it)() }
        shoot("menu-edit", act = { tap("More"); tap("Edit") }) { page(it)() }
        shoot("menu-row", act = { tap("shop number 218", long = true) }) { Lists(it) }
        shoot("menu-labels", act = { tap("Filter"); tap("Labels") }) { Lists(it) }
        shoot("menu-state", act = { tap("Filter"); tap("State") }) { Lists(it) }
        shoot("menu-diff", act = { tap("More") }) { PullRequestDiffScreen(Route.PullRequestDiff("a", "p", "acme/shop", 218)) }
        shoot("lines") { Box(Modifier.fillMaxSize()) { PageDock(remember { DockForm.Write { LinesBar("Lines 12 to 18", "Touch the last line", DockAct(say(R.string.review_comment_action)) { }, { }, { }) { } } }) } }
        for ((name, words) in listOf("Total.kt" to "class Cart {\n    fun total() = 1\n}\n", "readme.md" to "# Shop\n\nWhat the **cart** does.\n")) {
            fun attached(scene: Scene): @Composable () -> Unit = {
                val key = remember {
                    val file = scene.graph.drafts.files.create(name.substringAfterLast('.')).apply { writeText(words) }
                    val draft = DraftFile(name = name, mimeType = "text/plain", sizeBytes = file.length(), file = file.name)
                    scene.graph.drafts.open("pictures").attach(listOf(draft))
                    draft.id
                }
                AttachmentScreen(Route.Attachment("a", key, name, "text/plain", 40, draftKey = "pictures"))
            }
            shoot("file-${name.substringAfterLast('.')}") { attached(it)() }
            shoot("menu-file-${name.substringAfterLast('.')}", act = { tap("More") }) { attached(it)() }
        }
        shoot("edit") { scene -> val model = able(scene); remember { scene.sheets.show { EditSheet(model, EditWhat.Title, it) } } }
    }

    @Composable
    private fun Lists(scene: Scene) {
        val scope = rememberCoroutineScope()
        val model = remember { PullListModel(ReviewStore.of(scene.graph), scope) }
        val refine = PullRefine(emptyList(), null, PullListControls(), "", model, { _, _ -> }, { })
        val views = rememberPullViews(refine)
        val menus = LocalMenus.current
        Column {
            PaneHead(headline(R.plurals.review_pulls_waiting, 3, true), say(R.string.review_offline_list))
            ListTools(refine.words(null), say(R.string.review_search_pulls), refine.narrowed, listOf(R.string.review_seg_all, R.string.review_seg_to_review, R.string.review_seg_yours).map { say(it) }, 1, { }, { menus.open(refine.menu(scene.navigator, views), it) }) { }
            entries.forEachIndexed { index, it -> PullRow(PlacedPull("a", it), null, model, Modifier.listCard(placeOf(index, entries.size))) }
            PullSkeletons(1)
            IssueRow(PlacedIssue("a", IssueEntry("p", "", "github", "github.com", "acme/shop", "190", "#190", issue.title, "u", Actor("omar"), issue.state, 1, ago(300), commentCount = 1)), Modifier)
        }
        PageDock(remember { DockForm.Places(listOf(Tab("Home", Icons.Home), Tab("Threads", Icons.Threads), Tab("Pull requests", Icons.PullRequest)), 2, { PlacesNow() }, { }) { } })
    }

    /** One test, since Compose keeps one dispatcher for the process, which does not survive the reset between two. */
    @Test fun pictures() {
        labels()
        starts("")
        screens("")
        now("")
        now("-light", dark = false)
        now("-large", font = 2f)
        menus()
        states("", dark = true)
        states("-light", dark = false)
        guides()
        starts("-light", dark = false)
        screens("-light", dark = false)
        starts("-large", font = 2f)
        screens("-large", font = 2f)
        // A tap finds words, so those that open something keep to English.
        RuntimeEnvironment.setQualifiers("de-w320dp-h568dp-xhdpi")
        starts("-small-de")
        RuntimeEnvironment.setQualifiers("de-w411dp-h891dp-420dpi")
        still("-de")
        now("-de")
        RuntimeEnvironment.setQualifiers("de-w320dp-h568dp-xhdpi")
        still("-small")
        RuntimeEnvironment.setQualifiers("ja-w448dp-h997dp-480dpi")
        still("-ja")
        RuntimeEnvironment.setQualifiers("ar-rXB-ldrtl-w411dp-h891dp-420dpi")
        still("-rtl")
        RuntimeEnvironment.setQualifiers("en-rUS-w1280dp-h800dp-land-mdpi")
        still("-wide")
    }

    /** The pages alone, for other languages and windows. */
    private fun still(tail: String) {
        shoot("pull$tail") { scene -> val model = able(scene); PullPage(pullRoute(), model, model.pull!!.title) { } }
        shoot("activity$tail") { PullRequestScreen(pullRoute(PullPart.Activity)) }
        shoot("diff$tail") { PullRequestDiffScreen(Route.PullRequestDiff("a", "p", "acme/shop", 218)) }
        shoot("issue$tail") { IssueScreen(Route.Issue("a", "p", "github", "acme/shop", "190")) }
        shoot("list$tail") { Lists(it) }
        shoot("menu-pull$tail", act = { tap(say(R.string.review_more)) }) { scene -> val model = able(scene); PullPage(pullRoute(), model, model.pull!!.title) { } }
        shoot("menu-filters$tail", act = { tap(say(R.string.review_filters)) }) { Lists(it) }
    }
}
