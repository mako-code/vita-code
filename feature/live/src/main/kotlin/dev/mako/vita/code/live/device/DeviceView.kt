package dev.mako.vita.code.live.device

import android.annotation.SuppressLint
import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import dev.mako.vita.code.live.R
import dev.mako.vita.code.live.RemoteInputConnection
import dev.mako.vita.code.live.RemoteKeyboard
import dev.mako.vita.code.live.picture

/** The device's screen: video underneath, and a layer on top that takes touches and keys. */
internal class DeviceView(context: Context, private val stream: DeviceStream, private val onUntypable: () -> Unit) : FrameLayout(context) {
    // A surface of its own reaches the display without passing through the app's drawing.
    private val video = SurfaceView(context).apply {
        holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = stream.setSurface(holder.surface)
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) = stream.setSurface(null)
        })
    }
    private val touch = TouchLayer(context)
    var active = false
        set(value) {
            if (field == value) return
            field = value
            touch.release()
            touch.restart()
        }

    init {
        addView(video, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(touch, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** What the device shows, as the video on the phone has it. */
    suspend fun picture() = video.picture()

    fun showKeyboard() = touch.showKeyboard()
    fun hideKeyboard() = touch.hideKeyboard()

    private inner class TouchLayer(context: Context) : View(context), RemoteKeyboard {
        private val keyboard = context.getSystemService(InputMethodManager::class.java)
        private var finger = -1
        private var lastX = 0f
        private var lastY = 0f

        init {
            isFocusable = true
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
            contentDescription = context.getString(R.string.live_device_screen)
        }

        /** The keyboard came for this device, and has to go with it. */
        private var raised = false

        fun showKeyboard() {
            requestFocus()
            raised = true
            keyboard.showSoftInput(this, 0)
        }

        fun hideKeyboard() {
            raised = false
            keyboard.hideSoftInputFromWindow(windowToken, 0)
        }

        fun restart() = keyboard.restartInput(this)

        /** Lifts a finger the device still thinks is down. */
        fun release() {
            if (finger < 0) return
            finger = -1
            stream.touch(DeviceStream.Touch.Up, lastX, lastY)
        }

        /** Only the first finger counts, because that is all the device can be told about. */
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!active) return false
                    finger = event.getPointerId(0)
                    requestFocus()
                    place(event, 0)
                    stream.touch(DeviceStream.Touch.Down, lastX, lastY)
                }
                MotionEvent.ACTION_MOVE -> {
                    val index = event.findPointerIndex(finger)
                    if (index < 0) return true
                    place(event, index)
                    stream.touch(DeviceStream.Touch.Move, lastX, lastY)
                }
                MotionEvent.ACTION_POINTER_UP -> if (event.getPointerId(event.actionIndex) == finger) {
                    place(event, event.actionIndex)
                    release()
                }
                MotionEvent.ACTION_UP -> {
                    val index = event.findPointerIndex(finger)
                    if (index >= 0) place(event, index)
                    release()
                }
                MotionEvent.ACTION_CANCEL -> release()
            }
            return true
        }

        private fun place(event: MotionEvent, index: Int) {
            lastX = (event.getX(index) / width).coerceIn(0f, 1f)
            lastY = (event.getY(index) / height).coerceIn(0f, 1f)
        }

        override fun onDetachedFromWindow() {
            // Android leaves the keyboard up, and the page below would get it.
            if (raised || keyboard.isActive(this)) hideKeyboard()
            super.onDetachedFromWindow()
        }

        override fun onCheckIsTextEditor() = active

        override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
            if (!active) return null
            RemoteInputConnection.describe(info, EditorInfo.IME_ACTION_NONE)
            return RemoteInputConnection(this, this)
        }

        override fun type(text: String) {
            if (!stream.type(text)) onUntypable()
        }

        override fun deleteBefore(count: Int) = stream.backspace(count)
        override fun enter() = stream.enter()

        override fun onKeyDown(keyCode: Int, event: KeyEvent) = key(event) || super.onKeyDown(keyCode, event)
        override fun onKeyUp(keyCode: Int, event: KeyEvent) = key(event) || super.onKeyUp(keyCode, event)
        private fun key(event: KeyEvent) = active && !event.isSystem && stream.key(event)
    }
}
