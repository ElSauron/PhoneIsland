package com.elsauron.phoneisland

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.*
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class IslandService : Service() {
    private lateinit var windowManager: WindowManager
    private var island: View? = null
    private var expanded = false
    private lateinit var params: WindowManager.LayoutParams

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (island == null) showIsland()
        return START_STICKY
    }

    private fun showIsland() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(18, 9, 18, 9)
            background = GradientDrawable().apply { setColor(Color.BLACK); cornerRadius = 90f }
        }
        val title = TextView(this).apply { text = "●  PhoneIsland"; setTextColor(Color.WHITE); textSize = 13f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER }
        root.addView(title)
        val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = View.GONE; setPadding(4,12,4,4) }
        details.addView(TextView(this).apply { text = "Dosya rafı hazır"; setTextColor(0xFFCEBEFF.toInt()); textSize = 13f; gravity = Gravity.CENTER })
        details.addView(TextView(this).apply { text = "PhoneIsland'ı açarak paylaşılan dosyalarını yönet."; setTextColor(Color.LTGRAY); textSize = 11f; gravity = Gravity.CENTER; setPadding(0,8,0,8) })
        details.addView(TextView(this).apply {
            text = "UYGULAMAYI AÇ"; setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER
            setPadding(16,10,16,10)
            background = GradientDrawable().apply { setColor(0xFF6546C7.toInt()); cornerRadius = 40f }
            setOnClickListener { startActivity(Intent(this@IslandService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        })
        root.addView(details)
        title.setOnClickListener {
            expanded = !expanded
            details.visibility = if (expanded) View.VISIBLE else View.GONE
            params.width = if (expanded) dp(260) else dp(148)
            params.height = WindowManager.LayoutParams.WRAP_CONTENT
            windowManager.updateViewLayout(root, params)
        }
        root.setOnTouchListener(object : View.OnTouchListener {
            var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> { downX = event.rawX; downY = event.rawY; startX = params.x; startY = params.y; moved = false; return true }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX-downX).toInt(); val dy = (event.rawY-downY).toInt()
                        if (kotlin.math.abs(dx)+kotlin.math.abs(dy)>8) moved = true
                        params.x = startX-dx; params.y = startY+dy
                        windowManager.updateViewLayout(root, params); return true
                    }
                    MotionEvent.ACTION_UP -> { if (!moved) title.performClick(); return true }
                }
                return false
            }
        })
        params = WindowManager.LayoutParams(dp(148), WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        params.y = dp(8)
        windowManager.addView(root, params)
        island = root
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { island?.let { windowManager.removeView(it) }; island = null; super.onDestroy() }
}
