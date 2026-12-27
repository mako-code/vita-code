package dev.mako.vita.protocol

/**
 * Positions as text: lowercase digits read as a fraction, so there is always room for one more key
 * between two others. A smaller key lists higher. Every client writes these the same way.
 */
object OrderKeys {
    /** Starts a tier that sorts ahead of every plain key. */
    private const val Lead = "0"
    private const val ImpliedWidth = 10
    private val impliedMax = generateSequence(1L) { it * 26 }.elementAt(ImpliedWidth) - 1

    private fun valid(key: String): Boolean {
        val digits = key.removePrefix(Lead)
        // A last "a" leaves no room right above the key, and no client writes one.
        return digits.isNotEmpty() && digits.all { it in 'a'..'z' } && digits.last() != 'a'
    }

    private fun midpoint(a: String, b: String): String {
        if (b.isNotEmpty()) {
            var same = 0
            while (same < b.length && (a.getOrNull(same) ?: 'a') == b[same]) same++
            if (same > 0) return b.take(same) + midpoint(a.drop(same), b.drop(same))
        }
        val low = if (a.isEmpty()) 0 else a[0] - 'a'
        val high = if (b.isEmpty()) 26 else b[0] - 'a'
        if (high - low > 1) return ('a' + (low + high + 1) / 2).toString()
        if (b.length > 1) return b.take(1)
        return ('a' + low) + midpoint(a.drop(1), "")
    }

    /** A key between two neighbours. Null stands for the top or the bottom. Null when a neighbour's key is broken. */
    fun between(before: String?, after: String?): String? {
        val a = before.orEmpty()
        val b = after.orEmpty()
        if (a.isNotEmpty() && !valid(a) || b.isNotEmpty() && !valid(b) || b.isNotEmpty() && a >= b) return null
        if (b.startsWith(Lead)) return Lead + midpoint(a.drop(1), b.drop(1))
        if (a.startsWith(Lead)) return Lead + midpoint(a.drop(1), "")
        return midpoint(a, b)
    }

    /** Evenly spaced keys, for writing a whole section again. */
    fun spread(count: Int): List<String> {
        var width = 2
        var space = 26L * 26
        while (space <= (count + 1) * 2L) {
            width++
            space *= 26
        }
        val step = space.toDouble() / (count + 1)
        return List(count) { index ->
            var value = Math.round(step * (index + 1))
            if (value % 26 == 0L) value++
            val digits = CharArray(width)
            for (at in width - 1 downTo 0) {
                digits[at] = 'a' + (value % 26).toInt()
                value /= 26
            }
            String(digits)
        }
    }

    /** The key of a thread nobody arranged: newest first, and ahead of every arranged one. */
    fun at(time: Long): String {
        var value = impliedMax - time.coerceIn(0, impliedMax)
        val digits = CharArray(ImpliedWidth)
        for (index in ImpliedWidth - 1 downTo 0) {
            digits[index] = 'a' + (value % 26).toInt()
            value /= 26
        }
        return "$Lead${String(digits)}n"
    }

    /** Where newly pinned threads go: above the first pin of any machine, in the order given. */
    fun topOfPinned(existing: Collection<String?>, count: Int = 1): List<String?> {
        var first = existing.filterNotNull().minOrNull()
        return List(count) { between(null, first)?.also { first = it } }.reversed()
    }
}
