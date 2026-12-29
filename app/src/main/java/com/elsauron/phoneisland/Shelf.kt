package com.elsauron.phoneisland

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

object Shelf {
    fun folder(c: Context) = File(c.filesDir, "island_files").apply { mkdirs() }
    fun files(c: Context): List<File> = folder(c).listFiles()?.filter { !it.name.endsWith(".part") }?.sortedByDescending { it.lastModified() } ?: emptyList()
    fun title(f: File) = f.name.substringAfter('_')
    private fun target(c: Context, name: String): File {
        val safe = name.replace(Regex("[^\\p{L}\\p{N}._ ()-]"), "_").takeLast(60)
        return File(folder(c), "${System.nanoTime()}_$safe")
    }

    fun import(c: Context, uri: Uri): Boolean {
        var part: File? = null
        return try {
            val name = c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment ?: "dosya"
            val out = target(c, name)
            val tmp = File(out.path + ".part").also { part = it }
            c.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            tmp.renameTo(out)
        } catch (_: Exception) { part?.delete(); false }
    }

    fun saveText(c: Context, text: CharSequence) = target(c, "not.txt").writeText(text.toString())

    fun uri(c: Context, f: File): Uri = FileProvider.getUriForFile(c, "${c.packageName}.files", f)
    fun mime(f: File) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"

    fun open(c: Context, f: File) = launch(c, Intent(Intent.ACTION_VIEW).setDataAndType(uri(c, f), mime(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))

    fun share(c: Context, f: File) {
        val send = Intent(Intent.ACTION_SEND).setType(mime(f)).putExtra(Intent.EXTRA_STREAM, uri(c, f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(title(f), uri(c, f))
        launch(c, Intent.createChooser(send, "Dosyayı gönder"))
    }

    private fun launch(c: Context, i: Intent) {
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { Toast.makeText(c, "Bu dosyayı açacak uygulama yok", Toast.LENGTH_SHORT).show() }
    }
}
