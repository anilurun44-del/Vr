package com.vrgozluk

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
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
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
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
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var cam: ImageView
    private lateinit var layer: FrameLayout
    private lateinit var dock: LinearLayout
    private lateinit var cursor: View
    private lateinit var sm: SensorManager
    private val cursorBg = GradientDrawable()
    private val executor = Executors.newSingleThreadExecutor()

    // Dünya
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

    // Ayarlar
    private var handSensitivity = 1.0f
    private var pinchThreshold = 0.30f
    private var smoothAlpha = 0.55f
    private var deadZone = 4f

    // Klavye
    private var keyboardVisible = false
    private var activeEdit: EditText? = null
    private var kbRoot: View? = null

    // Kayıtlı pencereler
    private data class SavedWin(
        var title: String,
        var kind: String,
        var url: String?,
        var x: Float,
        var y: Float,
        var w: Int,
        var h: Int,
        var minimized: Boolean
    )
    private val savedWins = mutableListOf<SavedWin>()
    private var prefs: SharedPreferences? = null
    private val openWebViews = mutableListOf<WebView>()

    companion object {
        const val MAX_WINDOWS = 5
        const val PREFS_NAME = "vrgozluk_prefs"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)

        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        loadSettings()

        cam = findViewById(R.id.cam)
        layer = findViewById(R.id.layer)
        dock = findViewById(R.id.dock)
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        dock.background = rounded(Color.parseColor("#B3101114"), 24)

        // İmleç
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
        findViewById<View>(R.id.btnPc).setOnClickListener {
            openWindow("PC", "web", "https://www.xbox.com/play")
        }
        val btnHand = findViewById<Button>(R.id.btnHand)
        btnHand.text = if (handEnabled) "El: Açık" else "El: Kapalı"
        btnHand.setOnClickListener {
            handEnabled = !handEnabled
            btnHand.text = if (handEnabled) "El: Açık" else "El: Kapalı"
            saveSettings()
        }
        findViewById<View>(R.id.btnCenter).setOnClickListener {
            refYaw = Float.NaN
            sx = Float.NaN
        }
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            openSettings()
        }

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
            restoreWindows()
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

    // ---------------- KALICILIK ----------------

    private fun loadSettings() {
        val p = prefs ?: return
        handSensitivity = p.getFloat("sens", 1.0f)
        pinchThreshold = p.getFloat("pinch", 0.30f)
        smoothAlpha = p.getFloat("smooth", 0.55f)
        deadZone = p.getFloat("dead", 4f)
        handEnabled = p.getBoolean("hand", true)
    }

    private fun saveSettings() {
        val p = prefs ?: return
        p.edit()
            .putFloat("sens", handSensitivity)
            .putFloat("pinch", pinchThreshold)
            .putFloat("smooth", smoothAlpha)
            .putFloat("dead", deadZone)
            .putBoolean("hand", handEnabled)
            .apply()
    }

    private fun saveWindows() {
        val p = prefs ?: return
        val arr = JSONArray()
        for (w in savedWins) {
            val o = JSONObject()
            o.put("title", w.title)
            o.put("kind", w.kind)
            o.put("url", w.url ?: "")
            o.put("x", w.x.toDouble())
            o.put("y", w.y.toDouble())
            o.put("w", w.w)
            o.put("h", w.h)
            o.put("min", w.minimized)
            arr.put(o)
        }
        p.edit().putString("windows", arr.toString()).apply()
    }

    private fun loadWindows(): List<SavedWin> {
        val p = prefs ?: return emptyList()
        val s = p.getString("windows", null) ?: return emptyList()
        return try {
            val arr = JSONArray(s)
            val list = mutableListOf<SavedWin>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(SavedWin(
                    title = o.getString("title"),
                    kind = o.getString("kind"),
                    url = o.optString("url").takeIf { it.isNotEmpty() },
                    x = o.getDouble("x").toFloat(),
                    y = o.getDouble("y").toFloat(),
                    w = o.getInt("w"),
                    h = o.getInt("h"),
                    minimized = o.optBoolean("min", false)
                ))
            }
            list
        } catch (t: Throwable) {
            emptyList()
        }
    }

    private fun restoreWindows() {
        savedWins.clear()
        val list = loadWindows()
        for (sw in list) {
            if (sw.minimized) {
                // Küçültülmüş pencereyi dock'a buton olarak geri koy
                val tb = Button(this)
                tb.text = sw.title
                tb.isAllCaps = false
                val captured = sw.copy()
                tb.setOnClickListener {
                    openWindow(captured.title, captured.kind, captured.url, captured)
                    dock.removeView(tb)
                }
                dock.addView(tb)
                savedWins.add(sw)
            } else {
                openWindow(sw.title, sw.kind, sw.url, sw)
            }
        }
    }

    // ---------------- AYARLAR ----------------

    private fun openSettings() {
        if (!worldReady) return
        val w = minOf(dp(420), (screenW * 0.55f).toInt())
        val h = (screenH * 0.55f).toInt()

        val root = FrameLayout(this)
        root.background = rounded(Color.parseColor("#E61E1F24"), 14)
        root.elevation = dp(8).toFloat()

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(16), dp(16), dp(16))

        val title = TextView(this)
        title.text = "Ayarlar"
        title.setTextColor(Color.WHITE)
        title.textSize = 18f
        col.addView(title, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(36)))

        fun addSlider(label: String, minV: Float, maxV: Float, cur: Float, onChange: (Float) -> Unit) {
            val tv = TextView(this)
            tv.text = "$label: ${"%.2f".format(cur)}"
            tv.setTextColor(Color.WHITE)
            tv.textSize = 13f
            col.addView(tv, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(24)))

            val sb = SeekBar(this)
            sb.max = 100
            sb.progress = ((cur - minV) / (maxV - minV) * 100).toInt().coerceIn(0, 100)
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = minV + (maxV - minV) * progress / 100f
                    tv.text = "$label: ${"%.2f".format(v)}"
                    onChange(v)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    saveSettings()
                }
            })
            col.addView(sb, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))
        }

        addSlider("İmleç hassasiyeti", 0.3f, 2.0f, handSensitivity) { handSensitivity = it }
        addSlider("Pinch eşiği", 0.20f, 0.50f, pinchThreshold) { pinchThreshold = it }
        addSlider("Yumuşatma", 0.10f, 0.95f, smoothAlpha) { smoothAlpha = it }
        addSlider("Ölü bölge (dp)", 0f, 20f, deadZone) { deadZone = it }

        val close = Button(this)
        close.text = "Kapat"
        close.isAllCaps = false
        close.setOnClickListener { layer.removeView(root) }
        col.addView(close, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))

        root.addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        layer.addView(root, FrameLayout.LayoutParams(w, h))
        root.x = screenW / 2f - layer.translationX - w / 2f
        root.y = screenH / 2f - layer.translationY - h / 2f
        root.bringToFront()
    }

    // ---------------- SANAL KLAVYE ----------------

    @SuppressLint("ClickableViewAccessibility")
    private fun showKeyboard(target: EditText) {
        if (keyboardVisible) return
        activeEdit = target
        keyboardVisible = true

        val kb = FrameLayout(this)
        kb.background = rounded(Color.parseColor("#F0181A20"), 14)
        kb.elevation = dp(12).toFloat()

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(6), dp(6), dp(6), dp(6))

        val rows = listOf(
            "qwertyuiop".toList(),
            "asdfghjkl".toList(),
            "zxcvbnm".toList()
        )

        fun makeKey(label: String, action: () -> Unit): Button {
            val b = Button(this)
            b.text = label
            b.isAllCaps = false
            b.textSize = 16f
            b.setPadding(0, 0, 0, 0)
            b.setOnClickListener { action() }
            return b
        }

        for (row in rows) {
            val ll = LinearLayout(this)
            ll.orientation = LinearLayout.HORIZONTAL
            ll.gravity = Gravity.CENTER
            for (ch in row) {
                ll.addView(makeKey(ch.toString()) {
                    activeEdit?.let {
                        val p = it.selectionStart.coerceAtLeast(0)
                        it.text.insert(p, ch.toString())
                    }
                }, LinearLayout.LayoutParams(dp(36), dp(44)))
            }
            col.addView(ll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        }

        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.HORIZONTAL
        bottom.gravity = Gravity.CENTER

        bottom.addView(makeKey("Boşluk") {
            activeEdit?.let {
                val p = it.selectionStart.coerceAtLeast(0)
                it.text.insert(p, " ")
            }
        }, LinearLayout.LayoutParams(dp(180), dp(44)))

        bottom.addView(makeKey("⌫") {
            activeEdit?.let {
                val p = it.selectionStart
                if (p > 0) it.text.delete(p - 1, p)
            }
        }, LinearLayout.LayoutParams(dp(60), dp(44)))

        bottom.addView(makeKey("Kapat") {
            hideKeyboard()
        }, LinearLayout.LayoutParams(dp(60), dp(44)))

        col.addView(bottom, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))

        kb.addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val parent = layer.parent as FrameLayout
        val kbH = dp(220)
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, kbH,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        parent.addView(kb, lp)
        kb.bringToFront()
        kbRoot = kb
    }

    private fun hideKeyboard() {
        keyboardVisible = false
        activeEdit = null
        kbRoot?.let { (it.parent as? ViewGroup)?.removeView(it) }
        kbRoot = null
    }

    // ---------------- PENCERELER ----------------

    @SuppressLint("ClickableViewAccessibility", "SetJavaScriptEnabled")
    private fun openWindow(title: String, kind: String, url: String?, restore: SavedWin? = null) {
        if (!worldReady) return

        // Limit: en fazla MAX_WINDOWS açık pencere
        if (restore == null && savedWins.size >= MAX_WINDOWS) {
            // En eski pencereyi kapat
            val oldest = savedWins.removeAt(0)
            closeOldest(oldest)
        }

        val w = restore?.w ?: minOf(dp(380), (screenW * 0.5f).toInt())
        val h = restore?.h ?: (screenH * 0.6f).toInt()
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
        var webView: WebView? = null
        if (kind == "web") {
            val web = WebView(this)
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            web.settings.mediaPlaybackRequiresUserGesture = false
            web.settings.useWideViewPort = true
            web.settings.loadWithOverviewMode = true
            web.settings.databaseEnabled = true

            if (title == "PC") {
                web.settings.userAgentString =
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36 Edg/120.0.0.0"
            }

            // Cookie kalıcılığı
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(web, true)
            }

            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    CookieManager.getInstance().flush()
                }
            }
            web.webChromeClient = WebChromeClient()
            web.loadUrl(url ?: "https://www.google.com")
            content = web
            webView = web
            openWebViews.add(web)
        } else {
            val et = EditText(this)
            et.setTextColor(Color.WHITE)
            et.setHintTextColor(Color.GRAY)
            et.hint = "Not yaz..."
            et.gravity = Gravity.TOP or Gravity.START
            et.setBackgroundColor(Color.TRANSPARENT)
            et.setPadding(dp(12), dp(8), dp(12), dp(8))
            et.isFocusable = true
            et.isFocusableInTouchMode = true
            et.setOnClickListener { showKeyboard(et) }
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
        if (restore != null) {
            root.x = restore.x
            root.y = restore.y
        } else {
            root.x = screenW / 2f - layer.translationX - w / 2f + off
            root.y = screenH * 0.1f - layer.translationY + off
        }

        val sw = restore ?: SavedWin(title, kind, url, root.x, root.y, w, h, false)
        savedWins.add(sw)
        if (restore == null) saveWindows()

        closeBtn.setOnClickListener {
            layer.removeView(root)
            webView?.let {
                openWebViews.remove(it)
                CookieManager.getInstance().flush()
                it.destroy()
            }
            savedWins.remove(sw)
            saveWindows()
        }

        minBtn.setOnClickListener {
            root.visibility = View.GONE
            sw.minimized = true
            sw.x = root.x
            sw.y = root.y
            saveWindows()
            val tb = Button(this)
            tb.text = title
            tb.isAllCaps = false
            tb.setOnClickListener {
                root.visibility = View.VISIBLE
                root.bringToFront()
                sw.minimized = false
                saveWindows()
                dock.removeView(tb)
            }
            dock.addView(tb)
        }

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
                    sw.x = root.x
                    sw.y = root.y
                    saveWindows()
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
                    sw.w = lp.width
                    sw.h = lp.height
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveWindows()
                }
            }
            true
        }
    }

    private fun closeOldest(sw: SavedWin) {
        // En eski pencereyi layer'dan bul ve kaldır
        for (i in 0 until layer.childCount) {
            val child = layer.getChildAt(i)
            // Not: child'ın hangi savedWin'e ait olduğunu takip etmek için basit yaklaşım
            // İlk child'ı kaldır
            layer.removeView(child)
            break
        }
        // WebView'ları temizle
        if (openWebViews.isNotEmpty()) {
            val wv = openWebViews.removeAt(0)
            wv.destroy()
        }
    }

    // ---------------- JİROSKOP ----------------

    override fun onResume() {
        super.onResume()
        val s = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (s != null) sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)
        // WebView'ları resume et
        for (wv in openWebViews) wv.onResume()
    }

    override fun onPause() {
        super.onPause()
        sm.unregisterListener(this)
        // WebView'ları pause et
        for (wv in openWebViews) wv.onPause()
        // Kaydet
        saveSettings()
        saveWindows()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        super.onDestroy()
        saveWindows()
        CookieManager.getInstance().flush()
        for (wv in openWebViews) {
            wv.destroy()
        }
        openWebViews.clear()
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
                    .setRunningMode(RunningMode.LIVE_STREAM)
                    .setNumHands(1)
                    .setResultListener { result, _ ->
                        val hands = result.landmarks()
                        if (hands.isNotEmpty()) {
                            val h = hands[0]
                            val vw = cam.width.toFloat()
                            val vh = cam.height.toFloat()
                            if (vw > 0f && vh > 0f) {
                                val px = h[8].x() * vw
                                val py = h[8].y() * vh

                                fun dist(a: Int, b: Int): Float {
                                    val ddx = h[a].x() - h[b].x()
                                    val ddy = h[a].y() - h[b].y()
                                    return sqrt(ddx * ddx + ddy * ddy)
                                }
                                val ref = max(dist(5, 17), 0.01f)
                                val ratio = dist(4, 8) / ref
                                val thr = pinchThreshold
                                pinchState = if (pinchState) ratio < thr + 0.12f else ratio < thr

                                runOnUiThread {
                                    handUpdate(true, px, py, pinchState)
                                }
                                return@setResultListener
                            }
                        }
                        runOnUiThread {
                            handUpdate(false, 0f, 0f, false)
                        }
                    }
                    .setErrorListener { _ -> }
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
            if (now - lastSeen > 500 || !handEnabled) {
                cursor.visibility = View.GONE
                cursorShown = false
                if (pinching) {
                    sendTouch(MotionEvent.ACTION_UP, lastPx, lastPy)
                    pinching = false
                }
                pinchState = false
            }
            return
        }
        lastSeen = now

        val centerX = screenW / 2f
        val centerY = screenH / 2f
        val targetX = centerX + (x - centerX) * handSensitivity
        val targetY = centerY + (y - centerY) * handSensitivity

        if (!cursorShown) {
            cx = targetX
            cy = targetY
            cursorShown = true
            cursor.visibility = View.VISIBLE
        } else {
            val dx = targetX - cx
            val dy = targetY - cy
            val dz = dp(deadZone.toInt()).toFloat()
            if (dx * dx + dy * dy > dz * dz) {
                cx += dx * smoothAlpha
                cy += dy * smoothAlpha
            }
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
                .setTargetResolution(Size(320, 240))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setOutputImageRotationEnabled(true)
                .build()

            var frameCount = 0
            analysis.setAnalyzer(executor) { proxy ->
                val bmp = proxy.toBitmap()
                val rotation = proxy.imageInfo.rotationDegrees
                proxy.close()

                frameCount++
                runOnUiThread {
                    cam.setImageBitmap(bmp)
                }

                if (frameCount % 2 == 0 && handEnabled) {
                    val lm = getLandmarker() ?: return@setAnalyzer
                    try {
                        val matrix = Matrix()
                        if (rotation != 0) matrix.postRotate(rotation.toFloat())
                        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
                        val mpImage = BitmapImageBuilder(rotated).build()
                        lm.detectAsync(mpImage, SystemClock.uptimeMillis())
                    } catch (t: Throwable) {
                    }
                }
            }

            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
        }, ContextCompat.getMainExecutor(this))
    }
}
