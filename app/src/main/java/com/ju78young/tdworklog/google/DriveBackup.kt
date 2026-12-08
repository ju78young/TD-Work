package com.ju78young.tdworklog.google

import android.content.Context
import com.ju78young.tdworklog.backup.BackupManager
import com.ju78young.tdworklog.data.LogDb
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 구글 드라이브 백업 — 내 드라이브의 TD_WorkLog_Backup 폴더에 zip 을 올리고,
 * 폴더에 쌓인 백업 중 하나를 골라 되돌린다. 최근 10개만 남긴다.
 */
object DriveBackup {

    const val FOLDER_NAME = "TD_WorkLog_Backup"
    const val KEEP = 10

    data class UploadResult(val fileName: String, val bytes: Long, val pruned: Int)

    fun upload(ctx: Context, db: LogDb, token: String): UploadResult {
        val tmp = File(ctx.cacheDir, "drive_backup.zip")
        try {
            tmp.outputStream().use { out -> BackupManager.exportZip(ctx, db, out) }
            val folderId = DriveApi.ensureFolder(token, FOLDER_NAME)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.KOREA).format(Date())
            val name = "TD업무일지_백업_$stamp.zip"
            DriveApi.upload(token, folderId, name, "application/zip", tmp)

            // 오래된 백업 정리 — 이 앱이 만든 파일만 지운다
            val files = DriveApi.list(token, folderId).sortedByDescending { it.createdTime }
            var pruned = 0
            for (old in files.drop(KEEP)) {
                runCatching { DriveApi.delete(token, old.id) }
                pruned++
            }
            return UploadResult(name, tmp.length(), pruned)
        } finally {
            runCatching { tmp.delete() }
        }
    }

    fun list(token: String): List<DriveFile> {
        val folderId = DriveApi.ensureFolder(token, FOLDER_NAME)
        return DriveApi.list(token, folderId)
            .filter { it.name.endsWith(".zip") }
            .sortedByDescending { it.createdTime }
    }

    fun restore(ctx: Context, db: LogDb, token: String, fileId: String): BackupManager.ImportResult {
        val tmp = File(ctx.cacheDir, "drive_restore.zip")
        try {
            tmp.outputStream().use { out -> DriveApi.download(token, fileId, out) }
            return tmp.inputStream().use { input -> BackupManager.importZip(ctx, db, input) }
        } finally {
            runCatching { tmp.delete() }
        }
    }
}
