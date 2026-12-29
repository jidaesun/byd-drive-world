package kr.mydolphin.app.report

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 결과를 Download/MyDolphin 폴더에 텍스트와 ZIP(텍스트+사진)으로 저장한다. 어디로도 전송하지 않는다. */
object Exporter {
    class Saved(val text: Uri, val zip: Uri, val baseName: String)

    fun save(context: Context, stamp: String, text: String, images: List<File>): Saved {
        val base = "dolphin-diag-$stamp"
        val bytes = text.toByteArray()
        val txt = write(context, "$base.txt", "text/plain") { it.write(bytes) }
        val zip = write(context, "$base.zip", "application/zip") { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("$base.txt")); z.write(bytes); z.closeEntry()
                for (f in images) { z.putNextEntry(ZipEntry(f.name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
            }
        }
        return Saved(txt, zip, base)
    }

    private fun write(context: Context, name: String, mime: String, body: (OutputStream) -> Unit): Uri {
        val cr = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MyDolphin")
        }
        val uri = checkNotNull(cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)) { "저장 위치를 만들 수 없음" }
        try {
            checkNotNull(cr.openOutputStream(uri)) { "파일을 열 수 없음" }.use(body)
        } catch (e: Exception) {
            cr.delete(uri, null, null)
            throw e
        }
        return uri
    }
}
