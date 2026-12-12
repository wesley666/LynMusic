package top.iwesley.lyn.music.testing

import android.app.Activity
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowUiAutomation
import org.robolectric.util.ReflectionHelpers
import kotlin.math.roundToInt

private fun View.currentBackCallback(): OnBackInvokedCallback? {
    val dispatcher = findOnBackInvokedDispatcher() ?: return null
    return ReflectionHelpers.callInstanceMethod(dispatcher, "getTopCallback")
}

internal fun Activity.topBackCallback(): OnBackInvokedCallback =
    checkNotNull(window.decorView.currentBackCallback())

internal fun Activity.startPredictiveBackGesture(edge: Int): PredictiveBackGesture? {
    require(edge == BackEvent.EDGE_LEFT || edge == BackEvent.EDGE_RIGHT)
    ShadowLooper.idleMainLooper()
    val view = window.decorView
    if (!view.hasWindowFocus() || view.width == 0 || view.height == 0) return null
    val callback = view.currentBackCallback() as? OnBackAnimationCallback ?: return null
    val width = view.width.toFloat()
    val y = view.height / 2f
    val inset = (ViewConfiguration.get(this).scaledTouchSlop / 2f).coerceAtMost(width / 4f)
    val downX = if (edge == BackEvent.EDGE_LEFT) inset else width - inset
    val hitX = downX.roundToInt()
    val hitY = y.roundToInt()
    if (window.systemGestureExclusionRects.any { it.contains(hitX, hitY) } ||
        view.excludesBackGesture(hitX, hitY)
    ) return null

    // Let the window see the initial swipe, then cancel its touch stream when
    // the system takes over. Keep the same back callback for the entire gesture.
    val moveX = if (edge == BackEvent.EDGE_LEFT) inset * 2 else width - inset * 2
    view.dispatchEdgeSwipe(downX, moveX, y)
    return PredictiveBackGesture(callback, edge, width, moveX, y)
}

private fun View.excludesBackGesture(x: Int, y: Int): Boolean {
    if (visibility != View.VISIBLE) return false
    // Map each view's rectangles into this window, clipping to visible ancestors.
    for (local in systemGestureExclusionRects) {
        val rect = Rect(local)
        if (parent.getChildVisibleRect(this, rect, null) && rect.contains(x, y)) return true
    }
    return this is ViewGroup && (0 until childCount).any { getChildAt(it).excludesBackGesture(x, y) }
}

private fun View.dispatchEdgeSwipe(downX: Float, moveX: Float, y: Float) {
    val origin = IntArray(2)
    getLocationOnScreen(origin)
    val downTime = SystemClock.uptimeMillis()
    fun inject(action: Int, x: Float) {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, origin[0] + x, origin[1] + y, 0)
        try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            ShadowUiAutomation.injectInputEvent(event)
        } finally {
            event.recycle()
        }
    }
    inject(MotionEvent.ACTION_DOWN, downX)
    inject(MotionEvent.ACTION_MOVE, moveX)
    inject(MotionEvent.ACTION_CANCEL, moveX)
}

internal class PredictiveBackGesture(
    private val callback: OnBackAnimationCallback,
    private val edge: Int,
    private val width: Float,
    private val startX: Float,
    private var y: Float,
) : AutoCloseable {
    private val fromLeft = edge == BackEvent.EDGE_LEFT
    private var x = startX
    private var finished = false

    init {
        callback.onBackStarted(BackEvent(x, y, 0f, edge))
    }

    fun moveBy(dx: Float, dy: Float) {
        check(!finished) { "Back gesture has ended" }
        x = (x + dx).coerceIn(0f, width)
        y += dy
        val progress = if (fromLeft) (x - startX) / (width - startX) else (startX - x) / startX
        callback.onBackProgressed(BackEvent(x, y, progress.coerceIn(0f, 1f), edge))
    }

    fun cancel() = finish(cancelled = true)
    override fun close() = finish(cancelled = false)

    private fun finish(cancelled: Boolean) {
        if (finished) return
        finished = true
        if (cancelled) callback.onBackCancelled() else callback.onBackInvoked()
    }
}
