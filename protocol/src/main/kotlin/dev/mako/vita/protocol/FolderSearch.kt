package dev.mako.vita.protocol

/** A typed path as the folder it is in, and the start of a name that is still being typed. */
fun splitTypedPath(path: String): Pair<String, String> {
    val cut = path.indexOfLast { it == '/' || it == '\\' }
    return if (cut < 0) path to "" else path.substring(0, cut + 1) to path.substring(cut + 1)
}

private val joints = charArrayOf(' ', '-', '_', '.')

private fun rank(name: String, wanted: String): Int? {
    val at = name.indexOf(wanted)
    return when {
        name == wanted -> 0
        at == 0 -> 1_000 + name.length
        at > 0 -> {
            val joint = generateSequence(at) { from -> name.indexOf(wanted, from + 1).takeIf { it > 0 } }.firstOrNull { name[it - 1] in joints }
            if (joint != null) 2_000 + joint else 3_000 + at
        }
        else -> {
            var next = 0
            var last = 0
            name.forEachIndexed { index, char -> if (next < wanted.length && char == wanted[next]) { next++; last = index } }
            if (next == wanted.length) 4_000 + last else null
        }
    }
}

/** The names of a folder that fit what is typed, best first, whatever their accents. Hidden ones only show after a dot. */
fun <T> matchingFolders(all: List<T>, typed: String, name: (T) -> String): List<T> {
    val seen = all.filter { typed.startsWith(".") || !name(it).startsWith(".") }
    if (typed.isEmpty()) return seen
    val wanted = foldText(typed)
    return seen.mapNotNull { one -> rank(foldText(name(one)), wanted)?.let { it to one } }.sortedBy { it.first }.map { it.second }
}
