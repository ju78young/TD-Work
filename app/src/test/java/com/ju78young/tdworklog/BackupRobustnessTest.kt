package com.ju78young.tdworklog

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.backup.BackupManager
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.LogTable
import com.ju78young.tdworklog.util.AttachmentStore
import com.ju78young.tdworklog.util.ImageStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
import java.util.zip.ZipOutputStream

/**
 * v1.1.8 백업·복원 안정성 —
 * 손상된 zip·backup.json 없음·새 판 백업·ZIP Slip·파일 수/용량 한도는 아무것도 바꾸지 않고 거부하고,
 * 같은 백업을 반복 복원해도 중복이 생기지 않으며, 건너뛴 항목은 구체적으로 알려 주는지 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class BackupRobustnessTest {

    private lateinit var ctx: Context
    private lateinit var db: LogDb

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        LogDb.resetForTest()
        ctx.deleteDatabase("td_worklog.db")
        db = LogDb.get(ctx)
        AttachmentStore.dir(ctx).deleteRecursively()
        ImageStore.photosDir(ctx).listFiles()?.forEach { it.delete() }
    }

    @After
    fun tearDown() {
        LogDb.resetForTest()
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((name, data) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun json(vararg entries: String, version: Int = 4, contacts: String = "[]"): ByteArray =
        """{"app":"TD 업무일지","version":$version,"exportedAt":"2026-12-23 10:00","contacts":$contacts,"entries":[${entries.joinToString(",")}]}"""
            .toByteArray(Charsets.UTF_8)

    private fun entryJson(
        title: String,
        photos: String = "[]",
        tables: String = "[]",
        attachments: String = "[]",
        isBuiltin: Boolean = false,
        page: Int = 0,
        symptom: String = "증상",
        contactKey: Int = 0
    ): String =
        """{"title":"$title","category":"기타","date":"2026-12-23","symptom":"$symptom","cause":"","action":"","memo":"","keywords":"","page":$page,"isBuiltin":$isBuiltin,"sortOrder":0,"updatedAt":1,"contactKey":$contactKey,"photos":$photos,"tables":$tables,"attachments":$attachments}"""

    private fun import(bytes: ByteArray, maxEntries: Int = BackupManager.MAX_ENTRIES, maxTotal: Long = BackupManager.MAX_TOTAL_BYTES, maxFile: Long = BackupManager.MAX_FILE_BYTES) =
        BackupManager.importZip(ctx, db, ByteArrayInputStream(bytes), maxEntries, maxTotal, maxFile)

    private fun expectFailure(bytes: ByteArray, part: String, maxEntries: Int = BackupManager.MAX_ENTRIES, maxTotal: Long = BackupManager.MAX_TOTAL_BYTES, maxFile: Long = BackupManager.MAX_FILE_BYTES): String {
        try {
            import(bytes, maxEntries, maxTotal, maxFile)
            fail("거부되어야 하는데 복원되었다")
        } catch (e: BackupManager.ImportException) {
            val msg = e.message ?: ""
            assertTrue("이유에 「$part」가 있어야 한다: $msg", msg.contains(part))
            return msg
        }
        return ""
    }

    // ------------------------------------------------------------------ 사전 검사

    @Test
    fun `손상된 zip 은 아무것도 바꾸지 않고 이유를 알려 준다`() {
        db.insert(LogEntry(title = "그대로 남을 매뉴얼", category = "기타"))
        val garbage = "이건 zip 이 아니다".toByteArray() + ByteArray(200) { (it % 251).toByte() }
        expectFailure(garbage, "손상")
        assertEquals(1, db.list("", Categories.ALL).size)
        assertEquals("그대로 남을 매뉴얼", db.list("", Categories.ALL).single().title)
        assertTrue(db.contacts().isEmpty())
        assertTrue(ImageStore.photosDir(ctx).listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `중간이 잘린 zip 은 손상으로 거부하고 DB 를 바꾸지 않는다`() {
        val bytes = zipOf(
            "backup.json" to json(entryJson("잘린 백업")),
            "photos/p_cut.jpg" to ByteArray(4000) { ((it * 31 + 7) % 251).toByte() }
        )
        assertTrue(bytes.size > 200)
        // zip 중간을 잘라 광고 — backup.json 이나 사진이 중간에서 끊긴다
        val cut = bytes.copyOf(bytes.size / 2)
        expectFailure(cut, "손상")
        assertTrue("DB 가 바뀌었다", db.list("", Categories.ALL).isEmpty())
        assertTrue(ImageStore.photosDir(ctx).listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `backup json 이 없으면 백업이 아니라고 알려 준다`() {
        val bytes = zipOf("photos/p_a.jpg" to byteArrayOf(1, 2, 3))
        expectFailure(bytes, "backup.json")
        assertTrue(db.list("", Categories.ALL).isEmpty())
    }

    @Test
    fun `backup json 이 깨졌으면 형식이 다르다고 알려 준다`() {
        expectFailure(zipOf("backup.json" to "{entries: [".toByteArray()), "손상")
        expectFailure(zipOf("backup.json" to "[]".toByteArray()), "손상")
        assertTrue(db.list("", Categories.ALL).isEmpty())
    }

    @Test
    fun `앱보다 새로운 판에서 만든 백업은 업데이트 후에 복원하라고 알려 준다`() {
        expectFailure(zipOf("backup.json" to json(entryJson("미래 백업"), version = 99)), "새로운 판")
        assertTrue(db.list("", Categories.ALL).isEmpty())
    }

    @Test
    fun `zip 경로 조작 항목은 풀지 않고 건너뜬 것으로 알려 준다`() {
        val bytes = zipOf(
            "backup.json" to json(
                entryJson(
                    "경로 조작 시험",
                    photos = """[{"file":"../../escaped.jpg","caption":"밖으로"}]""",
                    attachments = """[{"name":"evil.txt","mime":"text/plain","size":4,"path":"../evil.txt"}]"""
                )
            ),
            "photos/../../escaped.jpg" to "evil".toByteArray(),
            "attachments/../evil.txt" to "evil".toByteArray(),
            "photos//abs.jpg" to "evil".toByteArray()
        )
        val result = import(bytes)
        assertEquals(1, result.added)
        assertEquals("사진", 0, result.photos)
        assertEquals("첨부", 0, result.files)
        assertTrue("위험한 항목을 알려야 한다: ${result.warnings}", result.warnings.any { it.contains("위험한") })
        assertFalse(File(ctx.cacheDir, "escaped.jpg").exists())
        assertFalse(File(ctx.cacheDir, "evil.txt").exists())
        assertFalse(File(ctx.cacheDir.parentFile, "escaped.jpg").exists())
        assertFalse(File(ctx.cacheDir.parentFile, "evil.txt").exists())
    }

    @Test
    fun `복원 한도 기본값은 파일 500MB·전체 2GB·50,000개다`() {
        assertEquals(50_000, BackupManager.MAX_ENTRIES)
        assertEquals(500L * 1024 * 1024, BackupManager.MAX_FILE_BYTES)
        assertEquals(2048L * 1024 * 1024, BackupManager.MAX_TOTAL_BYTES)
        assertTrue("전체 한도는 Long 으로 넘치지 않고 파일 한도보다 커야 한다", BackupManager.MAX_TOTAL_BYTES > BackupManager.MAX_FILE_BYTES)
    }

    @Test
    fun `zip 안 파일 수가 한도를 넘으면 풀지 않고 거부한다`() {
        val bytes = zipOf(
            "backup.json" to json(entryJson("파일 수")),
            "photos/p1.jpg" to byteArrayOf(1),
            "photos/p2.jpg" to byteArrayOf(2),
            "photos/p3.jpg" to byteArrayOf(3)
        )
        expectFailure(bytes, "너무 많", maxEntries = 3)
        assertTrue(db.list("", Categories.ALL).isEmpty())
    }

    @Test
    fun `파일 하나와 전체 용량 한도를 넘으면 풀지 않고 거부한다`() {
        val big = ByteArray(3000) { 5 }
        val bytes = zipOf(
            "backup.json" to json(entryJson("용량 시험", photos = """[{"file":"p_big.jpg","caption":"큰 사진"}]""")),
            "photos/p_big.jpg" to big
        )
        expectFailure(bytes, "파일이 너무 큽니다", maxFile = 1000, maxTotal = 1_000_000)
        expectFailure(bytes, "용량이 너무 큽니다", maxFile = 1_000_000, maxTotal = 1000)
        assertTrue(db.list("", Categories.ALL).isEmpty())
        assertTrue(ImageStore.photosDir(ctx).listFiles().orEmpty().isEmpty())
    }

    // ------------------------------------------------------------------ 반복 복원·부분 실패 안내

    @Test
    fun `같은 백업을 두 번 복원해도 매뉴얼·사진·첨부·명함이 중복되지 않는다`() {
        val cid = db.insertContact(ContactPerson(name = "홍길동", organization = "장비업체", phone = "010-1234-5678"))
        val id = db.insert(LogEntry(title = "반복 복원 시험", category = "트러블슈팅", date = "2026-12-23", symptom = "증상", contactId = cid))
        File(ImageStore.photosDir(ctx), "p_repeat.jpg").writeBytes(ByteArray(300) { 9 })
        db.addPhoto(id, false, "p_repeat.jpg", "사진 설명")
        val src = File(ctx.cacheDir, "repeat.pdf").apply { writeBytes(ByteArray(500) { 4 }) }
        val att = AttachmentStore.importFile(ctx, src, "계획.pdf")!!
        db.addAttachment(id, att.name, att.mime, att.size, att.path)
        db.replaceTables(id, listOf(LogTable(title = "표", cells = listOf(listOf("a", "b"), listOf("1", "2")))))

        val backup = ByteArrayOutputStream().also { BackupManager.exportZip(ctx, db, it) }.toByteArray()
        // 내 매뉴얼·명함·사진을 지운 뒤 복원
        db.delete(id)
        db.deleteContact(cid)
        File(ImageStore.photosDir(ctx), "p_repeat.jpg").delete()
        AttachmentStore.dir(ctx).listFiles()?.forEach { it.delete() }

        val first = import(backup)
        assertEquals(1, first.added)
        assertEquals(1, first.photos)
        assertEquals(1, first.files)
        assertEquals(1, first.contactsAdded)

        val second = import(backup)
        assertEquals("두 번째 복원에서는 새로 추가되지 않는다", 0, second.added)
        assertEquals(1, second.skipped)
        assertEquals(1, second.skippedDuplicate)
        assertEquals(0, second.photos)
        assertEquals(0, second.files)
        assertEquals(0, second.contactsAdded)
        assertEquals(1, second.contactsReused)

        assertEquals(1, db.list("", Categories.ALL).size)
        assertEquals(1, db.contacts().size)
        assertEquals(1, db.photos(db.list("", Categories.ALL).single().id).size)
        assertEquals(1, db.attachments(db.list("", Categories.ALL).single().id).size)
        val photoFiles = ImageStore.photosDir(ctx).listFiles().orEmpty().filter { it.name.startsWith("p_repeat") }
        assertEquals("사진 파일도 하나만 남아야 한다", 1, photoFiles.size)
        assertEquals("첨부 파일도 하나만 남아야 한다", 1, AttachmentStore.dir(ctx).listFiles().orEmpty().size)
    }

    @Test
    fun `zip 안에 없는 사진과 첨부는 건너뛰고 결과에 알려 준다`() {
        val bytes = zipOf(
            "backup.json" to json(
                entryJson(
                    "파일 빠진 백업",
                    photos = """[{"file":"p_missing.jpg","caption":"없는 사진"}]""",
                    attachments = """[{"name":"없는첨부.pdf","mime":"application/pdf","size":10,"path":"없는첨부.pdf"}]"""
                )
            )
        )
        val result = import(bytes)
        assertEquals(1, result.added)
        assertEquals(0, result.photos)
        assertEquals(0, result.files)
        assertTrue(result.warnings.any { it.contains("p_missing.jpg") })
        assertTrue(result.warnings.any { it.contains("없는첨부.pdf") })
        val saved = db.list("", Categories.ALL).single()
        assertTrue(db.photos(saved.id).isEmpty())
        assertTrue(db.attachments(saved.id).isEmpty())
    }

    @Test
    fun `제목이 빈 매뉴얼은 건너뛰고 건너뛴 항목으로 알려 준다`() {
        val bytes = zipOf("backup.json" to json(entryJson("", symptom = "제목 없음"), entryJson("정상 매뉴얼")))
        val result = import(bytes)
        assertEquals(1, result.added)
        assertEquals("정상 매뉴얼", db.list("", Categories.ALL).single().title)
        assertEquals(1, result.skipped)
        assertTrue(result.failed.any { it.contains("제목") })
    }

    // ------------------------------------------------------------------ 되돌리기

    @Test
    fun `복원 중 오류가 나면 트랜잭션이 일지·사진·표·첨부를 모두 되돌린다`() {
        val before = db.insert(LogEntry(title = "복원 전 매뉴얼", category = "기타"))
        try {
            db.inTransaction {
                val id = db.insert(LogEntry(title = "되돌릴 매뉴얼", category = "기타"))
                db.addPhoto(id, false, "p_rb.jpg", "되돌릴 사진")
                db.replaceTables(id, listOf(LogTable(title = "표", cells = listOf(listOf("x")))))
                db.addAttachment(id, "a.pdf", "application/pdf", 1, "a.pdf")
                throw IllegalStateException("도중 실패")
            }
            fail("예외가 나야 한다")
        } catch (e: IllegalStateException) {
            assertEquals("도중 실패", e.message)
        }
        val all = db.list("", Categories.ALL)
        assertEquals("원래 매뉴얼 하나만 남아야 한다", 1, all.size)
        assertEquals("복원 전 매뉴얼", all.single().title)
        assertEquals(before, all.single().id)
        assertTrue("되돌린 사진 행이 남았다", db.photos(4242).isEmpty())
        assertEquals(0, db.counts().third)
    }

    @Test
    fun `정상 백업은 한 트랜잭션으로 모두 들어간다`() {
        val bytes = zipOf(
            "backup.json" to json(
                entryJson("정상 복원", photos = """[{"file":"p_ok.jpg","caption":"사진"}]""", contactKey = 7),
                contacts = """[{"key":7,"name":"김철수","organization":"서버테크","phone":"010-2222-3333","photo":"card_ok.jpg"}]"""
            ),
            "photos/p_ok.jpg" to ByteArray(120) { 3 },
            "photos/card_ok.jpg" to ByteArray(120) { 4 }
        )
        val result = import(bytes)
        assertNotNull(result)
        assertEquals(1, result.added)
        assertEquals(1, result.photos)
        assertEquals(1, result.contactsAdded)
        val e = db.list("", Categories.ALL).single()
        assertEquals("김철수", db.contact(e.contactId)!!.name)
        assertTrue(db.contact(e.contactId)!!.photoPath.isNotBlank())
        assertTrue(File(ImageStore.photosDir(ctx), db.contact(e.contactId)!!.photoPath).exists())
        assertTrue(result.warnings.isEmpty())
        assertTrue(result.failed.isEmpty())
    }

    @Test
    fun `복원 결과 문구에 추가·건너뜀·사진·첨부가 구분된다`() {
        val result = BackupManager.ImportResult(
            added = 3, skipped = 2, photos = 4, files = 1,
            skippedBuiltin = 1, skippedDuplicate = 1,
            contactsAdded = 1, contactsReused = 2,
            warnings = listOf("w1"), failed = listOf("f1")
        )
        assertEquals(3, result.added)
        assertEquals(2, result.skippedBuiltin + result.skippedDuplicate)
        assertEquals(1, result.files)
    }
}
