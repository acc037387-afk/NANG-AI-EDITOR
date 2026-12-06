package vn.nang.aieditor.core

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import vn.nang.aieditor.ai.MediaAsset
import vn.nang.aieditor.editor.MediaProbe
import java.io.File

/**
 * Bản sao media người dùng chọn, lưu trong filesDir/media để engine đọc bằng đường dẫn thật.
 */
class MediaLibrary(private val context: Context) {

    private val dir = File(context.filesDir, "media").apply { mkdirs() }
    private val indexFile = File(context.filesDir, "media_index.json")

    fun list(): List<MediaAsset> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(indexFile.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val path = o.optString("uri")
                if (!File(path).exists()) return@mapNotNull null
                MediaAsset(
                    name = o.optString("name"),
                    uri = path,
                    durationMs = o.optLong("durationMs"),
                    width = o.optInt("width"),
                    height = o.optInt("height"),
                    hasAudio = o.optBoolean("hasAudio")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun add(uri: Uri): Result<MediaAsset> = runCatching {
        val resolver = context.contentResolver
        val displayName = queryName(uri) ?: "video_${System.currentTimeMillis()}.mp4"
        val safe = displayName.replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
        val target = File(dir, "${System.currentTimeMillis()}_$safe")
        // Chặn trường hợp copy video 4K vài GB làm đầy bộ nhớ trong rồi app chết.
        val free = dir.usableSpace
        if (free in 1 until 200L * 1024 * 1024) {
            error("Bộ nhớ trong chỉ còn ${free / 1024 / 1024} MB, cần thêm dung lượng để nhập video")
        }
        resolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { input.copyTo(it) }
        } ?: error("Không mở được media đã chọn")
        val info = MediaProbe.probe(target.absolutePath)
        val asset = MediaAsset(
            name = displayName,
            uri = target.absolutePath,
            durationMs = info.durationMs,
            width = info.width,
            height = info.height,
            hasAudio = info.hasAudio
        )
        val current = list().toMutableList()
        current.add(asset)
        persist(current)
        asset
    }

    fun addPath(path: String): Result<MediaAsset> = runCatching {
        val file = File(path)
        require(file.exists()) { "File không tồn tại" }
        val target = File(dir, "${System.currentTimeMillis()}_${file.name}")
        if (file.absolutePath != target.absolutePath) file.copyTo(target, overwrite = true)
        val info = MediaProbe.probe(target.absolutePath)
        val asset = MediaAsset(file.name, target.absolutePath, info.durationMs, info.width, info.height, info.hasAudio)
        persist(list() + asset)
        asset
    }

    fun remove(asset: MediaAsset) {
        runCatching { File(asset.uri).delete() }
        persist(list().filterNot { it.uri == asset.uri })
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
        persist(emptyList())
    }

    private fun persist(items: List<MediaAsset>) {
        val arr = JSONArray()
        items.forEach { a ->
            arr.put(
                JSONObject()
                    .put("name", a.name)
                    .put("uri", a.uri)
                    .put("durationMs", a.durationMs)
                    .put("width", a.width)
                    .put("height", a.height)
                    .put("hasAudio", a.hasAudio)
            )
        }
        indexFile.writeText(arr.toString())
    }

    private fun queryName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }
}
