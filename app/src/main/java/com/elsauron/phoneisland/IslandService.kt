package com.elsauron.phoneisland

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.*
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.*
import android.widget.*
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.*

fun Context.prefs(): SharedPreferences = getSharedPreferences("island", Context.MODE_PRIVATE)

class IslandService : Service() {
    companion object { var live: IslandService? = null }
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val handler = Handler(Looper.getMainLooper())
    private var root: LinearLayout? = null
    private lateinit var header: TextView
    private lateinit var details: LinearLayout
    private lateinit var params: WindowManager.LayoutParams
    private var notice: String? = null
    private val clearNotice = Runnable { notice = null; updateHeader() }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = updateHeader()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        if (intent?.action == "STOP" || !Settings.canDrawOverlays(this)) {
            prefs().edit().putBoolean("enabled", false).apply()
            stopSelf(); return START_NOT_STICKY
        }
        prefs().edit().putBoolean("enabled", true).apply()
        if (root == null) show()
        return START_STICKY
    }

    private fun startInForeground() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("island", "Ada", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, IslandService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "island").setSmallIcon(R.drawable.ic_island)
            .setContentTitle("PhoneIsland çalışıyor").addAction(0, "Durdur", stop).setOngoing(true).build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    private fun show() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply { setColor(Color.BLACK); cornerRadius = dp(24).toFloat() }
        }
        header = label("", 13f).apply { setPadding(dp(8), dp(6), dp(8), dp(6)); maxLines = 2 }
        details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        box.addView(header, LinearLayout.LayoutParams(-1, -2))
        box.addView(details, LinearLayout.LayoutParams(-1, -2))
        params = WindowManager.LayoutParams(dp(160), -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        params.x = prefs().getInt("x", 0); params.y = prefs().getInt("y", dp(8))
        header.setOnTouchListener(object : View.OnTouchListener {
            var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
            val slop = ViewConfiguration.get(this@IslandService).scaledTouchSlop
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                val dx = (e.rawX - downX).toInt(); val dy = (e.rawY - downY).toInt()
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; moved = false }
                    MotionEvent.ACTION_MOVE -> {
                        if (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop) moved = true
                        if (moved) { params.x = startX + dx; params.y = startY + dy; wm.updateViewLayout(box, params) }
                    }
                    MotionEvent.ACTION_UP ->
                        if (moved) prefs().edit().putInt("x", params.x).putInt("y", params.y).apply() else toggle()
                }
                return true
            }
        })
        wm.addView(box, params)
        root = box; live = this
        val filter = IntentFilter(Intent.ACTION_TIME_TICK).apply { addAction(Intent.ACTION_BATTERY_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED) }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        updateHeader()
    }

    private fun updateHeader() {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = (battery?.getIntExtra("level", 0) ?: 0) * 100 / (battery?.getIntExtra("scale", 100) ?: 100)
        val bolt = if ((battery?.getIntExtra("plugged", 0) ?: 0) != 0) "⚡" else ""
        header.text = notice ?: "${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())}  •  $bolt%$level"
    }

    private fun toggle() {
        val open = details.visibility != View.VISIBLE
        details.visibility = if (open) View.VISIBLE else View.GONE
        params.width = dp(if (open) 280 else 160)
        if (open) fill()
        wm.updateViewLayout(root, params)
    }

    private fun fill() {
        details.removeAllViews()
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val media = LinearLayout(this)
        listOf("⏮" to KeyEvent.KEYCODE_MEDIA_PREVIOUS, "⏯" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "⏭" to KeyEvent.KEYCODE_MEDIA_NEXT).forEach { (icon, key) ->
            media.addView(button(icon) {
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        details.addView(media)
        Shelf.files(this).take(3).forEach { f ->
            val row = LinearLayout(this)
            row.addView(button(Shelf.title(f)) { toggle(); Shelf.open(this, f) }.apply { maxLines = 1 }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(button("↗") { toggle(); Shelf.share(this, f) })
            details.addView(row)
        }
        details.addView(button("UYGULAMAYI AÇ") { toggle(); startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
    }

    fun showNotice(text: String) {
        notice = text; updateHeader()
        handler.removeCallbacks(clearNotice); handler.postDelayed(clearNotice, 4000)
    }

    private fun label(t: String, size: Float) = TextView(this).apply { text = t; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER }
    private fun button(t: String, action: () -> Unit) = label(t, 14f).apply { setPadding(dp(10), dp(10), dp(10), dp(10)); setOnClickListener { action() } }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacks(clearNotice)
        root?.let { wm.removeView(it); unregisterReceiver(receiver) }
        root = null; live = null
        super.onDestroy()
    }
}

class NoticeListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val e = sbn.notification.extras
        val title = e.getCharSequence(Notification.EXTRA_TITLE) ?: return
        IslandService.live?.showNotice("$title\n${e.getCharSequence(Notification.EXTRA_TEXT) ?: ""}".take(70))
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED && c.prefs().getBoolean("enabled", false) && Settings.canDrawOverlays(c))
            ContextCompat.startForegroundService(c, Intent(c, IslandService::class.java))
    }
}
