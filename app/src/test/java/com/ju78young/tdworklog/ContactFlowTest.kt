package com.ju78young.tdworklog

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.backup.BackupManager
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.pdf.PdfExporter
import com.ju78young.tdworklog.util.ImageStore
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** 담당자 명함 저장·사진·연결·검색·백업·PDF 표시와 v2→v3, v3→v4 이행을 확인한다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ContactFlowTest {

    private lateinit var ctx: Context
    private lateinit var db: LogDb

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        LogDb.resetForTest()
        ctx.deleteDatabase("td_worklog.db")
        db = LogDb.get(ctx)
    }

    @After
    fun tearDown() {
        LogDb.resetForTest()
    }

    private fun sampleContact() = ContactPerson(
        name = "테스트 담당자",
        organization = "테스트 장비 업체",
        title = "과장",
        phone = "010-0000-0000",
        email = "contact@example.com",
        memo = "스위처 담당"
    )

    @Test
    fun `담당자를 저장하고 일지에 붙여 검색한다`() {
        val contactId = db.insertContact(sampleContact())
        assertTrue(contactId > 0)
        val entryId = db.insert(
            LogEntry(
                title = "스위처 점검",
                category = "스위처",
                date = "2026-12-12",
                contactId = contactId
            )
        )

        assertEquals(contactId, db.get(entryId)!!.contactId)
        assertEquals("테스트 담당자", db.contactForEntry(entryId)!!.name)
        assertTrue(db.list("010-0000", Categories.ALL).any { it.id == entryId })
        assertTrue(db.list("테스트 장비", Categories.ALL).any { it.id == entryId })

        assertTrue(db.updateContact(sampleContact().copy(id = contactId, title = "차장")))
        assertEquals("차장", db.contact(contactId)!!.title)

        db.deleteContact(contactId)
        assertEquals(0L, db.get(entryId)!!.contactId)
        assertEquals(null, db.contact(contactId))
    }

    @Test
    fun `zip 백업에 담당자 명함과 연결이 함께 들어간다`() {
        val contactId = db.insertContact(sampleContact())
        db.insert(LogEntry(title = "담당자 연결 일지", category = "기타", contactId = contactId))

        val out = ByteArrayOutputStream()
        BackupManager.exportZip(ctx, db, out)

        LogDb.resetForTest()
        ctx.deleteDatabase("td_worklog.db")
        db = LogDb.get(ctx)
        val result = BackupManager.importZip(ctx, db, ByteArrayInputStream(out.toByteArray()))

        assertEquals(1, result.added)
        val restoredEntry = db.list("담당자 연결", Categories.ALL).single()
        val restoredContact = db.contact(restoredEntry.contactId)
        assertNotNull(restoredContact)
        assertEquals("테스트 담당자", restoredContact!!.name)
        assertEquals("contact@example.com", restoredContact.email)
    }

    @Test
    fun `PDF 담당자 명함 줄은 빈 칸을 빼고 연락처를 보여 준다`() {
        val lines = PdfExporter.contactLines(sampleContact())
        assertEquals(
            listOf(
                "테스트 담당자",
                "테스트 장비 업체 · 과장",
                "전화  010-0000-0000",
                "이메일  contact@example.com",
                "스위처 담당"
            ),
            lines
        )
    }

    @Test
    fun `담당자 화면이 열린다`() {
        db.insertContact(sampleContact())
        val controller = Robolectric.buildActivity(ContactsActivity::class.java).setup()
        assertNotNull(controller.get())
        controller.pause().stop().destroy()
    }

    @Test
    fun `v2 데이터베이스가 담당자 표를 더해 열린다`() {
        LogDb.resetForTest()
        ctx.deleteDatabase("td_worklog.db")
        val file = ctx.getDatabasePath("td_worklog.db")
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            old.execSQL(
                """CREATE TABLE entries(
                    id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, category TEXT NOT NULL,
                    log_date TEXT NOT NULL DEFAULT '', symptom TEXT NOT NULL DEFAULT '',
                    cause TEXT NOT NULL DEFAULT '', action TEXT NOT NULL DEFAULT '',
                    memo TEXT NOT NULL DEFAULT '', keywords TEXT NOT NULL DEFAULT '',
                    page_no INTEGER NOT NULL DEFAULT 0, is_builtin INTEGER NOT NULL DEFAULT 0,
                    sort_order INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL)"""
            )
            old.execSQL(
                """CREATE TABLE photos(
                    id INTEGER PRIMARY KEY AUTOINCREMENT, entry_id INTEGER NOT NULL,
                    is_asset INTEGER NOT NULL DEFAULT 1, path TEXT NOT NULL,
                    caption TEXT NOT NULL DEFAULT '', sort_order INTEGER NOT NULL DEFAULT 0)"""
            )
            old.execSQL(
                """CREATE TABLE tables(
                    id INTEGER PRIMARY KEY AUTOINCREMENT, entry_id INTEGER NOT NULL,
                    title TEXT NOT NULL DEFAULT '', pos INTEGER NOT NULL DEFAULT 0,
                    has_header INTEGER NOT NULL DEFAULT 1, cells TEXT NOT NULL DEFAULT '[]')"""
            )
            old.execSQL(
                """CREATE TABLE attachments(
                    id INTEGER PRIMARY KEY AUTOINCREMENT, entry_id INTEGER NOT NULL,
                    display_name TEXT NOT NULL, mime TEXT NOT NULL DEFAULT '',
                    byte_size INTEGER NOT NULL DEFAULT 0, path TEXT NOT NULL,
                    added_at INTEGER NOT NULL DEFAULT 0)"""
            )
            old.execSQL(
                "INSERT INTO entries(title, category, log_date, created_at, updated_at) " +
                    "VALUES('예전 일지', '기타', '2026-12-01', 1, 1)"
            )
            old.version = 2
        }

        db = LogDb.get(ctx)
        val oldEntry = db.list("예전 일지", Categories.ALL).single()
        assertEquals(0L, oldEntry.contactId)
        assertTrue(db.insertContact(sampleContact()) > 0)
    }

    @Test
    fun `담당자 사진이 저장되고 지우면 파일도 지워진다`() {
        val photo = File(ImageStore.photosDir(ctx), "card_test.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val contactId = db.insertContact(sampleContact().copy(photoPath = photo.name))
        assertEquals(photo.name, db.contact(contactId)!!.photoPath)

        assertTrue(db.updateContact(sampleContact().copy(id = contactId, photoPath = "")))
        assertEquals("", db.contact(contactId)!!.photoPath)

        assertTrue(db.updateContact(sampleContact().copy(id = contactId, photoPath = photo.name)))
        db.deleteContact(contactId)
        assertEquals(null, db.contact(contactId))
        assertTrue("명함 사진 파일이 남았다", !photo.exists())
    }

    @Test
    fun `zip 백업에 담당자 사진이 함께 들어간다`() {
        val photo = File(ImageStore.photosDir(ctx), "card_backup.jpg").apply { writeBytes(byteArrayOf(4, 5, 6, 7)) }
        val contactId = db.insertContact(sampleContact().copy(photoPath = photo.name))
        db.insert(LogEntry(title = "사진 명함 일지", category = "기타", contactId = contactId))

        val out = ByteArrayOutputStream()
        BackupManager.exportZip(ctx, db, out)
        photo.delete()

        LogDb.resetForTest()
        ctx.deleteDatabase("td_worklog.db")
        db = LogDb.get(ctx)
        BackupManager.importZip(ctx, db, ByteArrayInputStream(out.toByteArray()))

        val restored = db.contacts().single()
        assertTrue(restored.photoPath.isNotBlank())
        val restoredFile = File(ImageStore.photosDir(ctx), restored.photoPath)
        assertTrue("복원된 명함 사진이 없다", restoredFile.exists() && restoredFile.length() == 4L)
    }

    @Test
    fun `v3 데이터베이스가 사진 칸을 더해 열리고 기존 담당자가 남는다`() {
        LogDb.resetForTest()
        ctx.deleteDatabase("td_worklog.db")
        val file = ctx.getDatabasePath("td_worklog.db")
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            old.execSQL(
                """CREATE TABLE entries(
                    id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, category TEXT NOT NULL,
                    log_date TEXT NOT NULL DEFAULT '', symptom TEXT NOT NULL DEFAULT '',
                    cause TEXT NOT NULL DEFAULT '', action TEXT NOT NULL DEFAULT '',
                    memo TEXT NOT NULL DEFAULT '', keywords TEXT NOT NULL DEFAULT '',
                    page_no INTEGER NOT NULL DEFAULT 0, is_builtin INTEGER NOT NULL DEFAULT 0,
                    sort_order INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL, contact_id INTEGER NOT NULL DEFAULT 0)"""
            )
            old.execSQL(
                """CREATE TABLE photos(
                    id INTEGER PRIMARY KEY AUTOINCREMENT, entry_id INTEGER NOT NULL,
                    is_asset INTEGER NOT NULL DEFAULT 1, path TEXT NOT NULL,
                    caption TEXT NOT NULL DEFAULT '', sort_order INTEGER NOT NULL DEFAULT 0)"""
            )
            old.execSQL(
                """CREATE TABLE tables(
                    id INTEGER PRIMARY KEY AUTOINCREMENT, entry_id INTEGER NOT NULL,
                    title TEXT NOT NULL DEFAULT '', pos INTEGER NOT NULL DEFAULT 0,
                    has_header INTEGER NOT NULL DEFAULT 1, cells TEXT NOT NULL DEFAULT '[]')"""
            )
            old.execSQL(
                """CREATE TABLE attachments(
                    id INTEGER PRIMARY KEY AUTOINCREMENT, entry_id INTEGER NOT NULL,
                    display_name TEXT NOT NULL, mime TEXT NOT NULL DEFAULT '',
                    byte_size INTEGER NOT NULL DEFAULT 0, path TEXT NOT NULL,
                    added_at INTEGER NOT NULL DEFAULT 0)"""
            )
            old.execSQL(
                """CREATE TABLE contacts(
                    id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL,
                    organization TEXT NOT NULL DEFAULT '', title TEXT NOT NULL DEFAULT '',
                    phone TEXT NOT NULL DEFAULT '', email TEXT NOT NULL DEFAULT '',
                    memo TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL)"""
            )
            old.execSQL(
                "INSERT INTO contacts(name, organization, created_at, updated_at) " +
                    "VALUES('예전 담당자', '예전 업체', 1, 1)"
            )
            old.execSQL(
                "INSERT INTO entries(title, category, log_date, created_at, updated_at, contact_id) " +
                    "VALUES('예전 일지', '기타', '2026-12-01', 1, 1, 1)"
            )
            old.version = 3
        }

        db = LogDb.get(ctx)
        val contact = db.contacts().single()
        assertEquals("예전 담당자", contact.name)
        assertEquals("", contact.photoPath)
        assertEquals(contact.id, db.list("예전 일지", Categories.ALL).single().contactId)
        assertTrue(db.updateContact(contact.copy(photoPath = "card_new.jpg")))
        assertEquals("card_new.jpg", db.contact(contact.id)!!.photoPath)
    }
}
