package dev.handar

import android.Manifest
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var tracking: Tracking
    private lateinit var head: HeadTracker
    private lateinit var web: WebWindow

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                tracking.start(this)
            } else {
                Toast.makeText(this, "HandAR needs the camera. Allow it in system settings.", Toast.LENGTH_LONG).show()
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.also {
            it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        tracking = Tracking(this)
        head = HeadTracker(this)
        web = WebWindow(this)
        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            preserveEGLContextOnPause = true
            setRenderer(SpatialRenderer(this@MainActivity, tracking, head, web))
            setOnClickListener { head.recenter() }
        }
        setContentView(glView)
        hideSystemBars()

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            tracking.start(this)
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun hideSystemBars() {
        window.insetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsets.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        glView.onResume()
        head.start()
        web.resume()
    }

    override fun onPause() {
        web.pause()
        head.stop()
        glView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        tracking.close()
        web.release()
        super.onDestroy()
    }
}
