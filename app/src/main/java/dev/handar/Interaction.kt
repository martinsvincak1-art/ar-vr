package dev.handar

import android.view.MotionEvent
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

/** One Euro filter: steady when the hand is still, quick when it moves. */
class OneEuro(private val minCutoff: Float = 1.2f, private val beta: Float = 3f) {
    private var value = 0f
    private var speed = 0f
    private var lastMs = -1L

    fun reset() {
        lastMs = -1L
    }

    fun filter(input: Float, timeMs: Long): Float {
        if (lastMs < 0) {
            value = input
            speed = 0f
        } else {
            val dt = ((timeMs - lastMs) / 1000f).coerceAtLeast(0.001f)
            speed += alpha(1f, dt) * ((input - value) / dt - speed)
            value += alpha(minCutoff + beta * abs(speed), dt) * (input - value)
        }
        lastMs = timeMs
        return value
    }

    private fun alpha(cutoff: Float, dt: Float) = 1f / (1f + 1f / (2f * PI.toFloat() * cutoff * dt))
}

/** A flat window fixed in the world. Sizes are in metres. */
class Panel {
    val width = 1.4f
    val height = 0.875f
    private val center = floatArrayOf(0f, 2f, 0f)
    private val x = floatArrayOf(1f, 0f, 0f)
    private val y = floatArrayOf(0f, 0f, 1f)
    private val z = floatArrayOf(0f, -1f, 0f)

    /** Two metres ahead at eye height, upright, facing the user. */
    fun placeInFrontOf(pose: FloatArray) {
        var fx = -pose[6]
        var fy = -pose[7]
        var length = hypot(fx, fy)
        if (length < 0.2f) { // looking almost straight up or down
            val sign = if (pose[8] > 0f) 1f else -1f
            fx = pose[3] * sign
            fy = pose[4] * sign
            length = hypot(fx, fy)
        }
        if (length < 0.001f) return
        fx /= length
        fy /= length
        floatArrayOf(fy, -fx, 0f).copyInto(x)
        floatArrayOf(-fx, -fy, 0f).copyInto(z)
        floatArrayOf(fx * 2f, fy * 2f, 0f).copyInto(center)
    }

    fun model(out: FloatArray, grow: Float, drop: Float, push: Float) {
        for (i in 0..2) {
            out[i] = x[i] * (width + grow)
            out[4 + i] = y[i] * (height + grow)
            out[8 + i] = z[i]
            out[12 + i] = center[i] - y[i] * drop - z[i] * push
        }
        out[3] = 0f
        out[7] = 0f
        out[11] = 0f
        out[15] = 1f
    }

    /** Casts the eye-space ray (ex, ey, -1). [uv] gets 0..1 from the top left. */
    fun intersect(pose: FloatArray, ex: Float, ey: Float, uv: FloatArray): Boolean {
        val dx = pose[0] * ex + pose[3] * ey - pose[6]
        val dy = pose[1] * ex + pose[4] * ey - pose[7]
        val dz = pose[2] * ex + pose[5] * ey - pose[8]
        val facing = dx * z[0] + dy * z[1] + dz * z[2]
        if (facing > -0.0001f) return false
        val t = (center[0] * z[0] + center[1] * z[1] + center[2] * z[2]) / facing
        if (t <= 0f) return false
        val px = dx * t - center[0]
        val py = dy * t - center[1]
        val pz = dz * t - center[2]
        uv[0] = (px * x[0] + py * x[1] + pz * x[2]) / width + 0.5f
        uv[1] = 0.5f - (px * y[0] + py * y[1] + pz * y[2]) / height
        return true
    }
}

/** Turns thumb-index pinches into taps and drags on the web window. */
class PinchPointer(private val web: WebWindow) {
    val cursor = FloatArray(2)
    var visible = false
        private set
    var pinched = false
        private set

    private val filterX = OneEuro()
    private val filterY = OneEuro()
    private var lastFrame: HandFrame? = null
    private var lastSeenMs = 0L
    private var pressed = false
    private var dragging = false
    private val start = FloatArray(2)
    private val last = FloatArray(2)
    private val uv = FloatArray(2)

    fun update(
        frame: HandFrame?, now: Long, aspect: Float, sx: Float, sy: Float,
        panel: Panel, pose: FloatArray, tanH: Float, tanV: Float,
    ) {
        if (frame == null) {
            if (now - lastSeenMs > 300) cancel()
            return
        }
        lastSeenMs = now
        if (frame === lastFrame) return
        lastFrame = frame

        val p = frame.points
        fun distance(a: Int, b: Int) = hypot((p[a * 2] - p[b * 2]) * aspect, p[a * 2 + 1] - p[b * 2 + 1])
        // Thumb-to-index gap relative to palm length, with hysteresis.
        val ratio = distance(4, 8) / distance(0, 9).coerceAtLeast(0.001f)
        val wasPinched = pinched
        pinched = if (pinched) ratio < 0.45f else ratio < 0.28f

        val u = (p[8] + p[16]) / 2f // midpoint of thumb tip and index tip
        val v = (p[9] + p[17]) / 2f
        cursor[0] = filterX.filter((u * 2f - 1f) * sx, frame.timeMs)
        cursor[1] = filterY.filter((1f - v * 2f) * sy, frame.timeMs)
        visible = true

        val onPlane = panel.intersect(pose, cursor[0] * tanH, cursor[1] * tanV, uv)
        val inside = onPlane && uv[0] in 0f..1f && uv[1] in 0f..1f

        if (pinched && !wasPinched && inside) {
            pressed = true
            dragging = false
            uv.copyInto(start)
            uv.copyInto(last)
        } else if (pressed && pinched && onPlane) {
            if (!dragging && hypot(uv[0] - start[0], uv[1] - start[1]) > 0.05f) {
                dragging = true
                web.touch(MotionEvent.ACTION_DOWN, start[0], start[1])
            }
            if (dragging) {
                web.touch(MotionEvent.ACTION_MOVE, uv[0], uv[1])
                uv.copyInto(last)
            }
        } else if (pressed && !pinched) {
            // A click fires on release, so a slow pinch never becomes a long press.
            if (dragging) web.touch(MotionEvent.ACTION_UP, last[0], last[1]) else web.tap(start[0], start[1])
            pressed = false
        }
    }

    private fun cancel() {
        if (pressed && dragging) web.touch(MotionEvent.ACTION_CANCEL, last[0], last[1])
        pressed = false
        dragging = false
        pinched = false
        visible = false
        lastFrame = null
        filterX.reset()
        filterY.reset()
    }
}
