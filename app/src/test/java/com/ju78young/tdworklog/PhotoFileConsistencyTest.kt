package com.ju78young.tdworklog

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.ManualDraft
import com.ju78young.tdworklog.data.ManualFile
import com.ju78young.tdworklog.data.ManualPhoto
import com.ju78young.tdworklog.util.AttachmentStore
import com.ju78young.tdworklog.util.ImageStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.File

/**
 * v1.1.8 사진·첨부 파일과 DB 일치 —
 * 추가·교체·삭제 뒤 실제 파일과 DB 행이 어긋나지 않고, 앱을 다시 열어도 그대로이며,
 * 없는 파일을 가리키면 화면이 빈칸/검은 화면 대신 이유를 보여 주는지 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "ko-rKR-w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class PhotoFileConsistencyTest {

    private lateinit var ctx: Context
    private lateinit var db: LogDb

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        LogDb.resetForTest()
        ctx.deleteDatabase("td_worklog.db")
        db = LogDb.get(ctx)
        ImageStore.photosDir(ctx).listFiles()?.forEach { it.delete() }
        AttachmentStore.dir(ctx).listFiles()?.forEach { it.delete() }
    }

    @After
    fun tearDown() {
        LogDb.resetForTest()
    }

    private fun jpeg(name: String): String {
        val bmp = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF223344.toInt())
        c.drawRect(20f, 20f, 300f, 120f, Paint().apply { color = 0xFFCCBB44.toInt() })
        val f = File(ctx.cacheDir, name)
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bmp.recycle()
        return ImageStore.importFile(ctx, f)!!
    }

    @Test
    fun `사진 추가·교체·삭제가 파일과 DB에 똑같이 반영되고 다시 열어도 그대로다`() {
        val p1 = jpeg("a.jpg")
        val id = db.saveManual(
            ManualDraft(
                LogEntry(title = "사진 관리 시험", category = "기타", date = "2026-12-23"),
                photos = listOf(ManualPhoto(0, false, p1, "첫 사진")),
                tables = emptyList(), files = emptyList(),
                removedPhotoIds = emptyList(), removedAttachmentIds = emptyList()
            )
        )
        val pid1 = db.photos(id).single().id
        assertTrue(File(ImageStore.photosDir(ctx), p1).exists())
        assertEquals(p1, db.photos(id).single().path)

        // 앱을 다시 연 것처럼 DB 를 새로 열어도 그대로
        LogDb.resetForTest()
        db = LogDb.get(ctx)
        assertEquals("첫 사진", db.photos(id).single().caption)
        assertTrue(File(ImageStore.photosDir(ctx), p1).exists())

        // 교체 — 옛 파일은 지워지고 새 파일과 행 하나만 남는다
        val p2 = jpeg("b.jpg")
        db.saveManual(
            ManualDraft(
                db.get(id)!!.copy(),
                photos = listOf(ManualPhoto(pid1, false, p2, "바꾼 사진")),
                tables = emptyList(), files = emptyList(),
                removedPhotoIds = emptyList(), removedAttachmentIds = emptyList()
            )
        )
        assertFalse("교체한 옛 사진 파일이 남았다", File(ImageStore.photosDir(ctx), p1).exists())
        assertTrue(File(ImageStore.photosDir(ctx), p2).exists())
        val afterReplace = db.photos(id).single()
        assertEquals(p2, afterReplace.path)
        assertEquals("바꾼 사진", afterReplace.caption)
        assertEquals(pid1, afterReplace.id)

        // 사진 하나 더 붙이기(순서 1)
        val p3 = jpeg("c.jpg")
        db.saveManual(
            ManualDraft(
                db.get(id)!!.copy(),
                photos = listOf(
                    ManualPhoto(pid1, false, p2, "바꾼 사진"),
                    ManualPhoto(0, false, p3, "새 사진")
                ),
                tables = emptyList(), files = emptyList(),
                removedPhotoIds = emptyList(), removedAttachmentIds = emptyList()
            )
        )
        val two = db.photos(id)
        assertEquals(listOf("바꾼 사진", "새 사진"), two.map { it.caption })
        assertEquals(listOf(0, 1), two.map { it.sortOrder })
        assertEquals(2, db.get(id)!!.photoCount)

        // 순서 바꾸기 — 화면 순서가 sort_order 에 그대로
        val pid3 = two[1].id
        db.saveManual(
            ManualDraft(
                db.get(id)!!.copy(),
                photos = listOf(
                    ManualPhoto(pid3, false, p3, "새 사진"),
                    ManualPhoto(pid1, false, p2, "바꾼 사진")
                ),
                tables = emptyList(), files = emptyList(),
                removedPhotoIds = emptyList(), removedAttachmentIds = emptyList()
            )
        )
        assertEquals(listOf("새 사진", "바꾼 사진"), db.photos(id).map { it.caption })

        // 한 장 지우기 — 그 파일만 사라진다
        db.saveManual(
            ManualDraft(
                db.get(id)!!.copy(),
                photos = listOf(ManualPhoto(pid3, false, p3, "새 사진")),
                tables = emptyList(), files = emptyList(),
                removedPhotoIds = listOf(pid1), removedAttachmentIds = emptyList()
            )
        )
        assertEquals(listOf("새 사진"), db.photos(id).map { it.caption })
        assertFalse(File(ImageStore.photosDir(ctx), p2).exists())
        assertTrue(File(ImageStore.photosDir(ctx), p3).exists())

        // 매뉴얼을 지우면 남은 사진 파일도 함께 지워진다
        assertTrue(db.delete(id))
        assertFalse(File(ImageStore.photosDir(ctx), p3).exists())
        assertTrue(db.photos(id).isEmpty())
        assertEquals(0, db.counts().third)
    }

    @Test
    fun `사진 파일 이름은 같은 밀리초에 여러 장을 넣어도 겹치지 않는다`() {
        val names = (1..4).map { jpeg("same.jpg") }
        assertEquals("이름이 겹쳤다: $names", 4, names.toSet().size)
        names.forEach { assertTrue(File(ImageStore.photosDir(ctx), it).exists()) }
        assertNotEquals(names[0], names[1])
    }

    @Test
    fun `첨부 파일 추가·삭제가 파일과 DB에 함께 반영된다`() {
        val srcA = File(ctx.cacheDir, "a.pdf").apply { writeBytes(ByteArray(300) { 1 }) }
        val srcB = File(ctx.cacheDir, "b.hwp").apply { writeBytes(ByteArray(500) { 2 }) }
        val a = AttachmentStore.importFile(ctx, srcA, "계획.pdf")!!
        val b = AttachmentStore.importFile(ctx, srcB, "품의.hwp")!!
        val id = db.saveManual(
            ManualDraft(
                LogEntry(title = "첨부 일치 시험", category = "기타"),
                photos = emptyList(), tables = emptyList(),
                files = listOf(
                    ManualFile(0, a.name, a.mime, a.size, a.path),
                    ManualFile(0, b.name, b.mime, b.size, b.path)
                ),
                removedPhotoIds = emptyList(), removedAttachmentIds = emptyList()
            )
        )
        val saved = db.attachments(id)
        assertEquals(listOf("계획.pdf", "품의.hwp"), saved.map { it.name })
        assertTrue(AttachmentStore.fileFor(ctx, a.path).exists())
        assertTrue(AttachmentStore.fileFor(ctx, b.path).exists())

        // 하나 지우기
        db.saveManual(
            ManualDraft(
                db.get(id)!!.copy(),
                photos = emptyList(), tables = emptyList(),
                files = listOf(ManualFile(saved[1].id, b.name, b.mime, b.size, b.path)),
                removedPhotoIds = emptyList(), removedAttachmentIds = listOf(saved[0].id)
            )
        )
        assertEquals(listOf("품의.hwp"), db.attachments(id).map { it.name })
        assertFalse("지운 첨부 파일이 남았다", AttachmentStore.fileFor(ctx, a.path).exists())
        assertTrue(AttachmentStore.fileFor(ctx, b.path).exists())

        // 매뉴얼 삭제 → 남은 첨부 파일도 사라진다
        assertTrue(db.delete(id))
        assertFalse(AttachmentStore.fileFor(ctx, b.path).exists())
        assertTrue(db.attachments(id).isEmpty())
    }

    @Test
    fun `없는 사진 파일을 가리키는 매뉴얼은 상세 화면에서 이유를 보여 준다`() {
        val id = db.insert(LogEntry(title = "파일 없는 사진", category = "기타"))
        db.addPhoto(id, false, "p_없는파일.jpg", "사라진 사진")

        val activity = Robolectric.buildActivity(
            DetailActivity::class.java,
            Intent().putExtra(DetailActivity.EXTRA_ID, id)
        ).setup().get()
        val texts = ArrayList<String>()
        fun walk(v: View) {
            if (v is TextView) texts += v.text?.toString() ?: ""
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.window.decorView)
        assertTrue("사진을 불러올 수 없다는 안내가 없다: $texts", texts.any { it.contains("사진을 불러올 수 없습니다") })
        // 사진 설명은 그대로 보인다
        assertTrue(texts.any { it == "사라진 사진" })
    }

    @Test
    fun `보기 화면도 없는 사진이면 안내를 보여 준다`() {
        val id = db.insert(LogEntry(title = "빈 보기", category = "기타"))
        db.addPhoto(id, false, "p_없음2.jpg", "원래 설명")
        val activity = Robolectric.buildActivity(
            ViewerActivity::class.java,
            Intent().putExtra(ViewerActivity.EXTRA_ENTRY_ID, id).putExtra(ViewerActivity.EXTRA_INDEX, 0)
        ).setup().get()
        val texts = ArrayList<String>()
        fun walk(v: View) {
            if (v is TextView) texts += v.text?.toString() ?: ""
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.window.decorView)
        assertTrue("안내가 없다: $texts", texts.any { it.contains("사진을 불러올 수 없습니다") })
    }
}
