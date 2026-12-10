package com.ju78young.tdworklog

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.backup.BackupManager
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.util.AttachmentStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 일반 파일 첨부 — 보관 폴더 복사(원본 이름·확장자 유지, 중복 이름 회피),
 * 일지와 함께 저장·삭제, zip 백업·복원, 예전(사진만) 백업과의 호환을 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class AttachmentFlowTest {

    private lateinit var ctx: Context
    private lateinit var db: LogDb

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        LogDb.resetForTest()
        db = LogDb.get(ctx)
        AttachmentStore.dir(ctx).deleteRecursively()
        AttachmentStore.dir(ctx).mkdirs()
    }

    @After
    fun tearDown() {
        LogDb.resetForTest()
    }

    @Test
    fun `위험한 글자는 지우고 확장자는 남긴다`() {
        assertEquals("보고서.pdf", AttachmentStore.safeFileName("보고서.pdf"))
        assertEquals("a_b_c.docx", AttachmentStore.safeFileName("a/b\\c.docx"))
        assertEquals("첨부파일", AttachmentStore.safeFileName("   "))
        val long = "가".repeat(200) + ".pdf"
        val safe = AttachmentStore.safeFileName(long)
        assertTrue(safe.length <= 110)
        assertTrue(safe.endsWith(".pdf"))
    }

    @Test
    fun `형식은 확장자로 알아본다`() {
        assertEquals("application/pdf", AttachmentStore.mimeFor("a.pdf"))
        assertEquals("application/x-hwp", AttachmentStore.mimeFor("품의서.hwp"))
        assertEquals(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            AttachmentStore.mimeFor("a.docx")
        )
        assertEquals("text/plain", AttachmentStore.mimeFor("메모.txt"))
        assertEquals("application/zip", AttachmentStore.mimeFor("자료.zip"))
        assertEquals("application/pdf", AttachmentStore.mimeFor("x.pdf", "application/pdf"))
        assertEquals("application/octet-stream", AttachmentStore.mimeFor("정체불명"))
    }

    @Test
    fun `같은 이름은 번호를 붙여 원본을 지키지 않고 새로 복사한다`() {
        val src1 = File(ctx.cacheDir, "src1.bin").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val src2 = File(ctx.cacheDir, "src2.bin").apply { writeBytes(byteArrayOf(4, 5, 6, 7)) }

        val first = AttachmentStore.importFile(ctx, src1, "업무일지.hwp")!!
        val second = AttachmentStore.importFile(ctx, src2, "업무일지.hwp")!!
        assertEquals("업무일지.hwp", first.name)
        assertEquals("업무일지 (2).hwp", second.name)
        assertEquals(first.path, "업무일지.hwp")
        assertEquals(second.path, "업무일지 (2).hwp")
        assertTrue(AttachmentStore.fileFor(ctx, first.path).exists())
        assertTrue(AttachmentStore.fileFor(ctx, second.path).exists())
        assertEquals(3L, first.size)
        assertEquals(4L, second.size)
    }

    @Test
    fun `일지에 첨부를 더하면 목록에 나오고 일지를 지우면 파일도 지워진다`() {
        val src = File(ctx.cacheDir, "manual.pdf").apply { writeBytes(ByteArray(2048) { 7 }) }
        val imported = AttachmentStore.importFile(ctx, src, "현장매뉴얼.pdf")!!
        val id = db.insert(LogEntry(title = "첨부 시험", category = "기타", date = "2026-12-10"))
        val attId = db.addAttachment(id, imported.name, imported.mime, imported.size, imported.path)
        assertTrue(attId > 0)

        val list = db.attachments(id)
        assertEquals(1, list.size)
        assertEquals("현장매뉴얼.pdf", list[0].name)
        assertEquals("application/pdf", list[0].mime)
        assertEquals(2048L, list[0].size)
        assertEquals("2 KB", list[0].sizeLabel())
        assertEquals("PDF", list[0].typeLabel())
        assertTrue(AttachmentStore.fileFor(ctx, list[0].path).exists())

        db.delete(id)
        assertTrue(db.attachments(id).isEmpty())
        assertFalse(AttachmentStore.fileFor(ctx, imported.path).exists())
    }

    @Test
    fun `첨부 하나만 지우면 다른 첨부와 일지는 남는다`() {
        val id = db.insert(LogEntry(title = "첨부 두 개", category = "기타"))
        val a = File(ctx.cacheDir, "a.txt").apply { writeText("가") }
        val b = File(ctx.cacheDir, "b.txt").apply { writeText("나") }
        val ia = AttachmentStore.importFile(ctx, a)!!
        val ib = AttachmentStore.importFile(ctx, b)!!
        val ida = db.addAttachment(id, ia.name, ia.mime, ia.size, ia.path)
        db.addAttachment(id, ib.name, ib.mime, ib.size, ib.path)

        db.deleteAttachment(ida)
        assertEquals(1, db.attachments(id).size)
        assertFalse(AttachmentStore.fileFor(ctx, ia.path).exists())
        assertTrue(AttachmentStore.fileFor(ctx, ib.path).exists())
        assertNotNull(db.get(id))
    }

    @Test
    fun `v1 데이터베이스를 열면 첨부 표가 더해지고 기존 일지는 남는다`() {
        LogDb.resetForTest()
        val file = ctx.getDatabasePath("td_worklog.db")
        file.parentFile?.mkdirs()
        file.delete()
        val raw = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null)
        raw.execSQL(LogDb.SQL_CREATE_ENTRIES)
        raw.execSQL(LogDb.SQL_CREATE_PHOTOS)
        raw.execSQL(LogDb.SQL_CREATE_TABLES)
        raw.execSQL(LogDb.SQL_CREATE_INDEX)
        raw.execSQL(LogDb.SQL_CREATE_TABLES_INDEX)
        raw.execSQL("INSERT INTO entries(title,category,created_at,updated_at) VALUES('옛 일지','기타',1,1)")
        raw.version = 1
        raw.close()

        val upgraded = LogDb.get(ctx)
        val old = upgraded.list("", Categories.ALL).single()
        assertEquals("옛 일지", old.title)
        // 새 표가 생겼으니 첨부를 더할 수 있다(기존 일지·사진 표는 그대로)
        upgraded.addAttachment(old.id, "x.pdf", "application/pdf", 10L, "x.pdf")
        assertEquals(1, upgraded.attachments(old.id).size)
        assertEquals(2, android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).version)
    }

    @Test
    fun `zip 백업에 첨부 파일이 담기고 복원하면 원래 이름과 용량으로 돌아온다`() {
        val id = db.insert(LogEntry(title = "백업 첨부", category = "기타", date = "2026-12-10"))
        val src = File(ctx.cacheDir, "plan.xlsx").apply { writeBytes(ByteArray(1500) { 3 }) }
        val imported = AttachmentStore.importFile(ctx, src, "방송계획.xlsx")!!
        db.addAttachment(id, imported.name, imported.mime, imported.size, imported.path)

        val bytes = ByteArrayOutputStream()
        BackupManager.exportZip(ctx, db, bytes)

        // zip 안에 첨부가 실제로 들어 있는지
        val names = ArrayList<String>()
        ZipInputStream(ByteArrayInputStream(bytes.toByteArray())).use { zin ->
            var e = zin.nextEntry
            while (e != null) {
                names += e.name
                zin.closeEntry()
                e = zin.nextEntry
            }
        }
        assertTrue("zip 목록: $names", names.contains("attachments/방송계획.xlsx"))

        // 전부 지우고 복원
        db.list("", Categories.ALL).forEach { db.delete(it.id) }
        AttachmentStore.dir(ctx).deleteRecursively()
        val result = BackupManager.importZip(ctx, db, ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(1, result.added)
        assertEquals(1, result.files)

        val entry = db.list("", Categories.ALL).single()
        val restored = db.attachments(entry.id).single()
        assertEquals("방송계획.xlsx", restored.name)
        assertEquals(1500L, restored.size)
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", restored.mime)
        assertTrue(AttachmentStore.fileFor(ctx, restored.path).exists())
        assertEquals(1500, AttachmentStore.fileFor(ctx, restored.path).readBytes().size)
    }

    @Test
    fun `zip 안의 위험한 경로는 풀지 않는다`() {
        val json = """
            {"app":"TD 업무일지","version":2,"exportedAt":"지금","entries":[
              {"title":"경로 시험","category":"기타","photos":[],"tables":[],
               "attachments":[{"name":"evil.txt","mime":"text/plain","size":4,"path":"../evil.txt"}]}
            ]}
        """.trimIndent()
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { z ->
            z.putNextEntry(ZipEntry("backup.json"))
            z.write(json.toByteArray(Charsets.UTF_8))
            z.closeEntry()
            z.putNextEntry(ZipEntry("attachments/../evil.txt"))
            z.write("evil".toByteArray())
            z.closeEntry()
        }
        val result = BackupManager.importZip(ctx, db, ByteArrayInputStream(zip.toByteArray()))
        assertEquals(1, result.added)
        assertEquals(0, result.files)
        assertFalse("임시 폴더 밖으로 풀리면 안 된다", File(ctx.cacheDir, "evil.txt").exists())
        assertFalse(File(ctx.cacheDir.parentFile, "evil.txt").exists())
    }

    @Test
    fun `예전 판의 사진만 있는 백업도 그대로 읽는다`() {
        // v1: attachments 항목 자체가 없다
        val json = """
            {"app":"TD 업무일지","version":1,"exportedAt":"2026-12-08 09:00","entries":[
              {"title":"예전 백업","category":"기타","date":"2026-12-08","symptom":"본문",
               "photos":[],"tables":[]}
            ]}
        """.trimIndent()
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { z ->
            z.putNextEntry(ZipEntry("backup.json"))
            z.write(json.toByteArray(Charsets.UTF_8))
            z.closeEntry()
        }
        val result = BackupManager.importZip(ctx, db, ByteArrayInputStream(zip.toByteArray()))
        assertEquals(1, result.added)
        assertEquals(0, result.files)
        val entry = db.list("", Categories.ALL).single()
        assertEquals("예전 백업", entry.title)
        assertTrue(db.attachments(entry.id).isEmpty())
    }
}
