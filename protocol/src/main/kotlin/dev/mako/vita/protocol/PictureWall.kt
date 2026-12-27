package dev.mako.vita.protocol

/** One place on the wall: a picture, or several nearly equal ones of which the last is seen. */
data class PicturePile(val pictures: List<SeenPicture>) {
    val top: SeenPicture get() = pictures.last()
    val id: String get() = top.id
}

/** What was shown or seen without a word between, in the order it is read. */
data class PictureMoment(val id: String, val piles: List<PicturePile>) {
    val at: Long get() = piles.last().top.at
    val said: String? get() = piles.lastOrNull { it.top.said != null }?.top?.said
}

private const val PileFrom = 4

/**
 * Puts [pictures], oldest first, into moments, newest first. Only what the agent merely looked at is
 * piled, never what it chose to show. [look] tells whether two pictures are nearly the same, or null
 * while nobody has seen them both.
 */
fun pictureMoments(pictures: List<SeenPicture>, look: (SeenPicture, SeenPicture) -> Boolean? = { _, _ -> null }): List<PictureMoment> {
    val piles = ArrayList<PicturePile>()
    var run = ArrayList<SeenPicture>()
    fun close() {
        if (run.size >= PileFrom) piles += PicturePile(run) else run.forEach { piles += PicturePile(listOf(it)) }
        run = ArrayList()
    }
    for (picture in pictures) {
        if (run.isNotEmpty() && !belongs(run.last(), picture, look)) close()
        run += picture
    }
    close()
    return piles.groupBy { it.top.moment }.map { (id, group) -> PictureMoment(id, group) }.sortedByDescending { it.at }
}

private fun belongs(one: SeenPicture, next: SeenPicture, look: (SeenPicture, SeenPicture) -> Boolean?): Boolean {
    if (one.shown || next.shown || one.film || next.film || one.run != next.run) return false
    if (one.size != next.size) return false
    return look(one, next) ?: (one.moment == next.moment && one.size != null && one.series == next.series)
}

private val SeriesNumbers = Regex("[0-9]+")

/** Where a picture comes from, without what counts up: `run/step-1.png` and `run/step-2.png` are of one series. */
private val SeenPicture.series: String
    get() = when (source) {
        is PictureSource.File -> source.path.replace(SeriesNumbers, "#")
        is PictureSource.Output -> "output"
        else -> id
    }

/** The earlier picture that [picture] is best compared with, among [others] of its chat, or null. */
fun earlierOf(picture: SeenPicture, others: List<SeenPicture>): SeenPicture? {
    val size = picture.size ?: return null
    val position = others.indexOf(picture)
    var sameSeries: SeenPicture? = null
    var closest: SeenPicture? = null
    val series = picture.series
    for (index in others.indices.reversed()) {
        val other = others[index]
        if (other.at > picture.at || other.at == picture.at && index >= position) continue
        if (other.size != size || other.film || other.guess || other.entry == picture.entry && other.source == picture.source) continue
        // Prefer a pair shown in one answer, then the same series, then the closest matching size.
        if (other.entry == picture.entry) return other
        if (sameSeries == null && other.series == series) sameSeries = other
        if (closest == null) closest = other
    }
    return sameSeries ?: closest
}

/** Some pictures beside each other, all [height] tall, from [first] on. */
data class WallRow(val first: Int, val widths: List<Float>, val height: Float)

/** A very long page or a panorama is cut on the wall, so that its neighbours keep some room. */
val WallShapes = 0.42f..3.2f
private const val UsualShape = 4f / 3f

/**
 * Rows of pictures in their own proportions, filling [room]. A row is about [ideal] tall. The last one, and
 * one that would have to be blown up to fill the width, stays at that height and ends where it ends.
 */
fun wallRows(shapes: List<Float?>, room: Float, gap: Float, ideal: Float): List<WallRow> {
    if (room <= 0f) return emptyList()
    val sides = shapes.map { shape -> (shape?.takeIf { it > 0f && it.isFinite() } ?: UsualShape).coerceIn(WallShapes) }
    val rows = ArrayList<WallRow>()
    var from = 0
    while (from < sides.size) {
        var count = 0
        var sum = 0f
        fun filling(sum: Float, count: Int) = (room - gap * (count - 1)) / sum
        while (from + count < sides.size) {
            val next = filling(sum + sides[from + count], count + 1)
            // Taken in while the row comes closer to the height that is good to look at.
            if (count > 0 && next < ideal && ideal - next > filling(sum, count) - ideal) break
            sum += sides[from + count]
            count++
            if (next <= ideal) break
        }
        val height = minOf(filling(sum, count), ideal * 1.35f)
        val last = from + count == sides.size
        val tall = if (last && height > ideal && count > 1) ideal else height
        rows += WallRow(from, List(count) { sides[from + it] * tall }, tall)
        from += count
    }
    return rows
}
