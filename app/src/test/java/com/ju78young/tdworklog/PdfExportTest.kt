package com.ju78young.tdworklog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.LogTable
import com.ju78young.tdworklog.pdf.PdfExporter
import com.ju78young.tdworklog.util.ImageStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.File

/**
 * PDF 내보내기 — 한글 본문·표·사진이 들어간 PDF 를 실제로 만들고,
 * 쪽 수와 파일 크기, 일지별 쪽 나눔을 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class PdfExportTest {

    private lateinit var ctx: Context
    private lateinit var db: LogDb
    private lateinit var outDir: File

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        LogDb.resetForTest()
        db = LogDb.get(ctx)
        outDir = File(ctx.cacheDir, "pdf").apply { deleteRecursively(); mkdirs() }
    }

    @After
    fun tearDown() {
        LogDb.resetForTest()
    }

    private fun jpeg(name: String, w: Int = 900, h: Int = 600): String {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF203040.toInt())
        val p = Paint().apply { color = 0xFFDDCC55.toInt() }
        c.drawRect(w * 0.12f, h * 0.12f, w * 0.88f, h * 0.5f, p)
        p.color = 0xFF55CCBB.toInt()
        c.drawCircle(w * 0.5f, h * 0.72f, w * 0.2f, p)
        val f = File(ctx.cacheDir, name)
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        return ImageStore.importFile(ctx, f)!!
    }

    private fun newEntry(title: String, symptom: String, date: String = "2026-12-08"): Long =
        db.insert(
            LogEntry(
                title = title,
                category = "트러블슈팅",
                date = date,
                symptom = symptom,
                cause = "원인을 적는 칸입니다. 두 줄로 내려가는 설명도 그대로 들어가야 합니다.",
                action = "조치 내용입니다. 표와 사진이 뒤에 이어집니다.",
                memo = "메모"
            )
        )

    @Test
    fun `일지 한 건이 한글·표·사진과 함께 PDF 로 만들어진다`() {
        val id = newEntry("스위처 출력이 검게 나옴", "생방송 중 PGM 모니터가 검게 변했습니다.")
        db.addPhoto(id, false, jpeg("one.jpg"), "랙 뒤편 케이블을 다시 꽂은 뒤 정상")
        db.replaceTables(
            id,
            listOf(
                LogTable(
                    entryId = id,
                    title = "장비별 IP",
                    pos = 1,
                    hasHeader = true,
                    cells = listOf(
                        listOf("장비", "IP", "비고"),
                        listOf("SW-A", "10.0.0.5", "주"),
                        listOf("SW-B", "10.0.0.6", "예비")
                    )
                )
            )
        )

        val out = File(outDir, "one.pdf")
        val result = PdfExporter(ctx, db).exportEntry(id, out)
        assertNotNull("PDF 를 만들지 못했다", result)
        result!!
        assertTrue("파일이 없다", out.exists())
        assertTrue("파일이 너무 작다: ${out.length()}", out.length() > 5_000)
        assertTrue("쪽 수가 0", result.pages >= 1)
        assertEquals(1, result.entries)

        // 안드로이드 PDF 로 다시 열어 쪽 수가 같은지 확인
        val pages = pageCount(out)
        assertTrue("PDF 쪽 수를 세지 못했다: $pages", pages >= 1)
        assertEquals(result.pages, pages)
    }

    @Test
    fun `긴 본문은 여러 쪽으로 나뉜다`() {
        val long = (1..120).joinToString("\n") { "줄 $it — 한글 본문이 쪽을 넘어가도 잘리지 않고 이어집니다." }
        val id = newEntry("아주 긴 일지", long)
        val out = File(outDir, "long.pdf")
        val result = PdfExporter(ctx, db).exportEntry(id, out)!!
        assertTrue("한 쪽에 다 들어갔다: ${result.pages}", result.pages >= 3)
        assertEquals(result.pages, pageCount(out))
    }

    @Test
    fun `전체 내보내기는 표지·목차를 앞에 두고 일지마다 새 쪽에서 시작한다`() {
        val ids = (1..4).map { newEntry("일지 $it", "본문 $it") }
        val out = File(outDir, "book.pdf")
        val progress = ArrayList<Int>()
        val result = PdfExporter(ctx, db).exportAll(out, onProgress = { done, _ -> progress += done })
        assertTrue("일지 4건", result.entries == 4)
        assertTrue("쪽 수: ${result.pages}", result.pages >= 6) // 표지 + 목차 + 일지 4쪽
        assertEquals(listOf(1, 2, 3, 4), progress)
        assertEquals(result.pages, pageCount(out))
        assertTrue(ids.all { it > 0 })
    }

    @Test
    fun `일지가 없어도 빈 한 권 PDF 가 만들어지고 실패하지 않는다`() {
        val out = File(outDir, "empty.pdf")
        val result = PdfExporter(ctx, db).exportAll(out)
        assertEquals(0, result.entries)
        assertTrue(result.pages >= 2) // 표지 + 목차
        assertTrue(out.length() > 1_000)
    }

    @Test
    fun `없는 일지는 null`() {
        assertTrue(PdfExporter(ctx, db).exportEntry(9999, File(outDir, "x.pdf")) == null)
    }

    @Test
    fun `한 페이지 사진 장수를 고르면 그만큼 모아서 놓는다`() {
        val id = newEntry("사진 네 장", "사진 배치 시험")
        repeat(4) { i -> db.addPhoto(id, false, jpeg("grid_$i.jpg"), "사진 ${i + 1} 설명") }

        val one = PdfExporter(ctx, db, 1).exportEntry(id, File(outDir, "per1.pdf"))!!
        val two = PdfExporter(ctx, db, 2).exportEntry(id, File(outDir, "per2.pdf"))!!
        val four = PdfExporter(ctx, db, 4).exportEntry(id, File(outDir, "per4.pdf"))!!
        val six = PdfExporter(ctx, db, 6).exportEntry(id, File(outDir, "per6.pdf"))!!

        // 본문이 짧아 첫 사진은 본문 쪽 아래에 붙는다.
        // 1장씩이면 4쪽, 2장이면 본문 아래 자리가 좁아 두 번째 묶음이 새 쪽으로 가 3쪽,
        // 4·6장이면 한 쪽에 다 들어간다.
        assertEquals("1장 배치 쪽 수", 4, one.pages)
        assertEquals("2장 배치 쪽 수", 3, two.pages)
        assertEquals("4장 배치 쪽 수", 1, four.pages)
        assertEquals("6장 배치 쪽 수", 1, six.pages)
        assertTrue("장수가 적을수록 쪽이 많아야 한다", one.pages > two.pages && two.pages >= four.pages)
        assertEquals(one.pages, pageCount(File(outDir, "per1.pdf")))
        assertEquals(four.pages, pageCount(File(outDir, "per4.pdf")))
        assertTrue("1장 배치가 4장 배치보다 커야 한다", one.file.length() > four.file.length())
    }

    @Test
    fun `일반 파일 첨부가 PDF 목록으로 들어간다`() {
        val id = newEntry("첨부가 있는 일지", "첨부 목록 시험")
        db.addAttachment(id, "장비도면_최종.pdf", "application/pdf", 1_234_567L, "장비도면_최종.pdf")
        db.addAttachment(id, "결과보고.hwp", "application/x-hwp", 45_678L, "결과보고.hwp")

        val lines = PdfExporter.attachmentLines(db.attachments(id))
        assertEquals(2, lines.size)
        assertTrue(lines[0], lines[0].contains("1. 장비도면_최종.pdf") && lines[0].contains("1.2 MB"))
        assertTrue(lines[1], lines[1].contains("2. 결과보고.hwp") && lines[1].contains("45 KB"))

        val out = File(outDir, "attach.pdf")
        val result = PdfExporter(ctx, db).exportEntry(id, out)!!
        assertTrue(out.length() > 2_000)
        assertEquals(result.pages, pageCount(out))
    }

    /** 만든 PDF 를 다시 열어 쪽 수를 센다(열 수 없으면 PDF 안의 쪽 객체를 센다) */
    private fun pageCount(file: File): Int {
        try {
            val pfd = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = android.graphics.pdf.PdfRenderer(pfd)
            val n = renderer.pageCount
            renderer.close()
            pfd.close()
            if (n > 0) return n
        } catch (t: Throwable) {
            // Robolectric 이 PdfRenderer 를 흉내내지 못하는 경우 아래로
        }
        val text = file.readBytes().toString(Charsets.ISO_8859_1)
        return Regex("/Type\\s*/Page[^s]").findAll(text).count()
    }
}
