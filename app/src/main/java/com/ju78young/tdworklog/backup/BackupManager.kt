package com.ju78young.tdworklog.backup

import android.content.Context
import com.ju78young.tdworklog.data.BackupFormat
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogPhoto
import com.ju78young.tdworklog.util.AttachmentStore
import com.ju78young.tdworklog.util.ImageStore
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 일지 전체 + 사진 + 표 + 첨부 파일 + 담당자 명함 사진을 zip 하나로 내보내고 다시 불러온다.
 * zip 구성: backup.json / photos/<파일이름> / attachments/<파일이름>
 * 사진·첨부가 없는 v1(사진만) 백업도 그대로 읽는다.
 */
object BackupManager {

    private const val JSON_NAME = "backup.json"
    private const val PHOTO_PREFIX = "photos/"
    private const val ATTACH_PREFIX = "attachments/"

    data class ImportResult(val added: Int, val skipped: Int, val photos: Int, val files: Int = 0)
    fun stamp(): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(Date())

    fun suggestedFileName(): String =
        "TD업무일지_백업_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.KOREA).format(Date()) + ".zip"

    fun exportZip(ctx: Context, db: LogDb, out: OutputStream): Int {
        val entries = db.list("", Categories.ALL)
        val photos = entries.associate { it.id to db.photos(it.id) }
        val tables = entries.associate { it.id to db.tables(it.id) }
        val attachments = entries.associate { it.id to db.attachments(it.id) }
        val contacts = db.contacts()
        val json = BackupFormat.toJson(entries, photos, stamp(), tables, attachments, contacts)

        val zip = ZipOutputStream(out)
        zip.putNextEntry(ZipEntry(JSON_NAME))
        zip.write(json.toByteArray(Charsets.UTF_8))
        zip.closeEntry()

        val zippedPhotos = HashSet<String>()
        fun zipPhoto(path: String) {
            if (path.isBlank() || !zippedPhotos.add(path)) return
            // 사진 파일이 이 기기에 실제로 있으면 담는다(없는 기본 자료 경로는 건너뜀)
            val f = ImageStore.fileFor(ctx, path)
            if (!f.exists() || f.length() == 0L) return
            zip.putNextEntry(ZipEntry(PHOTO_PREFIX + path))
            f.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
        for (list in photos.values) for (p in list) zipPhoto(p.path)
        // 담당자 명함 사진도 같은 photos/ 안에 담는다
        for (contact in contacts) zipPhoto(contact.photoPath)

        for (list in attachments.values) {
            for (f in list) {
                val src = AttachmentStore.fileFor(ctx, f.path)
                if (!src.exists() || src.length() == 0L) continue
                zip.putNextEntry(ZipEntry(ATTACH_PREFIX + f.path))
                src.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        zip.finish()
        zip.flush()
        return entries.size
    }

    fun importZip(ctx: Context, db: LogDb, input: InputStream): ImportResult {
        val tmp = File(ctx.cacheDir, "import_zip").apply { deleteRecursively(); mkdirs() }
        var json: String? = null
        try {
            ZipInputStream(BufferedInputStream(input)).use { zin ->
                var entry: ZipEntry? = zin.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name
                        when {
                            name == JSON_NAME -> json = zin.readBytes().toString(Charsets.UTF_8)
                            name.startsWith(PHOTO_PREFIX) -> {
                                val f = entryFile(tmp, name.removePrefix(PHOTO_PREFIX))
                                if (f != null) {
                                    f.parentFile?.mkdirs()
                                    f.outputStream().use { zin.copyTo(it) }
                                }
                            }
                            name.startsWith(ATTACH_PREFIX) -> {
                                val f = entryFile(tmp, name.removePrefix(ATTACH_PREFIX))
                                if (f != null) {
                                    f.parentFile?.mkdirs()
                                    f.outputStream().use { zin.copyTo(it) }
                                }
                            }
                        }
                    }
                    zin.closeEntry()
                    entry = zin.nextEntry
                }
            }

            val parsed = BackupFormat.parse(json ?: throw IllegalStateException("backup.json 이 없습니다"))
            val existingPages = HashSet<Int>()
            db.list("", Categories.ALL).filter { it.isBuiltin }.forEach { existingPages += it.page }

            // 담당자는 같은 명함이 이미 있으면 재사용하고, 없으면 새로 넣는다.
            // 명함 사진 파일이 zip 안에 있으면 photos/ 로 꺼내 연결한다.
            fun restoreContactPhoto(path: String): String {
                if (path.isBlank()) return ""
                val src = listOf(
                    File(tmp, path.substringAfterLast('/')),
                    File(tmp, path)
                ).firstOrNull { it.exists() && it.length() > 0L } ?: return ""
                val name = uniqueName(ctx, src.name)
                src.copyTo(File(ImageStore.photosDir(ctx), name), overwrite = true)
                return name
            }
            val contactIds = HashMap<Long, Long>()
            val existingContacts = db.contacts().toMutableList()
            for (backupContact in parsed.contacts) {
                val existing = existingContacts.firstOrNull { it.isSamePerson(backupContact.contact) }
                val id = if (existing != null) {
                    // 이미 있는 명함에 사진이 없으면 백업 사진으로 채운다
                    if (existing.photoPath.isBlank() && backupContact.contact.photoPath.isNotBlank()) {
                        val restored = restoreContactPhoto(backupContact.contact.photoPath)
                        if (restored.isNotBlank()) {
                            val filled = existing.copy(photoPath = restored)
                            if (db.updateContact(filled)) {
                                existingContacts[existingContacts.indexOf(existing)] = filled
                            }
                        }
                    }
                    existing.id
                } else {
                    val restored = restoreContactPhoto(backupContact.contact.photoPath)
                    val toInsert = backupContact.contact.copy(photoPath = restored)
                    db.insertContact(toInsert).also { newId ->
                        if (newId > 0) existingContacts += toInsert.copy(id = newId)
                    }
                }
                if (id > 0) contactIds[backupContact.key] = id
            }

            var added = 0
            var skipped = 0
            var photos = 0
            var files = 0

            for (item in parsed.entries) {
                val e = item.entry
                if (e.isBuiltin && existingPages.contains(e.page)) {
                    skipped++
                    continue
                }
                val newId = db.insert(e.copy(contactId = contactIds[item.contactKey] ?: 0L))
                if (newId <= 0) {
                    skipped++
                    continue
                }
                added++
                for ((index, p) in item.photos.withIndex()) {
                    // zip 안에 사진 파일이 실제로 들어 있으면 그것을 먼저 쓴다.
                    // ("asset" 으로 적혀 있어도 파일이 동봉된 다른 기기·다른 판의 백업을 그대로 살리기 위해)
                    val src = listOf(
                        File(tmp, p.path.substringAfterLast('/')),
                        File(tmp, p.path)
                    ).firstOrNull { it.exists() && it.length() > 0L }
                    if (src != null) {
                        val name = uniqueName(ctx, src.name)
                        src.copyTo(File(ImageStore.photosDir(ctx), name), overwrite = true)
                        db.addPhoto(newId, false, name, p.caption)
                        photos++
                    } else if (p.isAsset) {
                        // 앱에 원본이 없는 기본 자료 사진(파일이 zip 에 없음) — 건너뜀
                        continue
                    }
                }
                if (e.isBuiltin) existingPages += e.page
                if (item.tables.isNotEmpty()) db.replaceTables(newId, item.tables)

                // 일반 파일 첨부 — zip 안의 attachments/ 파일을 꺼내 원래 이름으로 되돌린다.
                for (a in item.attachments) {
                    val src = listOf(
                        File(tmp, a.path),
                        File(tmp, a.path.substringAfterLast('/'))
                    ).firstOrNull { it.exists() && it.length() > 0L }
                    if (src == null) continue
                    val restored = AttachmentStore.importFile(ctx, src, a.name) ?: continue
                    db.addAttachment(
                        newId,
                        if (a.name.isBlank()) restored.name else a.name,
                        if (a.mime.isBlank()) restored.mime else a.mime,
                        if (a.size > 0) a.size else restored.size,
                        restored.path
                    )
                    files++
                }
            }
            return ImportResult(added, skipped, photos, files)
        } finally {
            tmp.deleteRecursively()
        }
    }

    /**
     * zip 안의 경로가 임시 폴더 밖으로 나가지 않게 한다(`../` · 절대 경로 거부).
     * 백업 zip 은 내보낸 것만 쓰지만, 남에게 받은 zip 을 넣을 수도 있어 한 번 막는다.
     */
    private fun entryFile(root: File, path: String): File? {
        val clean = path.replace('\\', '/')
        if (clean.isBlank() || clean.startsWith("/")) return null
        if (clean.split("/").any { it == ".." || it.isEmpty() }) return null
        return File(root, clean)
    }

    private fun uniqueName(ctx: Context, name: String): String {
        val dir = ImageStore.photosDir(ctx)
        if (!File(dir, name).exists()) return name
        return "r_${System.currentTimeMillis()}_$name"
    }
}
