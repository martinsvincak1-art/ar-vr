package dev.handar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.LifecycleOwner
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.atan

/** 21 landmarks as x,y pairs, normalised to the upright camera image. */
class HandFrame(val points: FloatArray, val timeMs: Long)

/** Camera frames for passthrough, and hand landmarks, both off the render thread. */
class Tracking(private val context: Context) {
    val cameraImage = AtomicReference<Bitmap?>()
    val hand = AtomicReference<HandFrame?>()

    private val executor = Executors.newSingleThreadExecutor()
    private var landmarker: HandLandmarker? = null
    private var lastTimestamp = 0L
    @Volatile private var useGpu = true
    @Volatile private var rebuild = false

    /** Vertical field of view of the back camera in landscape, 4:3. */
    val verticalFovDegrees: Float by lazy {
        val manager = context.getSystemService(CameraManager::class.java)
        val back = manager.cameraIdList.asSequence()
            .map { manager.getCameraCharacteristics(it) }
            .firstOrNull { it.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
        val height = back?.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.height
        val focal = back?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        if (height == null || focal == null) {
            53f
        } else {
            Math.toDegrees(2.0 * atan(height / (2.0 * focal))).toFloat().coerceIn(35f, 75f)
        }
    }

    fun start(owner: LifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val sizes = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(Size(960, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                )
                .build()
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(sizes)
                .setTargetRotation(context.display?.rotation ?: Surface.ROTATION_90)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(executor) { analyze(it) }
            val provider = future.get()
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
        }, context.mainExecutor)
    }

    private fun analyze(image: ImageProxy) {
        val raw = image.toBitmap()
        val degrees = image.imageInfo.rotationDegrees
        image.close()
        val upright = if (degrees == 0) raw else Bitmap.createBitmap(
            raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(degrees.toFloat()) }, true
        )
        cameraImage.set(upright)

        if (rebuild) {
            rebuild = false
            landmarker?.close()
            landmarker = null
        }
        try {
            val detector = landmarker ?: createLandmarker().also { landmarker = it }
            val now = maxOf(SystemClock.uptimeMillis(), lastTimestamp + 1)
            lastTimestamp = now
            // LIVE_STREAM mode returns at once and drops frames while busy.
            detector.detectAsync(BitmapImageBuilder(upright).build(), now)
        } catch (e: RuntimeException) {
            onError(e)
        }
    }

    private fun createLandmarker(): HandLandmarker {
        if (useGpu) {
            try {
                return newLandmarker(Delegate.GPU)
            } catch (e: RuntimeException) {
                Log.w(TAG, "GPU delegate unavailable, using CPU", e)
                useGpu = false
            }
        }
        return newLandmarker(Delegate.CPU)
    }

    private fun newLandmarker(delegate: Delegate): HandLandmarker = HandLandmarker.createFromOptions(
        context,
        HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(
                BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(delegate).build()
            )
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setResultListener { result, _ -> onResult(result) }
            .setErrorListener { onError(it) }
            .build()
    )

    private fun onResult(result: HandLandmarkerResult) {
        val marks = result.landmarks().firstOrNull()
        hand.set(marks?.let { list ->
            val points = FloatArray(42) { i -> list[i / 2].let { if (i % 2 == 0) it.x() else it.y() } }
            HandFrame(points, result.timestampMs())
        })
    }

    private fun onError(e: RuntimeException) {
        Log.e(TAG, "Hand tracking error", e)
        if (useGpu) {
            useGpu = false
            rebuild = true
        }
    }

    fun close() {
        executor.execute {
            landmarker?.close()
            landmarker = null
        }
        executor.shutdown()
    }

    private companion object {
        const val TAG = "HandAR"
    }
}
