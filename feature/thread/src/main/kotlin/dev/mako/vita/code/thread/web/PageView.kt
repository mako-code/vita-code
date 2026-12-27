package dev.mako.vita.code.thread

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.mako.vita.code.data.LocalRoute
import dev.mako.vita.code.ui.motion.LocalOnTop
import kotlin.math.abs
import kotlinx.coroutines.Job

/**
 * A web view inside the conversation. Drags along the conversation go to it, unless the page itself
 * has further to go, and drags across always go to the page.
 */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled")
internal class PageView(private val wrapper: MutableContextWrapper) : WebView(wrapper) {
    /** The page is taller than its frame, so it gets drags first and gives them back at its ends. */
    var scrolls = false
    private val slop = ViewConfiguration.get(wrapper).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var decided = false
    private var across = false
    private var activeSlot: Any? = null
    private var paused = false
    private var ended = false

    init {
        setBackgroundColor(Color.TRANSPARENT)
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
            setSupportZoom(false)
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
    }

    /** A view outlives the screen it was first shown in, but must not hold on to it. */
    fun moveTo(context: Context) {
        wrapper.baseContext = context
    }

    // The full-screen layer can be disposed a frame after the inline slot reclaimed this
    // WebView. A late pause from the old slot would leave a live DOM with a blank surface.
    fun resumeIn(slot: Any) {
        if (ended || activeSlot === slot) return
        activeSlot = slot
        paused = false
        onResume()
    }

    fun pauseIn(slot: Any) {
        if (activeSlot == null || activeSlot === slot) pause()
    }

    fun pause() {
        if (ended || paused) return
        paused = true
        activeSlot = null
        onPause()
    }

    val resumed: Boolean get() = activeSlot != null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                decided = false
                across = false
                if (scrolls) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_MOVE -> if (!decided) {
                val x = abs(event.x - downX)
                val y = abs(event.y - downY)
                if (maxOf(x, y) > slop) {
                    decided = true
                    across = x > y
                    parent?.requestDisallowInterceptTouchEvent(across || scrolls)
                }
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        // Nothing in the page moves any further, frames included, so the conversation takes over.
        if (clampedY && decided && !across) parent?.requestDisallowInterceptTouchEvent(false)
    }

    fun leaveParent() {
        (parent as? ViewGroup)?.removeView(this)
    }

    /** Destroyed a moment later, since the page itself may be what calls. */
    fun end(rendererGone: Boolean = false) {
        if (ended) return
        ended = true
        activeSlot = null
        leaveParent()
        if (!rendererGone) stopLoading()
        Handler(Looper.getMainLooper()).post(::destroy)
    }

    /** Destroyed before this returns. Never called by the page. */
    fun endNow() {
        if (ended) return
        ended = true
        activeSlot = null
        leaveParent()
        stopLoading()
        destroy()
    }
}

/** One page of the conversation. It keeps its size and state while its web view comes and goes. */
@Stable
internal abstract class PageSession {
    var view by mutableStateOf<PageView?>(null)
        protected set

    /** Shown over the bar of the full screen. */
    abstract val title: String

    /** How many places show it. Moving to the full screen can overlap for a moment. */
    internal var places = 0
    internal var lastSeen = 0L
    val attached: Boolean get() = places > 0

    /** The way to a web view, while its address is asked for. */
    internal var opening: Job? = null

    /** Makes the web view when there is none and it should have one. */
    abstract fun wake(context: Context)

    /** Lets go of the web view. The page starts again when it is next seen. */
    abstract fun sleep()

    /** Ends the web view before this returns, for a preview that is about to take the way into the computer's localhost. */
    abstract fun stop()

    /** The page is over the whole screen now, or back in its row. */
    open fun placed(full: Boolean) {}
}

/** The pages of one conversation. Only a few out of sight keep their web view, the last seen ones. */
internal class PageShelf {
    private val sessions = LinkedHashMap<String, PageSession>()
    private var moment = 0L

    // These pages run what an agent or an app wrote, and would share the way a preview takes. They start again when seen after it.
    private val route = LocalRoute.watch { sessions.values.forEach(PageSession::stop) }

    @Suppress("UNCHECKED_CAST")
    fun <T : PageSession> of(key: String, make: () -> T): T = sessions.getOrPut(key, make) as T

    fun attach(session: PageSession) {
        session.places++
        session.lastSeen = ++moment
    }

    fun detach(session: PageSession) {
        session.places--
        session.lastSeen = ++moment
        if (session.attached) return
        // One that is still on its way would start out of sight, where nothing pauses it.
        // A web view may have been created since the last composition, before its
        // lifecycle observer saw it. The final slot still owns pausing it.
        session.view?.pause() ?: session.opening?.cancel()
        sessions.values.filter { it.view != null && !it.attached }.sortedBy { it.lastSeen }.dropLast(MostIdle).forEach(PageSession::sleep)
    }

    fun close() {
        route.close()
        sessions.values.forEach(PageSession::sleep)
        sessions.clear()
    }

    private companion object {
        const val MostIdle = 2
    }
}

internal fun newPageView(context: Context): PageView? = try {
    PageView(MutableContextWrapper(context))
} catch (_: RuntimeException) {
    // The system's web view can be missing or in the middle of an update.
    null
}

/** Where a page's web view is on screen. Moving it to another place does not load it again. */
@Composable
internal fun PageSlot(session: PageSession, shelf: PageShelf, modifier: Modifier = Modifier) {
    val view = session.view
    val context = LocalContext.current
    DisposableEffect(session) {
        shelf.attach(session)
        session.wake(context)
        onDispose { shelf.detach(session) }
    }
    val onTop = LocalOnTop.current
    val slot = remember(session) { Any() }
    LifecycleResumeEffect(view, onTop, slot) {
        if (onTop) view?.resumeIn(slot) else view?.pauseIn(slot)
        onPauseOrDispose { view?.pauseIn(slot) }
    }
    AndroidView(
        factory = { context -> FrameLayout(context) },
        modifier = modifier,
        update = { frame ->
            if (view == null) {
                frame.removeAllViews()
            } else if (view.parent !== frame) {
                frame.removeAllViews()
                view.leaveParent()
                view.moveTo(frame.context)
                frame.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
        },
        onRelease = { frame ->
            (frame.getChildAt(0) as? PageView)?.moveTo(frame.context.applicationContext)
            frame.removeAllViews()
        },
    )
}
