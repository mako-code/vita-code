package dev.mako.vita.protocol

import java.util.concurrent.atomic.AtomicLong

/**
 * Parses a text that is still being written. Finished lines are read once. Each update reads only
 * what is new and the paragraph, row or line of code being written, however long the text is.
 *
 * Not for use from two threads at a time.
 */
class MarkdownStream(options: MdOptions = MdOptions()) {
    private val options = if (options.document == null) options.copy(document = "stream-${streams.incrementAndGet()}") else options
    private var parser = MarkdownParser(this.options, MarkdownStore())
    private var read = 0
    private var text = ""
    private var finished = false
    private var shown: List<MdBlock> = emptyList()

    /** Characters looked at so far, for tests. */
    internal var work = 0L
        private set

    /**
     * The blocks of [text], which usually is the text of the last call with more at its end. Blocks
     * that did not change are the same instances as before.
     *
     * Until [finished], a construct that is only half there looks as it will when it is complete:
     * `**bo` is already bold, and half a link shows its words.
     */
    fun update(text: String, finished: Boolean = false): List<MdBlock> {
        if (text === this.text && finished == this.finished) return shown
        if (!continues(text)) {
            parser = MarkdownParser(options, MarkdownStore())
            read = if (text.startsWith('\uFEFF')) 1 else 0
        }
        this.text = text
        this.finished = finished
        while (true) {
            val end = text.indexOf('\n', read)
            if (end == -1) break
            parser.line(MarkdownLine(text.substring(read, if (end > read && text[end - 1] == '\r') end - 1 else end), read))
            work += end - read + 1
            read = end + 1
        }
        work += text.length - read
        val rest = if (read < text.length) MarkdownLine(text.substring(read).removeSuffix("\r"), read) else null
        parser.store.keep(shown)
        val preview = parser.fork(live = !finished)
        if (rest != null) preview.line(rest)
        preview.finish()
        // A definition that came after its links changes how those were cut into blocks.
        val late = finished && preview.definitions.late
        shown = if (late) reuse(again(preview.definitions), 0) else reuse(preview.store.view(), parser.store.size)
        work += preview.work
        return shown
    }

    private fun again(definitions: MarkdownDefinitions): MarkdownStore.View {
        val whole = MarkdownParser(options, MarkdownStore(), definitions.known())
        var at = if (text.startsWith('\uFEFF')) 1 else 0
        while (at < text.length) {
            val end = text.indexOf('\n', at).let { if (it == -1) text.length else it }
            whole.line(MarkdownLine(text.substring(at, end).removeSuffix("\r"), at))
            at = end + 1
        }
        whole.finish()
        return whole.store.view()
    }

    /** Swaps every block from [from] on that equals the one shown at its place for that instance. */
    private fun reuse(blocks: MarkdownStore.View, from: Int): List<MdBlock> = blocks.also { it.reuse(shown, from) }

    /** Whether [next] goes on from the text read so far. Looks at a few places, since comparing it all would take longer with every update. */
    private fun continues(next: String): Boolean {
        if (next.length < text.length || next.length < read) return false
        val tail = minOf(256, text.length)
        if (!next.regionMatches(text.length - tail, text, text.length - tail, tail)) return false
        val step = maxOf(1, text.length / 8)
        for (at in 0 until text.length step step) if (!next.regionMatches(at, text, at, minOf(32, text.length - at))) return false
        return true
    }

    private companion object {
        val streams = AtomicLong()
    }
}

/**
 * Finished blocks in an array that only grows, so that a list of them can be handed out without
 * copying. A fork shares the array and keeps its own blocks after it.
 */
internal class MarkdownStore private constructor(private var done: Array<MdBlock?>, private var count: Int, private val fork: Boolean) {
    constructor() : this(arrayOfNulls(16), 0, false)

    private val more = ArrayList<MdBlock>()
    private var shown: List<MdBlock> = emptyList()
    val size get() = count + more.size

    /** The blocks on screen, whose instances are used again when an equal block comes to their place. */
    fun keep(shown: List<MdBlock>) {
        this.shown = shown
    }

    operator fun get(at: Int): MdBlock = if (at < count) done[at]!! else more[at - count]

    fun add(block: MdBlock) {
        if (fork) {
            more += block
            return
        }
        if (count == done.size) done = done.copyOf(count * 2)
        done[count] = shown.getOrNull(count)?.takeIf { it == block } ?: block
        count++
    }

    /** Lists handed out before keep the old block. */
    operator fun set(at: Int, block: MdBlock) {
        if (at >= count) {
            more[at - count] = block
        } else {
            done = done.copyOf()
            done[at] = block
        }
    }

    fun fork() = MarkdownStore(done, count, true)

    fun view(): View = View(done, count, more.toTypedArray())

    class View(private val done: Array<MdBlock?>, private val count: Int, private val more: Array<MdBlock>) : AbstractList<MdBlock>(), RandomAccess {
        override val size get() = count + more.size
        override fun get(index: Int): MdBlock = if (index < count) done[index]!! else more[index - count]

        fun reuse(shown: List<MdBlock>, from: Int) {
            for (index in from until minOf(size, shown.size)) {
                val before = shown[index]
                if (before === get(index) || before != get(index)) continue
                if (index < count) done[index] = before else more[index - count] = before
            }
        }
    }
}
