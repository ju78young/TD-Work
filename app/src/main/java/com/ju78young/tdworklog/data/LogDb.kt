package com.ju78young.tdworklog.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import com.ju78young.tdworklog.util.AttachmentStore
import com.ju78young.tdworklog.util.ImageStore
import java.io.File

/**
 * 일지·사진 저장소. 기기 안 SQLite 한 파일에만 저장한다(서버 전송 없음).
 *
 * DDL 문자열은 tools/verify_sql.py 가 그대로 뽑아 실제 SQLite에서 검증하므로
 * 함부로 줄을 합치지 말 것.
 */
class LogDb private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val appContext: Context = context.applicationContext

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(SQL_CREATE_ENTRIES)
        db.execSQL(SQL_CREATE_PHOTOS)
        db.execSQL(SQL_CREATE_TABLES)
        db.execSQL(SQL_CREATE_ATTACHMENTS)
        db.execSQL(SQL_CREATE_INDEX)
        db.execSQL(SQL_CREATE_TABLES_INDEX)
        db.execSQL(SQL_CREATE_ATTACHMENTS_INDEX)
        db.execSQL(SQL_CREATE_CONTACTS)
        db.execSQL(SQL_CREATE_CONTACTS_INDEX)
        // 처음 실행은 빈 업무일지로 시작한다(앱에 담아 두는 자료 없음)
        Log.i(TAG, "최초 실행 — 빈 업무일지로 시작")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 이 첫 버전. v2 에서 일반 파일 첨부(attachments) 표가 늘었다.
        // 기존 일지·사진·표는 그대로 두고 표만 더한다(이전 백업과 100% 호환).
        if (oldVersion < 2) {
            db.execSQL(SQL_CREATE_ATTACHMENTS.replace("CREATE TABLE", "CREATE TABLE IF NOT EXISTS"))
            db.execSQL(SQL_CREATE_ATTACHMENTS_INDEX.replace("CREATE INDEX", "CREATE INDEX IF NOT EXISTS"))
        }
        // v3 에서 담당자 명함(contacts)과 일지-담당자 연결(contact_id)이 늘었다.
        // 기존 일지는 contact_id=0(담당자 없음)으로 그대로 남는다.
        if (oldVersion < 3) {
            db.execSQL(SQL_CREATE_CONTACTS.replace("CREATE TABLE", "CREATE TABLE IF NOT EXISTS"))
            db.execSQL(SQL_CREATE_CONTACTS_INDEX.replace("CREATE INDEX", "CREATE INDEX IF NOT EXISTS"))
            if (!hasColumn(db, "entries", "contact_id")) {
                db.execSQL("ALTER TABLE entries ADD COLUMN contact_id INTEGER NOT NULL DEFAULT 0")
            }
        }
        // v4 에서 담당자 사진 칸(photo_path)이 늘었다. 기존 담당자·일지는 그대로 남는다.
        if (oldVersion < 4) {
            if (!hasColumn(db, "contacts", "photo_path")) {
                db.execSQL("ALTER TABLE contacts ADD COLUMN photo_path TEXT NOT NULL DEFAULT ''")
            }
        }
        Log.i(TAG, "onUpgrade $oldVersion -> $newVersion")
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        Log.w(TAG, "onDowngrade $oldVersion -> $newVersion (무시)")
    }

    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean {
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            val nameIndex = c.getColumnIndex("name")
            while (c.moveToNext()) if (c.getString(nameIndex) == column) return true
        }
        return false
    }

    // ------------------------------------------------------------------ 조회

    fun list(query: String, category: String): List<LogEntry> {
        val (where, args) = SearchQuery.where(query, category)
        val sql = "$BASE_SELECT WHERE $where ORDER BY $ENTRY_ORDER"
        val out = ArrayList<LogEntry>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out += readEntry(c)
        }
        return out
    }

    fun get(id: Long): LogEntry? {
        readableDatabase.rawQuery("$BASE_SELECT WHERE e.id = ?", arrayOf(id.toString())).use { c ->
            return if (c.moveToFirst()) readEntry(c) else null
        }
    }

    fun contacts(): List<ContactPerson> {
        val out = ArrayList<ContactPerson>()
        readableDatabase.rawQuery(
            "SELECT id, name, organization, title, phone, email, memo, photo_path, updated_at " +
                "FROM contacts ORDER BY name COLLATE NOCASE, organization COLLATE NOCASE, id",
            null
        ).use { c -> while (c.moveToNext()) out += readContact(c) }
        return out
    }

    fun contact(id: Long): ContactPerson? {
        if (id <= 0L) return null
        readableDatabase.rawQuery(
            "SELECT id, name, organization, title, phone, email, memo, photo_path, updated_at FROM contacts WHERE id = ?",
            arrayOf(id.toString())
        ).use { c -> return if (c.moveToFirst()) readContact(c) else null }
    }

    /**
     * 명함 검색 — 공백으로 나눈 낱말이 이름·소속·직책·전화·이메일·메모 중 어느 칸에든
     * 모두 들어 있는 명함을 돌려준다(이름 일부만 처도 찾힌다).
     * 빈 검색어면 전체 명함을 이름 순으로 돌려준다.
     */
    fun searchContacts(query: String): List<ContactPerson> {
        val (where, args) = SearchQuery.contactWhere(query)
        val out = ArrayList<ContactPerson>()
        readableDatabase.rawQuery(
            "SELECT id, name, organization, title, phone, email, memo, photo_path, updated_at " +
                "FROM contacts c WHERE $where ORDER BY name COLLATE NOCASE, organization COLLATE NOCASE, id",
            args
        ).use { c -> while (c.moveToNext()) out += readContact(c) }
        return out
    }

    /** 명함 한 장이 붙어 있는 매뉴얼 목록(최근 날짜 순). 없으면 빈 목록. */
    fun entriesForContact(contactId: Long): List<LogEntry> {
        if (contactId <= 0L) return emptyList()
        val out = ArrayList<LogEntry>()
        readableDatabase.rawQuery(
            "$BASE_SELECT WHERE e.contact_id = ? ORDER BY $ENTRY_ORDER",
            arrayOf(contactId.toString())
        ).use { c -> while (c.moveToNext()) out += readEntry(c) }
        return out
    }

    /** 명함 id 별로 붙어 있는 매뉴얼을 한 번에 읽어 온다(목록·검색 화면에서 쓴다). */
    fun entriesByContact(): Map<Long, List<LogEntry>> {
        val out = LinkedHashMap<Long, MutableList<LogEntry>>()
        readableDatabase.rawQuery(
            "$BASE_SELECT WHERE e.contact_id > 0 ORDER BY $ENTRY_ORDER",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val entry = readEntry(c)
                out.getOrPut(entry.contactId) { ArrayList() } += entry
            }
        }
        return out.mapValues { it.value.toList() }
    }

    /**
     * 검색어에 맞는 명함과, 명함마다 붙은 담당 매뉴얼을 함께 돌려준다.
     * 매뉴얼에 연결되지 않은 명함도 결과에 포함된다(manuals 가 빈 목록).
     */
    fun searchContactHits(query: String): List<ContactHit> {
        val manuals = entriesByContact()
        return searchContacts(query).map { ContactHit(it, manuals[it.id] ?: emptyList()) }
    }

    fun contactForEntry(entryId: Long): ContactPerson? = get(entryId)?.let { contact(it.contactId) }

    fun photos(entryId: Long): List<LogPhoto> {
        val out = ArrayList<LogPhoto>()
        readableDatabase.rawQuery(
            "SELECT id, entry_id, is_asset, path, caption, sort_order FROM photos WHERE entry_id = ? ORDER BY sort_order, id",
            arrayOf(entryId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += LogPhoto(
                    id = c.getLong(0),
                    entryId = c.getLong(1),
                    isAsset = c.getInt(2) == 1,
                    path = c.getString(3),
                    caption = c.getString(4),
                    sortOrder = c.getInt(5)
                )
            }
        }
        return out
    }

    fun photo(photoId: Long): LogPhoto? {
        readableDatabase.rawQuery(
            "SELECT id, entry_id, is_asset, path, caption, sort_order FROM photos WHERE id = ?",
            arrayOf(photoId.toString())
        ).use { c ->
            if (!c.moveToFirst()) return null
            return LogPhoto(
                id = c.getLong(0),
                entryId = c.getLong(1),
                isAsset = c.getInt(2) == 1,
                path = c.getString(3),
                caption = c.getString(4),
                sortOrder = c.getInt(5)
            )
        }
    }

    fun attachments(entryId: Long): List<LogAttachment> {
        val out = ArrayList<LogAttachment>()
        readableDatabase.rawQuery(
            "SELECT id, entry_id, display_name, mime, byte_size, path, added_at FROM attachments " +
                "WHERE entry_id = ? ORDER BY added_at, id",
            arrayOf(entryId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += LogAttachment(
                    id = c.getLong(0),
                    entryId = c.getLong(1),
                    name = c.getString(2) ?: "",
                    mime = c.getString(3) ?: "",
                    size = c.getLong(4),
                    path = c.getString(5) ?: "",
                    addedAt = c.getLong(6)
                )
            }
        }
        return out
    }

    fun tables(entryId: Long): List<LogTable> {
        val out = ArrayList<LogTable>()
        readableDatabase.rawQuery(
            "SELECT id, entry_id, title, pos, has_header, cells FROM tables WHERE entry_id = ? ORDER BY pos, id",
            arrayOf(entryId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += LogTable(
                    id = c.getLong(0),
                    entryId = c.getLong(1),
                    title = c.getString(2) ?: "",
                    pos = c.getInt(3),
                    hasHeader = c.getInt(4) == 1,
                    cells = LogTable.parseCells(c.getString(5) ?: "[]")
                )
            }
        }
        return out
    }

    fun counts(): Triple<Int, Int, Int> {        val mine = scalar("SELECT COUNT(*) FROM entries WHERE is_builtin = 0")
        val builtin = scalar("SELECT COUNT(*) FROM entries WHERE is_builtin = 1")
        val photos = scalar("SELECT COUNT(*) FROM photos")
        return Triple(mine, builtin, photos)
    }

    private fun scalar(sql: String): Int =
        readableDatabase.rawQuery(sql, null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    // ------------------------------------------------------------------ 쓰기

    fun insert(entry: LogEntry): Long {
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("title", entry.title.trim())
            put("category", Categories.normalize(entry.category))
            put("log_date", entry.date)
            put("symptom", entry.symptom.trim())
            put("cause", entry.cause.trim())
            put("action", entry.action.trim())
            put("memo", entry.memo.trim())
            put("keywords", entry.keywords)
            put("page_no", entry.page)
            put("is_builtin", if (entry.isBuiltin) 1 else 0)
            put("sort_order", entry.sortOrder)
            put("created_at", now)
            put("updated_at", if (entry.updatedAt > 0) entry.updatedAt else now)
            put("contact_id", entry.contactId)
        }
        return writableDatabase.insert("entries", null, values)
    }

    fun update(entry: LogEntry): Boolean {
        val values = ContentValues().apply {
            put("title", entry.title.trim())
            put("category", Categories.normalize(entry.category))
            put("log_date", entry.date)
            put("symptom", entry.symptom.trim())
            put("cause", entry.cause.trim())
            put("action", entry.action.trim())
            put("memo", entry.memo.trim())
            put("keywords", entry.keywords)
            put("page_no", entry.page)
            put("is_builtin", if (entry.isBuiltin) 1 else 0)
            put("sort_order", entry.sortOrder)
            put("updated_at", System.currentTimeMillis())
            put("contact_id", entry.contactId)
        }
        return writableDatabase.update("entries", values, "id = ?", arrayOf(entry.id.toString())) > 0
    }

    fun insertContact(contact: ContactPerson): Long {
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("name", contact.name.trim())
            put("organization", contact.organization.trim())
            put("title", contact.title.trim())
            put("phone", contact.phone.trim())
            put("email", contact.email.trim())
            put("memo", contact.memo.trim())
            put("photo_path", contact.photoPath.trim())
            put("created_at", now)
            put("updated_at", if (contact.updatedAt > 0) contact.updatedAt else now)
        }
        return writableDatabase.insert("contacts", null, values)
    }

    fun updateContact(contact: ContactPerson): Boolean {
        val values = ContentValues().apply {
            put("name", contact.name.trim())
            put("organization", contact.organization.trim())
            put("title", contact.title.trim())
            put("phone", contact.phone.trim())
            put("email", contact.email.trim())
            put("memo", contact.memo.trim())
            put("photo_path", contact.photoPath.trim())
            put("updated_at", System.currentTimeMillis())
        }
        return writableDatabase.update("contacts", values, "id = ?", arrayOf(contact.id.toString())) > 0
    }

    /** 담당자를 지우면 연결된 일지는 담당자 없음으로 남기고, 명함 사진 파일도 지운다. */
    fun deleteContact(id: Long) {
        val photoPath = contact(id)?.photoPath ?: ""
        val clear = ContentValues().apply { put("contact_id", 0L) }
        writableDatabase.update("entries", clear, "contact_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("contacts", "id = ?", arrayOf(id.toString()))
        if (photoPath.isNotBlank()) ImageStore.delete(appContext, false, photoPath)
    }

    /** 일지와 사진·표·첨부 행, 사진·첨부 파일까지 함께 지운다. */
    fun delete(id: Long) {
        val files = photos(id).filter { !it.isAsset }.map { it.path }
        val attachFiles = attachments(id).map { it.path }
        writableDatabase.delete("photos", "entry_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("tables", "entry_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("attachments", "entry_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("entries", "id = ?", arrayOf(id.toString()))
        files.forEach { name -> runCatching { File(ImageStore.photosDir(appContext), name).delete() } }
        attachFiles.forEach { name -> AttachmentStore.delete(appContext, name) }
    }

    fun addPhoto(entryId: Long, isAsset: Boolean, path: String, caption: String): Long {
        val order = scalar("SELECT IFNULL(MAX(sort_order), 0) + 1 FROM photos WHERE entry_id = $entryId")
        val values = ContentValues().apply {
            put("entry_id", entryId)
            put("is_asset", if (isAsset) 1 else 0)
            put("path", path)
            put("caption", caption)
            put("sort_order", order)
        }
        return writableDatabase.insert("photos", null, values)
    }

    /** 사진 설명(caption)과 순서를 고친다. */
    fun updatePhoto(photoId: Long, caption: String, sortOrder: Int) {
        val values = ContentValues().apply {
            put("caption", caption)
            put("sort_order", sortOrder)
        }
        writableDatabase.update("photos", values, "id = ?", arrayOf(photoId.toString()))
    }

    /** 일지의 표 블록을 통째로 바꿔 쓴다(순서·행·열 변경 포함). */
    fun replaceTables(entryId: Long, list: List<LogTable>) {
        writableDatabase.beginTransaction()
        try {
            writableDatabase.delete("tables", "entry_id = ?", arrayOf(entryId.toString()))
            for (t in list) {
                val values = ContentValues().apply {
                    put("entry_id", entryId)
                    put("title", t.title)
                    put("pos", t.pos)
                    put("has_header", if (t.hasHeader) 1 else 0)
                    put("cells", t.toJson())
                }
                writableDatabase.insert("tables", null, values)
            }
            writableDatabase.setTransactionSuccessful()
        } finally {
            writableDatabase.endTransaction()
        }
    }

    fun addAttachment(entryId: Long, name: String, mime: String, size: Long, path: String): Long {
        val values = ContentValues().apply {
            put("entry_id", entryId)
            put("display_name", name)
            put("mime", mime)
            put("byte_size", size)
            put("path", path)
            put("added_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("attachments", null, values)
    }

    /** 첨부 행과 앱 안 파일을 함께 지운다. */
    fun deleteAttachment(attachmentId: Long) {
        val path = readableDatabase.rawQuery(
            "SELECT path FROM attachments WHERE id = ?",
            arrayOf(attachmentId.toString())
        ).use { c -> if (c.moveToFirst()) c.getString(0) ?: "" else "" }
        writableDatabase.delete("attachments", "id = ?", arrayOf(attachmentId.toString()))
        if (path.isNotEmpty()) AttachmentStore.delete(appContext, path)
    }

    fun deletePhoto(photoId: Long) {
        val p = photo(photoId) ?: return
        writableDatabase.delete("photos", "id = ?", arrayOf(photoId.toString()))
        if (!p.isAsset) runCatching { File(ImageStore.photosDir(appContext), p.path).delete() }
    }

    // ------------------------------------------------------------------ 내부

    private fun readEntry(c: Cursor): LogEntry = LogEntry(
        id = c.getLong(c.getColumnIndexOrThrow("id")),
        title = c.getString(c.getColumnIndexOrThrow("title")),
        category = c.getString(c.getColumnIndexOrThrow("category")),
        date = c.getString(c.getColumnIndexOrThrow("log_date")) ?: "",
        symptom = c.getString(c.getColumnIndexOrThrow("symptom")) ?: "",
        cause = c.getString(c.getColumnIndexOrThrow("cause")) ?: "",
        action = c.getString(c.getColumnIndexOrThrow("action")) ?: "",
        memo = c.getString(c.getColumnIndexOrThrow("memo")) ?: "",
        keywords = c.getString(c.getColumnIndexOrThrow("keywords")) ?: "",
        page = c.getInt(c.getColumnIndexOrThrow("page_no")),
        isBuiltin = c.getInt(c.getColumnIndexOrThrow("is_builtin")) == 1,
        sortOrder = c.getInt(c.getColumnIndexOrThrow("sort_order")),
        updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
        photoCount = c.getInt(c.getColumnIndexOrThrow("photo_count")),
        contactId = c.getLong(c.getColumnIndexOrThrow("contact_id"))
    )

    private fun readContact(c: Cursor): ContactPerson = ContactPerson(
        id = c.getLong(0),
        name = c.getString(1) ?: "",
        organization = c.getString(2) ?: "",
        title = c.getString(3) ?: "",
        phone = c.getString(4) ?: "",
        email = c.getString(5) ?: "",
        memo = c.getString(6) ?: "",
        photoPath = c.getString(7) ?: "",
        updatedAt = c.getLong(8)
    )

    companion object {
        private const val TAG = "LogDb"
        private const val DB_NAME = "td_worklog.db"
        private const val DB_VERSION = 4

        const val SQL_CREATE_ENTRIES = """CREATE TABLE entries(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    title TEXT NOT NULL,
    category TEXT NOT NULL,
    log_date TEXT NOT NULL DEFAULT '',
    symptom TEXT NOT NULL DEFAULT '',
    cause TEXT NOT NULL DEFAULT '',
    action TEXT NOT NULL DEFAULT '',
    memo TEXT NOT NULL DEFAULT '',
    keywords TEXT NOT NULL DEFAULT '',
    page_no INTEGER NOT NULL DEFAULT 0,
    is_builtin INTEGER NOT NULL DEFAULT 0,
    sort_order INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    contact_id INTEGER NOT NULL DEFAULT 0
)"""

        const val SQL_CREATE_PHOTOS = """CREATE TABLE photos(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    entry_id INTEGER NOT NULL,
    is_asset INTEGER NOT NULL DEFAULT 1,
    path TEXT NOT NULL,
    caption TEXT NOT NULL DEFAULT '',
    sort_order INTEGER NOT NULL DEFAULT 0
)"""

        const val SQL_CREATE_INDEX = "CREATE INDEX idx_photos_entry ON photos(entry_id)"

        const val SQL_CREATE_TABLES = """CREATE TABLE tables(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    entry_id INTEGER NOT NULL,
    title TEXT NOT NULL DEFAULT '',
    pos INTEGER NOT NULL DEFAULT 0,
    has_header INTEGER NOT NULL DEFAULT 1,
    cells TEXT NOT NULL DEFAULT '[]'
)"""

        const val SQL_CREATE_TABLES_INDEX = "CREATE INDEX idx_tables_entry ON tables(entry_id)"

        const val SQL_CREATE_ATTACHMENTS = """CREATE TABLE attachments(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    entry_id INTEGER NOT NULL,
    display_name TEXT NOT NULL,
    mime TEXT NOT NULL DEFAULT '',
    byte_size INTEGER NOT NULL DEFAULT 0,
    path TEXT NOT NULL,
    added_at INTEGER NOT NULL DEFAULT 0
)"""

        const val SQL_CREATE_ATTACHMENTS_INDEX = "CREATE INDEX idx_attachments_entry ON attachments(entry_id)"

        const val SQL_CREATE_CONTACTS = """CREATE TABLE contacts(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    organization TEXT NOT NULL DEFAULT '',
    title TEXT NOT NULL DEFAULT '',
    phone TEXT NOT NULL DEFAULT '',
    email TEXT NOT NULL DEFAULT '',
    memo TEXT NOT NULL DEFAULT '',
    photo_path TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
)"""

        const val SQL_CREATE_CONTACTS_INDEX = "CREATE INDEX idx_contacts_name ON contacts(name)"

        const val BASE_SELECT = "SELECT e.id, e.title, e.category, e.log_date, e.symptom, e.cause, " +
            "e.action, e.memo, e.keywords, e.page_no, e.is_builtin, e.sort_order, e.updated_at, " +
            "(SELECT COUNT(*) FROM photos p WHERE p.entry_id = e.id) AS photo_count, e.contact_id FROM entries e"

        /** 매뉴얼 목록 순서 — 내 매뉴얼을 날짜 내림차순으로, 기본 자료는 PDF 쪽 순서로 */
        const val ENTRY_ORDER = "e.is_builtin ASC, " +
            "CASE WHEN e.is_builtin = 0 THEN e.log_date ELSE '' END DESC, " +
            "CASE WHEN e.is_builtin = 1 THEN e.sort_order ELSE 0 END ASC, " +
            "e.updated_at DESC"

        @Volatile
        private var instance: LogDb? = null

        fun get(context: Context): LogDb =
            instance ?: synchronized(this) {
                instance ?: LogDb(context).also { instance = it }
            }

        /** 테스트에서 DB 를 처음 상태로 되돌린다(앱에서는 쓰지 않음) */
        fun resetForTest() {
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
            }
        }
    }
}
