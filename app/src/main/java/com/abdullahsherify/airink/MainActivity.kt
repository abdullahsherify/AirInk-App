package com.abdullahsherify.airink

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

class MainActivity : ComponentActivity(), SensorEventListener {

    private lateinit var previewView: PreviewView
    private lateinit var drawingView: DrawingView
    private lateinit var statusPill: TextView
    private lateinit var flashButton: Button
    private lateinit var screenFlashOverlay: View

    private var camera: Camera? = null
    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var flashOn = false

    private var handTracker: HandTracker? = null
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val filterX = OneEuroFilter()
    private val filterY = OneEuroFilter()

    private var material = BrushMaterial.GOLD
    private var brushColor = UiTheme.goldLight
    private var brushWidthDp = 14f
    private var eraserMode = false

    @Volatile private var previewAspect = 9f / 16f
    @Volatile private var usePreviewAspect = true
    @Volatile private var lastInvalidateMs = 0L
    @Volatile private var pinching = false
    @Volatile private var lastHandMs = 0L
    private var statusState = ""

    private val materialButtons = mutableListOf<Pair<BrushMaterial, Button>>()
    private val colorButtons = mutableListOf<Pair<Int, View>>()
    private var eraserButton: Button? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else {
                setStatus("محتاج إذن الكاميرا عشان أرسم معاك في الهوا")
                toast("اسمح بالكاميرا من الإعدادات عشان AirInk يشتغل")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        showLastCrashIfAny()
        registerOrientationSensor()
        Thread {
            try {
                val tracker = HandTracker(applicationContext)
                handTracker = tracker
                if (!tracker.ready) {
                    setStatus("تتبع الإيد مش جاهز: ${tracker.initError ?: "سبب غير معروف"}")
                }
            } catch (e: Throwable) {
                handTracker = null
                setStatus("تتبع الإيد مش جاهز: ${e.javaClass.simpleName}: ${e.message ?: ""}")
            }
        }.start()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
        // Quiet update check on entry; manual button reports either way.
        try { Updater.check(this, silentIfCurrent = true) } catch (_: Throwable) { }
    }

    override fun onDestroy() {
        try {
            val sm = getSystemService(SENSOR_SERVICE) as SensorManager
            sm.unregisterListener(this)
        } catch (_: Throwable) { }
        // Stop analyzer before closing the native landmarker under it.
        try { analysisExecutor.shutdown() } catch (_: Throwable) { }
        try { handTracker?.close() } catch (_: Throwable) { }
        super.onDestroy()
    }

    // ------------------------------------------------------------------ UI

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float) = v * resources.displayMetrics.density

    private fun pillBackground(color: Int, radiusDp: Int = UiTheme.radiusPill) =
        UiTheme.rounded(color, radiusDp, resources.displayMetrics.density, UiTheme.border)

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        root.addView(
            previewView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        drawingView = DrawingView(this)
        root.addView(
            drawingView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Front-camera screen flash: bright frame + full window brightness.
        screenFlashOverlay = View(this).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(26), Color.argb(235, 255, 252, 240))
                cornerRadius = dp(36).toFloat()
            }
        }
        root.addView(
            screenFlashOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Top bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(14), dp(12), dp(14), dp(8))
        }
        val title = TextView(this).apply {
            text = "رسم الهوا"
            textSize = 21f
            setTextColor(UiTheme.cream)
            typeface = UiTheme.arabicBold(this@MainActivity)
            setShadowLayer(10f, 0f, 2f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(title)
        topBar.addView(topIconButton("فلاش مطفي") { toggleFlash() }.also { flashButton = it })
        topBar.addView(topIconButton("الكاميرا") { switchCamera() })
        topBar.addView(topIconButton("تحديث") { try { Updater.check(this, silentIfCurrent = false) } catch (_: Throwable) { toast("مش قادر أتحقق من التحديثات دلوقتي") } })
        root.addView(
            topBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )

        statusPill = TextView(this).apply {
            text = "ارفع إيدك قدام الكاميرا وقرّب صباعك من الإبهام عشان ترسم"
            textSize = 15f
            setTextColor(UiTheme.cream)
            typeface = UiTheme.arabicMedium(this@MainActivity)
            gravity = Gravity.CENTER
            background = pillBackground(UiTheme.surfaceTranslucent)
            setPadding(dp(18), dp(11), dp(18), dp(11))
        }
        root.addView(
            statusPill,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { topMargin = dp(76); leftMargin = dp(18); rightMargin = dp(18) }
        )

        root.addView(
            buildBottomPanel(),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )

        setContentView(root)
        refreshFlashButton()
        refreshMaterialSelection()
        refreshColorSelection()
    }

    private fun topIconButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 14f
            setTextColor(UiTheme.cream)
            typeface = UiTheme.arabicMedium(this@MainActivity)
            isAllCaps = false
            stateListAnimator = null
            background = pillBackground(UiTheme.surfaceTranslucent)
            minHeight = dp(48)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            minWidth = 0
            minimumWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener { onClick() }
        }
    }

    private fun buildBottomPanel(): View {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = GradientDrawable().apply {
                setColor(UiTheme.surfaceTranslucent)
                cornerRadii = floatArrayOf(
                    dp(UiTheme.radiusLg).toFloat(), dp(UiTheme.radiusLg).toFloat(),
                    dp(UiTheme.radiusLg).toFloat(), dp(UiTheme.radiusLg).toFloat(),
                    0f, 0f, 0f, 0f
                )
                setStroke(dp(1), UiTheme.border)
            }
            setPadding(dp(16), dp(14), dp(16), dp(18))
        }

        // Materials row
        val materialsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        for (m in BrushMaterial.values()) {
            val b = chipButton(m.labelAr) {
                material = m
                eraserMode = false
                refreshMaterialSelection()
                refreshEraser()
            }
            materialButtons.add(m to b)
            materialsRow.addView(b)
        }
        panel.addView(sectionLabel("الخامة"))
        panel.addView(scrollRow(materialsRow))

        // Colors + size row
        val colorsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val palette = listOf(
            UiTheme.goldLight, UiTheme.gold, UiTheme.cream, UiTheme.rose,
            Color.rgb(198, 110, 74), Color.rgb(154, 168, 124),
            Color.rgb(222, 196, 154), Color.rgb(46, 40, 32)
        )
        for (c in palette) {
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                    marginEnd = dp(9)
                }
                setOnClickListener {
                    brushColor = c
                    drawingView.cursorColor = c
                    eraserMode = false
                    refreshColorSelection()
                    refreshEraser()
                }
            }
            colorButtons.add(c to dot)
            colorsRow.addView(dot)
        }
        val sizeLabel = TextView(this).apply {
            text = "السمك"
            textSize = 14f
            setTextColor(UiTheme.muted)
            typeface = UiTheme.arabicMedium(this@MainActivity)
        }
        colorsRow.addView(sizeLabel)
        val seek = SeekBar(this).apply {
            max = 30
            progress = 12
            progressTintList = android.content.res.ColorStateList.valueOf(UiTheme.gold)
            thumbTintList = android.content.res.ColorStateList.valueOf(UiTheme.goldLight)
            layoutParams = LinearLayout.LayoutParams(dp(110), LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    brushWidthDp = 5f + p * 0.9f
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        colorsRow.addView(seek)
        panel.addView(sectionLabel("اللون وسمك الخط"))
        panel.addView(scrollRow(colorsRow))

        // Actions row
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(10), 0, 0)
        }
        actionsRow.addView(chipButton("تراجع") {
            if (!drawingView.undo()) toast("مفيش رسمة أتراجع عنها")
        })
        eraserButton = chipButton("ممحاة") {
            eraserMode = !eraserMode
            refreshEraser()
            setStatus(if (eraserMode) "الممحاة شغالة قرّب صباعك من الرسمة وامسحها" else "رجعنا للرسم")
        }
        actionsRow.addView(eraserButton)
        actionsRow.addView(chipButton("مسح الكل") {
            drawingView.clearAll()
            toast("اتمسح كل الرسم")
        })
        actionsRow.addView(chipButton("حفظ صورة") { savePhoto(share = false) })
        actionsRow.addView(chipButton("مشاركة") { savePhoto(share = true) })
        panel.addView(scrollRow(actionsRow))

        return panel
    }

    private fun sectionLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(UiTheme.muted)
        typeface = UiTheme.arabicMedium(this@MainActivity)
        setPadding(dp(4), dp(8), dp(4), dp(8))
    }

    private fun scrollRow(row: LinearLayout): HorizontalScrollView {
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(row)
        }
    }

    private fun chipButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 15f
            setTextColor(UiTheme.cream)
            typeface = UiTheme.arabicMedium(this@MainActivity)
            isAllCaps = false
            stateListAnimator = null
            background = pillBackground(UiTheme.surfaceRaised)
            minHeight = dp(48)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            minWidth = 0
            minimumWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener { onClick() }
        }
    }

    private fun refreshMaterialSelection() {
        for ((m, b) in materialButtons) {
            val selected = m == material && !eraserMode
            b.background = pillBackground(
                if (selected) UiTheme.gold else UiTheme.surfaceRaised
            )
            b.setTextColor(if (selected) UiTheme.onGold else UiTheme.cream)
            b.typeface = if (selected) UiTheme.arabicBold(this)
                else UiTheme.arabicMedium(this)
        }
    }

    private fun refreshColorSelection() {
        for ((c, dot) in colorButtons) {
            val selected = c == brushColor
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(c)
                setStroke(
                    if (selected) dp(3) else dp(1),
                    if (selected) UiTheme.goldLight else UiTheme.border
                )
            }
        }
    }

    private fun refreshEraser() {
        eraserButton?.background = pillBackground(
            if (eraserMode) UiTheme.rose else UiTheme.surfaceRaised
        )
        eraserButton?.setTextColor(if (eraserMode) UiTheme.onGold else UiTheme.cream)
        refreshMaterialSelection()
    }

    private fun setStatus(text: String) {
        if (statusState == text) return
        statusState = text
        runOnUiThread { statusPill.text = text }
    }

    private fun showLastCrashIfAny() {
        try {
            val dir = getExternalFilesDir(null) ?: filesDir
            val f = File(dir, "airink-crash.log")
            if (f.exists()) {
                val head = f.readLines().drop(1).firstOrNull { it.isNotBlank() } ?: ""
                f.renameTo(File(dir, "airink-crash-last.log"))
                setStatus("آخر قفلة: ${head.take(180)}")
            }
        } catch (_: Throwable) {
        }
    }

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()


    // -------------------------------------------------------------- Camera

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = try {
                    future.get()
                } catch (_: Throwable) {
                    setStatus("الكاميرا مش راضية تفتح على الجهاز ده")
                    return@addListener
                }
                // 16:9 preview+analysis keeps fingertip mapping exact, but
                // some phones reject that combination: fall back to the
                // default configuration that opened fine before.
                if (!bindCamera(provider, use169 = true)) {
                    if (!bindCamera(provider, use169 = false)) {
                        setStatus("الكاميرا مش راضية تفتح على الجهاز ده")
                    }
                }
            } catch (_: Throwable) {
                try { setStatus("الكاميرا مش راضية تفتح على الجهاز ده") } catch (_: Throwable) { }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera(provider: ProcessCameraProvider, use169: Boolean): Boolean {
        return try {
            val previewBuilder = Preview.Builder()
            val analysisBuilder = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            if (use169) {
                val selector169 = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(
                        AspectRatioStrategy(
                            AspectRatio.RATIO_16_9,
                            AspectRatioStrategy.FALLBACK_RULE_AUTO
                        )
                    )
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(640, 360),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
                previewBuilder.setResolutionSelector(selector169)
                analysisBuilder.setResolutionSelector(selector169)
            } else {
                analysisBuilder.setTargetResolution(Size(640, 480))
            }
            val preview = previewBuilder.build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val analysis = analysisBuilder.build()
            analysis.setAnalyzer(analysisExecutor) { image ->
                try {
                    val tracker = handTracker
                    if (tracker != null && tracker.ready) {
                        val mirror = lensFacing == CameraSelector.LENS_FACING_FRONT
                        val frame = tracker.analyze(image, mirror)
                        if (frame != null) onHandFrame(frame) else onHandLost()
                    }
                } catch (_: Throwable) {
                } finally {
                    image.close()
                }
            }
            val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
            provider.unbindAll()
            camera = provider.bindToLifecycle(this, selector, preview, analysis)
            usePreviewAspect = use169
            try {
                val ri = preview.resolutionInfo
                if (ri != null) {
                    val r = ri.resolution
                    previewAspect = if (ri.rotationDegrees % 180 == 0)
                        r.width.toFloat() / r.height.toFloat()
                    else r.height.toFloat() / r.width.toFloat()
                }
            } catch (_: Throwable) { }
            try { applyFlash() } catch (_: Throwable) { }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun switchCamera() {
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK)
            CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        filterX.reset(); filterY.reset()
        endPinch()
        drawingView.cursorNx = null
        startCamera()
        refreshFlashButton()
        setStatus(
            if (lensFacing == CameraSelector.LENS_FACING_FRONT)
                "الكاميرا الأمامية ارسم حوالين نفسك"
            else "الكاميرا الخلفية ارسم في الأوضة قدامك"
        )
    }

    // --------------------------------------------------------------- Flash

    private fun toggleFlash() {
        flashOn = !flashOn
        applyFlash()
        refreshFlashButton()
    }

    private fun applyFlash() {
        val front = lensFacing == CameraSelector.LENS_FACING_FRONT
        if (front) {
            // No torch on the front camera: honest screen-flash instead.
            screenFlashOverlay.visibility = if (flashOn) View.VISIBLE else View.GONE
            val lp = window.attributes
            lp.screenBrightness = if (flashOn) 1.0f
            else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
            try { camera?.cameraControl?.enableTorch(false) } catch (_: Throwable) { }
        } else {
            screenFlashOverlay.visibility = View.GONE
            val lp = window.attributes
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
            val cam = camera
            if (cam != null && cam.cameraInfo.hasFlashUnit()) {
                try { cam.cameraControl.enableTorch(flashOn) } catch (_: Throwable) { }
            } else if (flashOn && cam != null) {
                toast("الجهاز ده مفيهوش فلاش خلفي")
                flashOn = false
                refreshFlashButton()
            }
        }
    }

    private fun refreshFlashButton() {
        if (!::flashButton.isInitialized) return
        val front = lensFacing == CameraSelector.LENS_FACING_FRONT
        flashButton.text = when {
            front && flashOn -> "إضاءة شغالة"
            front -> "إضاءة مطفية"
            flashOn -> "فلاش شغال"
            else -> "فلاش مطفي"
        }
        flashButton.background = pillBackground(
            if (flashOn) UiTheme.gold else UiTheme.surfaceTranslucent
        )
        flashButton.setTextColor(if (flashOn) UiTheme.onGold else UiTheme.cream)
    }

    // -------------------------------------------------------------- Sensor

    private fun registerOrientationSensor() {
      try {
        val sm = getSystemService(SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        if (sensor != null) {
            sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
      } catch (_: Throwable) { }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        try {
            if (event == null || event.values.size < 3) return
            val q = FloatArray(4)
            SensorManager.getQuaternionFromVector(q, event.values)
            drawingView.orientation = Quat(q[1], q[2], q[3], q[0])
            // Throttle full software-layer redraws to ~30fps.
            val now = System.currentTimeMillis()
            if (now - lastInvalidateMs >= 33) {
                lastInvalidateMs = now
                drawingView.postInvalidateOnAnimation()
            }
        } catch (_: Throwable) {
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // --------------------------------------------------------- Hand input

    private fun onHandFrame(frame: HandFrame) {
        lastHandMs = frame.timestampMs
        // Map analysis-image coords into the FILL_CENTER preview crop.
        val viewW = drawingView.width.toFloat().coerceAtLeast(1f)
        val viewH = drawingView.height.toFloat().coerceAtLeast(1f)
        // Landmarks are in the upright analysis frame (rotation applied in
        // HandTracker, front camera mirrored there to match the mirrored
        // preview). PreviewView FILL_CENTER scales the preview stream to
        // fill the view and center-crops the overflow, so map through the
        // PREVIEW aspect, not the analysis aspect.
        val imgAspect = if (usePreviewAspect) previewAspect else frame.imageWidth.toFloat() / frame.imageHeight.toFloat()
        val viewAspect = viewW / viewH
        var nx = frame.tipX
        var ny = frame.tipY
        if (imgAspect > viewAspect) {
            val visible = viewAspect / imgAspect
            nx = 0.5f + (nx - 0.5f) / visible
        } else {
            val visible = imgAspect / viewAspect
            ny = 0.5f + (ny - 0.5f) / visible
        }
        val sx = filterX.filter(nx.coerceIn(-0.1f, 1.1f), frame.timestampMs)
        val sy = filterY.filter(ny.coerceIn(-0.1f, 1.1f), frame.timestampMs)

        drawingView.cursorNx = sx
        drawingView.cursorNy = sy
        drawingView.cursorColor = brushColor

        // Pinch with hysteresis: start tight, release loose.
        if (!pinching && frame.pinchRatio < 0.38f) {
            pinching = true
            drawingView.cursorPinching = true
            if (!eraserMode) {
                drawingView.beginStroke(material, brushColor, dpF(brushWidthDp))
            }
            setStatus(if (eraserMode) "بيمسح" else "بيرسم في الهوا")
        } else if (pinching && frame.pinchRatio > 0.58f) {
            endPinch()
            setStatus("قرّب صباعك من الإبهام عشان تكمل رسم")
        }

        if (pinching) {
            if (eraserMode) {
                drawingView.eraseNear(sx, sy)
            } else {
                val widthScale = (0.65f + frame.handSize * 2.6f).coerceIn(0.65f, 1.6f)
                drawingView.addPoint(sx, sy, widthScale)
            }
        } else {
            setStatus("شايف إيدك قرّب صباعك من الإبهام وارسم")
        }
        drawingView.postInvalidateOnAnimation()
    }

    private fun onHandLost() {
        if (System.currentTimeMillis() - lastHandMs < 350) return
        if (pinching) endPinch()
        drawingView.cursorNx = null
        drawingView.cursorNy = null
        filterX.reset(); filterY.reset()
        setStatus("ارفع إيدك قدام الكاميرا وقرّب صباعك من الإبهام عشان ترسم")
        drawingView.postInvalidateOnAnimation()
    }

    private fun endPinch() {
        pinching = false
        drawingView.cursorPinching = false
        drawingView.endStroke()
    }

    // --------------------------------------------------------- Save/share

    private fun savePhoto(share: Boolean) {
        val frame = previewView.bitmap
        if (frame == null) {
            toast("استنى الكاميرا تفتح الأول")
            return
        }
        Thread {
            try {
                val composite = Bitmap.createBitmap(
                    frame.width, frame.height, Bitmap.Config.ARGB_8888
                )
                val canvas = Canvas(composite)
                canvas.drawBitmap(frame, 0f, 0f, null)
                drawingView.drawStrokesTo(
                    canvas, frame.width.toFloat(), frame.height.toFloat()
                )
                if (share) {
                    val dir = File(cacheDir, "shared").apply { mkdirs() }
                    val file = File(dir, "airink-${System.currentTimeMillis()}.png")
                    FileOutputStream(file).use {
                        composite.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    val uri = FileProvider.getUriForFile(
                        this, "$packageName.fileprovider", file
                    )
                    runOnUiThread {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(intent, "شارك رسمة الهوا"))
                    }
                } else {
                    val name = "AirInk-${System.currentTimeMillis()}.png"
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            put(
                                MediaStore.Images.Media.RELATIVE_PATH,
                                Environment.DIRECTORY_PICTURES + "/AirInk"
                            )
                            put(MediaStore.Images.Media.IS_PENDING, 1)
                        }
                    }
                    val uri: Uri? = contentResolver.insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
                    )
                    if (uri == null) throw IllegalStateException("insert failed")
                    contentResolver.openOutputStream(uri)?.use {
                        composite.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        contentResolver.update(uri, values, null, null)
                    }
                    runOnUiThread { toast("اتحفظت الصورة في المعرض AirInk") }
                }
            } catch (t: Throwable) {
                runOnUiThread { toast("معرفتش أحفظ الصورة دلوقتي") }
            }
        }.start()
    }
}
