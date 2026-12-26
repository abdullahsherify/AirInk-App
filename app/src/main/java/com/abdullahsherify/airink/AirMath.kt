package com.abdullahsherify.airink

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

/** Small 3D vector used for world-anchored stroke points. */
data class Vec3(var x: Float, var y: Float, var z: Float) {
    fun normalized(): Vec3 {
        val l = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
        return Vec3(x / l, y / l, z / l)
    }
}

/** Quaternion (x, y, z, w) as reported by Android's rotation-vector sensor. */
data class Quat(var x: Float, var y: Float, var z: Float, var w: Float) {
    fun conjugate() = Quat(-x, -y, -z, w)

    fun rotate(v: Vec3): Vec3 {
        // v' = q * v * q^-1, expanded.
        val ux = x; val uy = y; val uz = z
        val dot = ux * v.x + uy * v.y + uz * v.z
        val crossX = uy * v.z - uz * v.y
        val crossY = uz * v.x - ux * v.z
        val crossZ = ux * v.y - uy * v.x
        val s = w
        return Vec3(
            v.x * (s * s - (ux * ux + uy * uy + uz * uz)) + 2f * (dot * ux + s * crossX),
            v.y * (s * s - (ux * ux + uy * uy + uz * uz)) + 2f * (dot * uy + s * crossY),
            v.z * (s * s - (ux * ux + uy * uy + uz * uz)) + 2f * (dot * uz + s * crossZ)
        )
    }

    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)
    }
}

/**
 * Camera projection helpers. A screen point becomes a direction ray in camera
 * space (camera looks down -Z, +X right, +Y up). Rotating that ray by the
 * device orientation quaternion anchors it in the room; rotating back with the
 * current orientation re-projects it, so strokes stay put while the phone
 * pans / tilts / rolls. This is orientation anchoring, not full SLAM:
 * walking sideways will not parallax like ARCore would.
 */
object AirProjection {
    // Approximate phone camera field of view (portrait).
    private const val FOV_X_DEG = 58.0
    private const val FOV_Y_DEG = 78.0

    fun screenToCameraDir(nx: Float, ny: Float): Vec3 {
        val tanX = tan(FOV_X_DEG * PI / 360.0).toFloat()
        val tanY = tan(FOV_Y_DEG * PI / 360.0).toFloat()
        return Vec3((nx - 0.5f) * 2f * tanX, -(ny - 0.5f) * 2f * tanY, -1f).normalized()
    }

    /** Returns normalized screen coords, or null when the point is behind the camera. */
    fun cameraDirToScreen(dir: Vec3): Pair<Float, Float>? {
        if (dir.z >= -0.05f) return null
        val tanX = tan(FOV_X_DEG * PI / 360.0).toFloat()
        val tanY = tan(FOV_Y_DEG * PI / 360.0).toFloat()
        val nx = 0.5f + (dir.x / -dir.z) / (2f * tanX)
        val ny = 0.5f - (dir.y / -dir.z) / (2f * tanY)
        if (nx < -0.35f || nx > 1.35f || ny < -0.35f || ny > 1.35f) return null
        return nx to ny
    }
}

/**
 * One Euro filter: heavy smoothing at rest (no jitter), light smoothing when
 * the finger moves fast (no lag). This is what makes the line feel silky.
 */
class OneEuroFilter(
    private val minCutoff: Float = 1.4f,
    private val beta: Float = 0.9f,
    private val dCutoff: Float = 1.0f
) {
    private var xPrev: Float? = null
    private var dxPrev = 0f
    private var tPrev = 0L

    fun reset() {
        xPrev = null
        dxPrev = 0f
        tPrev = 0L
    }

    fun filter(x: Float, timestampMs: Long): Float {
        val prev = xPrev
        if (prev == null || tPrev == 0L) {
            xPrev = x
            tPrev = timestampMs
            return x
        }
        val dt = ((timestampMs - tPrev).coerceAtLeast(1L)) / 1000f
        tPrev = timestampMs
        val dx = (x - prev) / dt
        val dxHat = lowPass(dx, dxPrev, alpha(dCutoff, dt))
        dxPrev = dxHat
        val cutoff = minCutoff + beta * abs(dxHat)
        val xHat = lowPass(x, prev, alpha(cutoff, dt))
        xPrev = xHat
        return xHat
    }

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }

    private fun lowPass(x: Float, prev: Float, a: Float) = a * x + (1f - a) * prev
}
