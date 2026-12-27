package dev.mako.vita.code.live.terminal

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.view.ActionMode
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.OverScroller
import dev.mako.vita.code.live.R
import dev.mako.vita.code.live.RemoteInputConnection
import dev.mako.vita.code.live.addressName
import dev.mako.vita.code.live.RemoteKeyboard
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.protocol.TerminalGrid
import dev.mako.vita.protocol.TerminalKey
import dev.mako.vita.protocol.ctrl
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What a terminal on screen reports to whoever put it there. */
internal interface TerminalHost {
    /** Something the user typed or a key they pressed. */
    fun input(data: String)

    /** What a program following the mouse hears. Held keys of the key bar do not apply to it. */
    fun mouse(data: String)
    fun paste()
    fun copied(text: String)
    fun measured(grid: TerminalGrid)
    fun openLink(url: String)

    fun stepTextSize(steps: Int)
}

/** Draws a terminal and turns touches, keys and the soft keyboard into what a shell understands. */
internal class TerminalView(context: Context, private val scope: CoroutineScope) : View(context), RemoteKeyboard {
    lateinit var host: TerminalHost

    private var emulator: TerminalEmulator? = null
    private val onFrame: () -> Unit = { postInvalidateOnAnimation() }
    private var painter: TerminalPainter? = null
    private var colors: TerminalColors? = null
    private var shared: TerminalGrid? = null
    private var fitting: TerminalGrid? = null
    private var frame: TerminalFrame? = null
    private var typing = false

    /** The keyboard came for this terminal, and has to go with it. */
    private var raised = false

    private val density = resources.displayMetrics.density
    private val margin = (8 * density).roundToInt()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * density }
    private val keyboard = context.getSystemService(InputMethodManager::class.java)

    /** How far up the view is scrolled, in pixels, counted from the last jump. */
    private var wanted = 0f
    private var jump = 0
    private val scroller = OverScroller(context)
    private var velocity: VelocityTracker? = null

    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var wheel = 0f
    private var gesture = Gesture.None
    private var stoppedFling = false
    private var selecting = false
        set(value) {
            if (field == value) return
            field = value
            onSelecting(value)
        }

    /** A frame has shown the selection. One taken before it was made says nothing about it. */
    private var selectionSeen = false
    private var bar: ActionMode? = null
    private var blinkOn = true
    private var composing = ""
    private var connection: RemoteInputConnection? = null

    private enum class Gesture { None, Pressed, Scrolling, Wheel, Word, StartHandle, EndHandle, Pinching }

    /** Called with the pixels left below the last line of text, and whether a program fills the screen. */
    var onFill: (room: Int) -> Unit = {}

    /** Whether something is selected. Android gives going back to the page and not to a view. */
    var onSelecting: (Boolean) -> Unit = {}

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        defaultFocusHighlightEnabled = false
        pointerIcon = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_TEXT)
        contentDescription = context.getString(R.string.live_terminal)
    }

    fun show(emulator: TerminalEmulator) {
        if (this.emulator === emulator) return
        hide()
        this.emulator = emulator
        frame = null
        wanted = 0f
        jump = -1
        emulator.onFrame = onFrame
        colors?.let(emulator::setColors)
        applyGrid()
        emulator.refresh()
    }

    fun hide() {
        // Another view may already be showing the same terminal.
        if (emulator?.onFrame === onFrame) emulator?.onFrame = null
        // This lets go of the selection, which the emulator would otherwise keep.
        bar?.finish()
        emulator = null
    }

    fun setColors(next: TerminalColors) {
        if (next == colors) return
        colors = next
        setBackgroundColor(next.background)
        emulator?.setColors(next)
        invalidate()
    }

    fun setFont(font: TerminalFont, textSize: Float) {
        val now = painter?.glyphs
        if (now != null && now.font == font && now.textSize == textSize) return
        val before = cellHeight()
        painter = TerminalPainter(GlyphCache(font, textSize))
        // The place in the history is a number of lines, and those have another height now.
        scroller.forceFinished(true)
        wanted *= cellHeight().toFloat() / before
        measureGrid()
        invalidate()
    }

    /** The size every viewer of this terminal draws, as the machine decided it. */
    fun setSharedGrid(grid: TerminalGrid?) {
        if (grid == shared) return
        shared = grid
        applyGrid()
    }

    /** Whether this session may type. Without it the view only reads. */
    fun setTyping(allowed: Boolean) {
        if (typing == allowed) return
        typing = allowed
        if (!allowed) hideKeyboard() else keyboard.restartInput(this)
    }

    fun showKeyboard() {
        if (!typing) return
        requestFocus()
        raised = true
        // Right after the screen opens the window may not have focus yet, and the request would be lost.
        post { keyboard.showSoftInput(this, 0) }
    }

    fun hideKeyboard() {
        raised = false
        keyboard.hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
    }

    fun clearSelection() {
        bar?.finish()
        emulator?.clearSelection()
    }

    /** Input from the key bar bypasses the keyboard, so it must not join a half-made syllable. */
    fun forgetComposing() {
        connection?.forget()
    }

    fun toEnd() {
        scroller.forceFinished(true)
        val now = frame ?: return
        if (!now.atEnd || wanted != 0f) emulator?.scrollToEnd()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        measureGrid()
    }

    private fun measureGrid() {
        val glyphs = painter?.glyphs ?: return
        if (width == 0 || height == 0) return
        val next = TerminalGrid(
            ((width - margin * 2) / glyphs.cellWidth).coerceIn(2, 400),
            ((height - margin) / glyphs.cellHeight).coerceIn(2, 200),
        )
        if (next != fitting) {
            fitting = next
            host.measured(next)
        }
        applyGrid()
    }

    private fun applyGrid() {
        val fits = fitting ?: return
        val glyphs = painter?.glyphs ?: return
        val grid = shared
        emulator?.resize(
            minOf(grid?.cols ?: fits.cols, fits.cols), minOf(grid?.rows ?: fits.rows, fits.rows), glyphs.cellWidth, glyphs.cellHeight,
        )
    }

    // Frames

    private fun accept(next: TerminalFrame) {
        val before = frame
        frame = next
        if (next.jump != jump) {
            jump = next.jump
            wanted = 0f
            scroller.forceFinished(true)
        }
        // The text moved under a view at its end, or old lines were let go.
        clampScroll()
        if (before?.cursorX != next.cursorX || before.cursorY != next.cursorY) restartBlink()
        if (next.selection != null) selectionSeen = true
        else if (selecting && selectionSeen) {
            endSelection()
            bar?.finish()
        }
        if (selecting) bar?.invalidateContentRect()
        val glyphs = painter?.glyphs
        if (glyphs != null) onFill(if (next.rowsAbove > 0) 0 else (height - margin - next.usedRows * glyphs.cellHeight).coerceAtLeast(0))
    }

    private fun cellHeight() = painter?.glyphs?.cellHeight ?: 1
    private fun cellWidth() = painter?.glyphs?.cellWidth ?: 1

    /** How far down the rows of [frame] are drawn from where they belong. */
    private fun shift(frame: TerminalFrame): Float = if (frame.jump == jump) wanted - frame.scrolled * cellHeight() else 0f

    override fun onDraw(canvas: Canvas) {
        val painter = painter ?: return
        // Output can precede attachment. The first draw must also take a ready frame or the
        // worker will wait for acknowledgement of a frame that was never put on screen.
        val source = emulator ?: return
        val frame = source.frame ?: return
        if (frame !== this.frame) accept(frame)
        canvas.save()
        canvas.translate(margin.toFloat(), margin / 2 + shift(frame))
        painter.draw(canvas, frame)
        drawSelection(canvas, frame)
        drawCursor(canvas, painter, frame)
        canvas.restore()
        drawHandles(canvas, frame)
        drawScrollbar(canvas, frame)
        source.drew()
    }

    private fun drawSelection(canvas: Canvas, frame: TerminalFrame) {
        val selection = frame.selection ?: return
        fill.color = Selection
        val height = cellHeight()
        for (y in maxOf(selection.startY, frame.firstRow)..minOf(selection.endY, frame.firstRow + frame.lines.size - 1)) {
            val from = if (y == selection.startY) selection.startX else 0
            val to = if (y == selection.endY) selection.endX + 1 else frame.cols
            canvas.drawRect((from * cellWidth()).toFloat(), (y * height).toFloat(), (to * cellWidth()).toFloat(), ((y + 1) * height).toFloat(), fill)
        }
    }

    private fun drawCursor(canvas: Canvas, painter: TerminalPainter, frame: TerminalFrame) {
        val width = cellWidth().toFloat()
        val height = cellHeight().toFloat()
        if (frame.cursorX < 0) return
        val left = frame.cursorX * width
        val top = frame.cursorY * height
        val row = frame.row(frame.cursorY)
        if (composing.isNotEmpty()) {
            fill.color = frame.background
            val end = left + composing.codePointCount(0, composing.length) * width * 2
            canvas.drawRect(left, top, end, top + height, fill)
            val length = painter.drawText(canvas, composing, left, top, frame.foreground)
            fill.color = frame.cursorColor
            canvas.drawRect(left, top + height - 2 * density, left + length, top + height, fill)
            return
        }
        if (!frame.cursorVisible || (frame.cursorBlinks && !blinkOn && isFocused)) return
        val wide = if (row != null && frame.cursorX < row.cols && row.flags(frame.cursorX) and TerminalRow.Wide != 0) 2 else 1
        fill.color = frame.cursorColor
        val line = 2 * density
        when (if (isFocused || !typing) frame.cursorShape else CursorShape.Hollow) {
            CursorShape.Bar -> canvas.drawRect(left, top, left + line, top + height, fill)
            CursorShape.Underline -> canvas.drawRect(left, top + height - line, left + width * wide, top + height, fill)
            CursorShape.Hollow -> {
                outline.color = frame.cursorColor
                val inset = outline.strokeWidth / 2
                canvas.drawRect(left + inset, top + inset, left + width * wide - inset, top + height - inset, outline)
            }
            CursorShape.Block -> {
                canvas.drawRect(left, top, left + width * wide, top + height, fill)
                if (row != null && frame.cursorX < row.cols) painter.drawLetter(canvas, row, frame.cursorX, top, frame.background)
            }
        }
    }

    private val blink = object : Runnable {
        override fun run() {
            if (frame?.cursorBlinks != true || !isFocused) return
            blinkOn = !blinkOn
            invalidate()
            postDelayed(this, BlinkMs)
        }
    }

    private fun restartBlink() {
        blinkOn = true
        removeCallbacks(blink)
        if (frame?.cursorBlinks == true && isFocused) postDelayed(blink, BlinkMs)
    }

    private fun drawScrollbar(canvas: Canvas, frame: TerminalFrame) {
        val total = frame.rowsAbove + frame.rows + frame.rowsBelow
        if (total == frame.rows || (gesture != Gesture.Scrolling && scroller.isFinished)) return
        val size = (height.toFloat() * frame.rows / total).coerceAtLeast(28 * density)
        val top = (height - size) * frame.rowsAbove / (total - frame.rows)
        fill.color = frame.foreground and 0xffffff or 0x59000000
        val wide = 3 * density
        canvas.drawRoundRect(width - wide - 2 * density, top, width - 2 * density, top + size, wide / 2, wide / 2, fill)
    }

    // Scrolling

    private fun clampScroll() {
        val now = frame ?: return
        val height = cellHeight().toFloat()
        val top = (now.scrolled + now.rowsAbove) * height
        val end = (now.scrolled - now.rowsBelow) * height
        val held = wanted.coerceIn(end, maxOf(end, top))
        if (held != wanted) {
            wanted = held
            if (!scroller.isFinished) scroller.forceFinished(true)
        }
    }

    private fun scrollBy(pixels: Float) {
        wanted += pixels
        clampScroll()
        emulator?.scrollTo(ceil(wanted / cellHeight()).toInt(), jump)
        invalidate()
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        wanted = scroller.currY.toFloat()
        clampScroll()
        emulator?.scrollTo(ceil(wanted / cellHeight()).toInt(), jump)
        postInvalidateOnAnimation()
    }

    /** Programs that fill the screen scroll their own text, so they get wheel turns or arrow keys instead. */
    private fun wheel(pixels: Float, x: Float, y: Float) {
        wheel += pixels
        val steps = (wheel / cellHeight()).toInt()
        if (steps == 0) return
        wheel -= steps * cellHeight()
        val now = frame ?: return
        if (!typing) return
        val count = abs(steps).coerceAtMost(10)
        if (now.followsMouse) {
            val (px, py) = gridPixel(x, y)
            scope.launch {
                val turn = emulator?.mouse(if (steps > 0) Ghostty.WheelUp else Ghostty.WheelDown, false, px, py) ?: return@launch
                host.mouse(turn.repeat(count))
            }
        } else if (now.scrollsWithArrows) {
            host.mouse((if (steps > 0) TerminalKey.Up else TerminalKey.Down).sequence().repeat(count))
        }
    }

    private fun scrollsItself(): Boolean = frame?.let { it.followsMouse || it.alternate } == true

    // Touch

    private fun gridPixel(x: Float, y: Float): Pair<Int, Int> = (x - margin).roundToInt().coerceAtLeast(0) to (y - margin / 2).roundToInt().coerceAtLeast(0)

    private fun cellAt(x: Float, y: Float): Pair<Int, Int> {
        val shift = frame?.let(::shift) ?: 0f
        return floor((x - margin) / cellWidth()).toInt() to floor((y - margin / 2 - shift) / cellHeight()).toInt()
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var from = 1f
        private var steps = 0

        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            if (selecting) return false
            gesture = Gesture.Pinching
            removeCallbacks(longPress)
            from = 1f
            steps = 0
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            from *= detector.scaleFactor
            val next = ((from - 1f) * 12).roundToInt()
            if (next != steps) {
                host.stepTextSize(next - steps)
                steps = next
                Haptics.tick(this@TerminalView)
            }
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val longPress = Runnable {
        gesture = Gesture.Word
        val (x, y) = cellAt(downX, downY)
        Haptics.lift(this)
        scope.launch {
            val found = emulator?.selectWord(x, y) == true
            beginSelection(found)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) && event.actionMasked == MotionEvent.ACTION_DOWN) requestFocus()
        pinch.onTouchEvent(event)
        val tracker = velocity ?: VelocityTracker.obtain().also { velocity = it }
        tracker.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastY = event.y
                wheel = 0f
                stoppedFling = !scroller.isFinished
                scroller.forceFinished(true)
                gesture = handleAt(event.x, event.y) ?: Gesture.Pressed
                if (gesture == Gesture.Pressed) postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                else {
                    emulator?.holdHandle(gesture == Gesture.StartHandle)
                    bar?.hide(ActionMode.DEFAULT_HIDE_DURATION.toLong())
                }
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> removeCallbacks(longPress)
            // The finger that stays goes on from where it is. Without this the text would jump to it.
            MotionEvent.ACTION_POINTER_UP -> {
                val left = if (event.actionIndex == 0) 1 else 0
                lastX = event.getX(left)
                lastY = event.getY(left)
            }
            MotionEvent.ACTION_MOVE -> move(event)
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                release(event, tracker)
                gesture = Gesture.None
                recycle()
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                removeCallbacks(edgeScroll)
                gesture = Gesture.None
                recycle()
                invalidate()
            }
        }
        return true
    }

    private fun recycle() {
        velocity?.recycle()
        velocity = null
    }

    private fun move(event: MotionEvent) {
        if (event.pointerCount > 1) return
        when (gesture) {
            Gesture.Pressed -> if (hypot(event.x - downX, event.y - downY) > slop) {
                removeCallbacks(longPress)
                gesture = if (scrollsItself()) Gesture.Wheel else Gesture.Scrolling
                lastY = event.y
            }
            Gesture.Scrolling -> {
                scrollBy(event.y - lastY)
                lastY = event.y
            }
            Gesture.Wheel -> {
                wheel(event.y - lastY, event.x, event.y)
                lastY = event.y
            }
            Gesture.Word, Gesture.StartHandle, Gesture.EndHandle -> {
                lastX = event.x
                lastY = event.y
                extend()
                removeCallbacks(edgeScroll)
                if (edge() != 0) postOnAnimation(edgeScroll)
            }
            else -> Unit
        }
    }

    private var lastX = 0f

    private fun extend() {
        // The finger covers the letter it points at, so a held handle selects a little above it.
        val lift = if (gesture == Gesture.Word) 0f else cellHeight() * 0.9f
        val (x, y) = cellAt(lastX, lastY - lift)
        emulator?.extendTo(x, y)
        bar?.hide(ActionMode.DEFAULT_HIDE_DURATION.toLong())
    }

    private fun edge(): Int {
        val zone = 36 * density
        return if (lastY < zone) 1 else if (lastY > height - zone) -1 else 0
    }

    /** Keeps scrolling while a selection is held against the top or bottom. */
    private val edgeScroll = object : Runnable {
        override fun run() {
            val direction = edge()
            if (direction == 0 || (gesture != Gesture.Word && gesture != Gesture.StartHandle && gesture != Gesture.EndHandle)) return
            scrollBy(direction * 6 * density)
            extend()
            postOnAnimation(this)
        }
    }

    private fun release(event: MotionEvent, tracker: VelocityTracker) {
        removeCallbacks(edgeScroll)
        when (gesture) {
            Gesture.Pressed -> if (!stoppedFling) tap(event)
            Gesture.Scrolling -> {
                tracker.computeCurrentVelocity(1000, ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat())
                val now = frame ?: return
                val cell = cellHeight()
                if (abs(tracker.yVelocity) > ViewConfiguration.get(context).scaledMinimumFlingVelocity) {
                    scroller.fling(
                        0, wanted.roundToInt(), 0, tracker.yVelocity.roundToInt(), 0, 0,
                        (now.scrolled - now.rowsBelow) * cell, (now.scrolled + now.rowsAbove) * cell,
                    )
                    postInvalidateOnAnimation()
                } else {
                    // Resting part of a line above the end would stop the view from following new output.
                    val end = (now.scrolled - now.rowsBelow) * cell
                    if (wanted > end && wanted < end + cell) {
                        scroller.startScroll(0, wanted.roundToInt(), 0, end - wanted.roundToInt(), 160)
                        postInvalidateOnAnimation()
                    }
                }
            }
            Gesture.Word, Gesture.StartHandle, Gesture.EndHandle -> bar?.hide(0)
            else -> Unit
        }
    }

    private fun tap(event: MotionEvent) {
        if (selecting) {
            clearSelection()
            return
        }
        val (x, y) = cellAt(event.x, event.y)
        val seen = frame
        val (px, py) = gridPixel(event.x, event.y)
        performClick()
        scope.launch {
            val link = emulator?.linkAt(x, y) ?: seen?.linkAt(x, y)?.url
            when {
                link != null -> offerLink(link, event.x, event.y)
                seen?.followsMouse == true && typing && isFocused -> {
                    val press = emulator?.mouse(Ghostty.MouseLeft, false, px, py).orEmpty()
                    val lift = emulator?.mouse(Ghostty.MouseLeft, true, px, py).orEmpty()
                    if (press.isNotEmpty()) host.mouse(press + lift)
                }
                else -> showKeyboard()
            }
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_SCROLL) return super.onGenericMotionEvent(event)
        val turn = event.getAxisValue(MotionEvent.AXIS_VSCROLL) * cellHeight() * 3
        if (scrollsItself()) wheel(turn, event.x, event.y) else scrollBy(turn)
        return true
    }

    // Selection

    private fun beginSelection(found: Boolean) {
        // The bar of an earlier selection goes, and must not take the new one along.
        val old = bar
        bar = null
        old?.finish()
        if (!found) endSelection()
        selecting = found
        selectionSeen = emulator?.frame?.selection != null
        bar = startActionMode(SelectionBar(found), ActionMode.TYPE_FLOATING)
    }

    private fun endSelection() {
        if (!selecting) return
        selecting = false
        emulator?.clearSelection()
        invalidate()
    }

    private inner class SelectionBar(private val found: Boolean) : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            if (found) menu.add(0, Copy, 0, android.R.string.copy)
            if (typing) menu.add(0, Paste, 1, android.R.string.paste)
            menu.add(0, All, 2, android.R.string.selectAll)
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            when (item.itemId) {
                Copy -> scope.launch {
                    emulator?.selectedText()?.let(host::copied)
                    mode.finish()
                }
                Paste -> {
                    mode.finish()
                    host.paste()
                }
                All -> {
                    emulator?.selectAll()
                    if (!found) beginSelection(true)
                }
            }
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            if (bar !== mode) return
            bar = null
            endSelection()
        }

        override fun onGetContentRect(mode: ActionMode, view: View, out: Rect) {
            val now = frame
            val selection = now?.selection
            if (now == null || selection == null) {
                out.set(downX.toInt() - 1, downY.toInt() - cellHeight(), downX.toInt() + 1, downY.toInt() + cellHeight())
                return
            }
            val shift = shift(now).toInt() + margin / 2
            val top = (selection.startY * cellHeight() + shift).coerceIn(0, height)
            val bottom = ((selection.endY + 1) * cellHeight() + shift + (24 * density).toInt()).coerceIn(top, height)
            out.set(0, top, width, bottom)
        }
    }

    private fun offerLink(url: String, x: Float, y: Float) {
        // The words of a link can say anything, so the menu says where it leads. One that leads nowhere this app opens can only be copied.
        val leads = addressName(url)
        val callback = object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                if (leads != null) menu.add(0, Open, 0, context.getString(R.string.live_open_address, leads))
                menu.add(0, Copy, 1, android.R.string.copy)
                if (typing) menu.add(0, Type, 2, context.getString(R.string.live_show_keyboard))
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                mode.finish()
                when (item.itemId) {
                    Open -> host.openLink(url)
                    Copy -> host.copied(url)
                    Type -> showKeyboard()
                }
                return true
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                if (bar === mode) bar = null
            }

            override fun onGetContentRect(mode: ActionMode, view: View, out: Rect) =
                out.set(x.toInt() - 1, y.toInt() - cellHeight(), x.toInt() + 1, y.toInt() + cellHeight())
        }
        bar?.finish()
        bar = startActionMode(callback, ActionMode.TYPE_FLOATING)
    }

    private fun handleCenter(frame: TerminalFrame, start: Boolean): Pair<Float, Float>? {
        val selection = frame.selection ?: return null
        val x = if (start) selection.startX else selection.endX + 1
        val y = if (start) selection.startY else selection.endY
        if (y !in -1..frame.rows) return null
        // Each hangs to its own side, so the two of a short word don't cover each other.
        val aside = HandleRadius * density * if (start) -0.9f else 0.9f
        return margin + x * cellWidth() + aside to margin / 2 + shift(frame) + (y + 1) * cellHeight() + HandleRadius * density
    }

    private fun handleAt(x: Float, y: Float): Gesture? {
        val now = frame?.takeIf { selecting } ?: return null
        val reach = 28 * density
        val start = handleCenter(now, true)?.let { hypot(x - it.first, y - it.second) } ?: Float.MAX_VALUE
        val end = handleCenter(now, false)?.let { hypot(x - it.first, y - it.second) } ?: Float.MAX_VALUE
        return if (minOf(start, end) > reach) null else if (start < end) Gesture.StartHandle else Gesture.EndHandle
    }

    private fun drawHandles(canvas: Canvas, frame: TerminalFrame) {
        if (!selecting) return
        fill.color = Handle
        val radius = HandleRadius * density
        for (start in listOf(true, false)) {
            val (x, y) = handleCenter(frame, start) ?: continue
            val edge = x + radius * if (start) 0.9f else -0.9f
            val stem = density
            canvas.drawRect(edge - stem, y - radius - cellHeight(), edge + stem, y, fill)
            canvas.drawCircle(x, y, radius, fill)
        }
    }

    // Keys

    override fun onCheckIsTextEditor() = typing

    override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
        if (!typing) return null
        RemoteInputConnection.describe(info, EditorInfo.IME_ACTION_SEND)
        return RemoteInputConnection(this, this).also { connection = it }
    }

    private fun send(data: String) {
        toEnd()
        restartBlink()
        host.input(data)
    }

    override fun type(text: String) = send(text)
    override fun deleteBefore(count: Int) = send("\u007f".repeat(count))
    override fun enter() = send("\r")

    override fun compose(text: String) {
        composing = text
        invalidate()
    }

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && selecting) {
            if (event.action == KeyEvent.ACTION_UP) clearSelection()
            return true
        }
        return super.onKeyPreIme(keyCode, event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!typing || event.isSystem) return super.onKeyDown(keyCode, event)
        val data = hardwareKey(keyCode, event) ?: return super.onKeyDown(keyCode, event)
        if (data == PasteKey) host.paste() else if (data == CopyKey) copySelection() else send(data)
        return true
    }

    /** Taking the release keeps Enter and the arrows from moving focus to the controls. */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        if (typing && !event.isSystem) true else super.onKeyUp(keyCode, event)

    private fun copySelection() {
        scope.launch {
            emulator?.selectedText()?.let(host::copied)
            clearSelection()
        }
    }

    private fun hardwareKey(keyCode: Int, event: KeyEvent): String? {
        val shift = event.isShiftPressed
        val alt = event.isAltPressed
        val held = event.isCtrlPressed
        if (held && shift) {
            if (keyCode == KeyEvent.KEYCODE_V) return PasteKey
            if (keyCode == KeyEvent.KEYCODE_C) return CopyKey
        }
        if (shift && keyCode == KeyEvent.KEYCODE_INSERT) return PasteKey
        named[keyCode]?.let { return it.sequence(shift, alt, held) }
        val prefix = if (alt) "\u001b" else ""
        return when (keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "$prefix\r"
            KeyEvent.KEYCODE_DEL -> if (held) "\u0017" else "$prefix\u007f"
            KeyEvent.KEYCODE_TAB -> if (shift) "\u001b[Z" else "\t"
            KeyEvent.KEYCODE_ESCAPE -> "\u001b"
            else -> {
                if (held) {
                    val plain = event.getUnicodeChar(event.metaState and KeyEvent.META_CTRL_MASK.inv() and KeyEvent.META_ALT_MASK.inv())
                    if (plain <= 0) return null
                    val typed = plain.toChar().toString()
                    val code = ctrl(typed)
                    return if (code == typed) null else prefix + code
                }
                val direct = event.unicodeChar
                val code = if (direct != 0) direct else event.getUnicodeChar(event.metaState and KeyEvent.META_ALT_MASK.inv())
                if (code == 0 || code and KeyCharacterMap.COMBINING_ACCENT != 0) return null
                val text = String(Character.toChars(code))
                // Alt that already chose another letter, as on many European layouts, is not a prefix too.
                if (alt && direct != 0 && direct != event.getUnicodeChar(event.metaState and KeyEvent.META_ALT_MASK.inv())) text else prefix + text
            }
        }
    }

    override fun onFocusChanged(gained: Boolean, direction: Int, previous: Rect?) {
        super.onFocusChanged(gained, direction, previous)
        restartBlink()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        if (raised || keyboard.isActive(this)) keyboard.hideSoftInputFromWindow(windowToken, 0)
        raised = false
        hide()
        removeCallbacks(blink)
        removeCallbacks(longPress)
        recycle()
        super.onDetachedFromWindow()
    }

    private fun spoken(): String? = frame?.visibleText()?.takeLast(4_000)?.ifBlank { null }

    /** A screen reader that goes by letters, words or lines takes them from here. */
    override fun getContentDescription(): CharSequence? = spoken() ?: super.getContentDescription()

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        spoken()?.let {
            info.text = it
            info.contentDescription = null
            info.hintText = context.getString(R.string.live_terminal)
        }
        info.isEditable = typing
        info.isScrollable = frame?.let { it.rowsAbove + it.rowsBelow > 0 } == true
        if ((frame?.rowsAbove ?: 0) > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        if ((frame?.rowsBelow ?: 0) > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val page = (frame?.rows ?: 1) * cellHeight().toFloat()
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> scrollBy(page)
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> scrollBy(-page)
            AccessibilityNodeInfo.ACTION_CLICK -> showKeyboard()
            else -> return super.performAccessibilityAction(action, arguments)
        }
        return true
    }

    /** What is on screen right now, for quoting it in a message. */
    fun visibleText(): String = frame?.visibleText().orEmpty()

    private companion object {
        const val BlinkMs = 500L
        const val HandleRadius = 9f
        const val Selection = 0x4d5b9dff
        const val Handle = 0xff4b8df8.toInt()
        const val Copy = 1
        const val Paste = 2
        const val All = 3
        const val Open = 4
        const val Type = 5
        const val PasteKey = "\u0000paste"
        const val CopyKey = "\u0000copy"

        val named = mapOf(
            KeyEvent.KEYCODE_DPAD_UP to TerminalKey.Up, KeyEvent.KEYCODE_DPAD_DOWN to TerminalKey.Down,
            KeyEvent.KEYCODE_DPAD_LEFT to TerminalKey.Left, KeyEvent.KEYCODE_DPAD_RIGHT to TerminalKey.Right,
            KeyEvent.KEYCODE_MOVE_HOME to TerminalKey.Home, KeyEvent.KEYCODE_MOVE_END to TerminalKey.End,
            KeyEvent.KEYCODE_PAGE_UP to TerminalKey.PageUp, KeyEvent.KEYCODE_PAGE_DOWN to TerminalKey.PageDown,
            KeyEvent.KEYCODE_INSERT to TerminalKey.Insert, KeyEvent.KEYCODE_FORWARD_DEL to TerminalKey.Delete,
            KeyEvent.KEYCODE_F1 to TerminalKey.F1, KeyEvent.KEYCODE_F2 to TerminalKey.F2, KeyEvent.KEYCODE_F3 to TerminalKey.F3,
            KeyEvent.KEYCODE_F4 to TerminalKey.F4, KeyEvent.KEYCODE_F5 to TerminalKey.F5, KeyEvent.KEYCODE_F6 to TerminalKey.F6,
            KeyEvent.KEYCODE_F7 to TerminalKey.F7, KeyEvent.KEYCODE_F8 to TerminalKey.F8, KeyEvent.KEYCODE_F9 to TerminalKey.F9,
            KeyEvent.KEYCODE_F10 to TerminalKey.F10, KeyEvent.KEYCODE_F11 to TerminalKey.F11, KeyEvent.KEYCODE_F12 to TerminalKey.F12,
        )
    }
}
