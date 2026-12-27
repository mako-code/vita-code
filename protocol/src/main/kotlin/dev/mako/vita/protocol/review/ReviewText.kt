package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdSpan
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val emoji: Map<String, String> = (
    "+1 👍 -1 👎 thumbsup 👍 thumbsdown 👎 100 💯 rocket 🚀 tada 🎉 sparkles ✨ bug 🐛 fire 🔥 heart ❤️ eyes 👀 warning ⚠️ white_check_mark ✅ heavy_check_mark ✔️ x ❌ " +
        "construction 🚧 memo 📝 pencil ✏️ bulb 💡 zap ⚡ lock 🔒 unlock 🔓 key 🔑 package 📦 art 🎨 recycle ♻️ wrench 🔧 hammer 🔨 gear ⚙️ mag 🔍 link 🔗 pushpin 📌 " +
        "bookmark 🔖 books 📚 book 📖 boom 💥 star ⭐ star2 🌟 clap 👏 pray 🙏 muscle 💪 wave 👋 ok_hand 👌 raised_hands 🙌 point_right 👉 point_left 👈 point_up ☝️ point_down 👇 " +
        "smile 😄 smiley 😃 grin 😁 laughing 😆 joy 😂 wink 😉 blush 😊 thinking 🤔 confused 😕 cry 😢 sob 😭 rage 😡 scream 😱 sunglasses 😎 heart_eyes 😍 neutral_face 😐 " +
        "sweat_smile 😅 slightly_smiling_face 🙂 upside_down_face 🙃 see_no_evil 🙈 robot 🤖 ghost 👻 skull 💀 beers 🍻 coffee ☕ pizza 🍕 cake 🍰 gift 🎁 trophy 🏆 " +
        "green_heart 💚 blue_heart 💙 purple_heart 💜 yellow_heart 💛 broken_heart 💔 red_circle 🔴 green_circle 🟢 yellow_circle 🟡 orange_circle 🟠 large_blue_circle 🔵 " +
        "white_circle ⚪ black_circle ⚫ question ❓ exclamation ❗ bangbang ‼️ information_source ℹ️ no_entry ⛔ no_entry_sign 🚫 stop_sign 🛑 clock1 🕐 hourglass ⌛ " +
        "arrow_up ⬆️ arrow_down ⬇️ arrow_right ➡️ arrow_left ⬅️ heavy_plus_sign ➕ heavy_minus_sign ➖ chart_with_upwards_trend 📈 chart_with_downwards_trend 📉 bar_chart 📊 " +
        "computer 💻 iphone 📱 globe_with_meridians 🌐 test_tube 🧪 microscope 🔬 broom 🧹 wastebasket 🗑️ truck 🚚 lipstick 💄 rotating_light 🚨 green_apple 🍏 apple 🍎 " +
        "penguin 🐧 whale 🐳 snake 🐍 crab 🦀 octopus 🐙 cat 🐱 dog 🐶 seedling 🌱 herb 🌿 rainbow 🌈 sunny ☀️ cloud ☁️ snowflake ❄️ umbrella ☔ speech_balloon 💬 mega 📣 bell 🔔 " +
        "label 🏷️ card_file_box 🗃️ floppy_disk 💾 file_folder 📁 open_file_folder 📂 page_facing_up 📄 clipboard 📋 calendar 📅 date 📅 alarm_clock ⏰ stopwatch ⏱️ dart 🎯 " +
        "checkered_flag 🏁 triangular_flag_on_post 🚩 jack_o_lantern 🎃 christmas_tree 🎄 egg 🥚 shipit 🐿️ beetle 🪲 ambulance 🚑 adhesive_bandage 🩹 passport_control 🛂 goal_net 🥅 alembic ⚗️"
    ).split(' ').chunked(2).associate { it[0] to it[1] }

private val alias = Regex(""":([a-z0-9_+-]+):""")
fun withEmoji(text: String): String = if (text.count { it == ':' } < 2) text else alias.replace(text) { emoji[it.groupValues[1]] ?: it.value }

private val gitHubReference = Regex("""(?<![\w/&#`-])(?:([\w.-]+/[\w.-]+)?#|GH-)(\d{1,9})\b|(?<![\w/#.-])(?=[0-9a-f]*[a-f])(?=[0-9a-f]*\d)([0-9a-f]{7,40})(?![\w/.-])|(?<![\w/`.@])@([A-Za-z0-9](?:[A-Za-z0-9-]{0,38}))(?![\w/@])""")
private val gitLabReference = Regex("""(?<![\w/&#`-])([\w.-]+(?:/[\w.-]+)+)?([#!])(\d{1,9})\b|(?<![\w/#.-])(?=[0-9a-f]*[a-f])(?=[0-9a-f]*\d)([0-9a-f]{7,40})(?![\w/.-])""")

/** The references a host links by itself in plain text: issues, pull requests, commits and people. */
fun autolink(text: String, forge: Forge, repositoryUrl: String): List<Pair<IntRange, String>> {
    val root = repositoryUrl.trimEnd('/')
    return when (forge.kind) {
        "github" -> gitHubReference.findAll(text).map { match ->
            val (other, number, sha, person) = match.destructured
            val origin = root.split('/').take(3).joinToString("/")
            match.range to when {
                person.isNotEmpty() -> "$origin/$person"
                sha.isNotEmpty() -> forge.commitUrl(root, sha)
                other.isNotEmpty() -> "$origin/$other/issues/$number"
                else -> "$root/issues/$number"
            }
        }.toList()
        "gitlab" -> gitLabReference.findAll(text).map { match ->
            val (other, sigil, number, sha) = match.destructured
            val base = if (other.isEmpty()) root else root.split('/').take(3).joinToString("/") + "/$other"
            match.range to if (sha.isNotEmpty()) forge.commitUrl(root, sha) else if (sigil == "!") "$base/-/merge_requests/$number" else "$base/-/issues/$number"
        }.toList()
        else -> emptyList()
    }
}

/** Makes a host's own references tappable and its emoji names into emoji. */
fun List<MdSpan>.forForge(forge: Forge, repositoryUrl: String?): List<MdSpan> = flatMap { span ->
    if (span.code || span.math || span.link != null || span.image != null) return@flatMap listOf(span)
    val text = if (forge.kind == "github" || forge.kind == "gitlab") withEmoji(span.text) else span.text
    val links = repositoryUrl?.let { autolink(text, forge, it) }.orEmpty()
    if (links.isEmpty()) return@flatMap listOf(if (text == span.text) span else span.copy(text = text))
    buildList {
        var at = 0
        for ((range, url) in links) {
            if (range.first > at) add(span.copy(text = text.substring(at, range.first)))
            add(span.copy(text = text.substring(range), link = url))
            at = range.last + 1
        }
        if (at < text.length) add(span.copy(text = text.substring(at)))
    }
}

fun MdBlock.forForge(forge: Forge, repositoryUrl: String?): MdBlock = when (this) {
    is MdBlock.Paragraph -> copy(text = text.forForge(forge, repositoryUrl))
    is MdBlock.Heading -> copy(text = text.forForge(forge, repositoryUrl))
    is MdBlock.Table -> copy(rows = rows.map { row -> row.map { it.forForge(forge, repositoryUrl) } })
    else -> this
}

/** The text with the box at [at] ticked or cleared. Nothing changes when there is no box. */
fun withTask(source: String, at: Int, checked: Boolean): String {
    val box = Regex("""\[[ xX]]""").find(source, at.coerceIn(0, source.length)) ?: return source
    if (box.range.first - at > 3) return source
    return source.replaceRange(box.range, if (checked) "[x]" else "[ ]")
}

/** Where a picture or link in a comment really leads. Hosts write uploads without their own address, and GitHub leaves `../` to the page. */
fun mediaUrl(url: String, forge: Forge, pageUrl: String): String {
    if (forge.kind == "github" && url.startsWith("../")) return pageUrl.toHttpUrlOrNull()?.resolve(url)?.toString() ?: url
    if (url.startsWith("//")) return "https:$url"
    if (!url.startsWith("/")) return url
    val link = parsePullLink(pageUrl)
    val origin = pageUrl.split('/').take(3).joinToString("/")
    return if (forge.kind == "gitlab" && url.startsWith("/uploads/") && link != null) link.repositoryUrl + url else origin + url
}

/** A text whose HTML tables were written as Markdown ones, and where its characters were before. */
class PlainTables(val text: String, private val moved: List<Pair<IntRange, Int>>) {
    /** Where the character at [at] stands in the text as it was written. */
    fun original(at: Int): Int {
        var shift = 0
        for ((range, length) in moved) {
            if (range.first - shift + length > at) break
            shift += range.last + 1 - range.first - length
        }
        return at + shift
    }
}

private val htmlTable = Regex("""<table\b[^>]*>(.*?)</table>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val htmlRow = Regex("""<tr\b[^>]*>(.*?)(?=</tr>|<tr\b|$)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val htmlCell = Regex("""<(td|th)\b[^>]*>(.*?)(?=</t[dh]>|<t[dh]\b|$)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val htmlImage = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
private val fenced = Regex("""^(`{3,}|~{3,}).*?^\1""", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
private fun attribute(tag: String, name: String) = Regex("""\b$name\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }

private fun cellText(html: String): String = htmlImage.replace(html) { image ->
    val address = attribute(image.value, "src") ?: return@replace ""
    "![${attribute(image.value, "alt").orEmpty().replace(Regex("[\\[\\]]"), "")}]($address)"
}.replace(Regex("""<br\s*/?>|</?p\b[^>]*>|\s+""", RegexOption.IGNORE_CASE), " ").replace("|", "\\|").trim()

/** People put pictures side by side with HTML tables. Tables inside tables and in code stay as they are. */
fun plainTables(source: String): PlainTables {
    if (!source.contains("<table", ignoreCase = true)) return PlainTables(source, emptyList())
    val code = fenced.findAll(source).map { it.range }.toList()
    val moved = ArrayList<Pair<IntRange, Int>>()
    val text = StringBuilder()
    var at = 0
    for (table in htmlTable.findAll(source)) {
        val body = table.groupValues[1]
        if (body.contains("<table", ignoreCase = true) || code.any { table.range.first in it }) continue
        val rows = htmlRow.findAll(body).map { row -> htmlCell.findAll(row.groupValues[1]).map { it.groupValues[1].lowercase() to cellText(it.groupValues[2]) }.toList() }.filter { it.isNotEmpty() }.toList()
        val columns = rows.maxOfOrNull { it.size } ?: continue
        fun line(cells: List<String>) = cells.plus(List(columns - cells.size) { "" }).joinToString(" | ", "| ", " |")
        val headed = rows.first().all { it.first == "th" }
        val lines = listOf(line(if (headed) rows.first().map { it.second } else emptyList()), line(List(columns) { "---" })) + rows.drop(if (headed) 1 else 0).map { row -> line(row.map { it.second }) }
        val written = lines.joinToString("\n", "\n\n", "\n\n")
        text.append(source, at, table.range.first).append(written)
        moved += table.range to written.length
        at = table.range.last + 1
    }
    return PlainTables(text.append(source, at, source.length).toString(), moved)
}

/** The pictures of a table that holds nothing else, by row and column, or null. */
fun MdBlock.Table.pictures(): List<List<MdSpan?>>? {
    if (rows.isEmpty()) return null
    val found = rows.map { row -> row.map { cell -> cell.filter { it.image != null || it.text.isNotBlank() } } }
    if (found.any { row -> row.any { it.size > 1 || it.singleOrNull()?.let { span -> span.image == null } == true } } || found.all { row -> row.all { it.isEmpty() } }) return null
    return found.map { row -> row.map { it.singleOrNull() } }
}
