package com.ju78young.tdworklog.pdf

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import com.ju78young.tdworklog.data.LogDb
import java.io.File

/**
 * 만든 PDF 를 기기 문서 폴더에 두고, 안드로이드 공유 시트로 바로 보낼 수 있게 한다.
 * 안드로이드 10(Q) 부터는 「다운로드」 폴더에도 한 부 더 넣어 파일 앱에서 찾을 수 있게 한다.
 */
object PdfSave {

    fun dir(activity: Activity): File {
        val base = activity.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: activity.filesDir
        return File(base, "pdf").apply { mkdirs() }
    }

    fun singleFileName(title: String, date: String): String {
        val d = if (date.length >= 10) date.take(10) else PdfExporter.stamp().substring(0, 10)
        return "TD업무일지_${d}_${PdfExporter.safeName(title).ifEmpty { "일지" }}.pdf"
    }

    fun bookFileName(): String = "TD업무일지_전체_${PdfExporter.stamp()}.pdf"

    /** 다운로드 폴더에도 복사한다(Q 이상). 실패해도 앱 문서 폴더 사본은 남는다. */
    fun copyToDownloads(activity: Activity, file: File): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TD업무일지")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = activity.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (t: Throwable) {
            false
        }
    }

    fun share(activity: Activity, file: File) {
        try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(send, "PDF 보내기"))
        } catch (t: Throwable) {
            Toast.makeText(activity, "공유 창을 열 수 없습니다", Toast.LENGTH_SHORT).show()
        }
    }

    fun open(activity: Activity, file: File) {
        try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/pdf")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivity(view)
        } catch (t: Throwable) {
            Toast.makeText(activity, "PDF 를 열 수 있는 앱이 없습니다", Toast.LENGTH_SHORT).show()
        }
    }
}

/** 화면에서 PDF 내보내기를 실행하고 결과를 알려 준다. */
object PdfExportFlow {

    fun single(activity: Activity, entryId: Long) {
        val db = LogDb.get(activity)
        val entry = db.get(entryId) ?: return
        val file = File(PdfSave.dir(activity), PdfSave.singleFileName(entry.title, entry.date))
        Toast.makeText(activity, "PDF 만드는 중…", Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching { PdfExporter(activity, db).exportEntry(entryId, file) }.getOrNull()
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (result == null) {
                    Toast.makeText(activity, "PDF 를 만들지 못했습니다", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                after(activity, result)
            }
        }.start()
    }

    fun book(activity: Activity) {
        val db = LogDb.get(activity)
        if (db.list("", com.ju78young.tdworklog.data.Categories.ALL).isEmpty()) {
            Toast.makeText(activity, "내보낼 일지가 없습니다. 먼저 일지를 적어 주세요", Toast.LENGTH_LONG).show()
            return
        }
        val file = File(PdfSave.dir(activity), PdfSave.bookFileName())
        Toast.makeText(activity, "PDF 만드는 중… (사진이 많으면 조금 걸립니다)", Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching { PdfExporter(activity, db).exportAll(file) }.getOrNull()
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (result == null) {
                    Toast.makeText(activity, "PDF 를 만들지 못했습니다", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                after(activity, result)
            }
        }.start()
    }

    private fun after(activity: Activity, result: PdfExporter.Result) {
        val saved = PdfSave.copyToDownloads(activity, result.file)
        val where = if (saved) "다운로드/TD업무일지" else "앱 문서 폴더(pdf)"
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("PDF 를 만들었습니다")
            .setMessage(
                "${result.file.name}\n" +
                    "일지 ${result.entries}건 · ${result.pages}쪽\n" +
                    "저장 위치: $where"
            )
            .setPositiveButton("공유") { _, _ -> PdfSave.share(activity, result.file) }
            .setNeutralButton("열기") { _, _ -> PdfSave.open(activity, result.file) }
            .setNegativeButton("닫기", null)
            .show()
    }
}
