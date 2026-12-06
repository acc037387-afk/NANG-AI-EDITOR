package vn.nang.aieditor.editor

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

object OutputStore {

    fun outputDir(context: Context): File {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "NANG AI EDITOR")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun workDir(context: Context): File {
        val dir = File(context.cacheDir, "render")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /** Lưu video vào thư viện (Movies/NANG AI EDITOR) và trả về Uri công khai. */
    fun publishVideo(context: Context, file: File, displayName: String): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/NANG AI EDITOR")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            return try {
                resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                    ?: throw IllegalStateException("Không mở được output stream của MediaStore")
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } catch (e: Exception) {
                // Không để lại một dòng IS_PENDING=1 vĩnh viễn (file vô hình trong thư viện).
                runCatching { resolver.delete(uri, null, null) }
                null
            }
        }
        val target = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
            "NANG AI EDITOR"
        )
        if (!target.exists()) target.mkdirs()
        val dest = File(target, displayName)
        file.copyTo(dest, overwrite = true)
        android.media.MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
        return Uri.fromFile(dest)
    }

    fun publishText(context: Context, file: File, displayName: String, mime: String): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = if (mime.startsWith("text")) {
                MediaStore.Downloads.EXTERNAL_CONTENT_URI
            } else MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/NANG AI EDITOR")
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(collection, values) ?: return null
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            return uri
        }
        val target = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "NANG AI EDITOR"
        )
        if (!target.exists()) target.mkdirs()
        val dest = File(target, displayName)
        file.copyTo(dest, overwrite = true)
        return Uri.fromFile(dest)
    }

    fun sanitize(name: String): String {
        val base = name.trim().ifBlank { "nang-video" }
            .replace(Regex("[^\\p{L}\\p{N} _-]"), "")
            .replace(" ", "-")
            .take(48)
        return if (base.isBlank()) "nang-video" else base
    }
}
