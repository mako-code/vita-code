package dev.mako.vita.code.live.terminal

import java.nio.ByteBuffer

/**
 * The terminal emulator (libghostty-vt, MIT). A handle belongs to one thread, and none of these
 * calls may come from anywhere else.
 */
internal object Ghostty {
    init {
        val testing = System.getProperty("vita.terminal.library")
        if (testing != null) {
            System.load(testing)
        } else {
            // The bridge asks for the emulator by its versioned name, which only a loaded library answers to.
            System.loadLibrary("ghostty-vt")
            System.loadLibrary("vita-live")
        }
    }

    @JvmStatic external fun create(cols: Int, rows: Int): Long
    @JvmStatic external fun destroy(handle: Long)
    @JvmStatic external fun theme(handle: Long, foreground: Int, background: Int, cursor: Int, palette: IntArray, dark: Boolean)

    /** Returns what the terminal answers to questions in the output, or null. */
    @JvmStatic external fun feed(handle: Long, data: ByteArray, from: Int, length: Int): ByteArray?
    @JvmStatic external fun resize(handle: Long, cols: Int, rows: Int, cellWidth: Int, cellHeight: Int): ByteArray?
    @JvmStatic external fun reset(handle: Long)

    /** Moves the view by [rows], up when negative, and returns how far it went. */
    @JvmStatic external fun scroll(handle: Long, rows: Int): Int
    @JvmStatic external fun scrollToEnd(handle: Long)

    /** Fills [target], or returns how many words it needs as a negative number. */
    @JvmStatic external fun frame(handle: Long, target: ByteBuffer): Int
    @JvmStatic external fun held(handle: Long): Boolean
    @JvmStatic external fun wantsPasteMarkers(handle: Long): Boolean
    @JvmStatic external fun selectWord(handle: Long, x: Int, y: Int): Boolean
    @JvmStatic external fun holdHandle(handle: Long, start: Boolean): Boolean
    @JvmStatic external fun extendTo(handle: Long, x: Int, y: Int): Boolean
    @JvmStatic external fun selectAll(handle: Long): Boolean
    @JvmStatic external fun clearSelection(handle: Long)
    @JvmStatic external fun selectedText(handle: Long): ByteArray?
    @JvmStatic external fun linkAt(handle: Long, x: Int, y: Int): ByteArray?
    @JvmStatic external fun mouse(handle: Long, button: Int, release: Boolean, x: Int, y: Int): ByteArray?

    const val MouseLeft = 1
    const val WheelUp = 4
    const val WheelDown = 5
}
