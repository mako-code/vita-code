package dev.mako.vita.code.thread

import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.PictureLook
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.PictureMoment
import dev.mako.vita.protocol.PicturePile
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.earlierOf
import dev.mako.vita.protocol.pictureMoments
import dev.mako.vita.protocol.wallRows
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/** A picture with the thread it is from. */
internal data class WallPicture(val thread: ThreadKey, val picture: SeenPicture, /** Its computer no longer has it, and this phone no copy. */ val lost: Boolean = false) {
    val id: String get() = picture.id
}

/** One place in a row, [width] pixels wide. */
internal data class WallTile(val pile: List<WallPicture>, val width: Int) {
    val top: WallPicture get() = pile.last()
}

/** One line of the wall. Each is a row of the lazy list, so that hundreds of pictures cost what is seen. */
internal sealed interface WallItem {
    val key: String

    data class Day(val day: LocalDate) : WallItem {
        override val key get() = "day $day"
    }

    data class Chat(val thread: ThreadKey, val day: LocalDate, val at: Long, val said: String?) : WallItem {
        override val key get() = "chat $day $thread"
    }

    /** What the user had asked for, over the pictures that came of it. */
    data class Turn(val id: String, val words: String?, val at: Long) : WallItem {
        override val key get() = "turn $id"
    }

    data class Row(override val key: String, val tiles: List<WallTile>, val height: Int, val last: Boolean) : WallItem

    data class Said(val of: WallPicture, val words: String) : WallItem {
        override val key get() = "said ${of.id}"
    }

    /** Those that are not there any more, in place of empty tiles. */
    data class Lost(override val key: String, val pictures: List<WallPicture>) : WallItem {
        val count get() = pictures.size
    }

    data class All(val thread: ThreadKey, val day: LocalDate, val count: Int) : WallItem {
        override val key get() = "all $day $thread"
    }
}

/** The lines, and every picture in the order the wall is read. */
internal class Wall(val items: List<WallItem>, val pictures: List<WallPicture>) {
    // The layout is built off the UI thread. Keep references here, never a player or a connection.
    private val byChat = pictures.groupBy { it.thread }.mapValues { (_, rows) ->
        rows.map { it.picture }.filterNot { it.source is PictureSource.Web }.sortedBy { it.at }
    }

    val chats: Set<ThreadKey> get() = byChat.keys

    fun earlier(one: WallPicture): WallPicture? {
        if (one.picture.film) return null
        return earlierOf(one.picture, byChat[one.thread].orEmpty())?.let { WallPicture(one.thread, it) }
    }
}

/** Build only the pages that the viewer visits. The pager can request the same page many times. */
internal class WallPages<T : Any>(
    private val wall: Wall,
    allowWeb: (WallPicture) -> Boolean,
    private val make: (WallPicture, WallPicture?) -> T,
) : AbstractList<T>() {
    private val shown = wall.pictures.filter { it.picture.source !is PictureSource.Web || allowWeb(it) }
    private val ready = LinkedHashMap<Int, T>(8, 0.75f, true)
    override val size get() = shown.size

    fun position(picture: WallPicture): Int {
        return shown.indexOfFirst {
            it.thread == picture.thread && it.picture.entry == picture.picture.entry && it.picture.source == picture.picture.source
        }
    }

    override fun get(index: Int): T {
        ready[index]?.let { return it }
        val picture = shown[index]
        val page = make(picture, wall.earlier(picture))
        if (ready.size == 8) ready.remove(ready.keys.first())
        ready[index] = page
        return page
    }
}

internal class WallRoom(val width: Int, val gap: Int, val ideal: Int)

/** Rows of one chat on one day among all chats. */
private const val MostRows = 3

/**
 * Lays the wall out. What is on screen keeps its place: a size or a likeness learned while somebody
 * looks counts for what they have not reached yet, and for the next visit. So does that one is gone.
 */
internal class WallLayout(private val look: (WallPicture) -> PictureLook?, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val sizes = ConcurrentHashMap<String, Optional<MediaSize>>()
    private val looks = ConcurrentHashMap<String, Optional<PictureLook>>()

    /** Called for what comes on screen. */
    fun seen(tile: WallTile) = tile.pile.forEach { sizes.putIfAbsent(it.id, Optional.ofNullable(it.picture.size)) }

    private val left = HashMap<String, Set<String>>()

    /** Keep a partly loaded row steady. In a chat, a whole missing batch can share one retry
     * instead of leaving a screenful of dead tiles. A recovered file always gets its place back. */
    @Synchronized
    private fun there(group: String, all: List<WallPicture>, chat: Boolean = false): Pair<List<WallPicture>, List<WallPicture>> {
        val held = left[group]?.takeIf { all.any { sizes.containsKey(it.id) } }
        val missing = all.filter { it.lost }
        val gone = when {
            held == null || chat && missing.size == all.size -> missing.mapTo(HashSet()) { it.id }
            missing.isEmpty() -> emptySet()
            else -> {
                val hidden = missing.mapNotNullTo(HashSet()) { it.id.takeIf(held::contains) }
                if (chat && missing.size > 1) {
                    for (batch in all.groupBy { it.picture.moment }.values) {
                        if (batch.size > 1 && batch.all { it.lost }) batch.mapTo(hidden) { it.id }
                    }
                }
                hidden
            }
        }
        left[group] = gone
        return all.partition { it.id !in gone }
    }

    /** Somebody asks for [pictures] that were gone, so they get their places back while the wall is looked at. */
    @Synchronized
    fun again(pictures: List<WallPicture>) {
        val ids = pictures.mapTo(HashSet()) { it.id }
        left.entries.forEach { it.setValue(it.value - ids) }
    }

    private fun settled(picture: SeenPicture): SeenPicture = sizes[picture.id]?.let { if (it.orElse(null) == picture.size) picture else picture.copy(size = it.orElse(null)) } ?: picture

    private fun moments(all: List<WallPicture>): List<Pair<PictureMoment, Map<String, WallPicture>>> {
        val of = all.associateBy { it.id }
        fun lookOf(picture: SeenPicture) = looks.getOrPut(picture.id) { Optional.ofNullable(of[picture.id]?.let(look)) }.orElse(null)
        return pictureMoments(all.map { settled(it.picture) }) { one, next ->
            val first = lookOf(one)
            val second = lookOf(next)
            if (first == null || second == null) null else first.near(second)
        }.map { it to of }
    }

    private fun rows(piles: List<Pair<PicturePile, Map<String, WallPicture>>>, room: WallRoom): List<WallItem.Row> =
        wallRows(piles.map { (pile, _) -> pile.top.size?.let { it.width.toFloat() / it.height } }, room.width.toFloat(), room.gap.toFloat(), room.ideal.toFloat()).let { rows ->
            rows.mapIndexed { at, row ->
                val tiles = row.widths.mapIndexed { place, width -> WallTile(piles[row.first + place].let { (pile, of) -> pile.pictures.mapNotNull { of[it.id] } }, width.toInt()) }
                WallItem.Row("row ${tiles.first().top.let { "${it.thread} ${it.id}" }}", tiles, row.height.toInt(), at == rows.lastIndex)
            }
        }

    private fun dayOf(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** All chats: by day, and on each day by chat, the newest first. */
    fun ofAll(chats: Map<ThreadKey, List<WallPicture>>, room: WallRoom): Wall {
        val items = ArrayList<WallItem>()
        val pictures = ArrayList<WallPicture>()
        val gone = HashMap<Pair<LocalDate, ThreadKey>, List<WallPicture>>()
        val days = chats.flatMap { (thread, all) ->
            all.groupBy { dayOf(it.picture.at) }.map { (day, one) -> Triple(day, thread, there("$day $thread", one).also { gone[day to thread] = it.second }.first) }
        }.filter { it.third.isNotEmpty() }
        val counts = days.groupBy { it.second }.mapValues { (_, one) -> one.sumOf { it.third.size } }
        days
            .sortedWith(compareByDescending<Triple<LocalDate, ThreadKey, List<WallPicture>>> { it.first }.thenByDescending { it.third.maxOf { one -> one.picture.at } })
            .groupBy { it.first }.forEach { (day, there) ->
                items += WallItem.Day(day)
                for ((_, thread, all) in there) {
                    val moments = moments(all.sortedBy { it.picture.at })
                    items += WallItem.Chat(thread, day, moments.first().first.at, moments.firstNotNullOfOrNull { it.first.said })
                    val rows = rows(moments.flatMap { (moment, of) -> moment.piles.map { it to of } }, room)
                    val shown = if (rows.size <= MostRows + 1) rows else rows.take(MostRows)
                    items += shown
                    gone[day to thread]?.takeIf { it.isNotEmpty() }?.let { items += WallItem.Lost("lost $day $thread", it) }
                    if (shown.size < rows.size) items += WallItem.All(thread, day, counts.getValue(thread))
                    pictures += rows.flatMap { row -> row.tiles.flatMap { it.pile } }
                }
            }
        return Wall(items, pictures)
    }

    /** One chat: by what was asked for, and below it moment by moment with the words that belong to each. */
    fun ofChat(all: List<WallPicture>, asked: Map<String, String>, room: WallRoom): Wall {
        val items = ArrayList<WallItem>()
        val pictures = ArrayList<WallPicture>()
        val turns = all.groupBy { it.picture.run ?: it.picture.moment }.map { (turn, there) -> turn to there.sortedBy { it.picture.at } }.sortedByDescending { it.second.last().picture.at }
        for ((turn, whole) in turns) {
            val (there, gone) = there(turn, whole, chat = true)
            items += WallItem.Turn(turn, asked[turn], whole.last().picture.at)
            for ((moment, of) in moments(there)) {
                val rows = rows(moment.piles.map { it to of }, room)
                items += rows
                moment.said?.let { words -> of[moment.piles.last().top.id]?.let { items += WallItem.Said(it, words) } }
                pictures += rows.flatMap { row -> row.tiles.flatMap { it.pile } }
            }
            if (gone.isNotEmpty()) items += WallItem.Lost("lost $turn", gone)
        }
        return Wall(items, pictures)
    }
}
