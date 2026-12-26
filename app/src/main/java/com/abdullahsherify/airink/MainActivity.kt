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
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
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

    private var material = BrushMaterial.NEON
    private var brushColor = Color.rgb(34, 211, 238)
    private var brushWidthDp = 14f
    private var eraserMode = false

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
        registerOrientationSensor()
        Thread {
            val tracker = HandTracker(applicationContext)
            handTracker = tracker
            runOnUiThread {
                if (!tracker.ready) {
                    setStatus("تتبع الإيد مش جاهز على الجهاز ده")
                }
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
        Updater.check(this, silentIfCurrent = true)
    }

    override fun onDestroy() {
        super.onDestroy()
        val sm = getSystemService(SENSOR_SERVICE) as SensorManager
        sm.unregisterListener(this)
        analysisExecutor.shutdown()
        handTracker?.close()
    }

    // ------------------------------------------------------------------ UI

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float) = v * resources.displayMetrics.density

    private fun pillBackground(color: Int, radiusDp: Int = 22) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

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
            text = "AirInk رسم الهوا"
            textSize = 19f
            setTextColor(Color.WHITE)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(10f, 0f, 2f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(title)
        topBar.addView(topIconButton("⚡ الفلاش مطفي") { toggleFlash() }.also { flashButton = it })
        topBar.addView(topIconButton("🔄 الكاميرا") { switchCamera() })
        topBar.addView(topIconButton("⬆ تحديث") { Updater.check(this, silentIfCurrent = false) })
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
            textSize = 14.5f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = pillBackground(Color.argb(165, 8, 12, 28))
            setPadding(dp(16), dp(9), dp(16), dp(9))
        }
        root.addView(
            statusPill,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { topMargin = dp(66); leftMargin = dp(18); rightMargin = dp(18) }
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
            textSize = 13.5f
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = pillBackground(Color.argb(165, 8, 12, 28))
            setPadding(dp(13), dp(7), dp(13), dp(7))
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
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(120, 5, 7, 15), Color.argb(225, 5, 7, 15))
            )
            setPadding(dp(14), dp(12), dp(14), dp(16))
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
        panel.addView(scrollRow(materialsRow))

        // Colors + size row
        val colorsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val palette = listOf(
            Color.rgb(34, 211, 238), Color.rgb(167, 139, 250), Color.rgb(244, 114, 182),
            Color.rgb(250, 204, 21), Color.rgb(74, 222, 128), Color.rgb(248, 113, 113),
            Color.WHITE, Color.rgb(30, 41, 59)
        )
        for (c in palette) {
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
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
            text = "سمك الخط"
            textSize = 13f
            setTextColor(Color.rgb(203, 213, 225))
        }
        colorsRow.addView(sizeLabel)
        val seek = SeekBar(this).apply {
            max = 30
            progress = 12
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
        panel.addView(scrollRow(colorsRow))

        // Actions row
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(10), 0, 0)
        }
        actionsRow.addView(chipButton("↩ تراجع") {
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
        actionsRow.addView(chipButton("💾 حفظ صورة") { savePhoto(share = false) })
        actionsRow.addView(chipButton("مشاركة") { savePhoto(share = true) })
        panel.addView(scrollRow(actionsRow))

        return panel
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
            textSize = 14.5f
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = pillBackground(Color.argb(150, 30, 41, 72))
            setPadding(dp(16), dp(8), dp(16), dp(8))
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
                if (selected) Color.rgb(8, 145, 178) else Color.argb(150, 30, 41, 72)
            )
            b.setTextColor(Color.WHITE)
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
                    if (selected) Color.WHITE else Color.argb(140, 255, 255, 255)
                )
            }
        }
    }

    private fun refreshEraser() {
        eraserButton?.background = pillBackground(
            if (eraserMode) Color.rgb(190, 40, 60) else Color.argb(150, 30, 41, 72)
        )
        refreshMaterialSelection()
    }

    private fun setStatus(text: String) {
        if (statusState == text) return
        statusState = text
        runOnUiThread { statusPill.text = text }
    }

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()


    // -------------------------------------------------------------- Camera

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val analysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(640, 480))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analysisExecutor) { image ->
                try {
                    val tracker = handTracker
                    if (tracker != null && tracker.ready) {
                        val mirror = lensFacing == CameraSelector.LENS_FACING_FRONT
                        val frame = tracker.analyze(image, mirror)
                        if (frame != null) onHandFrame(frame) else onHandLost()
                    }
                } catch (_: Exception) {
                } finally {
                    image.close()
                }
            }
            val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, selector, preview, analysis)
                applyFlash()
            } catch (e: Exception) {
                setStatus("الكاميرا مش راضية تفتح على الجهاز ده")
            }
        }, ContextCompat.getMainExecutor(this))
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
            camera?.cameraControl?.enableTorch(false)
        } else {
            screenFlashOverlay.visibility = View.GONE
            val lp = window.attributes
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
            val cam = camera
            if (cam != null && cam.cameraInfo.hasFlashUnit()) {
                cam.cameraControl.enableTorch(flashOn)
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
            front && flashOn -> "💡 إضاءة الشاشة شغالة"
            front -> "💡 إضاءة الشاشة مطفية"
            flashOn -> "⚡ الفلاش شغال"
            else -> "⚡ الفلاش مطفي"
        }
        flashButton.background = pillBackground(
            if (flashOn) Color.rgb(180, 120, 10) else Color.argb(165, 8, 12, 28)
        )
    }

    // -------------------------------------------------------------- Sensor

    private fun registerOrientationSensor() {
        val sm = getSystemService(SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        if (sensor != null) {
            sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
        val q = FloatArray(4)
        SensorManager.getQuaternionFromVector(q, event.values)
        // Android returns (w, x, y, z).
        drawingView.orientation = Quat(q[1], q[2], q[3], q[0])
        drawingView.postInvalidateOnAnimation()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // --------------------------------------------------------- Hand input

    private fun onHandFrame(frame: HandFrame) {
        lastHandMs = frame.timestampMs
        // Map analysis-image coords into the FILL_CENTER preview crop.
        val viewW = drawingView.width.toFloat().coerceAtLeast(1f)
        val viewH = drawingView.height.toFloat().coerceAtLeast(1f)
        val imgAspect = frame.imageWidth.toFloat() / frame.imageHeight.toFloat()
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
            setStatus(if (eraserMode) "بيمسح..." else "بيرسم في الهوا ✍")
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
            } catch (e: Exception) {
                runOnUiThread { toast("معرفتش أحفظ الصورة دلوقتي") }
            }
        }.start()
    }
}
