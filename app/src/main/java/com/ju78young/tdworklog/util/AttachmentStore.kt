package com.ju78young.tdworklog.util

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.util.Locale

/**
 * 일반 파일(PDF·HWP·DOCX·XLSX·TXT·ZIP 등) 첨부 보관소.
 *
 * 기기 밖(다운로드·드라이브·카카오톡 등)에서 고른 파일을 앱 안 전용 폴더
 * `filesDir/attachments/` 로 복사하고, 원본 파일명과 확장자를 그대로 둔다.
 * 같은 이름이 이미 있으면 `이름 (2).pdf` 처럼 번호를 붙여 원본을 지우지 않는다.
 * 파일은 이 기기 안에만 있고, 백업 zip 과 드라이브 백업에만 함께 담긴다.
 */
object AttachmentStore {

    private const val DIR = "attachments"

    /** 고른 파일을 옮겨 담은 결과 — DB 에 넣기 전까지의 값 */
    data class Imported(val name: String, val mime: String, val size: Long, val path: String)

    private val MIME_BY_EXT = mapOf(
        "pdf" to "application/pdf",
        "hwp" to "application/x-hwp",
        "hwpx" to "application/vnd.hancom.hwpx",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "txt" to "text/plain",
        "csv" to "text/csv",
        "zip" to "application/zip",
        "7z" to "application/x-7z-compressed",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "mp4" to "video/mp4",
        "mp3" to "audio/mpeg"
    )

    fun dir(ctx: Context): File = File(ctx.filesDir, DIR).apply { mkdirs() }

    fun fileFor(ctx: Context, path: String): File = File(dir(ctx), path)

    /** 확장자로 알 수 있는 형식. 모르면 application/octet-stream */
    fun mimeFor(name: String, provided: String? = null): String {
        val given = (provided ?: "").trim()
        if (given.isNotEmpty() && given != "application/octet-stream") return given
        val ext = name.substringAfterLast('.', "").lowercase(Locale.KOREA)
        return MIME_BY_EXT[ext] ?: "application/octet-stream"
    }

    /** 확장자로 외부 앱이 알아보기 쉬운 형식 이름 (HWP 는 한글 뷰어가 application/x-hwp 를 쓴다) */
    fun mimeForExt(name: String): String =
        MIME_BY_EXT[name.substringAfterLast('.', "").lowercase(Locale.KOREA)] ?: "*/*"

    /**
     * 문서 선택기에서 받은 Uri 를 앱 첨부 폴더로 복사한다.
     * 이름·크기·형식은 제공자(ContentResolver)가 주는 값을 먼저 쓰고, 없으면 파일에서 짐작한다.
     */
    fun importUri(ctx: Context, uri: Uri): Imported? {
        return try {
            var displayName = ""
            var size = -1L
            ctx.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (ni >= 0 && !c.isNull(ni)) displayName = c.getString(ni)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }

            val rawName = displayName.ifBlank {
                uri.lastPathSegment?.substringAfterLast('/') ?: "첨부파일"
            }
            val safe = safeFileName(rawName)
            val target = uniqueFile(ctx, safe)

            val input = ctx.contentResolver.openInputStream(uri) ?: return null
            input.use { i -> target.outputStream().use { o -> i.copyTo(o) } }
            if (target.length() <= 0L) {
                target.delete()
                return null
            }

            val mime = mimeFor(safe, ctx.contentResolver.getType(uri))
            Imported(
                // 같은 이름이 있어 「이름 (2)」로 비켜 갔으면 목록에서도 그 이름으로 보여 준다
                name = target.name,
                mime = mime,
                size = if (size > 0) size else target.length(),
                path = target.name
            )
        } catch (t: Throwable) {
            null
        }
    }

    /** 이미 파일이 된 첨부를 보관 폴더로 옮긴다(백업 복원 등) */
    fun importFile(ctx: Context, src: File, name: String = src.name): Imported? {
        if (!src.exists() || src.length() <= 0L) return null
        return try {
            val safe = safeFileName(name)
            val target = uniqueFile(ctx, safe)
            src.copyTo(target, overwrite = false)
            Imported(target.name, mimeFor(target.name), target.length(), target.name)
        } catch (t: Throwable) {
            null
        }
    }

    fun delete(ctx: Context, path: String) {
        if (path.isBlank()) return
        runCatching { fileFor(ctx, path).delete() }
    }

    /** 파일 이름에 쓸 수 없는 글자·경로 구분자를 지운다. 이름이 비면 기본 이름. */
    fun safeFileName(raw: String): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]"), "_")
            .trim()
            .trimStart('.')
        if (cleaned.isEmpty()) return "첨부파일"
        return if (cleaned.length > 120) {
            val ext = cleaned.substringAfterLast('.', "")
            val base = cleaned.substringBeforeLast('.', cleaned).take(100)
            if (ext.isEmpty()) base else "$base.$ext"
        } else cleaned
    }

    /** 같은 이름이 있으면 「이름 (2).확장자」 로 비켜 간다. */
    private fun uniqueFile(ctx: Context, name: String): File {
        val dir = dir(ctx)
        val direct = File(dir, name)
        if (!direct.exists()) return direct
        val ext = name.substringAfterLast('.', "")
        val base = if (ext.isEmpty()) name else name.substringBeforeLast('.')
        var n = 2
        while (n < 1000) {
            val candidate = File(dir, if (ext.isEmpty()) "$base ($n)" else "$base ($n).$ext")
            if (!candidate.exists()) return candidate
            n++
        }
        return File(dir, "${System.currentTimeMillis()}_$name")
    }
}
