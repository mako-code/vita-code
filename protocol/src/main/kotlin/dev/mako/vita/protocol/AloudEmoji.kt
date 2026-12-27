package dev.mako.vita.protocol

/** English names of emoji, as screen readers say them. Read once, by the first reply that has one while the app speaks English. */
internal object AloudEmoji {
    private const val Joiner = 0x200D

    private class Names(val byCode: Map<String, String>, val starts: Set<Int>)

    private val names: Names by lazy {
        val byCode = HashMap<String, String>(2_600)
        val starts = HashSet<Int>()
        AloudEmoji::class.java.getResourceAsStream("/dev/mako/vita/protocol/emoji-names.txt")?.bufferedReader()?.useLines { lines ->
            for (line in lines) {
                val code = line.substringBefore(' ')
                byCode[code] = line.substringAfter(' ')
                starts += code.substringBefore('-').toInt(16)
            }
        }
        Names(byCode, starts)
    }

    class Found(val start: Int, val end: Int, val name: String)

    /** Skin tones and the mark that asks for a picture do not change a name. */
    private fun isVariant(code: Int) = code == 0xFE0F || code in 0x1F3FB..0x1F3FF

    fun find(text: String): List<Found> {
        if (text.none { it.code >= 0x2000 || it == '©' || it == '®' }) return emptyList()
        val found = ArrayList<Found>()
        var at = 0
        while (at < text.length) {
            val first = text.codePointAt(at)
            val step = Character.charCount(first)
            // Digits begin keycaps, which are only emoji with the cap.
            val possible = first in names.starts && (first >= 0x80 || text.startsWith("\u20E3", at + 1) || text.startsWith("\uFE0F\u20E3", at + 1))
            val match = if (possible) longest(text, at) else null
            if (match != null) found += match
            at = match?.end ?: (at + step)
        }
        return found
    }

    private fun longest(text: String, start: Int): Found? {
        val key = StringBuilder()
        var at = start
        var best: Found? = null
        var joins = false
        while (at < text.length && key.length < 64) {
            val code = text.codePointAt(at)
            at += Character.charCount(code)
            if (isVariant(code)) {
                best = best?.takeIf { it.end == at - Character.charCount(code) }?.let { Found(start, at, it.name) } ?: best
                continue
            }
            if (key.isNotEmpty()) key.append('-')
            key.append("%04X".format(code))
            val name = names.byCode[key.toString()]
            if (name != null) best = Found(start, at, name)
            else if (code != Joiner && !joins && key.length > 40) break
            joins = code == Joiner
            if (name == null && !joins && code < 0x2000 && at - start > 4) break
        }
        // Part of a joined picture without a name of its own is not that part alone.
        return best?.takeIf { it.end >= text.length || text.codePointAt(it.end) != Joiner }
    }
}
