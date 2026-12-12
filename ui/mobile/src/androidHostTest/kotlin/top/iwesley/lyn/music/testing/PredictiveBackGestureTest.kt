package top.iwesley.lyn.music.testing

import android.app.Activity
import android.app.Application
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedDispatcher
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowApplication
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35, 36], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class PredictiveBackGestureTest {
    @Test fun excludedEdgeDoesNotStartAndOppositeEdgeCancelsTouchBeforeBack() = withWindow { activity, content, events ->
        assertTrue(content.width > 0 && content.height > 0)
        content.systemGestureExclusionRects = listOf(Rect(0, 0, content.width / 2, content.height))
        assertNull(activity.startPredictiveBackGesture(BackEvent.EDGE_LEFT))
        val window = activity.window
        window.systemGestureExclusionRects = listOf(Rect(0, 0, window.decorView.width, window.decorView.height))
        assertNull(activity.startPredictiveBackGesture(BackEvent.EDGE_RIGHT))
        window.systemGestureExclusionRects = emptyList()
        assertEquals(emptyList(), events)

        val gesture = assertNotNull(activity.startPredictiveBackGesture(BackEvent.EDGE_RIGHT))
        gesture.close()
        gesture.close()
        gesture.cancel()
        assertEquals(listOf("ACTION_DOWN", "ACTION_MOVE", "ACTION_CANCEL", "started", "invoked"), events)
    }

    @Test fun cancellingInsideUseNeverInvokesBackOnClose() = withWindow { activity, _, events ->
        assertNotNull(activity.startPredictiveBackGesture(BackEvent.EDGE_LEFT)).use {
            it.cancel()
            it.cancel()
        }
        assertEquals(listOf("ACTION_DOWN", "ACTION_MOVE", "ACTION_CANCEL", "started", "cancelled"), events)
    }

    private fun withWindow(block: (Activity, View, List<String>) -> Unit) {
        ShadowApplication.setEnableOnBackInvokedCallback(true)
        Robolectric.buildActivity(Activity::class.java).use { controller ->
            val activity = controller.create().get()
            val events = mutableListOf<String>()
            val content = View(activity)
            content.setOnTouchListener { _, event ->
                events += MotionEvent.actionToString(event.actionMasked)
                true
            }
            activity.setContentView(content)
            controller.start().resume().visible().windowFocusChanged(true)
            ShadowLooper.idleMainLooper()
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                object : OnBackAnimationCallback {
                    override fun onBackStarted(backEvent: BackEvent) { events += "started" }
                    override fun onBackCancelled() { events += "cancelled" }
                    override fun onBackInvoked() { events += "invoked" }
                },
            )
            block(activity, content, events)
        }
    }
}
