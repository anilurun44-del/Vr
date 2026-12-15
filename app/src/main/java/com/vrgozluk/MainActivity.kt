package com.vrgozluk

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var cam: ImageView
    private lateinit var layer: FrameLayout
    private lateinit var dock: LinearLayout
    private lateinit var cursor: View
    private lateinit var sm: SensorManager
    private val cursorBg = GradientDrawable()
    private val executor = Executors.newSingleThreadExecutor()

    // Dünya (sınırsız çevre)
    private var worldReady = false
    private var screenW = 0
    private var screenH = 0
    private var worldW = 0
    private var worldH = 0
    private var ppr = 1000f

    // Jiroskop
    private val rot = FloatArray(9)
    private var refYaw = Float.NaN
    private var refPitch = 0f
    private var sx = Float.NaN
    private var sy = Float.NaN
    private var draggingRoot: View? = null
    private var count = 0

    // El takibi
    private var landmarker: HandLandmarker? = null
    private var handFailed = false
    @Volatile private var handEnabled = true
    private var pinchState = false
    private var cx = 0f
    private var cy = 0f
    private var cursorShown = false
    private var pinching = false
    private var lastPx = 0f
    private var lastPy = 0f
    private var lastSeen = 0L
    private var downTime = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)

        cam = findViewById(R.id.cam)
        layer = findViewById(R.id.layer)
        dock = findViewById(R.id.dock)
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        dock.background = rounded(Color.parseColor("#B3101114"), 24)

        // İmleç (en üstte)
        cursorBg.shape = GradientDrawable.OVAL
        cursorBg.setColor(Color.parseColor("#33FFFFFF"))
        cursorBg.setStroke(dp(3), Color.WHITE)
        cursor = View(this)
        cursor.background = cursorBg
        cursor.visibility = View.GONE
        (layer.parent as FrameLayout).addView(cursor, FrameLayout.LayoutParams(dp(28), dp(28)))

        findViewById<View>(R.id.btnYoutube).setOnClickListener {
            openWindow("YouTube", "web", "https://m.youtube.com")
        }
        findViewById<View>(R.id.btnGoogle).setOnClickListener {
            openWindow("Google", "web", "https://www.google.com")
        }
        findViewById<View>(R.id.btnNotes).setOnClickListener {
            openWindow("Notlar", "notes", null)
        }
        val btnHand = findViewById<Button>(R.id.btnHand)
        btnHand.setOnClickListener {
            handEnabled = !handEnabled
            btnHand.text = if (handEnabled) "El: Açık" else "El: Kapalı"
        }
        findViewById<View>(R.id.btnCenter).setOnClickListener {
            refYaw = Float.NaN
            sx = Float.NaN
        }

        // Dünyayı ekran boyutu belli olunca kur
        cam.post {
            screenW = cam.width
            screenH = cam.height
            ppr = screenW / 1.15f
            worldW = (2 * PI * ppr).toInt()
            worldH = (2.4f * ppr).toInt()
            layer.layoutParams = FrameLayout.LayoutParams(worldW, worldH)
            layer.translationX = screenW / 2f - worldW / 2f
            layer.translationY = screenH / 2f - worldH / 2f
            worldReady = true
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 1)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    // ---------------- PENCERELER ----------------

    @SuppressLint("ClickableViewAccessibility", "SetJavaScriptEnabled")
    private fun openWindow(title: String, kind: String, url: String?) {
        if (!worldReady) return
        val w = minOf(dp(380), (screenW * 0.5f).toInt())
        val h = (screenH * 0.6f).toInt()
        val off = (count % 5) * dp(26)
        count++

        val root = FrameLayout(this)
        root.background = rounded(Color.parseColor("#E61E1F24"), 14)
        root.elevation = dp(8).toFloat()

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(12), 0, dp(2), 0)

        val t = TextView(this)
        t.text = title
        t.setTextColor(Color.WHITE)
        t.textSize = 14f
        t.gravity = Gravity.CENTER_VERTICAL
        bar.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

        fun barBtn(txt: String, color: Int): TextView {
            val b = TextView(this)
            b.text = txt
            b.setTextColor(color)
            b.textSize = 18f
            b.gravity = Gravity.CENTER
            return b
        }

        val minBtn = barBtn("—", Color.WHITE)
        val maxBtn = barBtn("□", Color.WHITE)
        val closeBtn = barBtn("✕", Color.parseColor("#FF6B6B"))
        bar.addView(minBtn, LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT))
        bar.addView(maxBtn, LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT))
        bar.addView(closeBtn, LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT))

        col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))

        val content: View
        if (kind == "web") {
            val web = WebView(this)
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            web.settings.mediaPlaybackRequiresUserGesture = false
            web.webViewClient = WebViewClient()
            web.webChromeClient = WebChromeClient()
            web.loadUrl(url ?: "https://www.google.com")
            content = web
        } else {
            val et = EditText(this)
            et.setTextColor(Color.WHITE)
            et.setHintTextColor(Color.GRAY)
            et.hint = "Not yaz..."
            et.gravity = Gravity.TOP or Gravity.START
            et.setBackgroundColor(Color.TRANSPARENT)
            et.setPadding(dp(12), dp(8), dp(12), dp(8))
            content = et
        }
        col.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val handle = TextView(this)
        handle.text = "◢"
        handle.setTextColor(Color.WHITE)
        handle.textSize = 18f
        handle.alpha = 0.85f
        handle.gravity = Gravity.CENTER
        root.addView(handle, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM or Gravity.END))

        layer.addView(root, FrameLayout.LayoutParams(w, h))
        // Şu an baktığın yerin ortasına koy
        root.x = screenW / 2f - layer.translationX - w / 2f + off
        root.y = screenH * 0.1f - layer.translationY + off

        // KAPAT
        closeBtn.setOnClickListener {
            layer.removeView(root)
            (content as? WebView)?.destroy()
        }

        // KÜÇÜLT (alttaki çubuğa iner, düğmesine basınca geri gelir)
        minBtn.setOnClickListener {
            root.visibility = View.GONE
            val tb = Button(this)
            tb.text = title
            tb.isAllCaps = false
            tb.setOnClickListener {
                root.visibility = View.VISIBLE
                root.bringToFront()
                dock.removeView(tb)
            }
            dock.addView(tb)
        }

        // BÜYÜT / ESKİ BOYUTA DÖN
        var maximized = false
        var ox = 0f
        var oy = 0f
        var ow = 0
        var oh = 0
        maxBtn.setOnClickListener {
            val lp = root.layoutParams
            if (!maximized) {
                ox = root.x
                oy = root.y
                ow = lp.width
                oh = lp.height
                lp.width = screenW
                lp.height = screenH - dp(56)
                root.layoutParams = lp
                root.x = -layer.translationX
                root.y = -layer.translationY
                maxBtn.text = "▣"
                maximized = true
            } else {
                lp.width = ow
                lp.height = oh
                root.layoutParams = lp
                root.x = ox
                root.y = oy
                maxBtn.text = "□"
                maximized = false
            }
            root.bringToFront()
        }

        // Üst çubuktan tutup taşı
        var lx = 0f
        var ly = 0f
        bar.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lx = e.rawX
                    ly = e.rawY
                    root.bringToFront()
                    draggingRoot = root
                }
                MotionEvent.ACTION_MOVE -> {
                    root.x += e.rawX - lx
                    root.y += e.rawY - ly
                    lx = e.rawX
                    ly = e.rawY
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    draggingRoot = null
                }
            }
            true
        }

        // Sağ alttan boyutlandır
        var rx = 0f
        var ry = 0f
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    rx = e.rawX
                    ry = e.rawY
                    root.bringToFront()
                }
                MotionEvent.ACTION_MOVE -> {
                    val lp = root.layoutParams
                    lp.width = max(dp(200), lp.width + (e.rawX - rx).toInt())
                    lp.height = max(dp(140), lp.height + (e.rawY - ry).toInt())
                    root.layoutParams = lp
                    rx = e.rawX
                    ry = e.rawY
                }
            }
            true
        }
    }

    // ---------------- JİROSKOP ----------------

    override fun onResume() {
        super.onResume()
        val s = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (s != null) sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)
    }

    override fun onPause() {
        super.onPause()
        sm.unregisterListener(this)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        if (!worldReady) return
        SensorManager.getRotationMatrixFromVector(rot, e.values)
        val dx = -rot[2]
        val dy = -rot[5]
        val dz = -rot[8]
        val yaw = atan2(dx, dy)
        val pitch = asin(dz.coerceIn(-1f, 1f))
        if (refYaw.isNaN()) {
            refYaw = yaw
            refPitch = pitch
            sx = Float.NaN
        }
        var dYaw = yaw - refYaw
        val pi = PI.toFloat()
        while (dYaw > pi) dYaw -= 2 * pi
        while (dYaw < -pi) dYaw += 2 * pi
        val dPitch = (pitch - refPitch).coerceIn(-1.1f, 1.1f)

        val tx = screenW / 2f - worldW / 2f - dYaw * ppr
        val ty = screenH / 2f - worldH / 2f + dPitch * ppr
        if (sx.isNaN() || abs(tx - sx) > worldW / 2f) {
            sx = tx
            sy = ty
        } else {
            sx += (tx - sx) * 0.25f
            sy += (ty - sy) * 0.25f
        }
        // Pencereyi tutuyorsan başını çevirince seninle birlikte gelsin
        val mx = sx - layer.translationX
        val my = sy - layer.translationY
        draggingRoot?.let {
            it.x -= mx
            it.y -= my
        }
        layer.translationX = sx
        layer.translationY = sy
    }

    // ---------------- EL TAKİBİ ----------------

    private fun getLandmarker(): HandLandmarker? {
        if (landmarker == null && !handFailed) {
            try {
                val base = BaseOptions.builder()
                    .setModelAssetPath("hand_landmarker.task")
                    .build()
                val opts = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(base)
                    .setRunningMode(RunningMode.IMAGE)
                    .setNumHands(1)
                    .build()
                landmarker = HandLandmarker.createFromOptions(this, opts)
            } catch (t: Throwable) {
                handFailed = true
                runOnUiThread {
                    Toast.makeText(this, "El takibi acilamadi: " + t.message, Toast.LENGTH_LONG).show()
                }
            }
        }
        return landmarker
    }

    private fun sendTouch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val ev = MotionEvent.obtain(downTime, now, action, x, y, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        window.decorView.dispatchTouchEvent(ev)
        ev.recycle()
    }

    private fun handUpdate(present: Boolean, x: Float, y: Float, pinch: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (!present || !handEnabled) {
            if (now - lastSeen > 400 || !handEnabled) {
                cursor.visibility = View.GONE
                cursorShown = false
                if (pinching) {
                    sendTouch(MotionEvent.ACTION_UP, lastPx, lastPy)
                    pinching = false
                }
            }
            return
        }
        lastSeen = now
        if (!cursorShown) {
            cx = x
            cy = y
            cursorShown = true
            cursor.visibility = View.VISIBLE
        } else {
            cx += (x - cx) * 0.6f
            cy += (y - cy) * 0.6f
        }
        cursor.x = cx - dp(14)
        cursor.y = cy - dp(14)
        cursorBg.setColor(Color.parseColor(if (pinch) "#8000FF88" else "#33FFFFFF"))

        if (pinch && !pinching) {
            pinching = true
            lastPx = cx
            lastPy = cy
            sendTouch(MotionEvent.ACTION_DOWN, cx, cy)
        } else if (pinch && pinching) {
            lastPx = cx
            lastPy = cy
            sendTouch(MotionEvent.ACTION_MOVE, cx, cy)
        } else if (!pinch && pinching) {
            pinching = false
            sendTouch(MotionEvent.ACTION_UP, lastPx, lastPy)
        }
    }

    // ---------------- KAMERA ----------------

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val analysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(640, 480))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()

            analysis.setAnalyzer(executor) { proxy ->
                val bmp = proxy.toBitmap()
                val m = Matrix().apply { postRotate(proxy.imageInfo.rotationDegrees.toFloat()) }
                val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                proxy.close()

                var present = false
                var px = 0f
                var py = 0f
                var pinch = false

                val vw = cam.width.toFloat()
                val vh = cam.height.toFloat()
                if (handEnabled && vw > 0f && vh > 0f) {
                    val lm = getLandmarker()
                    if (lm != null) {
                        try {
                            val res = lm.detect(BitmapImageBuilder(rotated).build())
                            val hands = res.landmarks()
                            if (hands.isNotEmpty()) {
                                val h = hands[0]
                                val bw = rotated.width.toFloat()
                                val bh = rotated.height.toFloat()
                                val scale = max(vw / bw, vh / bh)
                                px = h[8].x() * bw * scale - (bw * scale - vw) / 2f
                                py = h[8].y() * bh * scale - (bh * scale - vh) / 2f

                                fun dist(a: Int, b: Int): Float {
                                    val ddx = (h[a].x() - h[b].x()) * bw
                                    val ddy = (h[a].y() - h[b].y()) * bh
                                    return sqrt(ddx * ddx + ddy * ddy)
                                }
                                val ratio = dist(4, 8) / max(dist(0, 9), 1f)
                                pinchState = if (pinchState) ratio < 0.45f else ratio < 0.28f
                                pinch = pinchState
                                present = true
                            } else {
                                pinchState = false
                            }
                        } catch (t: Throwable) {
                            // bu kareyi atla
                        }
                    }
                }

                runOnUiThread {
                    cam.setImageBitmap(rotated)
                    handUpdate(present, px, py, pinch)
                }
            }

            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
        }, ContextCompat.getMainExecutor(this))
    }
}
