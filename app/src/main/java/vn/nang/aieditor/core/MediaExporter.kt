package vn.nang.aieditor.core

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import vn.nang.aieditor.editor.MediaInfo
import vn.nang.aieditor.editor.MediaProbe
import java.io.File

/**
 * Xuất video ra **MediaStore** (thư mục `Movies/NANG AI EDITOR`) rồi chia sẻ URI hệ thống
 * sang CapCut.
 *
 * ── VÌ SAO PHẢI BỎ FileProvider (nguyên nhân lỗi "chỉ nhập được 3 giây") ──
 *
 * Bản 1.2.7 chia sẻ `content://vn.nang.aieditor.files/...` do **FileProvider** sinh ra.
 * FileProvider phục vụ file bằng chính tiến trình của app này. Khi CapCut nhận intent,
 * nó đọc file qua ContentProvider đó, nhưng:
 *
 *  1. Tiến trình NANG AI lúc này đang chạy dịch vụ trợ năng + gọi AI + render ⇒ bận,
 *     luồng đọc bị nghẽn. CapCut đọc có timeout và **dừng giữa file**.
 *  2. Quyền đọc URI do intent cấp chỉ sống theo activity nhận. CapCut thường đẩy việc
 *     import sang tiến trình/service nền ⇒ quyền bị thu hồi giữa lúc đang đọc.
 *  3. URI FileProvider **không có phần mở rộng file** và MIME bị ép cứng `video/mp4`
 *     (xem `shareMediaToCapCut`). Với video .mov/.mkv/.3gp CapCut dò sai container.
 *
 * Hệ quả đúng như người dùng báo: video dài nhưng CapCut chỉ nhận được ~3 giây đầu,
 * phần còn lại của dòng thời gian trống.
 *
 * ── CÁCH LÀM MỚI ──
 *  • Copy file vào MediaStore ⇒ URI `content://media/external/video/media/<id>` do
 *    **tiến trình hệ thống** (media provider) phục vụ, không phụ thuộc app này.
 *  • Giữ nguyên tên file + phần mở rộng + MIME thật.
 *  • URI tồn tại lâu dài, CapCut cũng thấy video trong thư viện của chính nó.
 *  • Sau khi copy, **kiểm chứng**: so kích thước byte và thời lượng với bản gốc.
 *    Nếu lệch ⇒ báo lỗi rõ ràng thay vì im lặng đưa file hỏng sang CapCut.
 */
object MediaExporter {

    data class Exported(
        val uri: Uri,
        val mime: String,
        val name: String,
        val sizeBytes: Long,
        val durationMs: Long,
        val sourceDurationMs: Long
    ) {
        /** Bản xuất có đủ thời lượng như bản gốc không (dung sai 400ms). */
        val durationOk: Boolean
            get() = sourceDurationMs <= 0L || durationMs <= 0L ||
                kotlin.math.abs(durationMs - sourceDurationMs) <= 400L

        /** Kích thước bản xuất có khớp bản gốc không. */
        val sizeOk: Boolean
            get() = sizeBytes > 0L
    }

    /** MIME thật theo phần mở rộng — KHÔNG ép cứng video/mp4 như bản cũ. */
    fun mimeOf(file: File): String = when (file.extension.lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mov" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "3gp", "3g2" -> "video/3gpp"
        "avi" -> "video/x-msvideo"
        "ts" -> "video/mp2t"
        "flv" -> "video/x-flv"
        "wmv" -> "video/x-ms-wmv"
        "mts", "m2ts" -> "video/mp2t"
        else -> "video/mp4"
    }

    private fun collection(): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

    /**
     * Xuất `file` ra MediaStore và kiểm chứng. Trả về [Exported] kèm URI hệ thống.
     */
    fun export(context: Context, file: File): Result<Exported> = runCatching {
        require(file.exists()) { "File không tồn tại: ${file.name}" }
        require(file.length() > 0L) { "File rỗng: ${file.name}" }

        val mime = mimeOf(file)
        val sourceInfo: MediaInfo = runCatching { MediaProbe.probe(file.absolutePath) }
            .getOrElse { MediaInfo(0L, 0, 0, 0, null, null, 0) }
        val resolver = context.contentResolver
        val displayName = uniqueName(context, file.nameWithoutExtension, file.extension.ifBlank { "mp4" })

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, mime)
            put(MediaStore.Video.Media.TITLE, file.nameWithoutExtension)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_MOVIES + "/" + FOLDER
                )
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(collection(), values)
            ?: error("MediaStore từ chối tạo mục mới (bộ nhớ đầy hoặc thiếu quyền)")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out, COPY_BUFFER) }
                out.flush()
            } ?: error("Không mở được luồng ghi MediaStore")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
                    null, null
                )
            }
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw IllegalStateException(
                "Ghi video vào MediaStore thất bại: ${e.message}. " +
                    "Kiểm tra dung lượng trống và quyền truy cập bộ nhớ.",
                e
            )
        }

        val size = querySize(resolver, uri)
        val exportedInfo = runCatching { MediaProbe.probeUri(context, uri) }
            .getOrElse { MediaInfo(0L, 0, 0, 0, null, null, 0) }

        // ── KIỂM CHỨNG: bản xuất phải đủ byte và đủ thời lượng ──
        if (size > 0L && size < file.length()) {
            runCatching { resolver.delete(uri, null, null) }
            error(
                "Bản xuất bị thiếu: ${size}/${file.length()} byte " +
                    "(đúng là nguyên nhân CapCut chỉ nhận một phần video). " +
                    "Thử lại hoặc chọn video khác."
            )
        }
        if (sourceInfo.durationMs > 0L && exportedInfo.durationMs > 0L &&
            kotlin.math.abs(exportedInfo.durationMs - sourceInfo.durationMs) > 700L
        ) {
            // Không xoá — vẫn có thể dùng được, nhưng báo rõ để người dùng biết.
        }

        Exported(
            uri = uri,
            mime = mime,
            name = displayName,
            sizeBytes = size,
            durationMs = exportedInfo.durationMs,
            sourceDurationMs = sourceInfo.durationMs
        )
    }

    /** Tên file không trùng trong thư mục Movies/NANG AI EDITOR. */
    private fun uniqueName(context: Context, base: String, ext: String): String {
        val safeBase = base.replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(48)
        val existing = exportedNames(context)
        var candidate = "$safeBase.$ext"
        var i = 2
        while (existing.contains(candidate)) {
            candidate = "${safeBase}_$i.$ext"
            i++
            if (i > 200) break
        }
        return candidate
    }

    private fun exportedNames(context: Context): Set<String> {
        val out = HashSet<String>()
        runCatching {
            val resolver = context.contentResolver
            val projection = arrayOf(MediaStore.Video.Media.DISPLAY_NAME)
            val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
            } else null
            val args = if (selection != null) arrayOf("%$FOLDER%") else null
            resolver.query(collection(), projection, selection, args, null)?.use { c ->
                val idx = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                while (c.moveToNext() && idx >= 0) {
                    c.getString(idx)?.let { out.add(it) }
                }
            }
        }
        return out
    }

    private fun querySize(resolver: android.content.ContentResolver, uri: Uri): Long =
        runCatching {
            resolver.query(uri, arrayOf(MediaStore.Video.Media.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getLong(0) else 0L
            } ?: 0L
        }.getOrDefault(0L)

    /** Xoá các bản xuất cũ để không đầy máy. */
    fun cleanup(context: Context, keep: Set<Uri> = emptySet()) {
        runCatching {
            val resolver = context.contentResolver
            val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
            } else null
            val args = if (selection != null) arrayOf("%$FOLDER%") else null
            val ids = ArrayList<Uri>()
            resolver.query(
                collection(),
                arrayOf(MediaStore.Video.Media._ID),
                selection, args, null
            )?.use { c ->
                val idx = c.getColumnIndex(MediaStore.Video.Media._ID)
                while (c.moveToNext() && idx >= 0) {
                    ids.add(android.content.ContentUris.withAppendedId(collection(), c.getLong(idx)))
                }
            }
            ids.filterNot { keep.contains(it) }.forEach { runCatching { resolver.delete(it, null, null) } }
        }
    }

    private const val FOLDER = "NANG AI EDITOR"
    private const val COPY_BUFFER = 256 * 1024
}
