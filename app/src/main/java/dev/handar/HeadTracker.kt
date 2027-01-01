package dev.handar

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.atomic.AtomicBoolean

/** Head rotation from the gyroscope. World frame: z points up. */
class HeadTracker(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private var thread: HandlerThread? = null
    private val matrix = FloatArray(9)
    private var ready = false
    val recenterRequest = AtomicBoolean(true)

    fun recenter() = recenterRequest.set(true)

    fun start() {
        val source = sensor ?: return
        val worker = HandlerThread("head").also { it.start() }
        thread = worker
        // 5000 us = 200 Hz, the fastest rate that needs no extra permission.
        manager.registerListener(this, source, 5000, Handler(worker.looper))
    }

    fun stop() {
        manager.unregisterListener(this)
        thread?.quitSafely()
        thread = null
    }

    /** Fills [out] with the head's right, up and back axes (landscape, ROTATION_90). */
    fun pose(out: FloatArray): Boolean {
        if (sensor == null) {
            floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, 0f).copyInto(out)
            return true
        }
        synchronized(matrix) {
            if (!ready) return false
            out[0] = -matrix[1]; out[1] = -matrix[4]; out[2] = -matrix[7]
            out[3] = matrix[0]; out[4] = matrix[3]; out[5] = matrix[6]
            out[6] = matrix[2]; out[7] = matrix[5]; out[8] = matrix[8]
        }
        return true
    }

    override fun onSensorChanged(event: SensorEvent) {
        synchronized(matrix) {
            SensorManager.getRotationMatrixFromVector(matrix, event.values)
            ready = true
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
