package com.example

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.model.RendererMode
import com.example.viewmodel.PoserViewModel
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Test

/** Exercise Android's actual multitouch dispatch and compare the resulting WebGL frames. */
class MeshGestureTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val evidence = File(context.filesDir, "gesture-evidence").apply { mkdirs() }
    private var downTime = 0L

    private fun webView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            webView(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun waitForMesh(activity: MainActivity) {
        val deadline = SystemClock.elapsedRealtime() + 90000
        while (SystemClock.elapsedRealtime() < deadline) {
            val latch = CountDownLatch(1)
            var ready = false
            instrumentation.runOnMainSync {
                webView(activity.window.decorView)?.evaluateJavascript(
                    "window.MagicPoserBridge?.ready() && window.getBodyMorphTargetStatus() === 'locked'"
                ) {
                    ready = it == "true"
                    latch.countDown()
                } ?: latch.countDown()
            }
            if (latch.await(2, TimeUnit.SECONDS) && ready) return
            SystemClock.sleep(500)
        }
        error("Mesh View never became ready")
    }

    private fun touch(action: Int, y: Float, vararg xs: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val ids = Array(xs.size) { i -> MotionEvent.PointerProperties().apply {
            id = i
            toolType = MotionEvent.TOOL_TYPE_FINGER
        } }
        val points = Array(xs.size) { i -> MotionEvent.PointerCoords().apply {
            x = xs[i]
            this.y = y
            pressure = 1f
            size = .05f
        } }
        val event = MotionEvent.obtain(downTime, now, action, xs.size, ids, points,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        instrumentation.sendPointerSync(event)
        event.recycle()
        SystemClock.sleep(65)
    }

    private fun pinch(x: Float, y: Float, from: Float, to: Float) {
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        touch(MotionEvent.ACTION_DOWN, y, x - from)
        touch(MotionEvent.ACTION_POINTER_DOWN or second, y, x - from, x + from)
        for (i in 1..8) {
            val radius = from + (to - from) * i / 8
            touch(MotionEvent.ACTION_MOVE, y, x - radius, x + radius)
        }
        touch(MotionEvent.ACTION_POINTER_UP or second, y, x - to, x + to)
        touch(MotionEvent.ACTION_UP, y, x - to)
    }

    private fun capture(name: String): Bitmap {
        // The contour callback can run before WebView has presented the new
        // character. Wait for the compositor, then compare settled frames.
        val deadline = SystemClock.elapsedRealtime() + 30000
        SystemClock.sleep(2500)
        var shot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        while (true) {
            SystemClock.sleep(1200)
            val next = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            val difference = changed(shot, next)
            shot.recycle()
            shot = next
            if (difference < 50) break
            check(SystemClock.elapsedRealtime() < deadline) { "Unstable viewport at $name" }
        }
        File(evidence, "$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return shot
    }

    private fun changed(a: Bitmap, b: Bitmap): Int {
        var count = 0
        for (y in a.height / 5 until a.height * 4 / 5 step 2) {
            for (x in a.width / 4 until a.width * 3 / 4 step 2) {
                if (abs(Color.green(a.getPixel(x, y)) - Color.green(b.getPixel(x, y))) > 20) count++
            }
        }
        return count
    }

    @Test fun cameraRespondsToPinchAndDeliberateDrag() {
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as MainActivity
        try {
            instrumentation.runOnMainSync {
                ViewModelProvider(activity)[PoserViewModel::class.java].setRendererMode(RendererMode.WASM_MESH)
            }
            waitForMesh(activity)
            // Synchronize with the compositor after the initial mannequin is replaced.
            val presented = CountDownLatch(1)
            instrumentation.runOnMainSync {
                val view = checkNotNull(webView(activity.window.decorView))
                view.evaluateJavascript("Module.ctx.finish()") {
                    view.postVisualStateCallback(1L, object : WebView.VisualStateCallback() {
                        override fun onComplete(requestId: Long) = presented.countDown()
                    })
                }
            }
            check(presented.await(30, TimeUnit.SECONDS)) { "WebView did not present the character" }
            val baseline = capture("start")
            val x = baseline.width / 2f
            val y = baseline.height / 2f
            touch(MotionEvent.ACTION_DOWN, y, x)
            touch(MotionEvent.ACTION_MOVE, y + 2, x + 2)
            val jitter = changed(baseline, capture("hold"))
            touch(MotionEvent.ACTION_CANCEL, y, x + 2)
            Log.i("GestureTest", "Small touch jitter changed $jitter samples")
            check(jitter < 100) { "Touch jitter moved the camera" }
            pinch(x, y, x * .2f, x * .34f)
            val zoom = capture("zoom")
            val closer = changed(baseline, zoom)
            pinch(x, y, x * .34f, x * .2f)
            val restored = capture("restored")
            val farther = changed(zoom, restored)
            val residual = changed(baseline, restored)
            Log.i("GestureTest", "Pinch in/out changed $closer/$farther samples, round trip difference $residual")
            check(closer > 500 && farther > 500 && residual < closer) { "Pinch zoom did not reverse" }
            touch(MotionEvent.ACTION_DOWN, y, x * .45f)
            for (i in 1..8) touch(MotionEvent.ACTION_MOVE, y + i * 6, x * (.45f + i * .03f))
            touch(MotionEvent.ACTION_UP, y + 48, x * .69f)
            val orbit = changed(restored, capture("orbit"))
            Log.i("GestureTest", "Intentional orbit changed $orbit samples")
            check(orbit > 100) { "Orbit did not move the camera" }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
