package com.elsauron.phoneisland

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.content.*
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.*
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import androidx.core.content.ContextCompat
import kotlin.math.abs

fun Context.prefs(): SharedPreferences = getSharedPreferences("island", Context.MODE_PRIVATE)

class IslandService : AccessibilityService() {
    companion object { var live: IslandService? = null }

    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val handler = Handler(Looper.getMainLooper())
    private var box: LinearLayout? = null
    private lateinit var icon: ImageView
    private lateinit var gap: View
    private lateinit var info: TextView
    private lateinit var panel: LinearLayout
    private var progress: ProgressBar? = null
    private var expanded = false
    private var panelKey = ""
    private var flash: String? = null
    private var note: StatusBarNotification? = null
    private var noteUntil = 0L
    private val ongoing = LinkedHashMap<String, StatusBarNotification>()

    private val tick = object : Runnable {
        override fun run() { render(); handler.postDelayed(this, 1000) }
    }
    private val clearFlash = Runnable { flash = null; render() }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (isInitialStickyBroadcast) return
            if (i.action == Intent.ACTION_POWER_CONNECTED) {
                val level = (getSystemService(BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                flash("⚡ %$level")
            } else {
                val mode = (getSystemService(AUDIO_SERVICE) as AudioManager).ringerMode
                flash(when (mode) { AudioManager.RINGER_MODE_SILENT -> "🔕 Sessiz"; AudioManager.RINGER_MODE_VIBRATE -> "📳 Titreşim"; else -> "🔔 Zil" })
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onServiceConnected() {
        if (box != null) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.BLACK); cornerRadius = dp(28).toFloat() }
        }
        icon = ImageView(this).apply { setPadding(dp(8), dp(4), dp(4), dp(4)) }
        gap = View(this)
        info = text("", 12f).apply { maxLines = 1 }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(icon, LinearLayout.LayoutParams(0, -1, 1f))
        row.addView(gap, LinearLayout.LayoutParams(0, 1))
        row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { if (expanded) collapse() else openCurrent(); return true }
            override fun onLongPress(e: MotionEvent) { expanded = true; panelKey = ""; render() }
        })
        row.setOnTouchListener { _, e -> gestures.onTouchEvent(e) }
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(12)) }
        root.addView(row, LinearLayout.LayoutParams(-1, dp(32)))
        root.addView(panel, LinearLayout.LayoutParams(-1, -2))
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) collapse(); false }
        box = root
        wm.addView(root, layout(dp(120), dp(32)))
        live = this
        val filter = IntentFilter(Intent.ACTION_POWER_CONNECTED).apply { addAction(AudioManager.RINGER_MODE_CHANGED_ACTION) }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        tick.run()
    }

    private fun layout(width: Int, height: Int): WindowManager.LayoutParams {
        val screen = resources.displayMetrics.widthPixels
        var center = screen / 2
        var middle = dp(22)
        if (Build.VERSION.SDK_INT >= 29) {
            val cut = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).cutout?.boundingRectTop
            if (cut != null && !cut.isEmpty) { center = cut.centerX(); middle = cut.centerY() }
        }
        val p = WindowManager.LayoutParams(width, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START
        p.x = (center - width / 2).coerceIn(0, maxOf(0, screen - width)) + prefs().getInt("dx", 0)
        p.y = maxOf(0, middle - height / 2) + prefs().getInt("dy", 0)
        if (Build.VERSION.SDK_INT >= 28) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        return p
    }

    fun render() {
        val root = box ?: return
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        root.visibility = if (landscape) View.GONE else View.VISIBLE
        val locked = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
        val current = current()
        val media = if (current == null) media() else null
        var drawable: Drawable? = null
        var label = ""
        if (flash != null) label = flash!!
        else if (current != null) {
            val n = current.notification
            drawable = (n.getLargeIcon() ?: n.smallIcon)?.loadDrawable(this)
            label = if (n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) {
                val s = abs(System.currentTimeMillis() - n.`when`) / 1000
                "%d:%02d".format(s / 60, s % 60)
            } else if (locked) "Bildirim" else n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "●"
        } else if (media != null) {
            val art = media.metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: media.metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            if (art != null) drawable = Icon.createWithBitmap(art).loadDrawable(this)
            label = if (playing(media)) "ılıl ♫" else "❚❚"
        }
        icon.setImageDrawable(drawable)
        info.text = label
        val active = flash != null || current != null || media != null
        gap.layoutParams = LinearLayout.LayoutParams(if (active || expanded) dp(36) else 0, 1)
        panel.visibility = if (expanded) View.VISIBLE else View.GONE
        if (expanded) {
            val key = "${current?.key}${current?.postTime}${media?.packageName}${media?.metadata?.description?.title}${media?.let { playing(it) }}$locked"
            if (key != panelKey) { panelKey = key; fill(current, media, locked) }
            media?.let { m ->
                val length = m.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
                val state = m.playbackState
                if (length > 0 && state != null) {
                    val passed = if (playing(m)) SystemClock.elapsedRealtime() - state.lastPositionUpdateTime else 0L
                    progress?.progress = ((state.position + passed) * 1000 / length).toInt()
                }
            }
        }
        val width = if (expanded) resources.displayMetrics.widthPixels - dp(20) else dp(if (active) 190 else 100)
        wm.updateViewLayout(root, layout(width, dp(32)))
    }

    private fun current(): StatusBarNotification? {
        val call = ongoing.values.lastOrNull { it.notification.category == Notification.CATEGORY_CALL }
        val recent = note?.takeIf { expanded || SystemClock.elapsedRealtime() < noteUntil }
        return call ?: recent ?: ongoing.values.lastOrNull()
    }

    private fun media(): MediaController? = try {
        val all = getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(this, NoticeListener::class.java))
        all.firstOrNull { playing(it) } ?: all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }
    } catch (_: SecurityException) { null }

    private fun playing(m: MediaController) = m.playbackState?.state == PlaybackState.STATE_PLAYING

    private fun fill(n: StatusBarNotification?, m: MediaController?, locked: Boolean) {
        panel.removeAllViews()
        progress = null
        if (n != null) {
            val e = n.notification.extras
            panel.addView(text(if (locked) "Kilidi açınca görünür" else "${e.getCharSequence(Notification.EXTRA_TITLE) ?: ""}\n${e.getCharSequence(Notification.EXTRA_TEXT) ?: ""}", 14f).apply { maxLines = 4 })
            if (!locked) row(n.notification.actions.orEmpty().take(3).map { a -> (a.title?.toString() ?: "•") to { send(a.actionIntent); collapse() } })
        } else if (m != null) {
            val d = m.metadata?.description
            panel.addView(text("${d?.title ?: "Çalıyor"}\n${d?.subtitle ?: ""}", 14f).apply { maxLines = 3 })
            progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
            panel.addView(progress, LinearLayout.LayoutParams(-1, -2))
            row(listOf("⏮" to { m.transportControls.skipToPrevious() }, (if (playing(m)) "❚❚" else "▶") to { if (playing(m)) m.transportControls.pause() else m.transportControls.play() }, "⏭" to { m.transportControls.skipToNext() }))
        } else if (!locked) {
            val files = Shelf.files(this).take(3)
            files.forEach { f -> row(listOf(Shelf.title(f) to { collapse(); Shelf.open(this, f) }, "Paylaş" to { collapse(); Shelf.share(this, f) })) }
            row(listOf("Dosya rafını aç" to { collapse(); startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }))
        }
    }

    private fun row(items: List<Pair<String, () -> Unit>>) {
        val line = LinearLayout(this)
        items.forEach { (name, action) ->
            line.addView(text(name, 16f).apply { maxLines = 1; setPadding(dp(4), dp(12), dp(4), dp(12)); setOnClickListener { action() } }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        panel.addView(line)
    }

    private fun openCurrent() {
        val n = current()
        if (n != null) send(n.notification.contentIntent)
        else media()?.sessionActivity?.let { send(it) } ?: run { expanded = true; panelKey = ""; render() }
    }

    private fun send(intent: PendingIntent?) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val options = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                intent?.send(this, 0, null, null, null, null, options.toBundle())
            } else intent?.send()
        } catch (_: PendingIntent.CanceledException) {}
    }

    private fun collapse() { if (expanded) { expanded = false; render() } }

    private fun flash(message: String) {
        flash = message; render()
        handler.removeCallbacks(clearFlash); handler.postDelayed(clearFlash, 2500)
    }

    fun post(n: StatusBarNotification, fresh: Boolean) {
        if (n.packageName == packageName || n.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val x = n.notification
        val isLive = x.category == Notification.CATEGORY_CALL || x.category == Notification.CATEGORY_NAVIGATION || x.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        if (isLive) ongoing[n.key] = n
        else {
            ongoing.remove(n.key)
            if (fresh && !n.isOngoing) { note = n; noteUntil = SystemClock.elapsedRealtime() + 4000 }
        }
        render()
    }

    fun remove(key: String) {
        ongoing.remove(key)
        if (note?.key == key) note = null
        render()
    }

    private fun text(value: String, size: Float) = TextView(this).apply { text = value; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        box?.let { wm.removeView(it); unregisterReceiver(receiver) }
        box = null; live = null
        super.onDestroy()
    }
}

class NoticeListener : NotificationListenerService() {
    override fun onListenerConnected() { activeNotifications?.forEach { IslandService.live?.post(it, false) } }
    override fun onNotificationPosted(sbn: StatusBarNotification) { IslandService.live?.post(sbn, true) }
    override fun onNotificationRemoved(sbn: StatusBarNotification) { IslandService.live?.remove(sbn.key) }
}
