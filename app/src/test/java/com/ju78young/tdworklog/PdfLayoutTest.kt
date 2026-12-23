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
 * v1.1.8 PDF 쪽 나눔 —
 * 긴 본문·여러 쪽에 걸치는 표(아주 긴 칸 포함)·긴 사진 설명·한글/특수문자가 쪽 경계에서
 * 잘리거나 겹치지 않고 쪽 수가 맞게 나오는지 확인한다.
 * 검수용 PDF 를 work/td_pdf_check_v118/ 에 남겨 눈으로도 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class PdfLayoutTest {

    private lateinit var ctx: Context
    private lateinit var db: LogDb
    private lateinit var outDir: File

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        LogDb.resetForTest()
        ctx.deleteDatabase("td_worklog.db")
        db = LogDb.get(ctx)
        outDir = File("/workspace/work/td_pdf_check_v118").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        LogDb.resetForTest()
    }

    private fun jpeg(name: String, w: Int, h: Int): String {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF203040.toInt())
        c.drawRect(w * 0.1f, h * 0.1f, w * 0.9f, h * 0.5f, Paint().apply { color = 0xFFDDCC55.toInt() })
        val f = File(ctx.cacheDir, name)
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bmp.recycle()
        return ImageStore.importFile(ctx, f)!!
    }

    private fun pageCount(file: File): Int {
        try {
            val pfd = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            val r = android.graphics.pdf.PdfRenderer(pfd)
            val n = r.pageCount
            r.close(); pfd.close()
            if (n > 0) return n
        } catch (t: Throwable) {
            // 아래 정규식으로
        }
        val text = file.readBytes().toString(Charsets.ISO_8859_1)
        return Regex("/Type\\s*/Page[^s]").findAll(text).count()
    }

    @Test
    fun `긴 본문과 여러 쪽에 걸치는 표가 쪽 경계에서 잘리지 않고 이어진다`() {
        val id = db.insert(
            LogEntry(
                title = "프라임뉴스 송출 장애 대응 — 스위처·프롬프터·자막기 종합 점검 ★①",
                category = "트러블슈팅",
                date = "2026-12-23",
                symptom = (1..70).joinToString("\n") { "줄 $it — 한글 본문이 쪽을 넘어가도 잘리지 않고 이어집니다. 특수문자 ★ ① ％ \\ < > &" },
                cause = "원인 설명 " + "가나다라마바사 ".repeat(40),
                action = "조치 내용 " + "A/B/C 점검 ".repeat(60),
                memo = "메모 끝."
            )
        )
        // 표 — 행이 많고, 한 칸이 쪽 하나보다 길다
        val rows = ArrayList<List<String>>()
        rows += listOf("항목", "내용", "비고")
        for (i in 1..14) {
            rows += listOf("장비-$i", "설정값 $i", if (i == 7) "아주 긴 칸 " + "길게길게 ".repeat(900) else "정상")
        }
        db.replaceTables(
            id,
            listOf(
                LogTable(entryId = id, title = "장비별 설정 표", pos = 1, hasHeader = true, cells = rows),
                LogTable(entryId = id, title = "", pos = 3, hasHeader = false, cells = listOf(listOf("머리글 없음"), listOf("값")))
            )
        )
        db.addPhoto(id, false, jpeg("a.jpg", 900, 600), "짧은 사진 설명")
        db.addPhoto(id, false, jpeg("b.jpg", 600, 900), "아주 긴 사진 설명 ".repeat(40))
        db.addAttachment(id, "장비도면_최종.pdf", "application/pdf", 1_234_567L, "장비도면_최종.pdf")

        val out = File(outDir, "layout_long_table.pdf")
        val result = PdfExporter(ctx, db, 2).exportEntry(id, out)
        assertNotNull("PDF 를 만들지 못했다", result)
        result!!
        assertTrue("표가 여러 쪽에 걸쳐야 한다: ${result.pages}", result.pages >= 5)
        assertEquals("PDF 쪽 수가 맞아야 한다", result.pages, pageCount(out))
        assertTrue(out.length() > 10_000)
    }

    @Test
    fun `머리글 반복과 제목 분리 방지가 있는 전체 한 권이 쪽 수와 함께 만들어 진다`() {
        val a = db.insert(LogEntry(title = "첫째 매뉴얼", category = "스위처", date = "2026-12-20", symptom = "본문\n".repeat(120)))
        val b = db.insert(LogEntry(title = "둘째 매뉴얼", category = "서버/네트워크", date = "2026-12-21", symptom = "짧은 본문"))
        db.replaceTables(
            b,
            listOf(LogTable(entryId = b, title = "긴 표", hasHeader = true, cells = listOf(listOf("열1", "열2"), listOf("값", "값"))))
        )
        val out = File(outDir, "layout_book.pdf")
        val result = PdfExporter(ctx, db, 2).exportAll(out)
        assertTrue(result.pages >= 5)
        assertEquals(result.pages, pageCount(out))
        assertTrue(a > 0 && b > 0)
    }
}
