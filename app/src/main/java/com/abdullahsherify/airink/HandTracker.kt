package com.abdullahsherify.airink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import kotlin.math.hypot

data class HandFrame(
    /** Index fingertip in normalized image coords (already mirrored for front camera). */
    val tipX: Float,
    val tipY: Float,
    /** Thumb-index distance divided by hand size; small means pinching. */
    val pinchRatio: Float,
    /** Relative hand size in frame; bigger means closer to the camera. */
    val handSize: Float,
    val timestampMs: Long,
    /** Upright analysis image size, for preview crop mapping. */
    val imageWidth: Int,
    val imageHeight: Int
)

/**
 * Real on-device hand tracking with MediaPipe Hand Landmarker (21 landmarks,
 * bundled model). Runs in VIDEO mode on the CameraX analysis thread.
 */
class HandTracker(context: Context) {

    private var landmarker: HandLandmarker? = null
    @Volatile var ready = false
        private set
    @Volatile var initError: String? = null
        private set

    init {
        // CPU delegate only. GPU-first init crashed the whole app on some
        // phones (native Error, not Exception, escaping the init thread).
        // Catch Throwable so a tracking failure can never close the app.
        try {
            landmarker = create(context, Delegate.CPU)
            ready = true
        } catch (t: Throwable) {
            initError = t.message ?: t.javaClass.simpleName
            landmarker = null
            ready = false
        }
    }

    private fun create(context: Context, delegate: Delegate): HandLandmarker {
        val base = BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .setDelegate(delegate)
            .build()
        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.55f)
            .setMinHandPresenceConfidence(0.55f)
            .setMinTrackingConfidence(0.55f)
            .build()
        return HandLandmarker.createFromOptions(context, options)
    }

    /**
     * Analyze one camera frame. Returns null when no hand is visible.
     * [mirror] flips x for the front camera so the fingertip matches the preview.
     */
    fun analyze(image: ImageProxy, mirror: Boolean): HandFrame? {
        val lm = landmarker ?: return null
        val bitmap = imageToUprightBitmap(image, mirror) ?: return null
        val imgW = bitmap.width
        val imgH = bitmap.height
        val timestampMs = System.currentTimeMillis()
        val result = try {
            lm.detectForVideo(BitmapImageBuilder(bitmap).build(), timestampMs)
        } catch (t: Throwable) {
            return null
        } finally {
            bitmap.recycle()
        }
        val hands = result.landmarks()
        if (hands.isEmpty()) return null
        val pts = hands[0]
        if (pts.size < 21) return null
        val wrist = pts[0]
        val thumbTip = pts[4]
        val indexTip = pts[8]
        val middleMcp = pts[9]
        val handSize = hypot(
            (middleMcp.x() - wrist.x()).toDouble(),
            (middleMcp.y() - wrist.y()).toDouble()
        ).toFloat().coerceAtLeast(0.02f)
        val pinch = hypot(
            (indexTip.x() - thumbTip.x()).toDouble(),
            (indexTip.y() - thumbTip.y()).toDouble()
        ).toFloat() / handSize
        return HandFrame(
            tipX = indexTip.x(),
            tipY = indexTip.y(),
            pinchRatio = pinch,
            handSize = handSize,
            timestampMs = timestampMs,
            imageWidth = imgW,
            imageHeight = imgH
        )
    }

    private fun imageToUprightBitmap(image: ImageProxy, mirror: Boolean): Bitmap? {
        val raw = try {
            image.toBitmap()
        } catch (t: Throwable) {
            return null
        }
        val rotation = image.imageInfo.rotationDegrees
        if (rotation == 0 && !mirror) return raw
        val matrix = Matrix().apply {
            if (rotation != 0) postRotate(rotation.toFloat())
            if (mirror) postScale(-1f, 1f)
        }
        val out = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (out !== raw) raw.recycle()
        return out
    }

    fun close() {
        try {
            landmarker?.close()
        } catch (_: Throwable) {
        }
        landmarker = null
    }
}
