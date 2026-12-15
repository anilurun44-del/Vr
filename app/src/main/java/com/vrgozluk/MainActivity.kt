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
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.max

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var cam: ImageView
    private lateinit var layer: FrameLayout
    private lateinit var sm: SensorManager
    private val executor = Executors.newSingleThreadExecutor()

    private val rot = FloatArray(9)
    private var refYaw = Float.NaN
    private var refPitch = 0f
    private var sx = 0f
    private var sy = 0f
    private var count = 0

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
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        findViewById<View>(R.id.dock).background = rounded(Color.parseColor("#B3101114"), 24)
        findViewById<View>(R.id.btnYoutube).setOnClickListener {
            openWindow("YouTube", "web", "https://m.youtube.com")
        }
        findViewById<View>(R.id.btnGoogle).setOnClickListener {
            openWindow("Google", "web", "https://www.google.com")
        }
        findViewById<View>(R.id.btnNotes).setOnClickListener {
            openWindow("Notlar", "notes", null)
        }
        findViewById<View>(R.id.btnCenter).setOnClickListener {
            refYaw = Float.NaN
            sx = 0f
            sy = 0f
            layer.translationX = 0f
            layer.translationY = 0f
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

    @SuppressLint("ClickableViewAccessibility", "SetJavaScriptEnabled")
    private fun openWindow(title: String, kind: String, url: String?) {
        val w = minOf(dp(380), (layer.width * 0.5f).toInt())
        val h = (layer.height * 0.65f).toInt()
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
        bar.setPadding(dp(12), 0, dp(4), 0)

        val t = TextView(this)
        t.text = title
        t.setTextColor(Color.WHITE)
        t.textSize = 14f
        t.gravity = Gravity.CENTER_VERTICAL
        bar.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

        val close = TextView(this)
        close.text = "✕"
        close.setTextColor(Color.WHITE)
        close.textSize = 18f
        close.gravity = Gravity.CENTER
        close.setOnClickListener {
            layer.removeView(root)
        }
        bar.addView(close, LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.MATCH_PARENT))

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
            close.setOnClickListener {
                layer.removeView(root)
                web.destroy()
            }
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
        root.x = (layer.width - w) / 2f - layer.translationX + off
        root.y = dp(12).toFloat() + off - layer.translationY

        var lx = 0f
        var ly = 0f
        bar.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lx = e.rawX
                    ly = e.rawY
                    root.bringToFront()
                }
                MotionEvent.ACTION_MOVE -> {
                    root.x += e.rawX - lx
                    root.y += e.rawY - ly
                    lx = e.rawX
                    ly = e.rawY
                }
            }
            true
        }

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
        SensorManager.getRotationMatrixFromVector(rot, e.values)
        // Arka kameranın baktığı yön
        val dx = -rot[2]
        val dy = -rot[5]
        val dz = -rot[8]
        val yaw = atan2(dx, dy)
        val pitch = asin(dz.coerceIn(-1f, 1f))
        if (refYaw.isNaN()) {
            refYaw = yaw
            refPitch = pitch
        }
        var dYaw = yaw - refYaw
        val pi = PI.toFloat()
        while (dYaw > pi) dYaw -= 2 * pi
        while (dYaw < -pi) dYaw += 2 * pi
        val dPitch = pitch - refPitch

        val ppr = max(layer.width, 800) / 1.15f
        val tx = -dYaw * ppr
        val ty = dPitch * ppr
        sx += (tx - sx) * 0.25f
        sy += (ty - sy) * 0.25f
        layer.translationX = sx
        layer.translationY = sy
    }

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
                runOnUiThread { cam.setImageBitmap(rotated) }
            }

            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
        }, ContextCompat.getMainExecutor(this))
    }
}
