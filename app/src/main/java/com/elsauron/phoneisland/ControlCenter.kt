package com.elsauron.phoneisland

import android.accessibilityservice.AccessibilityService
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.provider.Settings
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*

class ControlCenterService : AccessibilityService() {
    private var center: ControlCenter? = null
    override fun onServiceConnected() { if (center == null) center = ControlCenter(this).also { it.attach() } }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { center?.detach(); center = null; super.onDestroy() }
}

private fun Context.glass(radius: Int) = GradientDrawable(
    GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(110, 255, 255, 255), Color.argb(70, 255, 255, 255), Color.argb(45, 255, 255, 255))
).apply {
    val d = resources.displayMetrics.density
    cornerRadius = radius * d
    setStroke(maxOf(1, d.toInt()), Color.argb(120, 255, 255, 255))
}

class ControlCenter(private val s: AccessibilityService) {
    private val wm = s.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val audio = s.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var handle: View? = null
    private var panel: View? = null
    private var torch = false
    private fun dp(v: Int) = (v * s.resources.displayMetrics.density).toInt()

    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT)

    fun attach() {
        var startY = 0f
        val v = View(s)
        v.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) startY = e.rawY
            if (e.action == MotionEvent.ACTION_UP && e.rawY - startY > dp(30)) show()
            true
        }
        wm.addView(v, params(dp(110), dp(32)).apply { gravity = Gravity.TOP or Gravity.END })
        handle = v
    }

    private fun show() {
        if (panel != null) return
        val column = LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), dp(48), dp(28), dp(48))
            setBackgroundColor(Color.argb(120, 0, 0, 0))
            setOnClickListener { hide() }
        }
        row(column,
            tile("Internet") { open(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS) },
            tile("Bluetooth") { open(Settings.ACTION_BLUETOOTH_SETTINGS) },
            tile("Fener") { flashlight() })
        row(column,
            tile("\u23ee") { media(KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
            tile("\u23ef") { media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
            tile("\u23ed") { media(KeyEvent.KEYCODE_MEDIA_NEXT) })
        if (Build.VERSION.SDK_INT >= 28) row(column,
            tile("Kilitle") { hide(); s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) },
            tile("Ekran G\u00f6r.") {
                hide()
                Handler(s.mainLooper).postDelayed({ s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }, 400)
            })
        slider(column, "Ses", audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC)) {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0)
        }
        if (Settings.System.canWrite(s)) {
            val now = Settings.System.getInt(s.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            slider(column, "Parlakl\u0131k", 255, now) {
                Settings.System.putInt(s.contentResolver, Settings.System.SCREEN_BRIGHTNESS, maxOf(1, it))
            }
        } else row(column, tile("Parlakl\u0131k izni ver") {
            open(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + s.packageName))
        })
        val p = params(-1, -1)
        if (Build.VERSION.SDK_INT >= 31) {
            p.flags = p.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            p.blurBehindRadius = dp(32)
        }
        wm.addView(column, p)
        panel = column
    }

    private fun row(parent: LinearLayout, vararg views: View) {
        val line = LinearLayout(s)
        views.forEach { line.addView(it, LinearLayout.LayoutParams(0, dp(84), 1f).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) }) }
        parent.addView(line)
    }

    private fun tile(name: String, action: () -> Unit) = TextView(s).apply {
        text = name; textSize = 14f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        background = s.glass(28)
        setOnClickListener { action() }
    }

    private fun slider(parent: LinearLayout, name: String, top: Int, now: Int, change: (Int) -> Unit) {
        val box = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; background = s.glass(28); setPadding(dp(12), dp(12), dp(12), dp(12)) }
        box.addView(TextView(s).apply { text = name; setTextColor(Color.WHITE); setPadding(dp(14), 0, 0, dp(8)) })
        box.addView(SeekBar(s).apply {
            max = top; progress = now
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, value: Int, user: Boolean) { if (user) change(value) }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) {}
            })
        })
        parent.addView(box, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
    }

    private fun media(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun flashlight() {
        try {
            val cameras = s.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cameras.cameraIdList.first { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            torch = !torch
            cameras.setTorchMode(id, torch)
        } catch (_: Exception) { Toast.makeText(s, "Fener kullan\u0131lam\u0131yor", Toast.LENGTH_SHORT).show() }
    }

    private fun open(action: String, data: Uri? = null) {
        hide()
        s.startActivity(Intent(action, data).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun hide() { panel?.let { wm.removeView(it) }; panel = null }
    fun detach() { hide(); handle?.let { wm.removeView(it) }; handle = null }
}
