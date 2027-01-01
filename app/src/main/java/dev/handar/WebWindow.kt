package dev.handar

import android.app.Activity
import android.app.Presentation
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Surface
import android.webkit.WebView
import android.webkit.WebViewClient

/** A WebView on its own virtual display, which draws into a GL texture. */
class WebWindow(private val activity: Activity) {
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var webView: WebView? = null
    private var downTime = 0L

    /** Main thread only. Also re-points the display if GL made a new texture. */
    fun attach(surface: Surface) {
        if (activity.isDestroyed) return
        virtualDisplay?.let {
            it.surface = surface
            return
        }
        val manager = activity.getSystemService(DisplayManager::class.java)
        val created = manager.createVirtualDisplay(
            "HandAR web", WIDTH, HEIGHT, DPI, surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        ) ?: return
        virtualDisplay = created
        presentation = object : Presentation(activity, created.display) {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                val view = WebView(context)
                view.settings.javaScriptEnabled = true
                view.settings.domStorageEnabled = true
                view.settings.mediaPlaybackRequiresUserGesture = false
                view.webViewClient = WebViewClient()
                view.loadUrl("file:///android_asset/start.html")
                setContentView(view)
                webView = view
            }
        }.apply { show() }
    }

    /** u and v run 0..1 from the top left. Safe from any thread. */
    fun touch(action: Int, u: Float, v: Float) {
        activity.runOnUiThread {
            val view = webView ?: return@runOnUiThread
            val now = SystemClock.uptimeMillis()
            if (action == MotionEvent.ACTION_DOWN) downTime = now
            val event = MotionEvent.obtain(downTime, now, action, u * view.width, v * view.height, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    fun tap(u: Float, v: Float) {
        touch(MotionEvent.ACTION_DOWN, u, v)
        activity.window.decorView.postDelayed({ touch(MotionEvent.ACTION_UP, u, v) }, 60)
    }

    fun resume() {
        webView?.onResume()
    }

    fun pause() {
        webView?.onPause()
    }

    fun release() {
        presentation?.dismiss()
        webView?.destroy()
        virtualDisplay?.release()
        presentation = null
        webView = null
        virtualDisplay = null
    }

    companion object {
        const val WIDTH = 1024
        const val HEIGHT = 640
        private const val DPI = 240
    }
}
