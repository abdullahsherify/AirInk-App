package com.abdullahsherify.airink

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathEffect
import android.graphics.DashPathEffect
import android.graphics.Shader
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class BrushMaterial(val labelAr: String) {
    NEON("نيون"),
    FIRE("نار"),
    INK("حبر"),
    GOLD("ذهب"),
    CHALK("طباشير")
}

class StrokePoint(val worldDir: Vec3, val widthScale: Float, val timeMs: Long)

class Stroke(
    val material: BrushMaterial,
    val color: Int,
    val baseWidthPx: Float
) {
    val points = mutableListOf<StrokePoint>()
}

/**
 * Overlay that renders world-anchored strokes over the camera preview.
 * Points are stored as direction rays rotated into world space at capture
 * time and re-projected every frame with the current device orientation,
 * so drawings hang in the room while the phone moves around them.
 */
class DrawingView(context: Context) : View(context) {

    // Mutated on the CameraX analyzer thread, read on UI/save threads:
    // every access goes through this lock and drawing uses snapshots.
    // Unsynchronized iteration here was the drawing crash
    // (ConcurrentModificationException in onDraw while points were added).
    private val lock = Any()
    val strokes = mutableListOf<Stroke>()
    var currentStroke: Stroke? = null

    /** Current device orientation, updated by the activity's sensor listener. */
    @Volatile var orientation: Quat = Quat.IDENTITY

    /** Fingertip cursor in normalized view coords, null when no hand is seen. */
    @Volatile var cursorNx: Float? = null
    @Volatile var cursorNy: Float? = null
    @Volatile var cursorPinching: Boolean = false
    @Volatile var cursorColor: Int = UiTheme.goldLight

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // shadowLayer glow needs software layer
        isClickable = false
        isFocusable = false
    }

    fun beginStroke(material: BrushMaterial, color: Int, widthPx: Float) {
        synchronized(lock) {
            val s = Stroke(material, color, widthPx)
            strokes.add(s)
            if (strokes.size > MAX_STROKES) strokes.removeAt(0)
            currentStroke = s
        }
    }

    fun addPoint(nx: Float, ny: Float, widthScale: Float) {
        synchronized(lock) {
        val s = currentStroke ?: return
        val camDir = AirProjection.screenToCameraDir(nx, ny)
        val worldDir = orientation.rotate(camDir)
        val last = s.points.lastOrNull()
        if (last != null) {
            val d = hypot(
                last.worldDir.x - worldDir.x,
                last.worldDir.y - worldDir.y
            )
            if (d < 0.0016f) return // drop near-duplicate samples
        }
        if (s.points.size >= MAX_POINTS) {
            // Decimate in place so a long stroke never grows unbounded.
            var i = 1
            while (i < s.points.size - 1) { s.points.removeAt(i); i++ }
        }
        s.points.add(StrokePoint(worldDir, widthScale, System.currentTimeMillis()))
        }
        postInvalidateOnAnimation()
    }

    fun endStroke() {
        synchronized(lock) {
            val s = currentStroke
            if (s != null && s.points.size < 2) strokes.remove(s)
            currentStroke = null
        }
        postInvalidateOnAnimation()
    }

    fun undo(): Boolean {
        synchronized(lock) {
            if (strokes.isEmpty()) return false
            strokes.removeAt(strokes.lastIndex)
        }
        postInvalidateOnAnimation()
        return true
    }

    fun clearAll() {
        synchronized(lock) {
            strokes.clear()
            currentStroke = null
        }
        postInvalidateOnAnimation()
    }

    /** Immutable copy for drawing: stroke metadata + copied point list. */
    private fun snapshot(): List<Stroke> = synchronized(lock) {
        strokes.map { s ->
            Stroke(s.material, s.color, s.baseWidthPx).also {
                it.points.addAll(s.points)
            }
        }
    }

    /** Eraser: remove the stroke nearest to a normalized screen point. */
    fun eraseNear(nx: Float, ny: Float): Boolean {
        var best: Stroke? = null
        var bestDist = 0.07f
        for (s in snapshot()) {
            for (p in project(s)) {
                val d = hypot(p.first - nx, p.second - ny)
                if (d < bestDist) {
                    bestDist = d
                    best = s
                }
            }
        }
        if (best != null) {
            // Snapshot strokes are copies; remove the live stroke matching it
            // by identity of its first point time + material + size.
            synchronized(lock) {
                val idx = strokes.indexOfFirst {
                    it.material == best.material &&
                        it.points.size == best.points.size &&
                        it.points.firstOrNull()?.timeMs == best.points.firstOrNull()?.timeMs
                }
                if (idx >= 0) strokes.removeAt(idx)
            }
            postInvalidateOnAnimation()
            return true
        }
        return false
    }

    private fun project(s: Stroke): List<Pair<Float, Float>> {
        val inv = orientation.conjugate()
        return s.points.mapNotNull { p ->
            AirProjection.cameraDirToScreen(inv.rotate(p.worldDir))
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        try {
            val now = System.currentTimeMillis()
            val snap = snapshot()
            for (s in snap) drawStroke(canvas, s, width.toFloat(), height.toFloat(), now)
            drawCursor(canvas)
            if (snap.any { it.material == BrushMaterial.FIRE }) postInvalidateDelayed(80)
        } catch (_: Throwable) {
            // Drawing must never take the app down.
        }
    }

    /** Draw all strokes onto an external canvas (photo composite). */
    fun drawStrokesTo(canvas: Canvas, w: Float, h: Float) {
        val now = System.currentTimeMillis()
        for (s in snapshot()) {
            try { drawStroke(canvas, s, w, h, now) } catch (_: Throwable) { }
        }
    }

    private fun drawCursor(canvas: Canvas) {
        val nx = cursorNx ?: return
        val ny = cursorNy ?: return
        val x = nx * width
        val y = ny * height
        val r = if (cursorPinching) 13f else 20f
        fillPaint.color = cursorColor
        fillPaint.alpha = if (cursorPinching) 230 else 120
        fillPaint.setShadowLayer(26f, 0f, 0f, cursorColor)
        canvas.drawCircle(x, y, r * 0.42f, fillPaint)
        paint.color = Color.WHITE
        paint.alpha = if (cursorPinching) 255 else 170
        paint.strokeWidth = 3f
        paint.setShadowLayer(18f, 0f, 0f, cursorColor)
        paint.pathEffect = null
        paint.shader = null
        canvas.drawCircle(x, y, r, paint)
        paint.clearShadowLayer()
        fillPaint.clearShadowLayer()
        fillPaint.alpha = 255
    }

    private fun drawStroke(canvas: Canvas, s: Stroke, w: Float, h: Float, now: Long) {
        if (s.points.size < 2) return
        val inv = orientation.conjugate()
        // Cap rendered segments: software-layer shadow blur per segment is
        // the frame cost, so long strokes render decimated, never unbounded.
        val step = max(1, s.points.size / MAX_RENDER_POINTS)
        val pts = ArrayList<FloatArray>(min(s.points.size, MAX_RENDER_POINTS + 2))
        var pi = 0
        for (p in s.points) {
            if (pi % step != 0 && pi != s.points.lastIndex) { pi++; continue }
            pi++
            val screen = AirProjection.cameraDirToScreen(inv.rotate(p.worldDir)) ?: continue
            pts.add(floatArrayOf(screen.first * w, screen.second * h, p.widthScale))
        }
        if (pts.size < 2) return

        // Soft contact shadow so the stroke sits in the scene, not on the glass.
        paint.shader = null
        paint.pathEffect = null
        paint.color = Color.BLACK
        paint.alpha = 90
        paint.setShadowLayer(min(40f, s.baseWidthPx * 0.9f), 0f, s.baseWidthPx * 0.45f, Color.argb(140, 0, 0, 0))
        strokePath(canvas, pts, s.baseWidthPx * 1.02f, taper = true)
        paint.clearShadowLayer()

        when (s.material) {
            BrushMaterial.NEON -> {
                paint.color = s.color
                paint.setShadowLayer(min(48f, s.baseWidthPx * 2.2f), 0f, 0f, s.color)
                paint.alpha = 70
                strokePath(canvas, pts, s.baseWidthPx * 2.6f, taper = true)
                paint.alpha = 150
                strokePath(canvas, pts, s.baseWidthPx * 1.5f, taper = true)
                paint.alpha = 255
                strokePath(canvas, pts, s.baseWidthPx, taper = true)
                paint.clearShadowLayer()
                paint.color = Color.WHITE
                paint.alpha = 235
                strokePath(canvas, pts, s.baseWidthPx * 0.38f, taper = true)
            }
            BrushMaterial.FIRE -> {
                val flicker = 0.85f + 0.15f * sin(now / 90.0).toFloat()
                paint.setShadowLayer(min(48f, s.baseWidthPx * 2.4f), 0f, -s.baseWidthPx * 0.3f, Color.rgb(255, 90, 0))
                paint.color = Color.rgb(200, 30, 0)
                paint.alpha = (150 * flicker).toInt()
                strokePath(canvas, pts, s.baseWidthPx * 2.2f, taper = true)
                paint.color = Color.rgb(255, 110, 0)
                paint.alpha = (220 * flicker).toInt()
                strokePath(canvas, pts, s.baseWidthPx * 1.45f, taper = true)
                paint.color = Color.rgb(255, 190, 40)
                paint.alpha = 255
                strokePath(canvas, pts, s.baseWidthPx * 0.85f, taper = true)
                paint.clearShadowLayer()
                paint.color = Color.rgb(255, 245, 200)
                strokePath(canvas, pts, s.baseWidthPx * 0.34f, taper = true)
                drawSparks(canvas, pts, s, now)
            }
            BrushMaterial.INK -> {
                paint.color = s.color
                paint.alpha = 245
                strokePath(canvas, pts, s.baseWidthPx, taper = true)
                paint.alpha = 70
                strokePath(canvas, pts, s.baseWidthPx * 1.18f, taper = true)
            }
            BrushMaterial.GOLD -> {
                var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
                var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
                for (p in pts) {
                    minX = min(minX, p[0]); maxX = max(maxX, p[0])
                    minY = min(minY, p[1]); maxY = max(maxY, p[1])
                }
                paint.shader = LinearGradient(
                    minX, minY, maxX, maxY,
                    intArrayOf(
                        Color.rgb(146, 96, 16), Color.rgb(255, 215, 106),
                        Color.rgb(255, 246, 196), Color.rgb(212, 160, 32),
                        Color.rgb(146, 96, 16)
                    ),
                    null, Shader.TileMode.CLAMP
                )
                paint.setShadowLayer(min(40f, s.baseWidthPx * 1.1f), 0f, 0f, Color.argb(160, 255, 190, 60))
                paint.alpha = 255
                strokePath(canvas, pts, s.baseWidthPx, taper = true)
                paint.clearShadowLayer()
                paint.shader = null
                paint.color = Color.WHITE
                paint.alpha = 150
                strokePath(canvas, pts, s.baseWidthPx * 0.3f, taper = true)
            }
            BrushMaterial.CHALK -> {
                paint.color = s.color
                paint.pathEffect = DashPathEffect(floatArrayOf(2f, 5f), 0f)
                paint.alpha = 200
                strokePath(canvas, pts, s.baseWidthPx * 1.25f, taper = true)
                paint.alpha = 130
                strokePath(canvas, pts, s.baseWidthPx * 0.8f, taper = true)
                paint.pathEffect = null
            }
        }
        paint.alpha = 255
        paint.shader = null
        paint.pathEffect = null
    }

    private fun drawSparks(canvas: Canvas, pts: List<FloatArray>, s: Stroke, now: Long) {
        fillPaint.color = Color.rgb(255, 200, 80)
        var seed = s.points.firstOrNull()?.timeMs ?: 0L
        for (i in pts.indices step 3) {
            seed = seed * 1103515245L + 12345L
            val r1 = ((seed shr 16) and 0xFF) / 255f - 0.5f
            val rise = ((now / 14 + i * 37) % 46).toFloat()
            val alpha = (200 - rise * 4).toInt().coerceIn(0, 200)
            fillPaint.alpha = alpha
            canvas.drawCircle(
                pts[i][0] + r1 * s.baseWidthPx * 2.2f,
                pts[i][1] - rise,
                max(1.6f, s.baseWidthPx * 0.11f * (1f - rise / 60f)),
                fillPaint
            )
        }
        fillPaint.alpha = 255
    }

    /**
     * Segment-by-segment stroke with tapered ends and per-point width scale
     * (hand distance), smoothed through midpoints for a silky line.
     */
    private fun strokePath(canvas: Canvas, pts: List<FloatArray>, baseWidth: Float, taper: Boolean) {
        val n = pts.size
        for (i in 0 until n - 1) {
            val t0 = if (taper) taperFactor(i, n) else 1f
            val t1 = if (taper) taperFactor(i + 1, n) else 1f
            val wSeg = baseWidth * ((pts[i][2] + pts[i + 1][2]) / 2f) * ((t0 + t1) / 2f)
            paint.strokeWidth = max(0.8f, wSeg)
            path.reset()
            val mx0 = if (i == 0) pts[0][0] else (pts[i - 1][0] + pts[i][0]) / 2f
            val my0 = if (i == 0) pts[0][1] else (pts[i - 1][1] + pts[i][1]) / 2f
            val mx1 = if (i == n - 2) pts[n - 1][0] else (pts[i][0] + pts[i + 1][0]) / 2f
            val my1 = if (i == n - 2) pts[n - 1][1] else (pts[i][1] + pts[i + 1][1]) / 2f
            path.moveTo(mx0, my0)
            path.quadTo(pts[i][0], pts[i][1], mx1, my1)
            canvas.drawPath(path, paint)
        }
    }

    private fun taperFactor(index: Int, count: Int): Float {
        val edge = 7f
        val d = min(index, count - 1 - index).toFloat()
        val f = (d / edge).coerceIn(0f, 1f)
        return 0.18f + 0.82f * (f * f * (3f - 2f * f))
    }

    companion object {
        private const val MAX_STROKES = 60
        private const val MAX_POINTS = 4000
        private const val MAX_RENDER_POINTS = 700
        fun colorWithAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

        fun isNear(a: Float, b: Float) = abs(a - b) < 0.001f
    }
}
