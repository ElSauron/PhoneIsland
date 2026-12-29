package com.elsauron.phoneisland

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.content.*
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.*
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
import android.text.TextUtils
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.animation.OvershootInterpolator
import android.widget.*
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.sin

fun Context.prefs(): SharedPreferences = getSharedPreferences("island", Context.MODE_PRIVATE)

private val GREEN = Color.rgb(48, 209, 88)
private val ORANGE = Color.rgb(255, 159, 10)
private val RED = Color.rgb(255, 69, 58)
private val GRAY = Color.rgb(142, 142, 147)

class Wave(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(100, 210, 255); strokeCap = Paint.Cap.ROUND }
    var moving = false
        set(value) { field = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val step = width / 5f
        paint.strokeWidth = step * 0.5f
        for (i in 0 until 5) {
            val level = if (moving) abs(sin(SystemClock.uptimeMillis() / (140.0 + i * 37) + i)).toFloat() else 0.1f
            val half = height * (0.08f + 0.34f * level)
            val x = step * (i + 0.5f)
            canvas.drawLine(x, height / 2f - half, x, height / 2f + half, paint)
        }
        if (moving && isShown) postInvalidateDelayed(50)
    }
}

class IslandService : AccessibilityService() {
    companion object { var live: IslandService? = null }

    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val handler = Handler(Looper.getMainLooper())
    private var box: LinearLayout? = null
    private lateinit var shape: GradientDrawable
    private lateinit var icon: ImageView
    private lateinit var lead: TextView
    private lateinit var gap: View
    private lateinit var info: TextView
    private lateinit var wave: Wave
    private lateinit var panel: LinearLayout
    private var progress: ProgressBar? = null
    private var elapsed: TextView? = null
    private var remaining: TextView? = null
    private var expanded = false
    private var panelKey = ""
    private var width = 0
    private var targetWidth = 0
    private var animator: ValueAnimator? = null
    private var flash: Triple<String, String, Int>? = null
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
                flash("Şarj Oluyor", "%$level ⚡", GREEN)
            } else when ((getSystemService(AUDIO_SERVICE) as AudioManager).ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> flash("🔕", "Sessiz", RED)
                AudioManager.RINGER_MODE_VIBRATE -> flash("📳", "Titreşim", ORANGE)
                else -> flash("🔔", "Zil Açık", Color.WHITE)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onServiceConnected() {
        if (box != null) return
        shape = GradientDrawable().apply { setColor(Color.BLACK) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = shape }
        icon = rounded(ImageView(this), 8)
        lead = text("", 13f)
        gap = View(this)
        info = text("", 13f)
        wave = Wave(this)
        val left = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.START; setPadding(dp(8), 0, 0, 0) }
        left.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
        left.addView(lead)
        val right = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END; setPadding(0, 0, dp(10), 0) }
        right.addView(info)
        right.addView(wave, LinearLayout.LayoutParams(dp(20), dp(20)))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(left, LinearLayout.LayoutParams(0, -1, 1f))
        row.addView(gap, LinearLayout.LayoutParams(0, 1))
        row.addView(right, LinearLayout.LayoutParams(0, -1, 1f))
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { if (expanded) collapse() else openCurrent(); return true }
            override fun onLongPress(e: MotionEvent) { expand() }
        })
        row.setOnTouchListener { _, e -> gestures.onTouchEvent(e) }
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(6), dp(20), dp(16)); visibility = View.GONE }
        root.addView(row, LinearLayout.LayoutParams(-1, dp(34)))
        root.addView(panel, LinearLayout.LayoutParams(-1, -2))
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) collapse(); false }
        root.setOnDragListener { _, e ->
            when (e.action) {
                DragEvent.ACTION_DRAG_STARTED -> e.clipDescription?.hasMimeType("text/*") == true
                DragEvent.ACTION_DROP -> {
                    e.clipData.getItemAt(0).text?.let { Shelf.saveText(this, it); flash("✓", "Rafta", GREEN) }
                    true
                }
                else -> true
            }
        }
        box = root
        width = dp(110); targetWidth = width
        wm.addView(root, layout(width))
        live = this
        val filter = IntentFilter(Intent.ACTION_POWER_CONNECTED).apply { addAction(AudioManager.RINGER_MODE_CHANGED_ACTION) }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        tick.run()
    }

    private fun layout(w: Int): WindowManager.LayoutParams {
        val screen = resources.displayMetrics.widthPixels
        var center = screen / 2
        var middle = dp(22)
        if (Build.VERSION.SDK_INT >= 29) {
            val cut = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).cutout?.boundingRectTop
            if (cut != null && !cut.isEmpty) { center = cut.centerX(); middle = cut.centerY() }
        }
        val p = WindowManager.LayoutParams(w, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START
        p.x = (center - w / 2).coerceIn(0, maxOf(0, screen - w)) + prefs().getInt("dx", 0)
        p.y = maxOf(0, middle - dp(17)) + prefs().getInt("dy", 0)
        if (Build.VERSION.SDK_INT >= 28) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        return p
    }

    private fun morph(target: Int) {
        val root = box ?: return
        if (target == targetWidth) { wm.updateViewLayout(root, layout(width)); return }
        targetWidth = target
        animator?.cancel()
        animator = ValueAnimator.ofInt(width, target).apply {
            duration = 380
            interpolator = OvershootInterpolator(0.8f)
            addUpdateListener { width = it.animatedValue as Int; box?.let { b -> wm.updateViewLayout(b, layout(width)) } }
            start()
        }
    }

    fun render() {
        val root = box ?: return
        root.visibility = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) View.GONE else View.VISIBLE
        val locked = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
        val current = current()
        val media = if (current == null) media() else null
        var picture: Drawable? = null
        var start = ""
        var end = ""
        var color = Color.WHITE
        val alert = flash
        if (alert != null) { start = alert.first; end = alert.second; color = alert.third }
        else if (current != null) {
            val n = current.notification
            picture = (n.getLargeIcon() ?: n.smallIcon)?.loadDrawable(this)
            if (n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) {
                val s = abs(System.currentTimeMillis() - n.`when`) / 1000
                end = "%d:%02d".format(s / 60, s % 60)
                color = if (n.category == Notification.CATEGORY_CALL) GREEN else ORANGE
            } else end = if (locked) "Bildirim" else n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "●"
        } else if (media != null) picture = art(media)
        icon.setImageDrawable(picture)
        icon.visibility = if (picture != null) View.VISIBLE else View.GONE
        lead.text = start; lead.setTextColor(color)
        info.text = end; info.setTextColor(color)
        wave.visibility = if (media != null && alert == null) View.VISIBLE else View.GONE
        wave.moving = media != null && playing(media)
        val active = alert != null || current != null || media != null
        gap.layoutParams = LinearLayout.LayoutParams(if (active) dp(36) else 0, 1)
        shape.cornerRadius = dp(if (expanded) 42 else 17).toFloat()
        if (expanded) {
            val key = "${current?.key}${current?.postTime}${media?.packageName}${media?.metadata?.description?.title}${media?.let { playing(it) }}$locked"
            if (key != panelKey) { panelKey = key; fill(current, media, locked) }
            if (media != null) updateProgress(media)
        }
        panel.visibility = if (expanded) View.VISIBLE else View.GONE
        morph(if (expanded) resources.displayMetrics.widthPixels - dp(16) else dp(if (active) 210 else 110))
    }

    private fun updateProgress(m: MediaController) {
        val length = m.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val state = m.playbackState ?: return
        if (length <= 0) return
        val passed = if (playing(m)) SystemClock.elapsedRealtime() - state.lastPositionUpdateTime else 0L
        val at = (state.position + passed).coerceIn(0L, length)
        progress?.progress = (at * 1000 / length).toInt()
        elapsed?.text = clock(at)
        remaining?.text = "-${clock(length - at)}"
    }

    private fun clock(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

    private fun art(m: MediaController): Drawable? {
        val bitmap = m.metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        return if (bitmap != null) Icon.createWithBitmap(bitmap).loadDrawable(this) else ContextCompat.getDrawable(this, R.drawable.ic_island)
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

    private fun header(picture: Drawable?, title: CharSequence, subtitle: CharSequence) {
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (picture != null) line.addView(rounded(ImageView(this), 12).apply { setImageDrawable(picture) }, LinearLayout.LayoutParams(dp(56), dp(56)).apply { rightMargin = dp(12) })
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        words.addView(text(title, 16f).apply { typeface = Typeface.DEFAULT_BOLD })
        words.addView(text(subtitle, 14f).apply { setTextColor(GRAY); maxLines = 2 })
        line.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(line)
    }

    private fun fill(n: StatusBarNotification?, m: MediaController?, locked: Boolean) {
        panel.removeAllViews()
        progress = null; elapsed = null; remaining = null
        if (n != null) {
            val x = n.notification
            if (locked) header(null, "Bildirim", "Kilidi açınca görünür")
            else {
                header((x.getLargeIcon() ?: x.smallIcon)?.loadDrawable(this), x.extras.getCharSequence(Notification.EXTRA_TITLE) ?: "", x.extras.getCharSequence(Notification.EXTRA_TEXT) ?: "")
                val actions = x.actions.orEmpty().take(3)
                buttons(actions.mapIndexed { index, a ->
                    val color = if (x.category != Notification.CATEGORY_CALL) Color.rgb(44, 44, 46) else if (index == 0) RED else GREEN
                    Triple(a.title?.toString() ?: "•", color) { send(a.actionIntent); collapse() }
                })
            }
        } else if (m != null) {
            val d = m.metadata?.description
            header(art(m), d?.title ?: "Çalıyor", d?.subtitle ?: "")
            val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0) }
            elapsed = text("0:00", 12f).apply { setTextColor(GRAY) }
            remaining = text("", 12f).apply { setTextColor(GRAY) }
            progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progressTintList = ColorStateList.valueOf(Color.WHITE) }
            line.addView(elapsed)
            line.addView(progress, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8); rightMargin = dp(8) })
            line.addView(remaining)
            panel.addView(line)
            buttons(listOf(
                Triple("⏮", Color.BLACK) { m.transportControls.skipToPrevious() },
                Triple(if (playing(m)) "❚❚" else "▶", Color.BLACK) { if (playing(m)) m.transportControls.pause() else m.transportControls.play() },
                Triple("⏭", Color.BLACK) { m.transportControls.skipToNext() }), 24f)
        } else if (locked) header(null, "Kilitli", "Dosya rafı gizli")
        else shelf()
    }

    private fun shelf() {
        val files = Shelf.files(this)
        header(null, "Dosya Rafı", if (files.isEmpty()) "Paylaş menüsünden dosya ekle" else "Basılı tutup sürükle")
        val strip = LinearLayout(this)
        files.take(12).forEach { f ->
            val tile = text("📄\n${Shelf.title(f)}", 12f).apply {
                gravity = Gravity.CENTER
                maxLines = 3
                setPadding(dp(6), dp(10), dp(6), dp(10))
                background = GradientDrawable().apply { setColor(Color.rgb(44, 44, 46)); cornerRadius = dp(18).toFloat() }
                setOnClickListener { collapse(); Shelf.open(this@IslandService, f) }
                setOnLongClickListener { v ->
                    val data = ClipData.newUri(contentResolver, Shelf.title(f), Shelf.uri(this@IslandService, f))
                    v.startDragAndDrop(data, View.DragShadowBuilder(v), null, View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
                    handler.postDelayed({ collapse() }, 200)
                    true
                }
            }
            strip.addView(tile, LinearLayout.LayoutParams(dp(88), dp(92)).apply { rightMargin = dp(8) })
        }
        panel.addView(HorizontalScrollView(this).apply { setPadding(0, dp(10), 0, 0); addView(strip) })
        buttons(listOf(Triple("Uygulamayı Aç", Color.rgb(44, 44, 46)) {
            collapse(); startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }))
    }

    private fun buttons(items: List<Triple<String, Int, () -> Unit>>, size: Float = 14f) {
        val line = LinearLayout(this).apply { setPadding(0, dp(10), 0, 0) }
        items.forEach { (name, color, action) ->
            val button = text(name, size).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { setColor(color); cornerRadius = dp(22).toFloat() }
                setOnClickListener { action() }
            }
            line.addView(button, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        }
        panel.addView(line)
    }

    private fun expand() {
        expanded = true; panelKey = ""; render()
        panel.alpha = 0f
        panel.animate().alpha(1f).setStartDelay(100).setDuration(220).start()
    }

    private fun openCurrent() {
        val n = current()
        if (n != null) send(n.notification.contentIntent)
        else media()?.sessionActivity?.let { send(it) } ?: expand()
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

    private fun flash(start: String, end: String, color: Int) {
        flash = Triple(start, end, color); render()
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

    private fun rounded(view: ImageView, radius: Int) = view.apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) = outline.setRoundRect(0, 0, v.width, v.height, dp(radius).toFloat())
        }
        clipToOutline = true
    }

    private fun text(value: CharSequence, size: Float) = TextView(this).apply { text = value; textSize = size; setTextColor(Color.WHITE); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        animator?.cancel()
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
