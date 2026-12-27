package dev.mako.vita.code.first.film


/** One line of code: where it begins, its words, and when it is written. Lengths are dp at the size of the main computer. */
internal class CodeLine(val computer: Int, val left: Float, val top: Float, val words: List<Word>, val begins: Float, val takes: Float) {
    /** [tone] is a place among the colors of the wave, or below 0 for the color of plain words. */
    class Word(val from: Float, val to: Float, val tone: Float)

    val long = words.last().to

    /** So far it is written at [t], letter by letter. */
    fun written(t: Float): Float {
        val share = (t - begins) / takes
        return if (share <= 0f) -1f else if (share >= 1f) long else (share * long / Letter).toInt() * Letter
    }

    private companion object { const val Letter = 6f }
}

/** A computer in the room of the film: its middle, how far away it is, and its size. */
internal class Computer(val x: Float, val y: Float, val away: Float, val wide: Float, val high: Float, val laptop: Boolean) {
    /** How large it is seen while the main one has the size [near]. */
    fun size(near: Float) = 1f / (1f / near + away)
}

/** Three computers and what they write. All together there are as many lines as the wave has threads. */
internal object Computers {
    val all = listOf(
        Computer(0f, 62f, 0f, 300f, 206f, true),
        Computer(-132f, -238f, 0.5f, 290f, 172f, false),
        Computer(224f, -480f, 1.05f, 230f, 134f, true),
    )

    const val Pitch = 18f
    const val Room = 21f
    private const val Indent = 18f
    private const val Gap = 7f

    private val texts = listOf(
        listOf("0 34 52 16", "1 26 60 40", "1 48 22", "2 30 44 70", "2 56 34", "2 24 88 28", "1 40 36 52", "2 62 30 18", "1 28 46", "0 20"),
        listOf("0 42 30", "1 24 66 36", "1 58 20 44", "2 36 50", "2 70 26", "1 32 48 22", "0 18"),
        listOf("0 28 54", "1 44 30 26", "1 22 62", "1 50 34", "0 24"),
    )
    private val begins = floatArrayOf(0.4f, 1.85f, 2.2f)
    private val paces = listOf(
        floatArrayOf(1.02f, 0.74f, 0.5f, 0.3f, 0.19f, 0.17f, 0.14f, 0.12f, 0.1f, 0.06f),
        floatArrayOf(0.3f, 0.26f, 0.22f, 0.2f, 0.18f, 0.18f, 0.08f),
        floatArrayOf(0.28f, 0.26f, 0.22f, 0.2f, 0.1f),
    )
    private val tones = floatArrayOf(0.12f, -1f, 0.62f, 0.3f, -1f, 0.9f, 0.45f)

    val lines: List<CodeLine> = texts.flatMapIndexed { at, text ->
        var time = begins[at]
        text.mapIndexed { row, line ->
            val numbers = line.split(' ').map { it.toFloat() }
            var x = 0f
            val words = numbers.drop(1).mapIndexed { word, long -> CodeLine.Word(x, x + long, tones[(row * 3 + word * 2 + at) % tones.size]).also { x += long + Gap } }
            val computer = all[at]
            CodeLine(at, Room - computer.wide / 2 + numbers[0] * Indent, Room - 2f - computer.high / 2 + row * Pitch, words, time, paces[at][row]).also { time += paces[at][row] }
        }
    }
}
