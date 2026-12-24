package com.osscv.bleremote.sense

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.osscv.bleremote.core.HeadGestures
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import java.util.concurrent.Executors
import kotlin.math.hypot

/**
 * Watches the face with the front camera: whether it is there, smiling, eyes closed,
 * moving, nodding or shaking. Every picture is looked at on the phone, in memory, and
 * thrown away at once; nothing is stored or sent. Main thread only.
 */
class FaceSense(
    private val context: Context,
    private val onLook: (Look) -> Unit,
    private val onGesture: (HeadGestures.Gesture) -> Unit,
    private val onProblem: () -> Unit,
) {
    data class Look(val face: Boolean, val movement: Float?, val smile: Float?, val eyesClosed: Boolean?)

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var landmarker: FaceLandmarker? = null // worker thread
    private val gestures = HeadGestures()
    private var lastX = 0f
    private var lastY = 0f
    private var lastAt = 0L
    private var movement = 0f

    @Volatile
    private var running = false

    fun start(owner: LifecycleOwner, view: PreviewView) {
        if (running) return
        running = true
        worker.execute {
            try {
                landmarker = FaceLandmarker.createFromOptions(
                    context,
                    FaceLandmarker.FaceLandmarkerOptions.builder()
                        .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
                        .setRunningMode(RunningMode.VIDEO)
                        .setNumFaces(1)
                        .setOutputFaceBlendshapes(true)
                        .build(),
                )
            } catch (_: Throwable) { // Also a missing native library on an unusual phone.
                main.post { if (running) onProblem() }
            }
        }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (!running) return@addListener
            try {
                val camera = future.get().also { provider = it }
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                analysis.setAnalyzer(worker, ::look)
                camera.unbindAll()
                camera.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
            } catch (_: Exception) {
                onProblem()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        if (!running) return
        running = false
        provider?.unbindAll()
        provider = null
        worker.execute {
            landmarker?.close()
            landmarker = null
        }
    }

    /** Frees everything for good. */
    fun close() {
        stop()
        worker.shutdown()
    }

    /** One picture, on the worker thread. */
    private fun look(image: ImageProxy) = image.use { frame ->
        val detector = landmarker ?: return@use
        val now = SystemClock.uptimeMillis()
        val rotation = frame.imageInfo.rotationDegrees
        val result = try {
            detector.detectForVideo(
                BitmapImageBuilder(frame.toBitmap()).build(),
                ImageProcessingOptions.builder().setRotationDegrees(rotation).build(),
                now,
            )
        } catch (_: RuntimeException) {
            return@use
        }
        val points = result.faceLandmarks().firstOrNull()
        if (points == null) {
            gestures.reset()
            lastAt = 0
            main.post { if (running) onLook(Look(false, null, null, null)) }
            return@use
        }
        // Points are 0..1 of the upright picture; make them the same scale both ways.
        val upright = rotation % 180 == 0
        val w = (if (upright) frame.width else frame.height).toFloat()
        val h = (if (upright) frame.height else frame.width).toFloat()
        val left = points[LEFT_EYE]
        val right = points[RIGHT_EYE]
        val nose = points[NOSE]
        val eyes = hypot((left.x() - right.x()) * w, (left.y() - right.y()) * h).coerceAtLeast(1f)
        val midX = (left.x() + right.x()) / 2 * w
        val midY = (left.y() + right.y()) / 2 * h
        if (lastAt > 0) {
            val speed = hypot(midX - lastX, midY - lastY) / eyes / ((now - lastAt).coerceAtLeast(1) / 1000f)
            movement += 0.25f * ((speed / FAST).coerceIn(0f, 1f) - movement)
        }
        lastX = midX
        lastY = midY
        lastAt = now
        val shapes = result.faceBlendshapes().orElse(null)?.firstOrNull()?.associate { it.categoryName() to it.score() }.orEmpty()
        fun both(name: String) = ((shapes[name + "Left"] ?: 0f) + (shapes[name + "Right"] ?: 0f)) / 2
        val look = Look(true, movement, both("mouthSmile"), both("eyeBlink") > 0.5f)
        val gesture = gestures.feed((nose.x() * w - midX) / eyes, (nose.y() * h - midY) / eyes, now)
        main.post {
            if (!running) return@post
            onLook(look)
            gesture?.let(onGesture)
        }
    }

    companion object {
        private const val MODEL = "face_landmarker.task"
        private const val NOSE = 1
        private const val LEFT_EYE = 33
        private const val RIGHT_EYE = 263
        /** Eye distances per second that count as moving a lot. */
        private const val FAST = 2.5f

        fun allowed(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        fun available(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)
    }
}
