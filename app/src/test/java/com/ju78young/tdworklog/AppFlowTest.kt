package com.ju78young.tdworklog

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.backup.BackupManager
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.LogTable
import com.ju78young.tdworklog.pdf.PdfSave
import com.ju78young.tdworklog.util.AttachmentStore
import com.ju78young.tdworklog.util.FileOpener
import com.ju78young.tdworklog.util.ImageStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.io.File

/**
 * 안드로이드 런타임 흉내(Robolectric)로 실제 앱 코드를 돌려 본다.
 * 빈 상태로 시작 → 일지·사진·표 저장 → 검색 → zip 백업/복원 → 화면 띄우기까지 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class AppFlowTest {

    private lateinit var ctx: Context
    private lateinit var db: LogDb

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        LogDb.resetForTest()
        db = LogDb.get(ctx)
        // Robolectric 은 시험마다 앱 폴더가 바뀌는데 androidx FileProvider 는 경로 표를 정적으로 캐시한다.
        // 실제 기기에는 없는 문제라 시험에서만 비운다(다른 시험이 먼저 FileProvider 를 썼을 때 대비).
        runCatching {
            val f = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            f.isAccessible = true
            (f.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    @After
    fun tearDown() {
        LogDb.resetForTest()
    }

    @Test
    fun `첫 실행은 빈 업무일지로 시작한다`() {
        val (mine, builtin, photos) = db.counts()
        assertEquals(0, mine)
        assertEquals(0, builtin)
        assertEquals(0, photos)
        assertTrue(db.list("", Categories.ALL).isEmpty())
        // 앱 안에 미리 담아 두는 자료(assets)가 없다
        assertFalse(File("src/main/assets").exists())
    }

    @Test
    fun `새 일지를 사진·표와 함께 저장하고 다시 읽는다`() {
        val id = db.insert(
            LogEntry(
                title = "스위처 출력이 검게 나옴",
                category = "트러블슈팅",
                date = "2026-12-08",
                symptom = "생방송 중 PGM 모니터가 검게 변함",
                action = "예비 라인으로 대체"
            )
        )
        assertTrue(id > 0)

        val p1 = db.addPhoto(id, false, "p_test_1.jpg", "이러이러해서 이렇게 했다")
        assertTrue(p1 > 0)
        db.updatePhoto(p1, "설명 수정", 0)

        db.replaceTables(
            id,
            listOf(
                LogTable(
                    entryId = id,
                    title = "장비별 IP",
                    pos = 1,
                    hasHeader = true,
                    cells = listOf(listOf("장비", "IP"), listOf("SW-A", "10.0.0.5"))
                )
            )
        )

        val loaded = db.get(id)!!
        assertEquals("스위처 출력이 검게 나옴", loaded.title)
        assertEquals("설명 수정", db.photos(id).single().caption)
        assertEquals("10.0.0.5", db.tables(id).single().cell(1, 1))
        assertEquals(1, loaded.photoCount)

        // 표 값으로도 찾힌다
        assertTrue(db.list("10.0.0.5", Categories.ALL).any { it.id == id })
        assertEquals(id, db.list("", Categories.ALL).first().id)

        db.delete(id)
        assertEquals(null, db.get(id))
        assertTrue(db.photos(id).isEmpty())
        assertTrue(db.tables(id).isEmpty())
    }

    @Test
    fun `검색은 제목·본문·표 값·사진 설명까지 찾는다`() {
        val a = db.insert(LogEntry(title = "리피터 대체", category = "트러블슈팅", symptom = "신호가 끊김"))
        val b = db.insert(LogEntry(title = "장비 대장", category = "서버/네트워크"))
        db.addPhoto(b, false, "p_search.jpg", "랙 뒤편 케이블 정리")
        db.replaceTables(b, listOf(LogTable(title = "IP", cells = listOf(listOf("장비", "IP"), listOf("SW-A", "10.0.0.7")))))

        assertEquals(listOf(a), db.list("리피터", Categories.ALL).map { it.id })
        assertEquals(listOf(b), db.list("10.0.0.7", Categories.ALL).map { it.id })
        assertEquals(listOf(b), db.list("케이블", Categories.ALL).map { it.id })
        assertEquals(1, db.list("", "서버/네트워크").size)
        assertTrue(db.list("존재하지않는낱말", Categories.ALL).isEmpty())
    }

    @Test
    fun `zip 백업을 만들고 그대로 복원한다`() {
        val id = db.insert(LogEntry(title = "백업 시험 일지", category = "기타", date = "2026-12-08"))
        File(ImageStore.photosDir(ctx), "p_backup_1.jpg")
            .writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x01, 0x02, 0x03))
        db.addPhoto(id, false, "p_backup_1.jpg", "사진 설명")
        db.replaceTables(id, listOf(LogTable(title = "표", cells = listOf(listOf("a", "b"), listOf("1", "2")))))

        val bytes = ByteArrayOutputStream()
        val count = BackupManager.exportZip(ctx, db, bytes)
        assertEquals(1, count)
        assertTrue(bytes.size() > 500)

        for (e in db.list("", Categories.ALL)) db.delete(e.id)
        assertEquals(0, db.list("", Categories.ALL).size)

        val result = BackupManager.importZip(ctx, db, ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(1, result.added)
        assertEquals(1, result.photos)
        val mine = db.list("", Categories.ALL).single()
        assertEquals("백업 시험 일지", mine.title)
        assertEquals("사진 설명", db.photos(mine.id).single().caption)
        assertEquals("2", db.tables(mine.id).single().cell(1, 1))
        // 사진 파일도 앱 사진 폴더에 실제로 복원됐다
        assertTrue(File(ImageStore.photosDir(ctx), db.photos(mine.id).single().path).exists())
        assertFalse(db.photos(mine.id).single().isAsset)
    }

    @Test
    fun `asset 으로 적힌 사진이라도 zip 에 파일이 있으면 복원한다`() {
        // 다른 판(기본 자료를 품은 앱)에서 만든 백업: JSON 은 asset 경로, zip 에는 사진 파일이 함께 있다
        val json = """
            {"app":"TD 업무일지","version":1,"exportedAt":"2026-12-08 09:00","entries":[
              {"title":"기본 자료로 들어온 일지","category":"기타","date":"","symptom":"본문",
               "page":1,"isBuiltin":true,"sortOrder":1,
               "photos":[{"asset":"img/p01.jpg","caption":"원본 쪽"}],
               "tables":[]}
            ]}
        """.trimIndent()
        val image = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x11, 0x22, 0x33)
        val zip = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(zip).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("backup.json"))
            z.write(json.toByteArray(Charsets.UTF_8))
            z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("photos/p01.jpg"))
            z.write(image)
            z.closeEntry()
        }

        val result = BackupManager.importZip(ctx, db, ByteArrayInputStream(zip.toByteArray()))
        assertEquals(1, result.added)
        assertEquals(1, result.photos)
        val entry = db.list("", Categories.ALL).single()
        val photo = db.photos(entry.id).single()
        assertFalse("zip 에 파일이 있으므로 기기 안 사진으로 복원해야 한다", photo.isAsset)
        assertEquals("원본 쪽", photo.caption)
        assertTrue(File(ImageStore.photosDir(ctx), photo.path).exists())
        assertEquals(1, entry.page)
        assertTrue(entry.isBuiltin)
    }

    @Test
    fun `같은 기본 자료는 두 번 가져오지 않는다`() {
        val json = """
            {"app":"TD 업무일지","version":1,"exportedAt":"지금","entries":[
              {"title":"기본 1쪽","category":"기타","page":1,"isBuiltin":true,"photos":[],"tables":[]}
            ]}
        """.trimIndent()
        val zip = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(zip).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("backup.json"))
            z.write(json.toByteArray(Charsets.UTF_8))
            z.closeEntry()
        }
        val bytes = zip.toByteArray()
        assertEquals(1, BackupManager.importZip(ctx, db, ByteArrayInputStream(bytes)).added)
        val second = BackupManager.importZip(ctx, db, ByteArrayInputStream(bytes))
        assertEquals(0, second.added)
        assertEquals(1, second.skipped)
    }

    @Test
    fun `메인·상세·수정·설정 화면이 정상으로 뜬다`() {
        val id = db.insert(LogEntry(title = "화면 시험", category = "기타", date = "2026-12-08"))
        File(ImageStore.photosDir(ctx), "p_screen.jpg")
            .writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x01))
        db.addPhoto(id, false, "p_screen.jpg", "사진")

        assertNotNull(Robolectric.buildActivity(MainActivity::class.java).setup().get())
        assertNotNull(
            Robolectric.buildActivity(
                DetailActivity::class.java,
                Intent().putExtra(DetailActivity.EXTRA_ID, id)
            ).setup().get()
        )
        assertNotNull(
            Robolectric.buildActivity(
                EditActivity::class.java,
                Intent().putExtra(EditActivity.EXTRA_ID, id)
            ).setup().get()
        )
        assertNotNull(Robolectric.buildActivity(SettingsActivity::class.java).setup().get())
        assertNotNull(
            Robolectric.buildActivity(
                ViewerActivity::class.java,
                Intent().putExtra(ViewerActivity.EXTRA_ENTRY_ID, id).putExtra(ViewerActivity.EXTRA_INDEX, 0)
            ).setup().get()
        )
    }

    @Test
    fun `빈 상태에서도 메인·작성 화면이 뜬다`() {
        assertNotNull(Robolectric.buildActivity(MainActivity::class.java).setup().get())
        assertNotNull(Robolectric.buildActivity(EditActivity::class.java).setup().get())
    }

    @Test
    fun `첨부가 있는 일지의 상세·수정 화면이 정상으로 뜨고 파일을 지킬 수 있다`() {
        val id = db.insert(LogEntry(title = "첨부 화면 시험", category = "기타", date = "2026-12-10"))
        val src = File(ctx.cacheDir, "ui.pdf").apply { writeBytes(ByteArray(1200) { 1 }) }
        val imported = AttachmentStore.importFile(ctx, src, "현장사진정리.pdf")!!
        db.addAttachment(id, imported.name, imported.mime, imported.size, imported.path)

        assertNotNull(
            Robolectric.buildActivity(
                DetailActivity::class.java,
                Intent().putExtra(DetailActivity.EXTRA_ID, id)
            ).setup().get()
        )
        assertNotNull(
            Robolectric.buildActivity(
                EditActivity::class.java,
                Intent().putExtra(EditActivity.EXTRA_ID, id)
            ).setup().get()
        )
        assertEquals(1, db.attachments(id).size)
    }

    @Test
    fun `PDF 저장 파일이 FileProvider 주소로 바뀐다`() {
        // 예전 판은 file_paths.xml 에 Documents/pdf/ 가 없어 "Failed to find configured root" 로
        // 실패했고, 그 예외를 잡아 "PDF 를 열 수 있는 앱이 없습니다" 토스트가 났다.
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val file = File(PdfSave.dir(activity), "주소시험.pdf").apply { writeText("%PDF-1.4") }
        assertTrue("PDF 저장 폴더에 파일이 없다", file.exists())
        val uri = FileOpener.uriFor(activity, file)
        assertEquals("content", uri.scheme)
        assertTrue(uri.toString(), uri.toString().startsWith("content://"))
        assertTrue(uri.toString(), uri.toString().contains("fileprovider"))
    }
}
