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
 * PDF 사진 격자 계산 — 고른 장수와 사진 비율에 따라 칸이 몇 열·몇 행이고,
 * 사진이 칸을 넘거나 서로 겹치지 않고 비율대로 들어가는지 확인한다.
 * (기기 없이 순수 계산으로 검증)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfPhotoGridTest {

    /** 가로/세로 비율 목록을 만든다 */
    private fun aspects(vararg wh: Pair<Int, Int>): List<Float> =
        wh.map { it.first.toFloat() / it.second }

    @Test
    fun `장수별 열과 행`() {
        assertEquals(1, PdfPhotoGrid.columns(1)); assertEquals(1, PdfPhotoGrid.rows(1))
        assertEquals(2, PdfPhotoGrid.columns(4)); assertEquals(2, PdfPhotoGrid.rows(4))
        assertEquals(2, PdfPhotoGrid.columns(6)); assertEquals(3, PdfPhotoGrid.rows(6))
    }

    @Test
    fun `2장은 세로·정사각·혼합 모두 좌우 나란히`() {
        // 세로 사진 두 장
        val portrait = aspects(900 to 1200, 1200 to 1600)
        assertEquals(PdfPhotoGrid.Layout(2, 1), PdfPhotoGrid.layoutFor(2, portrait))
        // 정사각 두 장
        val square = aspects(1000 to 1000, 800 to 800)
        assertEquals(PdfPhotoGrid.Layout(2, 1), PdfPhotoGrid.layoutFor(2, square))
        // 세로 + 정사각(사용자가 캡처로 보여 준 경우)
        assertEquals(PdfPhotoGrid.Layout(2, 1), PdfPhotoGrid.layoutFor(2, aspects(700 to 1000, 1000 to 960)))
        // 세로 + 넓은 가로
        assertEquals(PdfPhotoGrid.Layout(2, 1), PdfPhotoGrid.layoutFor(2, aspects(900 to 1200, 1600 to 900)))
        // 비율을 모를 때도 좌우
        assertEquals(PdfPhotoGrid.Layout(2, 1), PdfPhotoGrid.layoutFor(2, emptyList()))
    }

    @Test
    fun `2장 모두 아주 납작한 가로 사진일 때만 위아래로 쌓는다`() {
        assertEquals(PdfPhotoGrid.Layout(1, 2), PdfPhotoGrid.layoutFor(2, aspects(1600 to 900, 1200 to 800)))
        assertEquals(PdfPhotoGrid.Layout(1, 2), PdfPhotoGrid.layoutFor(2, aspects(3000 to 1000, 2400 to 1000)))
        // 3:2 는 경계값 — 위아래로 쌓는 쪽이 종이를 더 채운다
        assertEquals(PdfPhotoGrid.Layout(1, 2), PdfPhotoGrid.layoutFor(2, aspects(1500 to 1000, 900 to 600)))
        // 경계보다 조금이라도 세로가 길면 좌우
        assertEquals(PdfPhotoGrid.Layout(2, 1), PdfPhotoGrid.layoutFor(2, aspects(1450 to 1000, 1200 to 900)))
    }

    @Test
    fun `좌우 배치가 위아래 배치보다 세로 사진을 크게 그린다`() {
        val a = aspects(900 to 1200, 900 to 1200)
        val side = PdfPhotoGrid.Layout(2, 1)
        val stacked = PdfPhotoGrid.Layout(1, 2)
        val sideW = PdfPhotoGrid.cellWidth(499f, side.cols)
        val stackW = PdfPhotoGrid.cellWidth(499f, stacked.cols)
        assertTrue("좌우 배치가 페이지 폭을 꽉 채운다", sideW * 2 + PdfPhotoGrid.GAP_X > 498f)
        assertTrue("좌우 배치가 페이지 폭을 꽉 채운다", stackW * 2 + PdfPhotoGrid.GAP_X > 498f)
        // 사진 한 장이 차지하는 폭 — 좌우 배치에서도 페이지의 절반 가까이 쓴다
        assertTrue("세로 사진이 지나치게 좁다: $sideW", sideW >= 240f)
        assertTrue(PdfPhotoGrid.filledArea(side, a, 499f, 650f) > 0f)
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
            val layout = PdfPhotoGrid.layoutFor(count)
            val cells = PdfPhotoGrid.cellRects(layout, left, top, w, h)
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
            // 칸 사이 여백은 좁게 — 사진이 큼직하게 들어가도록
            assertTrue("칸 사이 여백이 넓다", PdfPhotoGrid.GAP_X <= 10f && PdfPhotoGrid.GAP_Y <= 10f)
        }
    }

    @Test
    fun `격자 높이는 사진이 꽉 차는 만큼만 쓰고 남는 자리는 넘지 않는다`() {
        val layout = PdfPhotoGrid.Layout(2, 1)
        val a = aspects(900 to 1200, 900 to 1200)
        val cellW = PdfPhotoGrid.cellWidth(499f, 2)
        assertEquals(245f, cellW, 0.5f)
        val caps = listOf(18f, 18f)
        val natural = cellW / a[0] + 18f            // 사진 높이 + 설명
        assertEquals(natural, PdfPhotoGrid.gridHeight(layout, 499f, a, caps, 650f), 0.6f)
        // 자리가 모자라면 남은 만큼만
        assertEquals(200f, PdfPhotoGrid.gridHeight(layout, 499f, a, caps, 200f), 0.01f)
        // 4장은 두 줄 높이의 합 + 줄 사이 여백
        val four = PdfPhotoGrid.Layout(2, 2)
        val fourA = aspects(900 to 600, 900 to 600, 900 to 600, 900 to 600)
        val fourW = PdfPhotoGrid.cellWidth(499f, 2)
        val oneH = fourW / fourA[0] + 18f
        assertEquals(oneH * 2 + PdfPhotoGrid.GAP_Y, PdfPhotoGrid.gridHeight(four, 499f, fourA, List(4) { 18f }, 650f), 0.6f)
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
