package dev.mako.vita.code.live.terminal

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import androidx.compose.runtime.Immutable
import dev.mako.vita.protocol.TerminalFeed
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/** The colors of a terminal. The sixteen named ones do not follow the theme's tint. */
@Immutable
internal data class TerminalColors(
    val foreground: Int,
    val background: Int,
    val cursor: Int,
    val palette: List<Int>,
    val dark: Boolean,
)

/**
 * One terminal's text and state, kept while its screen is away so coming back shows it at once.
 *
 * Output is parsed on a thread of its own. A frame is taken only after the screen has drawn the one
 * before, so any amount of output costs the screen at most one frame's work per frame.
 */
internal class TerminalEmulator {
    private val handler = Handler(thread.looper)
    private val worker = handler.asCoroutineDispatcher()
    private var handle = 0L
    private var reader: TerminalFrameReader? = null
    private var dirty = false
    private var scrolled = 0
    private var jump = 0
    private var cols = 80
    private var rows = 24
    private var cell = 1 to 1
    private var pendingSurrogate: Char? = null
    private var closed = false
    private val drawn = AtomicBoolean(true)
    private val scrolling = AtomicBoolean(false)
    @Volatile private var wantedScroll = 0
    @Volatile private var wantedJump = 0

    /** The newest frame. Read on the main thread. */
    @Volatile var frame: TerminalFrame? = null
        private set

    /** Called on the worker when there is a new [frame]. */
    @Volatile var onFrame: (() -> Unit)? = null

    /** Called on the worker with what the terminal answers to a program's question. */
    @Volatile var onReply: ((String) -> Unit)? = null

    private fun open(): Long {
        if (handle == 0L && !closed) {
            handle = Ghostty.create(cols, rows)
            check(handle != 0L) { "Not enough memory for a terminal" }
            reader = TerminalFrameReader(handle)
        }
        return handle
    }

    private inline fun post(crossinline block: (Long) -> Unit) {
        handler.post { if (!closed) block(open()) }
    }

    private suspend fun <T> ask(otherwise: T, block: (Long) -> T): T = withContext(worker) { if (closed) otherwise else block(open()) }

    /** Takes output and returns once it has been parsed, which is what holds a fast program back. */
    suspend fun feed(feed: List<TerminalFeed>) {
        if (feed.isEmpty()) return
        ask(Unit) { handle ->
            for (item in feed) when (item) {
                TerminalFeed.Reset -> {
                    Ghostty.reset(handle)
                    pendingSurrogate = null
                    scrolled = 0
                    jump++
                }
                is TerminalFeed.Text -> feed(handle, item.data)
            }
            changed()
        }
    }

    private fun feed(handle: Long, data: String) {
        var text = pendingSurrogate?.plus(data) ?: data
        pendingSurrogate = null
        if (text.isNotEmpty() && text.last().isHighSurrogate()) {
            pendingSurrogate = text.last()
            text = text.dropLast(1)
        }
        val bytes = text.toByteArray()
        var from = 0
        while (from < bytes.size) {
            val length = minOf(PieceBytes, bytes.size - from)
            Ghostty.feed(handle, bytes, from, length)?.let(::reply)
            from += length
            if (from < bytes.size) changed()
        }
    }

    private fun reply(bytes: ByteArray) {
        onReply?.invoke(bytes.decodeToString())
    }

    fun resize(cols: Int, rows: Int, cellWidth: Int, cellHeight: Int) = post { handle ->
        if (cols == this.cols && rows == this.rows && cell == cellWidth to cellHeight) return@post
        this.cols = cols
        this.rows = rows
        cell = cellWidth to cellHeight
        Ghostty.resize(handle, cols, rows, cellWidth, cellHeight)?.let(::reply)
        changed()
    }

    fun setColors(colors: TerminalColors) = post { handle ->
        Ghostty.theme(handle, colors.foreground, colors.background, colors.cursor, colors.palette.toIntArray(), colors.dark)
        changed()
    }

    /** Moves the view so that it is [rows] up from where it was at [jump]. */
    fun scrollTo(rows: Int, jump: Int) {
        wantedScroll = rows
        wantedJump = jump
        if (!scrolling.compareAndSet(false, true)) return
        post { handle ->
            scrolling.set(false)
            if (wantedJump != this.jump) return@post
            val up = wantedScroll - scrolled
            if (up == 0) return@post
            scrolled -= Ghostty.scroll(handle, -up)
            changed()
        }
    }

    fun scrollToEnd() = post { handle ->
        Ghostty.scrollToEnd(handle)
        scrolled = 0
        jump++
        changed()
    }

    /** Says that [frame] is on its way to the screen, so the next one may be taken. */
    fun drew() {
        if (!drawn.compareAndSet(false, true)) return
        handler.post { if (dirty && !closed) changed() }
    }

    /** Shows the current state again, for a screen that has just come back. */
    fun refresh() {
        drawn.set(true)
        post { take() }
    }

    private val letGo = Runnable { if (!closed && dirty) take() }

    private fun changed() {
        dirty = true
        if (!drawn.get()) return
        // A program may ask for the screen to stay until it is done. It gets that, but not forever.
        if (Ghostty.held(handle)) {
            handler.removeCallbacks(letGo)
            handler.postDelayed(letGo, HoldMs)
        } else {
            take()
        }
    }

    private fun take() {
        dirty = false
        handler.removeCallbacks(letGo)
        val next = reader?.read(scrolled, jump) ?: return
        drawn.set(false)
        frame = next
        onFrame?.invoke()
    }

    suspend fun selectWord(x: Int, y: Int): Boolean = ask(false) { Ghostty.selectWord(it, x, y).also { changed() } }
    fun holdHandle(start: Boolean) = post { Ghostty.holdHandle(it, start) }

    fun extendTo(x: Int, y: Int) = post {
        Ghostty.extendTo(it, x, y)
        changed()
    }

    fun selectAll() = post {
        Ghostty.selectAll(it)
        changed()
    }

    fun clearSelection() = post {
        Ghostty.clearSelection(it)
        changed()
    }

    suspend fun selectedText(): String? = ask(null) { Ghostty.selectedText(it)?.decodeToString() }
    suspend fun linkAt(x: Int, y: Int): String? = ask(null) { Ghostty.linkAt(it, x, y)?.decodeToString() }
    suspend fun wantsPasteMarkers(): Boolean = ask(false) { Ghostty.wantsPasteMarkers(it) }

    /** What a program that follows the mouse should hear about a click or a wheel at a pixel of the grid. */
    suspend fun mouse(button: Int, release: Boolean, x: Int, y: Int): String? = ask(null) { Ghostty.mouse(it, button, release, x, y)?.decodeToString() }

    /** Frees the terminal once everything already asked of it is done. */
    fun close() {
        handler.post {
            closed = true
            if (handle != 0L) Ghostty.destroy(handle)
            handle = 0L
            reader = null
        }
    }

    private companion object {
        const val PieceBytes = 16 * 1024
        const val HoldMs = 500L
        val thread = HandlerThread("terminal", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    }
}
