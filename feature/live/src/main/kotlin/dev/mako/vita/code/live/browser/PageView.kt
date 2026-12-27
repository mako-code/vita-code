package dev.mako.vita.code.live.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.OverScroller
import dev.mako.vita.code.data.PreviewStream
import dev.mako.vita.code.live.R
import dev.mako.vita.code.live.RemoteInputConnection
import dev.mako.vita.code.live.RemoteKeyboard
import dev.mako.vita.code.live.character
import dev.mako.vita.code.live.hardwareKey
import dev.mako.vita.protocol.ClickCounter
import dev.mako.vita.protocol.PreviewInput
import dev.mako.vita.protocol.PreviewPointer
import dev.mako.vita.protocol.PreviewProbe
import dev.mako.vita.protocol.VideoSize
import kotlin.math.abs
import kotlin.math.hypot

/** Shows a page that runs on another machine, and sends it what is done to it here. */
internal class PageView(context: Context, private val stream: PreviewStream) : View(context), RemoteKeyboard {
    /** Called when the page is touched, and with the direction once it has been scrolled a little. */
    var onTouched: () -> Unit = {}
    var onScrolled: (down: Boolean) -> Unit = {}
    var onPaste: () -> Unit = {}

    private val density = resources.displayMetrics.density
    private val slop = 8 * density
    private val keyboard = context.getSystemService(InputMethodManager::class.java)
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private var frame: Bitmap? = null
    private var page: VideoSize? = null
    private var mine = false

    private var finger = -1
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var panning = false
    private var cancelled = false
    private var wheelX = 0f
    private var wheelY = 0f
    private var wheelAt = 0f to 0f
    private var wheelQueued = false
    private var travelled = 0f
    private var tracker: VelocityTracker? = null
    private val scroller = OverScroller(context)
    private var flungX = 0
    private var flungY = 0
    private val taps = ClickCounter(24 * density)
    private val clicks = ClickCounter(4 * density)
    private var buttons = 0

    private class Probe(val x: Float, val y: Float, val touchX: Float, val touchY: Float, var editable: Boolean?) {
        var ended = false
        var panned = false
    }

    private class Answer(val x: Float, val y: Float, val editable: Boolean, val at: Long)

    private var probe: Probe? = null
    private var answer: Answer? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        contentDescription = context.getString(R.string.live_browser_page)
    }

    fun show(bitmap: Bitmap?) {
        if (bitmap === frame) return
        frame = bitmap
        layoutPage()
        invalidate()
    }

    fun setPage(size: VideoSize?) {
        page = size
    }

    fun setMine(next: Boolean) {
        if (mine == next) return
        mine = next
        probe = null
        answer = null
        buttons = 0
        if (next) hidePointer() else hideKeyboard()
        keyboard.restartInput(this)
    }

    /** The keyboard came for this page, and has to go with it. */
    private var raised = false

    fun showKeyboard() {
        requestFocus()
        raised = true
        keyboard.showSoftInput(this, 0)
    }

    fun hideKeyboard() {
        raised = false
        keyboard.hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        layoutPage()
    }

    private fun layoutPage() {
        val now = frame ?: return
        val fit = minOf(width.toFloat() / now.width, height.toFloat() / now.height)
        val left = (width - now.width * fit) / 2
        val top = (height - now.height * fit) / 2
        box.set(left, top, left + now.width * fit, top + now.height * fit)
    }

    override fun onDraw(canvas: Canvas) {
        val now = frame ?: return
        canvas.drawBitmap(now, null, box, picture)
        drawPointer(canvas)
    }

    /** A spot on screen in the page's own pixels, or null beside the page unless [clamp]. */
    private fun pagePoint(x: Float, y: Float, clamp: Boolean = false): Pair<Float, Float>? {
        val size = page ?: return null
        if (!mine || box.isEmpty || (!clamp && !box.contains(x, y))) return null
        return ((x - box.left) / box.width() * size.width).coerceIn(0f, size.width.toFloat()) to
            ((y - box.top) / box.height() * size.height).coerceIn(0f, size.height.toFloat())
    }

    private val scale: Float get() = page?.let { it.width / box.width() } ?: 1f

    // Touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) return onMouse(event)
        val tracker = tracker ?: VelocityTracker.obtain().also { tracker = it }
        tracker.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onTouched()
                scroller.forceFinished(true)
                finger = event.getPointerId(0)
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                panning = false
                cancelled = false
                askEditable(event.x, event.y)
            }
            MotionEvent.ACTION_POINTER_DOWN -> cancelled = true
            // Only the first finger moves the page. Android numbers the rest anew when it lifts.
            MotionEvent.ACTION_POINTER_UP -> if (event.getPointerId(event.actionIndex) == finger) finger = -1
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(finger)
                if (index < 0) return true
                val x = event.getX(index)
                val y = event.getY(index)
                if (!panning && hypot(x - downX, y - downY) < slop) return true
                if (!panning) {
                    panning = true
                    lastX = x
                    lastY = y
                }
                pan(x, y, lastX - x, lastY - y)
                lastX = x
                lastY = y
            }
            MotionEvent.ACTION_UP -> {
                if (panning) {
                    if (event.findPointerIndex(finger) >= 0) {
                        tracker.computeCurrentVelocity(1000, ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat())
                        fling(-tracker.getXVelocity(finger), -tracker.getYVelocity(finger))
                    }
                    probe?.panned = true
                } else if (!cancelled) {
                    tap(event)
                }
                recycle()
            }
            MotionEvent.ACTION_CANCEL -> {
                probe?.panned = true
                recycle()
            }
        }
        return true
    }

    private fun recycle() {
        tracker?.recycle()
        tracker = null
    }

    /** Asks on touch down whether the spot takes text, so the answer is often there before the finger lifts. */
    private fun askEditable(x: Float, y: Float) {
        val (px, py) = pagePoint(x, y) ?: run { probe = null; return }
        val known = answer?.takeIf { System.currentTimeMillis() - it.at < ReuseMs && hypot(x - it.x, y - it.y) <= 24 * density }
        probe = Probe(px, py, x, y, known?.editable)
        stream.send(PreviewInput.probe(px, py))
    }

    fun answered(result: PreviewProbe) {
        val asked = probe ?: return
        if (!mine || abs(asked.x - result.x) > 0.01f || abs(asked.y - result.y) > 0.01f) return
        answer = Answer(asked.touchX, asked.touchY, result.editable, System.currentTimeMillis())
        val before = asked.editable
        asked.editable = result.editable
        if (!asked.ended && !asked.panned) return
        probe = null
        if (asked.panned || before == result.editable) return
        if (result.editable) showKeyboard() else hideKeyboard()
    }

    private fun tap(event: MotionEvent) {
        val (x, y) = pagePoint(event.x, event.y) ?: return
        performClick()
        when (probe?.editable) {
            true -> showKeyboard()
            false -> hideKeyboard()
            null -> Unit
        }
        probe?.ended = true
        flushWheel()
        val count = taps.click(event.eventTime, event.x, event.y, "left")
        stream.send(PreviewInput.mouse("move", x, y, "none", 0, 0))
        stream.send(PreviewInput.mouse("down", x, y, "left", 1, count))
        stream.send(PreviewInput.mouse("up", x, y, "left", 0, count))
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun pan(x: Float, y: Float, dx: Float, dy: Float) {
        val at = pagePoint(x, y, clamp = true) ?: return
        wheelAt = at
        wheelX += dx * scale
        wheelY += dy * scale
        if (wheelQueued) return
        wheelQueued = true
        postOnAnimation(sendWheel)
    }

    private val sendWheel = Runnable { flushWheel() }

    private fun flushWheel() {
        wheelQueued = false
        if (wheelX == 0f && wheelY == 0f) return
        stream.send(PreviewInput.wheel(wheelAt.first, wheelAt.second, wheelX, wheelY))
        travelled = if (travelled * wheelY >= 0) travelled + wheelY else wheelY
        if (abs(travelled) >= ReportPx) {
            onScrolled(travelled > 0)
            travelled = 0f
        }
        wheelX = 0f
        wheelY = 0f
    }

    /** The page has no idea of a finger, so its momentum is played back as wheel turns. */
    private fun fling(vx: Float, vy: Float) {
        val least = ViewConfiguration.get(context).scaledMinimumFlingVelocity * 2
        if (maxOf(abs(vx), abs(vy)) < least) return
        flungX = 0
        flungY = 0
        scroller.fling(0, 0, vx.toInt(), vy.toInt(), Int.MIN_VALUE / 2, Int.MAX_VALUE / 2, Int.MIN_VALUE / 2, Int.MAX_VALUE / 2)
        postInvalidateOnAnimation()
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        pan(lastX, lastY, (scroller.currX - flungX).toFloat(), (scroller.currY - flungY).toFloat())
        flungX = scroller.currX
        flungY = scroller.currY
        postInvalidateOnAnimation()
    }

    // Mouse

    private fun modifiers(state: Int) = PreviewInput.modifiers(
        state and KeyEvent.META_ALT_ON != 0, state and KeyEvent.META_CTRL_ON != 0, state and KeyEvent.META_META_ON != 0, state and KeyEvent.META_SHIFT_ON != 0,
    )

    private fun onMouse(event: MotionEvent): Boolean {
        val dragging = buttons != 0
        val (x, y) = pagePoint(event.x, event.y, clamp = dragging) ?: return true
        val held = (if (event.buttonState and MotionEvent.BUTTON_PRIMARY != 0) 1 else 0) or
            (if (event.buttonState and MotionEvent.BUTTON_SECONDARY != 0) 2 else 0) or
            (if (event.buttonState and MotionEvent.BUTTON_TERTIARY != 0) 4 else 0)
        val changed = held xor buttons
        val keys = modifiers(event.metaState)
        if (changed != 0) {
            onTouched()
            flushWheel()
            if (held and changed != 0) requestFocus()
            for ((bit, name) in Buttons) {
                if (changed and bit == 0) continue
                buttons = buttons xor bit
                val down = held and bit != 0
                val count = if (down) clicks.click(event.eventTime, event.x, event.y, name) else 1
                stream.send(PreviewInput.mouse(if (down) "down" else "up", x, y, name, buttons, count, keys))
            }
        } else {
            val name = Buttons.firstOrNull { (bit, _) -> buttons and bit != 0 }?.second ?: "none"
            stream.send(PreviewInput.mouse("move", x, y, name, buttons, 0, keys))
        }
        return true
    }

    override fun onHoverEvent(event: MotionEvent): Boolean =
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) && event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) onMouse(event) else super.onHoverEvent(event)

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_SCROLL) return super.onGenericMotionEvent(event)
        val step = 48 * density
        pan(event.x, event.y, event.getAxisValue(MotionEvent.AXIS_HSCROLL) * step, -event.getAxisValue(MotionEvent.AXIS_VSCROLL) * step)
        return true
    }

    // Keys

    override fun onCheckIsTextEditor() = mine

    override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
        if (!mine) return null
        RemoteInputConnection.describe(info, EditorInfo.IME_ACTION_NONE)
        return RemoteInputConnection(this, this)
    }

    override fun type(text: String) {
        stream.send(PreviewInput.text(text))
    }

    private fun press(key: String, virtual: Int, text: String? = null, times: Int = 1) = repeat(times) {
        stream.send(PreviewInput.key(true, key, key, virtual, text, 0))
        stream.send(PreviewInput.key(false, key, key, virtual, null, 0))
    }

    override fun deleteBefore(count: Int) = press("Backspace", 8, times = count)
    override fun deleteAfter(count: Int) = press("Delete", 46, times = count)
    override fun enter() = press("Enter", 13, "\r")

    override fun onKeyDown(keyCode: Int, event: KeyEvent) = key(event, true) || super.onKeyDown(keyCode, event)
    override fun onKeyUp(keyCode: Int, event: KeyEvent) = key(event, false) || super.onKeyUp(keyCode, event)

    private fun key(event: KeyEvent, down: Boolean): Boolean {
        if (!mine || event.isSystem) return false
        val shortcut = event.isCtrlPressed || event.isMetaPressed
        // The machine has a clipboard of its own. What is meant is this phone's.
        if ((shortcut && event.keyCode == KeyEvent.KEYCODE_V) || (event.isShiftPressed && event.keyCode == KeyEvent.KEYCODE_INSERT)) {
            if (down) onPaste()
            return true
        }
        val key = hardwareKey(event.keyCode)
        val typed = event.character()
        val name = key?.name ?: typed ?: return false
        val text = if (shortcut) null else if (name == "Enter") "\r" else typed
        return stream.send(PreviewInput.key(down, name, key?.code.orEmpty(), key?.virtual ?: 0, text, modifiers(event.metaState)))
    }

    // The agent's pointer

    private var pointer: PreviewPointer? = null
    private var pointedAt = 0L
    private var pingAt = 0L
    private var busy = false
    private val arrow = Path().apply {
        moveTo(0f, 0f)
        lineTo(0f, 17f)
        lineTo(4.6f, 13f)
        lineTo(8f, 20f)
        lineTo(11f, 18.600f)
        lineTo(7.700f, 11.800f)
        lineTo(13.500f, 11.300f)
        close()
    }
    private val arrowFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xffffffff.toInt() }
    private val arrowLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Agent; style = Paint.Style.STROKE; strokeWidth = 1.600f; strokeJoin = Paint.Join.ROUND }
    private val ping = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Agent }

    fun point(next: PreviewPointer, byAgent: Boolean) {
        if (mine) return
        pointer = next
        busy = byAgent
        pointedAt = System.currentTimeMillis()
        if (next.phase == "click") pingAt = pointedAt
        invalidate()
    }

    private fun hidePointer() {
        pointer = null
        invalidate()
    }

    private fun drawPointer(canvas: Canvas) {
        val at = pointer ?: return
        val size = page ?: return
        val now = System.currentTimeMillis()
        val idle = ((now - pointedAt - ActiveMs) / 240f).coerceIn(0f, 1f)
        val alpha = 1f + ((if (busy) 0.35f else 0f) - 1f) * idle
        val x = box.left + at.x / size.width * box.width()
        val y = box.top + at.y / size.height * box.height()
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(density, density)
        val spread = (now - pingAt) / 420f
        if (spread < 1f) {
            ping.alpha = ((1f - spread) * 110).toInt()
            canvas.drawCircle(0f, 0f, 6f + 18f * spread, ping)
        }
        arrowFill.alpha = (alpha * 255).toInt()
        arrowLine.alpha = arrowFill.alpha
        canvas.drawPath(arrow, arrowFill)
        canvas.drawPath(arrow, arrowLine)
        canvas.restore()
        if (idle < 1f || spread < 1f) postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        // Android leaves the keyboard up, and the page below would get it.
        if (raised || keyboard.isActive(this)) keyboard.hideSoftInputFromWindow(windowToken, 0)
        raised = false
        removeCallbacks(sendWheel)
        recycle()
        super.onDetachedFromWindow()
    }

    private companion object {
        val Buttons = listOf(1 to "left", 2 to "right", 4 to "middle")
        const val ReuseMs = 10_000L
        const val ReportPx = 24f
        const val ActiveMs = 700L
        const val Agent = 0xff3b82f6.toInt()
    }
}
