package com.ju78young.tdworklog.pdf

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import com.ju78young.tdworklog.data.LogAttachment
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.settings.AppPrefs
import com.ju78young.tdworklog.util.AttachmentStore
import com.ju78young.tdworklog.util.FileOpener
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

    /**
     * PDF 를 다른 앱(삼성 노트·드라이브 PDF·아크로벳 등)으로 바로 열기.
     * FileProvider content:// URI + 읽기 허용 + 선택창을 쓴다.
     */
    fun open(activity: Activity, file: File): Boolean =
        FileOpener.open(activity, file, "application/pdf", "PDF 열기")

    /** 카카오톡·메일·드라이브 등으로 PDF 보내기(첨부 없이) */
    fun share(activity: Activity, file: File): Boolean =
        FileOpener.share(activity, file, "application/pdf", "PDF 보내기")

    /** PDF 파일 이름에서 ZIP 이름을 만든다 — TD업무일지_날짜_제목.zip */
    fun zipNameFor(pdfName: String): String =
        (if (pdfName.endsWith(".pdf", ignoreCase = true)) pdfName.dropLast(4) else pdfName) + ".zip"

    /**
     * 공유를 누를 때 일지에 일반 첨부 파일이 있으면 먼저 방법을 물어본다.
     * 1) PDF만  2) ZIP 묶음 하나로(카톡 추천)  3) 여러 파일 각각
     * 첨부가 없으면 묻지 않고 바로 PDF 만 보낸다.
     */
    fun shareWithAttachments(activity: Activity, file: File, attachments: List<LogAttachment>) {
        if (attachments.isEmpty()) {
            share(activity, file)
            return
        }
        val choices = arrayOf(
            "PDF만 공유",
            "PDF + 첨부파일 한 번에 공유 (ZIP 묶음 · 카톡 추천)",
            "여러 파일 각각 공유 (메일·드라이브용)"
        )
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("어떻게 보낼까요? · 첨부 ${attachments.size}개")
            .setItems(choices) { _, which -> onShareChoice(activity, which, file, attachments) }
            .setNegativeButton("취소", null)
            .show()
    }

    /** 고른 공유 방법 실행 — 0 PDF만 · 1 ZIP 묶음 · 2 여러 파일 각각 */
    fun onShareChoice(activity: Activity, which: Int, pdf: File, attachments: List<LogAttachment>): Boolean =
        when (which) {
            0 -> share(activity, pdf)
            1 -> shareZip(activity, pdf, attachments)
            else -> shareEach(activity, pdf, attachments)
        }

    /**
     * PDF + 첨부 파일을 ZIP 하나로 묶어 보낸다 (ACTION_SEND · application/zip).
     * 파일 이름이 깨지지 않도록 UTF-8 ZIP 으로 만들어 캐시에 두었다가 공유한다.
     */
    fun shareZip(activity: Activity, pdf: File, attachments: List<LogAttachment>): Boolean {
        val zip = buildZip(activity, pdf, attachments) ?: run {
            Toast.makeText(activity, "ZIP 을 만들지 못했습니다", Toast.LENGTH_SHORT).show()
            return false
        }
        return FileOpener.share(activity, zip, "application/zip", "ZIP 으로 보내기")
    }

    /** PDF + 첨부 파일들을 ZIP 하나로 묶는다. 이름은 PDF 이름에서 확장자만 바꾼 「제목_날짜.zip」 */
    fun buildZip(activity: Activity, pdf: File, attachments: List<LogAttachment>): File? {
        val dir = File(activity.cacheDir, "share").apply { mkdirs() }
        // 오래 남은 공유용 ZIP 은 정리(하루 지난 것만 — 방금 공유한 것은 받는 쪽이 읽을 수 있게 남긴다)
        val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }

        val out = File(dir, zipNameFor(pdf.name))
        runCatching { out.delete() }
        val used = HashSet<String>()
        return try {
            java.util.zip.ZipOutputStream(
                java.io.BufferedOutputStream(out.outputStream()),
                Charsets.UTF_8
            ).use { zip ->
                fun put(file: File, wanted: String) {
                    if (!file.exists() || file.length() <= 0L) return
                    var name = wanted.ifBlank { "첨부파일" }
                    if (!used.add(name)) {
                        val ext = name.substringAfterLast('.', "")
                        val base = if (ext.isEmpty()) name else name.substringBeforeLast('.')
                        var n = 2
                        while (!used.add(if (ext.isEmpty()) "$base ($n)" else "$base ($n).$ext")) n++
                        name = if (ext.isEmpty()) "$base ($n)" else "$base ($n).$ext"
                    }
                    zip.putNextEntry(java.util.zip.ZipEntry(name))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                put(pdf, pdf.name)
                for (a in attachments) {
                    put(AttachmentStore.fileFor(activity, a.path), a.name.ifBlank { a.path })
                }
            }
            out
        } catch (t: Throwable) {
            runCatching { out.delete() }
            null
        }
    }

    /** PDF + 첨부 파일들을 ACTION_SEND_MULTIPLE 로 한 번에 공유(메일·드라이브용) */
    fun shareEach(activity: Activity, file: File, attachments: List<LogAttachment>): Boolean {
        val items = ArrayList<FileOpener.ShareFile>()
        items += FileOpener.ShareFile(file, "application/pdf")
        for (a in attachments) {
            val f = AttachmentStore.fileFor(activity, a.path)
            if (f.exists() && f.length() > 0L) {
                items += FileOpener.ShareFile(f, a.mime.ifBlank { AttachmentStore.mimeFor(a.name) })
            }
        }
        return FileOpener.shareMultiple(activity, items, "파일 ${items.size}개 보내기")
    }
}

/** 화면에서 PDF 내보내기를 실행하고 결과를 알려 준다. */
object PdfExportFlow {

    fun single(activity: Activity, entryId: Long) {
        val db = LogDb.get(activity)
        val entry = db.get(entryId) ?: return
        val file = File(PdfSave.dir(activity), PdfSave.singleFileName(entry.title, entry.date))
        val perPage = AppPrefs.pdfPhotosPerPage(activity)
        Toast.makeText(activity, "PDF 만드는 중…", Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching {
                PdfExporter(activity, db, perPage).exportEntry(entryId, file)
            }.getOrNull()
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (result == null) {
                    Toast.makeText(activity, "PDF 를 만들지 못했습니다", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                after(activity, result, perPage, db.attachments(entryId))
            }
        }.start()
    }

    fun book(activity: Activity) {
        val db = LogDb.get(activity)
        if (db.list("", com.ju78young.tdworklog.data.Categories.ALL).isEmpty()) {
            Toast.makeText(activity, "내보낼 매뉴얼이 없습니다. 먼저 매뉴얼을 적어 주세요", Toast.LENGTH_LONG).show()
            return
        }
        val file = File(PdfSave.dir(activity), PdfSave.bookFileName())
        val perPage = AppPrefs.pdfPhotosPerPage(activity)
        Toast.makeText(activity, "PDF 만드는 중… (사진이 많으면 조금 걸립니다)", Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching {
                PdfExporter(activity, db, perPage).exportAll(file)
            }.getOrNull()
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (result == null) {
                    Toast.makeText(activity, "PDF 를 만들지 못했습니다", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                // 전체 한 권은 PDF 만 공유한다(모든 일지의 첨부를 한꺼번에 보내면 너무 커진다)
                after(activity, result, perPage, emptyList())
            }
        }.start()
    }

    private fun after(
        activity: Activity,
        result: PdfExporter.Result,
        perPage: Int,
        attachments: List<LogAttachment>
    ) {
        val saved = PdfSave.copyToDownloads(activity, result.file)
        val where = if (saved) "다운로드/TD업무일지" else "앱 문서 폴더(pdf)"
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("PDF 를 만들었습니다")
            .setMessage(
                "${result.file.name}\n" +
                    "매뉴얼 ${result.entries}건 · ${result.pages}쪽\n" +
                    "사진 배치: 한 페이지에 ${PdfPhotoGrid.normalize(perPage)}장\n" +
                    (if (attachments.isNotEmpty()) "첨부 파일 ${attachments.size}개\n" else "") +
                    "저장 위치: $where"
            )
            // 「바로 열기」가 첫 번째 — 저장하자마자 뷰어 선택창이 뜬다
            .setPositiveButton("바로 열기") { _, _ -> PdfSave.open(activity, result.file) }
            .setNeutralButton("공유하기") { _, _ ->
                PdfSave.shareWithAttachments(activity, result.file, attachments)
            }
            .setNegativeButton("닫기", null)
            .show()
    }
}
