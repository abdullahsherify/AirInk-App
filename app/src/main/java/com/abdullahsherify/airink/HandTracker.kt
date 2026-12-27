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
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
    private var modelBuffer: ByteBuffer? = null
    private var runningMode: RunningMode = RunningMode.VIDEO
    @Volatile var ready = false
        private set
    @Volatile var initError: String? = null
        private set
    private var lastTimestampMs = 0L

    init {
        // CPU delegate only (GPU-first crashed the app on some phones).
        // Sequential fallbacks that actually differ:
        //  1) modelAssetPath (needs the .task asset stored uncompressed for mmap)
        //  2) modelAssetBuffer: direct ByteBuffer read from assets (works even
        //     if the asset were compressed; buffer kept alive for process life)
        //  3) modelAssetBuffer in IMAGE mode (detect() instead of detectForVideo)
        // Catch Throwable everywhere so tracking failure never closes the app.
        val errors = mutableListOf<String>()
        // Load the JNI lib explicitly first so a native load failure surfaces
        // with its real cause instead of hiding inside Graph's static init.
        // Do not abort the fallbacks if it fails; record it in the chain.
        try {
            System.loadLibrary("mediapipe_tasks_vision_jni")
            log(context, "LOADLIB OK mediapipe_tasks_vision_jni")
        } catch (t: Throwable) {
            val msg = "loadlib: ${causeChain(t)}"
            errors += msg
            log(context, "LOADLIB FAIL $msg")
        }
        val attempts: List<Pair<String, () -> HandLandmarker>> = listOf(
            "path-video" to { create(context, useBuffer = false, RunningMode.VIDEO) },
            "buffer-video" to { create(context, useBuffer = true, RunningMode.VIDEO) },
            "buffer-image" to { create(context, useBuffer = true, RunningMode.IMAGE) }
        )
        for ((name, attempt) in attempts) {
            try {
                landmarker = attempt()
                runningMode = if (name.endsWith("image")) RunningMode.IMAGE else RunningMode.VIDEO
                ready = true
                initError = null
                log(context, "OK $name")
                break
            } catch (t: Throwable) {
                val msg = "$name: ${causeChain(t)}"
                errors += msg
                log(context, "FAIL $msg")
                landmarker = null
                ready = false
            }
        }
        if (!ready) {
            initError = errors.joinToString(" | ").take(700)
            log(context, "ALL FAILED $initError")
        }
    }

    /** Full recursive cause chain: Class: message <- cause Class: message ... */
    private fun causeChain(t: Throwable): String {
        val parts = mutableListOf<String>()
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 6) {
            parts += "${cur.javaClass.simpleName}: ${cur.message ?: ""}".trim()
            cur = cur.cause
            depth++
        }
        return parts.joinToString(" <- ")
    }

    private fun log(context: Context, line: String) {
        try {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            File(dir, "airink-handtracker.log")
                .appendText("${System.currentTimeMillis()} $line\n")
        } catch (_: Throwable) {
        }
    }

    private fun create(context: Context, useBuffer: Boolean, mode: RunningMode): HandLandmarker {
        val baseBuilder = BaseOptions.builder().setDelegate(Delegate.CPU)
        if (useBuffer) {
            val bytes = context.assets.open("hand_landmarker.task").use { it.readBytes() }
            val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            buffer.put(bytes).rewind()
            modelBuffer = buffer
            baseBuilder.setModelAssetBuffer(buffer)
        } else {
            baseBuilder.setModelAssetPath("hand_landmarker.task")
        }
        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseBuilder.build())
            .setRunningMode(mode)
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
        // detectForVideo requires strictly increasing timestamps.
        var timestampMs = System.currentTimeMillis()
        if (timestampMs <= lastTimestampMs) timestampMs = lastTimestampMs + 1
        lastTimestampMs = timestampMs
        val result = try {
            val mpImage = BitmapImageBuilder(bitmap).build()
            if (runningMode == RunningMode.IMAGE) lm.detect(mpImage)
            else lm.detectForVideo(mpImage, timestampMs)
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
        return try {
            val out = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            if (out !== raw) raw.recycle()
            out
        } catch (t: Throwable) {
            try { raw.recycle() } catch (_: Throwable) { }
            null
        }
    }

    fun close() {
        try {
            landmarker?.close()
        } catch (_: Throwable) {
        }
        landmarker = null
    }
}
