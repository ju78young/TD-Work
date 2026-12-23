package com.ju78young.tdworklog.backup

import android.content.Context
import com.ju78young.tdworklog.data.BackupFormat
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogPhoto
import com.ju78young.tdworklog.data.LogTable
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
 *
 * 복원 규칙 (v1.1.8)
 * - 풀기 전에 zip 안 파일 수·용량·경로를 검사한다. 위험한 경로(../, 절대 경로)는 풀지 않는다.
 * - backup.json 이 없거나 깨졌거나, 이 앱보다 새 판(v5+) 백업이면 아무것도 바꾸지 않고 이유를 알려 준다.
 * - DB 변경은 한 트랜잭션, 새로 만든 파일은 따로 기록해 두었다가 실패하면 모두 지운다 → 이전 상태 그대로.
 * - 같은 백업을 다시 가져와도 중복이 생기지 않는다
 *   (기본 자료는 쪽 번호로, 내 매뉴얼은 제목·본문·사진 설명·표·첨부 이름으로 같은지 본다).
 */
object BackupManager {

    private const val JSON_NAME = "backup.json"
    private const val PHOTO_PREFIX = "photos/"
    private const val ATTACH_PREFIX = "attachments/"

    /** 풀었을 때 받아 줄 수 있는 한도 — zip 폭탄·꽉 찬 저장소로 앱이 멈추지 않게 */
    const val MAX_ENTRIES = 50_000
    const val MAX_FILE_BYTES = 500L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 2048L * 1024 * 1024
    const val MAX_JSON_BYTES = 32L * 1024 * 1024

    /** 복원을 시작조차 할 수 없거나, 도중에 오류가 나 전부 되돌린 이유 */
    class ImportException(message: String) : Exception(message)

    data class ImportResult(
        val added: Int,
        val skipped: Int,
        val photos: Int,
        val files: Int = 0,
        val skippedBuiltin: Int = 0,
        val skippedDuplicate: Int = 0,
        val contactsAdded: Int = 0,
        val contactsReused: Int = 0,
        /** 건너뛴 항목과 이유 — 복원 결과 창에 그대로 보여 준다 */
        val failed: List<String> = emptyList(),
        val warnings: List<String> = emptyList()
    )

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

    /**
     * zip 백업을 복원한다.
     * @throws ImportException zip 이 아님·손상·한도 초과·형식 오류·도중 오류(되돌림)일 때. 이때 DB·파일은 복원 전 그대로다.
     */
    fun importZip(
        ctx: Context,
        db: LogDb,
        input: InputStream,
        maxEntries: Int = MAX_ENTRIES,
        maxTotalBytes: Long = MAX_TOTAL_BYTES,
        maxFileBytes: Long = MAX_FILE_BYTES
    ): ImportResult {
        val tmp = File(ctx.cacheDir, "import_zip").apply { deleteRecursively(); mkdirs() }
        try {
            var json: String? = null
            var entryCount = 0
            var totalBytes = 0L
            var unsafeSkipped = 0

            // 1) zip 을 임시 폴더로 풀며 검사 — 파일 수·용량 한도, 경로 조작 차단
            try {
                ZipInputStream(BufferedInputStream(input)).use { zin ->
                    var entry: ZipEntry? = zin.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            entryCount++
                            if (entryCount > maxEntries) {
                                throw ImportException("ZIP 안의 파일이 너무 많습니다 (최대 $maxEntries 개)")
                            }
                            val name = entry.name.replace('\\', '/')
                            when {
                                name == JSON_NAME -> {
                                    val text = readTextLimited(zin, minOf(MAX_JSON_BYTES, maxTotalBytes - totalBytes), JSON_NAME)
                                    totalBytes += text.toByteArray(Charsets.UTF_8).size
                                    json = text
                                }
                                name.startsWith(PHOTO_PREFIX) || name.startsWith(ATTACH_PREFIX) -> {
                                    val prefix = if (name.startsWith(PHOTO_PREFIX)) PHOTO_PREFIX else ATTACH_PREFIX
                                    val label = name.removePrefix(prefix)
                                    val dest = entryFile(tmp, label)
                                    if (dest == null) {
                                        // ../ 나 절대 경로처럼 임시 폴더 밖을 가리키는 항목은 풀지 않는다
                                        unsafeSkipped++
                                    } else {
                                        dest.parentFile?.mkdirs()
                                        totalBytes += copyLimited(zin, dest, label, maxFileBytes, maxTotalBytes - totalBytes)
                                        if (totalBytes > maxTotalBytes) {
                                            throw ImportException("ZIP 을 풀었을 때 용량이 너무 큽니다 (최대 ${bytesLabel(maxTotalBytes)})")
                                        }
                                    }
                                }
                                else -> {
                                    // 모르는 항목은 읽지 않고 넘어간다
                                }
                            }
                        }
                        zin.closeEntry()
                        entry = zin.nextEntry
                    }
                }
            } catch (e: ImportException) {
                throw e
            } catch (t: Throwable) {
                throw ImportException("ZIP 파일이 손상되어 복원하지 못했습니다 (${t.message ?: t.javaClass.simpleName})")
            }

            // 2) backup.json 확인 — 없는 zip, 깨진 JSON, 새 판 백업은 여기서 멈춘다
            val jsonText = json ?: throw ImportException(
                if (entryCount == 0) "ZIP 파일이 손상되었거나 업무메뉴얼 백업(ZIP)이 아닙니다 — backup.json 이 없습니다"
                else "업무메뉴얼에서 내보낸 백업(ZIP) 파일이 아닙니다 — backup.json 이 없습니다"
            )
            val parsed = try {
                BackupFormat.parse(jsonText)
            } catch (t: Throwable) {
                throw ImportException("backup.json 이 손상되었거나 형식이 다릅니다 (${t.message ?: "해석 오류"})")
            }
            if (parsed.version > BackupFormat.VERSION) {
                throw ImportException("이 앱보다 새로운 판(v${parsed.version})에서 만든 백업입니다. 앱을 업데이트한 뒤 복원해 주세요")
            }

            // 3) DB 는 한 트랜잭션, 새로 만든 파일은 기록해 두었다가 실패하면 모두 지운다
            val createdPhotos = ArrayList<File>()
            val createdAttachments = ArrayList<String>()
            val warnings = ArrayList<String>()
            val failed = ArrayList<String>()
            val unsafeCount = unsafeSkipped

            try {
                return db.inTransaction {
                    restoreAll(ctx, db, tmp, parsed, unsafeCount, createdPhotos, createdAttachments, warnings, failed)
                }
            } catch (t: Throwable) {
                createdPhotos.forEach { runCatching { it.delete() } }
                createdAttachments.forEach { AttachmentStore.delete(ctx, it) }
                throw if (t is ImportException) t
                else ImportException("복원 중 오류가 나서 이전 상태로 모두 되돌렸습니다 (${t.message ?: t.javaClass.simpleName})")
            }
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** 트랜잭션 안에서 하는 실제 복원 */
    private fun restoreAll(
        ctx: Context,
        db: LogDb,
        tmp: File,
        parsed: com.ju78young.tdworklog.data.BackupFile,
        unsafeSkipped: Int,
        createdPhotos: MutableList<File>,
        createdAttachments: MutableList<String>,
        warnings: MutableList<String>,
        failed: MutableList<String>
    ): ImportResult {
        var added = 0
        var skipped = 0
        var photos = 0
        var files = 0
        var skippedBuiltin = 0
        var skippedDuplicate = 0
        var contactsAdded = 0
        var contactsReused = 0

        val existingPages = HashSet<Int>()
        db.list("", Categories.ALL).filter { it.isBuiltin }.forEach { existingPages += it.page }

        /** 임시 폴더의 파일을 앱 사진 폴더로 옮겨 담는다(이름이 겹치면 새 이름) */
        fun restorePhotoFile(from: File): String {
            val name = uniqueName(ctx, from.name)
            val dst = File(ImageStore.photosDir(ctx), name)
            from.copyTo(dst, overwrite = true)
            createdPhotos += dst
            return name
        }

        // ---- 담당자 명함: 같은 명함은 재사용, 사진이 비어 있으면 채운다
        val contactIds = HashMap<Long, Long>()
        val existingContacts = db.contacts().toMutableList()
        for (backupContact in parsed.contacts) {
            val existing = existingContacts.firstOrNull { it.isSamePerson(backupContact.contact) }
            if (existing != null) {
                contactsReused++
                val wanted = backupContact.contact.photoPath
                if (existing.photoPath.isBlank() && wanted.isNotBlank()) {
                    val src = tempPhotoFile(tmp, wanted)
                    if (src != null) {
                        val filled = existing.copy(photoPath = restorePhotoFile(src))
                        if (!db.updateContact(filled)) {
                            throw ImportException("명함 「${existing.name}」 사진을 저장하지 못했습니다")
                        }
                        existingContacts[existingContacts.indexOf(existing)] = filled
                    }
                }
                contactIds[backupContact.key] = existing.id
            } else {
                var photoPath = ""
                if (backupContact.contact.photoPath.isNotBlank()) {
                    tempPhotoFile(tmp, backupContact.contact.photoPath)?.let { photoPath = restorePhotoFile(it) }
                }
                val toInsert = backupContact.contact.copy(photoPath = photoPath)
                val newId = db.insertContact(toInsert)
                if (newId <= 0L) throw ImportException("명함 「${toInsert.name}」을(를) 저장하지 못했습니다")
                contactsAdded++
                val withId = toInsert.copy(id = newId)
                existingContacts += withId
                contactIds[backupContact.key] = newId
            }
        }

        // ---- 이미 있는 내 매뉴얼의 지문 — 같은 백업을 다시 가져와도 중복이 생기지 않게
        val existingPrints = HashSet<String>()
        for (e in db.list("", Categories.ALL)) {
            if (!e.isBuiltin) {
                existingPrints += fingerprint(e, db.photos(e.id), db.tables(e.id), db.attachments(e.id).map { it.name })
            }
        }

        for (item in parsed.entries) {
            val e = item.entry
            if (e.title.isBlank()) {
                skipped++
                failed += "제목이 비어 있는 매뉴얼 1건을 건너뜀"
                continue
            }
            val print: String? = if (e.isBuiltin) {
                if (existingPages.contains(e.page)) {
                    skipped++
                    skippedBuiltin++
                    continue
                }
                null
            } else {
                val fp = fingerprint(e, item.photos.map { LogPhoto(caption = it.caption) }, item.tables, item.attachments.map { it.name })
                if (existingPrints.contains(fp)) {
                    skipped++
                    skippedDuplicate++
                    continue
                }
                fp
            }

            val newId = db.insert(e.copy(contactId = contactIds[item.contactKey] ?: 0L))
            if (newId <= 0L) throw ImportException("매뉴얼 「${e.title}」을(를) 저장하지 못했습니다")
            added++
            if (e.isBuiltin) existingPages += e.page
            if (print != null) existingPrints += print

            // 사진
            for (p in item.photos) {
                val src = tempPhotoFile(tmp, p.path)
                if (src != null) {
                    val name = restorePhotoFile(src)
                    if (db.addPhoto(newId, false, name, p.caption) <= 0L) {
                        throw ImportException("「${e.title}」 사진을 저장하지 못했습니다")
                    }
                    photos++
                } else if (!p.isAsset) {
                    // 사용자가 붙인 사진인데 zip 안에 파일이 없다 — 조용히 넘기지 않고 알려 준다
                    warnings += "「${e.title}」 사진 '${p.path.substringAfterLast('/')}' 파일이 zip 안에 없어 건너뜀"
                }
                // 기본 자료 사진(asset)이 zip 에 없으면 앱에 원본이 없으므로 건너뛴다
            }

            if (item.tables.isNotEmpty()) db.replaceTables(newId, item.tables)

            // 일반 파일 첨부
            for (a in item.attachments) {
                val src = tempAttachFile(tmp, a.path)
                if (src == null) {
                    warnings += "「${e.title}」 첨부 '${a.name}' 파일이 zip 안에 없어 건너뜀"
                    continue
                }
                val restored = AttachmentStore.importFile(ctx, src, a.name)
                    ?: throw ImportException("「${e.title}」 첨부 '${a.name}' 을(를) 앱 안에 복사하지 못했습니다")
                createdAttachments += restored.path
                val fid = db.addAttachment(
                    newId,
                    if (a.name.isBlank()) restored.name else a.name,
                    if (a.mime.isBlank()) restored.mime else a.mime,
                    if (a.size > 0) a.size else restored.size,
                    restored.path
                )
                if (fid <= 0L) throw ImportException("「${e.title}」 첨부 정보를 저장하지 못했습니다")
                files++
            }
        }

        if (unsafeSkipped > 0) warnings += "경로가 위험한 zip 항목 ${unsafeSkipped}개는 풀지 않고 건너뜀"
        return ImportResult(added, skipped, photos, files, skippedBuiltin, skippedDuplicate, contactsAdded, contactsReused, failed, warnings)
    }

    /**
     * 매뉴얼 한 건의 내용 지문 — 제목·분류·날짜·본문·사진 설명·표·첨부 이름.
     * 사진 파일 이름(복원 때 바뀜)이나 id 는 넣지 않는다.
     */
    private fun fingerprint(
        e: com.ju78young.tdworklog.data.LogEntry,
        photos: List<LogPhoto>,
        tables: List<LogTable>,
        attachmentNames: List<String>
    ): String {
        val sb = StringBuilder()
        fun add(s: String) {
            sb.append(s.length).append(':').append(s).append('|')
        }
        add(e.title.trim())
        add(Categories.normalize(e.category))
        add(e.date)
        add(e.symptom.trim())
        add(e.cause.trim())
        add(e.action.trim())
        add(e.memo.trim())
        add(e.keywords)
        add("P${photos.size}")
        photos.forEach { add(it.caption) }
        add("T${tables.size}")
        tables.forEach { t ->
            add(t.title)
            add(t.hasHeader.toString())
            t.cells.forEach { row -> add(row.joinToString("\u0002")) }
        }
        add("F${attachmentNames.size}")
        attachmentNames.forEach { add(it) }
        return sb.toString()
    }

    /** zip 항목 이름을 임시 폴더 안의 파일로 바꾼다. 임시 폴더 밖을 가리키면 null. */
    private fun entryFile(root: File, path: String): File? {
        val clean = path.replace('\\', '/')
        if (clean.isBlank() || clean.startsWith("/") || clean.contains(':')) return null
        val parts = clean.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        val f = File(root, clean)
        return try {
            val canonRoot = root.canonicalPath + File.separator
            if (f.canonicalPath.startsWith(canonRoot)) f else null
        } catch (t: Throwable) {
            null
        }
    }

    /** zip 안에 담긴 사진을 찾는다 — photos/ 안의 상대 경로 그대로, 또는 파일 이름만 */
    private fun tempPhotoFile(tmp: File, path: String): File? {
        if (path.isBlank()) return null
        val clean = path.replace('\\', '/')
        val candidates = listOfNotNull(
            entryFile(tmp, clean),
            entryFile(tmp, clean.substringAfterLast('/'))
        )
        return candidates.firstOrNull { it.exists() && it.isFile && it.length() > 0L }
    }

    private fun tempAttachFile(tmp: File, path: String): File? = tempPhotoFile(tmp, path)

    /** 파일 하나를 한도 안에서 풀어 쓴다 */
    private fun copyLimited(zin: ZipInputStream, dest: File, label: String, maxFileBytes: Long, remainingTotal: Long): Long {
        val perFile = maxFileBytes
        val limit = minOf(perFile, remainingTotal)
        var total = 0L
        dest.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = zin.read(buf)
                if (n < 0) break
                if (n == 0) continue
                total += n
                if (total > limit) {
                    if (remainingTotal < perFile) {
                        throw ImportException("ZIP 을 풀었을 때 용량이 너무 큽니다 (최대 ${bytesLabel(remainingTotal)})")
                    }
                    throw ImportException("ZIP 안의 파일이 너무 큽니다: $label (최대 ${bytesLabel(perFile)})")
                }
                out.write(buf, 0, n)
            }
        }
        return total
    }

    /** backup.json 을 한도 안에서 읽는다 */
    private fun readTextLimited(zin: ZipInputStream, limit: Long, label: String): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = zin.read(buf)
            if (n < 0) break
            if (n == 0) continue
            total += n
            if (total > limit) throw ImportException("$label 이(가) 너무 큽니다 (최대 ${bytesLabel(limit)})")
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }

    private fun bytesLabel(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> "${bytes / (1024 * 1024)}MB"
        bytes >= 1024L -> "${bytes / 1024}KB"
        else -> "${bytes}B"
    }

    private fun uniqueName(ctx: Context, name: String): String {
        val dir = ImageStore.photosDir(ctx)
        val safe = File(name).name.ifBlank { "photo.jpg" }
        if (!File(dir, safe).exists()) return safe
        var n = 1
        while (true) {
            val cand = "r_${System.currentTimeMillis()}_${n}_$safe"
            if (!File(dir, cand).exists()) return cand
            n++
        }
    }
}
