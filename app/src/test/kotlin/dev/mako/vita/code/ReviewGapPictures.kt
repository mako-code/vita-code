package dev.mako.vita.code

import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Cart = "class Cart(private val items: List<Item>) {\n    fun total(): Money {\n        val sum = items.sumOf { it.price * it.count }\n        return Money(sum).rounded()\n    }\n\n    fun count() = items.sumOf { it.count }\n}"
private const val Money = "data class Money(val cents: Long) {\n    /** Rounds once, at the very end. */\n    fun rounded() = Money((cents + 50) / 100 * 100)\n}"
private const val Receipt = "class Receipt(private val cart: Cart) {\n    fun lines() = cart.lines().map(::line)\n    fun total() = cart.total()\n}"
private const val Notes = "# Rounding\n\nPrices are rounded **once**, when the total is known.\n\n## Why\n\n- Each item rounded on its own adds up to a wrong total.\n- Refunds use the same rule.\n\n```kotlin\nval total = cart.total()\n```\n\nSee [the cart](src/Cart.kt) for the total of a cart."

/** The new states of a review, in dark and light. Only when somebody wants to look. */
abstract class ReviewGapPictures(private val mode: ThemeMode) {
    private val tail = if (mode == ThemeMode.Dark) "dark" else "light"

    @Test
    fun draw() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val forge = StandInForge()
        val copy = WorkingCopy(forge.mac, "src/Cart.kt" to Cart, "src/Money.kt" to Money, "src/Receipt.kt" to Receipt)
        val patch = "diff --git a/src/Total.kt b/src/Total.kt\n--- a/src/Total.kt\n+++ b/src/Total.kt\n@@ -1,5 +1,5 @@\n class Cart {\n     fun total(): Money {\n-        return items.sumOf { it.price.rounded() }\n+        return items.sumOf { it.price }.rounded()\n     }\n }\n"
        val large = "diff --git a/src/Rates.kt b/src/Rates.kt\n--- a/src/Rates.kt\n+++ b/src/Rates.kt\n"
        with(copy.mac) {
            answers["projects.listEntries"] = { json("""{"entries":[{"path":"rounding.md","kind":"file"}]}""") }
            answers["filesystem.getMetadata"] = { json("""{"entries":[{"kind":"file"}]}""") }
            answers["projects.readFile"] = { json("""{"relativePath":"rounding.md","contents":${JsonPrimitive(Notes)},"byteLength":${Notes.length}}""") }
            pages["/api/pull-requests/diff"] = { MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body("""{"patch":${JsonPrimitive(patch + large)},"omittedFileStats":[{"path":"src/Rates.kt","additions":90000,"deletions":12}],"withheldFilesReadable":true}""").build() }
        }
        copy.mac.use {
            with(Phone()) {
                graph.prefs[AppearancePrefs.mode] = mode
                eachLine()
                val host = join(copy.mac)
                fun picture(name: String) { turn(900); shot("$name-$tail") }
                changesOf(host); until("the changes") { sees("class Cart") }; turn(600)
                tap("Read: src/Cart.kt"); tap("Read: src/Money.kt")
                copy.change { copy.files["src/Money.kt"] = Money.replace("+ 50", "+ 49") }
                until("the change") { sees("Changed since review") }; turn(1_500); picture("changed-since-review")
                tap("More"); picture("menu"); tap("Hide read files"); picture("read-files-hidden")
                graph.prefs[ReviewPrefs.hideViewed] = false; turn(500)
                holdLine("Added line 1: data class"); press("Added line 3:     fun rounded"); picture("copy-lines")
                back()
                tap("More"); tap("Find"); write("Find in these changes", "rounded"); until("the hit") { sees("1 of 2") }; picture("find-in-changes")
                back(); back(); turn(400)

                follow("vitacode://threads/${host.id}/work/files"); until("the folder") { sees("rounding.md") }; tap("rounding.md")
                until("the text") { sees("Prices are rounded once") }; picture("markdown-preview")
                tap("More"); tap("Find"); write("Find in this file", "total"); until("the hit") { sees("1 of ") }; picture("find-in-markdown")
                back(); back(); back(); back(); turn(400)

                follow("vitacode://pull-requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(500)
                tap("Review"); until("the changes") { sees("Line 1: class Cart") }; turn(500)
                holdLine("Line 1:"); press("Line 5:"); picture("copy-range-pull-request")
                back(); tap("More"); tap("Find"); write("Find in these changes", "rounded"); until("the hit") { sees("1 of 2") }; picture("find-part-loaded")
                end()
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewGapDarkPictures : ReviewGapPictures(ThemeMode.Dark)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewGapLightPictures : ReviewGapPictures(ThemeMode.Light)
