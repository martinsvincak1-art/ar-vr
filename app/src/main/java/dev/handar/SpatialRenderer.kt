package dev.handar

import android.app.Activity
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.SystemClock
import android.view.Surface
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicInteger
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.tan

/** Draws the scene once into a texture, then shows it to both eyes through the lens shader. */
class SpatialRenderer(
    private val activity: Activity,
    private val tracking: Tracking,
    private val head: HeadTracker,
    private val web: WebWindow,
) : GLSurfaceView.Renderer {
    private val panel = Panel()
    private val pointer = PinchPointer(web)
    private var placed = false

    private var cameraProgram = 0
    private var windowProgram = 0
    private var shadowProgram = 0
    private var dotProgram = 0
    private var lensProgram = 0
    private var cameraTexture = 0
    private var webTexture = 0
    private var fbo = 0
    private var fboTexture = 0
    private var surfaceTexture: SurfaceTexture? = null
    private val webFrames = AtomicInteger()

    private var width = 2
    private var height = 1
    private var imageWidth = 0
    private var imageHeight = 0
    private var lensOffset = 0f

    private val pose = FloatArray(9)
    private val webTransform = FloatArray(16)
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val viewProjection = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)

    private val quad = Gl.buffer(8).apply {
        put(floatArrayOf(-0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f))
        position(0)
    }
    private val bones = Gl.buffer(BONES.size * 2)
    private val joints = Gl.buffer(42)
    private val cursor = Gl.buffer(2)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        cameraProgram = Gl.program(Shaders.CAMERA_VS, Shaders.CAMERA_FS)
        windowProgram = Gl.program(Shaders.PANEL_VS, Shaders.WINDOW_FS)
        shadowProgram = Gl.program(Shaders.PANEL_VS, Shaders.SHADOW_FS)
        dotProgram = Gl.program(Shaders.DOT_VS, Shaders.DOT_FS)
        lensProgram = Gl.program(Shaders.LENS_VS, Shaders.LENS_FS)
        cameraTexture = Gl.texture(GL_TEXTURE_2D)
        imageWidth = 0
        imageHeight = 0
        fbo = 0

        webTexture = Gl.texture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        Matrix.setIdentityM(webTransform, 0)
        surfaceTexture?.release()
        webFrames.set(0)
        val texture = SurfaceTexture(webTexture)
        texture.setDefaultBufferSize(WebWindow.WIDTH, WebWindow.HEIGHT)
        texture.setOnFrameAvailableListener { webFrames.incrementAndGet() }
        surfaceTexture = texture
        val surface = Surface(texture)
        activity.runOnUiThread { web.attach(surface) }

        glEnableVertexAttribArray(0)
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w
        height = h
        // Move each eye's picture inward so the two centres sit about 64 mm apart.
        val halfMm = w / activity.resources.displayMetrics.xdpi * 25.4f / 2f
        lensOffset = ((halfMm - 64f) / halfMm).coerceIn(0f, 0.25f)

        val id = IntArray(1)
        if (fbo != 0) {
            id[0] = fbo
            glDeleteFramebuffers(1, id, 0)
            id[0] = fboTexture
            glDeleteTextures(1, id, 0)
        }
        fboTexture = Gl.texture(GL_TEXTURE_2D)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w / 2, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        glGenFramebuffers(1, id, 0)
        fbo = id[0]
        glBindFramebuffer(GL_FRAMEBUFFER, fbo)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, fboTexture, 0)
    }

    override fun onDrawFrame(gl: GL10?) {
        uploadCamera()
        surfaceTexture?.let { texture ->
            val pending = webFrames.getAndSet(0)
            if (pending > 0) {
                repeat(pending) { texture.updateTexImage() }
                texture.getTransformMatrix(webTransform)
            }
        }

        val hasPose = head.pose(pose)
        if (hasPose && head.recenterRequest.getAndSet(false)) {
            panel.placeInFrontOf(pose)
            placed = true
        }

        // "Cover" scaling: the camera image fills each eye without stretching.
        val eyeWidth = width / 2
        val imageAspect = if (imageHeight == 0) 4f / 3f else imageWidth.toFloat() / imageHeight
        val eyeAspect = eyeWidth.toFloat() / height
        val sx = max(1f, imageAspect / eyeAspect)
        val sy = max(1f, eyeAspect / imageAspect)
        val tanV = tan(Math.toRadians(tracking.verticalFovDegrees / 2.0)).toFloat() / sy
        val tanH = tanV * eyeAspect

        val hand = tracking.hand.get()
        if (hasPose && placed) {
            pointer.update(hand, SystemClock.uptimeMillis(), imageAspect, sx, sy, panel, pose, tanH, tanV)
        }

        glBindFramebuffer(GL_FRAMEBUFFER, fbo)
        glViewport(0, 0, eyeWidth, height)
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        glDisable(GL_BLEND)
        if (imageWidth > 0) drawCamera(sx, sy)
        glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        if (hasPose && placed) drawPanel(tanH, tanV)
        drawHand(hand, sx, sy)
        drawLenses(eyeWidth)
    }

    private fun uploadCamera() {
        val bitmap = tracking.cameraImage.getAndSet(null)?.takeUnless { it.isRecycled } ?: return
        glBindTexture(GL_TEXTURE_2D, cameraTexture)
        if (bitmap.width == imageWidth && bitmap.height == imageHeight) {
            GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, bitmap)
        } else {
            GLUtils.texImage2D(GL_TEXTURE_2D, 0, bitmap, 0)
            imageWidth = bitmap.width
            imageHeight = bitmap.height
        }
    }

    private fun drawQuad() {
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, quad)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawCamera(sx: Float, sy: Float) {
        glUseProgram(cameraProgram)
        glBindTexture(GL_TEXTURE_2D, cameraTexture)
        glUniform2f(glGetUniformLocation(cameraProgram, "uScale"), sx, sy)
        drawQuad()
    }

    private fun drawPanel(tanH: Float, tanV: Float) {
        val fovY = Math.toDegrees(2.0 * atan(tanV.toDouble())).toFloat()
        Matrix.perspectiveM(projection, 0, fovY, tanH / tanV, 0.1f, 50f)
        view.fill(0f)
        for (i in 0..2) {
            view[i * 4] = pose[i]
            view[i * 4 + 1] = pose[3 + i]
            view[i * 4 + 2] = pose[6 + i]
        }
        view[15] = 1f
        Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)

        val grow = 0.18f
        panel.model(model, grow, 0.04f, 0.03f)
        drawRounded(shadowProgram, panel.width + grow, panel.height + grow)
        panel.model(model, 0f, 0f, 0f)
        glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, webTexture)
        drawRounded(windowProgram, panel.width, panel.height)
    }

    private fun drawRounded(program: Int, quadWidth: Float, quadHeight: Float) {
        glUseProgram(program)
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)
        glUniformMatrix4fv(glGetUniformLocation(program, "uMvp"), 1, false, mvp, 0)
        glUniformMatrix4fv(glGetUniformLocation(program, "uTex"), 1, false, webTransform, 0)
        glUniform2f(glGetUniformLocation(program, "uSize"), quadWidth, quadHeight)
        glUniform2f(glGetUniformLocation(program, "uBox"), panel.width, panel.height)
        glUniform1f(glGetUniformLocation(program, "uRadius"), 0.06f)
        drawQuad()
    }

    private fun drawHand(hand: HandFrame?, sx: Float, sy: Float) {
        glUseProgram(dotProgram)
        val scale = height / 1080f
        if (hand != null) {
            val p = hand.points
            bones.position(0)
            for (joint in BONES) {
                bones.put((p[joint * 2] * 2f - 1f) * sx)
                bones.put((1f - p[joint * 2 + 1] * 2f) * sy)
            }
            bones.position(0)
            joints.position(0)
            for (joint in 0 until 21) {
                joints.put((p[joint * 2] * 2f - 1f) * sx)
                joints.put((1f - p[joint * 2 + 1] * 2f) * sy)
            }
            joints.position(0)

            glBlendFunc(GL_SRC_ALPHA, GL_ONE) // additive, so the hand glows
            draw(GL_LINES, bones, BONES.size, 11f * scale, 0f, AQUA, 0.22f)
            draw(GL_LINES, bones, BONES.size, 3f * scale, 0f, AQUA, 0.85f)
            draw(GL_POINTS, joints, 21, 30f * scale, 1f, AQUA, 0.6f)
            draw(GL_POINTS, joints, 21, 11f * scale, 1f, WHITE, 1f)
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        }
        if (pointer.visible) {
            cursor.position(0)
            cursor.put(pointer.cursor)
            cursor.position(0)
            val size = (if (pointer.pinched) 38f else 56f) * scale
            draw(GL_POINTS, cursor, 1, size, 2f, if (pointer.pinched) AMBER else WHITE, 1f)
        }
    }

    private fun draw(
        mode: Int, points: FloatBuffer, count: Int, size: Float,
        shape: Float, rgb: FloatArray, alpha: Float,
    ) {
        glUniform1f(glGetUniformLocation(dotProgram, "uSize"), size)
        glUniform1f(glGetUniformLocation(dotProgram, "uShape"), shape)
        glUniform4f(glGetUniformLocation(dotProgram, "uColor"), rgb[0], rgb[1], rgb[2], alpha)
        if (mode == GL_LINES) glLineWidth(size)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, points)
        glDrawArrays(mode, 0, count)
    }

    private fun drawLenses(eyeWidth: Int) {
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, width, height)
        glClear(GL_COLOR_BUFFER_BIT)
        glDisable(GL_BLEND)
        glUseProgram(lensProgram)
        glBindTexture(GL_TEXTURE_2D, fboTexture)
        for (eye in 0..1) {
            glViewport(eye * eyeWidth, 0, eyeWidth, height)
            glUniform1f(glGetUniformLocation(lensProgram, "uCenter"), if (eye == 0) lensOffset else -lensOffset)
            drawQuad()
        }
    }

    private companion object {
        val BONES = intArrayOf(
            0, 1, 1, 2, 2, 3, 3, 4, 0, 5, 5, 6, 6, 7, 7, 8, 5, 9, 9, 10, 10, 11, 11, 12,
            9, 13, 13, 14, 14, 15, 15, 16, 13, 17, 17, 18, 18, 19, 19, 20, 0, 17,
        )
        val AQUA = floatArrayOf(0.44f, 0.91f, 0.87f)
        val AMBER = floatArrayOf(1f, 0.71f, 0.33f)
        val WHITE = floatArrayOf(0.90f, 0.93f, 1f)
    }
}
