package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.WordsToFind

/** Where words stand in the lines of one file, one hit after the other. */
class FoundInFile(val file: DiffFile, private val lines: IntArray, private val starts: IntArray, private val ends: IntArray) {
    val size: Int get() = lines.size
    fun line(hit: Int): Int = lines[hit]
    fun start(hit: Int): Int = starts[hit]
    fun end(hit: Int): Int = ends[hit]

    /** The first hit that is not above [line]. [size] when there is none. */
    fun from(line: Int): Int {
        var low = 0
        var high = lines.size
        while (low < high) {
            val middle = (low + high) / 2
            if (lines[middle] < line) low = middle + 1 else high = middle
        }
        return low
    }

    /** The hits in one line. */
    fun on(line: Int): IntRange = from(line) until from(line + 1)
}

/** One of the hits: the file it is in, and which of the hits there it is. */
data class FoundHit(val found: FoundInFile, val hit: Int) {
    val line: Int get() = found.line(hit)
}

/** Every place where [query] stands in some files, in the order of these. */
class FoundLines(val query: String, val files: List<FoundInFile>) {
    /** How many hits come before each file. */
    private val before = IntArray(files.size + 1).also { sums -> files.forEachIndexed { at, one -> sums[at + 1] = sums[at] + one.size } }
    private val byFile = java.util.IdentityHashMap<DiffFile, FoundInFile>(files.size).also { all -> files.forEach { all[it.file] = it } }
    val total: Int get() = before.last()

    fun of(file: DiffFile): FoundInFile? = byFile[file]

    fun at(index: Int): FoundHit? {
        if (index !in 0 until total) return null
        var low = 0
        var high = files.lastIndex
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (before[middle] <= index) low = middle else high = middle - 1
        }
        return FoundHit(files[low], index - before[low])
    }

    /** The first hit that is not above [line] of the file at [place], and the very first one when none is left below. */
    fun next(place: Int, line: Int): Int {
        val here = files.getOrNull(place) ?: return 0
        val index = before[place] + here.from(line)
        return if (index < total) index else 0
    }

    /** Where [hit] is now that the files are others, or what is nearest to it. */
    fun follow(hit: FoundHit): Int {
        val old = hit.found.file
        val place = files.indexOfFirst { it.file === old }.takeIf { it >= 0 } ?: files.indexOfFirst { it.file.path == old.path }
        if (place < 0) return 0
        return if (files[place].file === old) before[place] + hit.hit else next(place, hit.line)
    }
}

/**
 * Looks for [query] in all lines of [files]. What [known] has of the same words is not looked for again, so that a file which
 * arrives costs only its own lines. [goesOn] is called again and again, to end a search nobody waits for any more.
 */
fun findLines(files: List<DiffFile>, query: String, known: FoundLines? = null, goesOn: () -> Unit = {}): FoundLines {
    val words = WordsToFind(query)
    val same = known?.takeIf { it.query == query }
    return FoundLines(query, files.map { file ->
        same?.of(file) ?: run {
            val lines = Hits()
            val starts = Hits()
            val ends = Hits()
            file.lines.forEachIndexed { index, line ->
                if (index % 256 == 0) goesOn()
                words.each(line.text) { start, end -> lines.add(index); starts.add(start); ends.add(end) }
            }
            FoundInFile(file, lines.all(), starts.all(), ends.all())
        }
    })
}

private class Hits {
    private var values = IntArray(0)
    private var size = 0
    fun add(value: Int) {
        if (size == values.size) values = values.copyOf(maxOf(8, size * 2))
        values[size++] = value
    }
    fun all(): IntArray = values.copyOf(size)
}
