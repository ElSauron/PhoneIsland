package com.elsauron.phoneisland

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import android.view.View
import android.widget.*
import androidx.core.content.ContextCompat
import java.io.File

class MainActivity : Activity() {
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) handle(intent)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handle(intent) }
    override fun onResume() { super.onResume(); refresh() }

    @Suppress("DEPRECATION")
    private fun handle(i: Intent) {
        val uris: List<Uri> = when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> return
        }
        if (uris.isNotEmpty()) import(uris)
        else i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { Shelf.saveText(this, it); refresh() }
    }

    private fun import(uris: List<Uri>) {
        toast("Kaydediliyor…")
        Thread {
            val ok = uris.count { Shelf.import(applicationContext, it) }
            runOnUiThread { toast("$ok/${uris.size} dosya kaydedildi"); refresh() }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK || data == null) return
        val clip = data.clipData
        val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        import(uris)
    }

    private fun render() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        fun button(t: String, action: () -> Unit) = root.addView(Button(this).apply { text = t; setOnClickListener { action() } })
        root.addView(TextView(this).apply { text = "PhoneIsland"; textSize = 28f })
        button("Ada iznini ver") { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        button("Bildirimleri adada göster (izin)") { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        button("Adayı başlat") {
            if (Settings.canDrawOverlays(this)) ContextCompat.startForegroundService(this, Intent(this, IslandService::class.java))
            else toast("Önce ada iznini ver")
        }
        button("Adayı durdur") { prefs().edit().putBoolean("enabled", false).apply(); stopService(Intent(this, IslandService::class.java)) }
        button("Dosya ekle") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 2)
        }
        button("Panodaki metni kaydet") {
            val text = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(this)
            if (text.isNullOrEmpty()) toast("Pano boş") else { Shelf.saveText(this, text); refresh() }
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun refresh() {
        list.removeAllViews()
        val files = Shelf.files(this)
        list.addView(TextView(this).apply { text = "DOSYA RAFI (${files.size}) — dokun: aç, basılı tut: sürükle"; setPadding(0, 24, 0, 16) })
        files.forEach { f ->
            list.addView(TextView(this).apply {
                text = "${Shelf.title(f)}\n${Formatter.formatShortFileSize(context, f.length())}"; textSize = 15f; setPadding(0, 20, 0, 4)
                setOnClickListener { Shelf.open(context, f) }
                setOnLongClickListener { drag(it, f); true }
            })
            val row = LinearLayout(this)
            row.addView(Button(this).apply { text = "Paylaş"; setOnClickListener { Shelf.share(context, f) } })
            row.addView(Button(this).apply { text = "Sil"; setOnClickListener { confirmDelete(f) } })
            list.addView(row)
        }
    }

    private fun drag(v: View, f: File) {
        val data = ClipData.newUri(contentResolver, Shelf.title(f), Shelf.uri(this, f))
        v.startDragAndDrop(data, View.DragShadowBuilder(v), null, View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
    }

    private fun confirmDelete(f: File) {
        AlertDialog.Builder(this).setMessage("${Shelf.title(f)} silinsin mi?")
            .setPositiveButton("Sil") { _, _ -> f.delete(); refresh() }.setNegativeButton("Vazgeç", null).show()
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
