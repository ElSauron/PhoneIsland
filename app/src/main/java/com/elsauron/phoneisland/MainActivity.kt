package com.elsauron.phoneisland

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private val folder by lazy { File(filesDir, "island_files").apply { mkdirs() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncoming(intent)
        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
        render()
    }

    private fun handleIncoming(intent: Intent?) {
        if (intent == null) return
        val uris = ArrayList<Uri>()
        if (intent.action == Intent.ACTION_SEND) {
            (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris.add(it) }
            if (uris.isEmpty()) intent.data?.let { uris.add(it) }
        } else if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
        }
        uris.forEach { uri ->
            try {
                val name = queryName(uri) ?: "dosya_${System.currentTimeMillis()}"
                val safe = name.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80)
                val target = File(folder, "${System.currentTimeMillis()}_${safe}")
                contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            } catch (_: Exception) { }
        }
    }

    private fun queryName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (_: Exception) { null }

    private fun render() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 28, 24, 24); setBackgroundColor(0xFF101014.toInt()) }
        root.addView(TextView(this).apply { text = "PhoneIsland"; textSize = 28f; setTextColor(-1) })
        root.addView(TextView(this).apply { text = "Android için genişletilebilir ada ve dosya rafı"; textSize = 14f; setTextColor(0xFFB9B9C4.toInt()); setPadding(0,8,0,20) })
        status = TextView(this).apply { setTextColor(-1); textSize = 14f }
        root.addView(status)
        val permission = Button(this).apply { text = "Ada iznini ver"; setOnClickListener { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } }
        root.addView(permission)
        root.addView(Button(this).apply { text = "Dynamic Island'ı başlat"; setOnClickListener { if (Settings.canDrawOverlays(this@MainActivity)) { startService(Intent(this@MainActivity, IslandService::class.java)); status.text = "Ada çalışıyor" } else status.text = "Önce ada iznini vermelisin." } })
        root.addView(Button(this).apply { text = "Ada'yı durdur"; setOnClickListener { stopService(Intent(this@MainActivity, IslandService::class.java)); status.text = "Ada durduruldu" } })
        root.addView(TextView(this).apply { text = "DOSYA RAFI"; textSize = 16f; setTextColor(0xFFB7A4FF.toInt()); setPadding(0,24,0,8) })
        root.addView(TextView(this).apply { text = "Başka uygulamada Paylaş > PhoneIsland seçerek dosya ekleyebilirsin."; setTextColor(0xFFB9B9C4.toInt()); textSize = 13f })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        refreshFiles()
    }

    private fun refreshFiles() {
        list.removeAllViews()
        val files = folder.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
        status.text = "Dosya rafında ${files.size} öğe var"
        files.forEach { file ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0,10,0,10) }
            row.addView(TextView(this).apply { text = file.name.substringAfter('_', file.name); setTextColor(-1); textSize = 14f }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Button(this).apply { text = "Paylaş"; setOnClickListener { shareFile(file) } })
            row.addView(Button(this).apply { text = "Sil"; setOnClickListener { file.delete(); refreshFiles() } })
            list.addView(row)
        }
    }

    private fun shareFile(file: File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", file)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "*/*"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Dosyayı gönder"))
    }
}
