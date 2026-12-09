package com.ju78young.tdworklog

import android.graphics.RectF
import com.ju78young.tdworklog.pdf.PdfPhotoGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PDF 사진 격자 계산 — 고른 장수마다 칸이 몇 열·몇 행이고,
 * 사진이 칸을 넘거나 서로 겹치지 않고 비율대로 들어가는지 확인한다.
 * (기기 없이 순수 계산으로 검증)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfPhotoGridTest {

    @Test
    fun `장수별 열과 행`() {
        assertEquals(1, PdfPhotoGrid.columns(1)); assertEquals(1, PdfPhotoGrid.rows(1))
        assertEquals(1, PdfPhotoGrid.columns(2)); assertEquals(2, PdfPhotoGrid.rows(2))
        assertEquals(2, PdfPhotoGrid.columns(4)); assertEquals(2, PdfPhotoGrid.rows(4))
        assertEquals(2, PdfPhotoGrid.columns(6)); assertEquals(3, PdfPhotoGrid.rows(6))
    }

    @Test
    fun `이상한 값은 기본 2장으로 본다`() {
        assertEquals(PdfPhotoGrid.DEFAULT, PdfPhotoGrid.normalize(0))
        assertEquals(PdfPhotoGrid.DEFAULT, PdfPhotoGrid.normalize(3))
        assertEquals(PdfPhotoGrid.DEFAULT, PdfPhotoGrid.normalize(-1))
        assertEquals(6, PdfPhotoGrid.normalize(6))
    }

    @Test
    fun `칸은 영역 안에 고르게 나뉘고 서로 겹치지 않는다`() {
        val left = 48f
        val top = 120f
        val w = 499f
        val h = 650f
        for (count in PdfPhotoGrid.COUNTS) {
            val cells = PdfPhotoGrid.cellRects(count, left, top, w, h, gapX = 12f, gapY = 14f)
            assertEquals("칸 수", count, cells.size)
            for (c in cells) {
                assertTrue("왼쪽 위가 영역 밖: $c", c.left >= left - 0.01f && c.top >= top - 0.01f)
                assertTrue("오른쪽 아래가 영역 밖: $c", c.right <= left + w + 0.01f && c.bottom <= top + h + 0.01f)
                assertTrue("칸 크기가 0 이하: $c", c.width() > 0f && c.height() > 0f)
            }
            for (i in cells.indices) {
                for (j in i + 1 until cells.size) {
                    val a = cells[i]
                    val b = cells[j]
                    val overlap = a.left < b.right - 0.01f && b.left < a.right - 0.01f &&
                        a.top < b.bottom - 0.01f && b.top < a.bottom - 0.01f
                    assertTrue("칸이 겹친다: $a / $b", !overlap)
                }
            }
        }
    }

    @Test
    fun `가로 사진과 세로 사진 모두 비율을 지키고 칸 안에 들어간다`() {
        val box = RectF(0f, 0f, 240f, 300f)
        for ((iw, ih) in listOf(1200 to 800, 800 to 1200, 1000 to 1000, 4000 to 300)) {
            val fit = PdfPhotoGrid.fit(box, iw, ih)
            assertTrue("칸을 넘었다: $fit", fit.left >= box.left - 0.01f && fit.right <= box.right + 0.01f)
            assertTrue("칸을 넘었다: $fit", fit.top >= box.top - 0.01f && fit.bottom <= box.bottom + 0.01f)
            val want = iw.toFloat() / ih
            val got = fit.width() / fit.height()
            assertTrue("비율이 틀어졌다: $iw×$ih → $got (기대 $want)", kotlin.math.abs(want - got) < 0.01f)
            assertEquals("가로 가운데", box.centerX(), fit.centerX(), 0.01f)
            assertEquals("세로 가운데", box.centerY(), fit.centerY(), 0.01f)
        }
    }

    @Test
    fun `사진 장수에 따라 쪽 수가 정해진다`() {
        assertEquals(0, PdfPhotoGrid.pages(0, 4))
        assertEquals(1, PdfPhotoGrid.pages(4, 4))
        assertEquals(2, PdfPhotoGrid.pages(5, 4))
        assertEquals(5, PdfPhotoGrid.pages(5, 1))
        assertEquals(1, PdfPhotoGrid.pages(6, 6))
        assertEquals(2, PdfPhotoGrid.pages(7, 6))
    }
}
