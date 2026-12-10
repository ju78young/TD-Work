package com.ju78young.tdworklog.pdf

import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min

/**
 * PDF 한 쪽에 사진을 몇 장씩 놓을지 정하고, 각 사진이 들어갈 칸과
 * 칸 안에서 비율을 지켜(자르지 않고) 가운데 놓일 사각형을 계산한다.
 *
 * 화면 코드와 상관없는 순수 계산이라 단위 테스트로 검증한다.
 *
 * - 1장: 1×1
 * - 2장: **2열 × 1행 (좌우 나란히)** — 세로·정사각 사진도 페이지 가로 폭을 꽉 채워 크게 보인다.
 *   두 장 모두 아주 납작한 가로형(가로/세로 ≥ [FLAT_ASPECT])일 때만 위아래(1×2)로 쌓는 쪽과
 *   견주어 종이를 더 많이 채우는 배치를 고른다.
 * - 4장: 2×2 · 6장: 2열 × 3행
 * 칸 사이 여백은 좁게 두고, 격자 높이는 사진 비율에 맞춰 필요한 만큼만 쓴다(아래 빈 공간 없이).
 */
object PdfPhotoGrid {

    val COUNTS = listOf(1, 2, 4, 6)
    const val DEFAULT = 2

    /** 이 값 이상으로 넓은 가로 사진(1.5 = 3:2, 1.78 = 16:9)은 위아래로 쌓는 편이 더 크다. */
    const val FLAT_ASPECT = 1.5f

    /** 칸 사이 여백 — 사진이 최대한 큼직하게 들어가도록 좁게 둔다. */
    const val GAP_X = 9f
    const val GAP_Y = 10f

    /** 두 장 배치를 견줄 때 쓰는 기준 종이 크기(A4 본문 폭·높이) */
    private const val NOMINAL_W = 499f
    private const val NOMINAL_H = 650f

    /** 사진 한 장의 가로/세로 비율을 모를 때 가정하는 값(세로 3:4) */
    private const val UNKNOWN_ASPECT = 0.75f

    data class Layout(val cols: Int, val rows: Int) {
        val count: Int get() = cols * rows
    }

    fun normalize(count: Int): Int = if (COUNTS.contains(count)) count else DEFAULT

    /**
     * 장수와 사진 비율(가로/세로)로 칸 배치를 정한다.
     * 비율을 모르면(빈 목록·0) 좌우 나란히를 기본으로 본다 — 가로 폭을 채우는 쪽이 안전하다.
     */
    fun layoutFor(count: Int, aspects: List<Float> = emptyList()): Layout =
        when (normalize(count)) {
            1 -> Layout(1, 1)
            2 -> twoUp(aspects)
            4 -> Layout(2, 2)
            else -> Layout(2, 3)
        }

    private fun twoUp(aspects: List<Float>): Layout {
        val a = aspects.getOrNull(0) ?: 0f
        val b = aspects.getOrNull(1) ?: 0f
        if (a < FLAT_ASPECT || b < FLAT_ASPECT) return Layout(2, 1) // 세로·정사각은 반드시 좌우
        val stacked = Layout(1, 2)
        val side = Layout(2, 1)
        val stackedArea = filledArea(stacked, aspects, NOMINAL_W, NOMINAL_H)
        val sideArea = filledArea(side, aspects, NOMINAL_W, NOMINAL_H)
        return if (stackedArea >= sideArea) stacked else side
    }

    fun columns(count: Int, aspects: List<Float> = emptyList()): Int = layoutFor(count, aspects).cols

    fun rows(count: Int, aspects: List<Float> = emptyList()): Int = layoutFor(count, aspects).rows

    /** 한 칸의 폭 — 칸 사이 여백을 뺀 나머지를 열 수로 나눈 값 */
    fun cellWidth(width: Float, cols: Int, gapX: Float = GAP_X): Float =
        (width - gapX * (cols - 1).coerceAtLeast(0)) / cols.coerceAtLeast(1)

    private fun aspectOf(aspects: List<Float>, i: Int): Float {
        val a = aspects.getOrNull(i) ?: 0f
        return if (a > 0.01f) a else UNKNOWN_ASPECT
    }

    /** 배치 안에 사진이 실제로 차지하는 면적의 합 — 두 후보 배치를 견줄 때 쓴다 */
    fun filledArea(
        layout: Layout,
        aspects: List<Float>,
        width: Float,
        height: Float,
        gapX: Float = GAP_X,
        gapY: Float = GAP_Y
    ): Float {
        val cw = cellWidth(width, layout.cols, gapX)
        val ch = (height - gapY * (layout.rows - 1).coerceAtLeast(0)) / layout.rows.coerceAtLeast(1)
        var sum = 0f
        for (i in 0 until layout.count) {
            val a = aspectOf(aspects, i)
            val pw = min(cw, ch * a)
            sum += pw * (pw / a)
        }
        return sum
    }

    /**
     * 줄마다 필요한 높이(그 줄 사진 중 가장 높은 사진 + 설명).
     * 합이 [available] 보다 크면 줄 높이를 같은 비율로 줄여 쪽 안에 맞춘다.
     */
    fun rowHeights(
        layout: Layout,
        width: Float,
        aspects: List<Float>,
        captionHeights: List<Float>,
        available: Float,
        gapX: Float = GAP_X
    ): FloatArray {
        val cw = cellWidth(width, layout.cols, gapX)
        val rows = layout.rows
        val need = FloatArray(rows)
        for (r in 0 until rows) {
            var row = 0f
            for (c in 0 until layout.cols) {
                val i = r * layout.cols + c
                if (i >= aspects.size && i >= captionHeights.size) continue
                val a = aspectOf(aspects, i)
                val capH = captionHeights.getOrNull(i) ?: 0f
                row = max(row, cw / a + capH)
            }
            need[r] = if (row > 0f) row else cw * UNKNOWN_ASPECT
        }
        val gaps = GAP_Y * (rows - 1).coerceAtLeast(0)
        val total = need.sum() + gaps
        val room = max(available, 1f)
        if (total <= room) return need
        val usable = max(room - gaps, 1f)
        val scale = usable / max(total - gaps, 0.01f)
        for (r in 0 until rows) need[r] *= scale
        return need
    }

    /**
     * 격자에 필요한 높이. 칸 폭을 꽉 채운 사진 높이 + 설명 높이를 줄마다 구해 더한다.
     * [available] 보다 크면 그만큼만 쓴다(쪽 밖으로 나가지 않게).
     */
    fun gridHeight(
        layout: Layout,
        width: Float,
        aspects: List<Float>,
        captionHeights: List<Float>,
        available: Float,
        gapX: Float = GAP_X,
        gapY: Float = GAP_Y
    ): Float =
        rowHeights(layout, width, aspects, captionHeights, available, gapX).sum() +
            gapY * (layout.rows - 1).coerceAtLeast(0)

    /** 줄 높이를 따로 주고 칸을 나눈다 — 사진 비율이 섮인 묶음도 위아래 빈 자리를 남기지 않는다 */
    fun cellRects(
        layout: Layout,
        left: Float,
        top: Float,
        width: Float,
        heights: FloatArray,
        gapX: Float = GAP_X,
        gapY: Float = GAP_Y
    ): List<RectF> {
        val cellW = cellWidth(width, layout.cols, gapX)
        val out = ArrayList<RectF>(layout.count)
        var y = top
        for (r in 0 until layout.rows) {
            val h = heights.getOrElse(r) { 0f }
            for (c in 0 until layout.cols) {
                if (out.size >= layout.count) return out
                val x = left + c * (cellW + gapX)
                out += RectF(x, y, x + cellW, y + h)
            }
            y += h + gapY
        }
        return out
    }

    /**
     * 칸 사각형들. left/top 에서 시작해 width×height 영역을 격자로 나눈다.
     * gapX·gapY 는 칸 사이 여백(마지막 칸 뒤에는 넣지 않는다).
     */
    fun cellRects(
        layout: Layout,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        gapX: Float = GAP_X,
        gapY: Float = GAP_Y
    ): List<RectF> {
        val cols = layout.cols
        val rows = layout.rows
        val cellW = cellWidth(width, cols, gapX)
        val cellH = (height - gapY * (rows - 1).coerceAtLeast(0)) / rows.coerceAtLeast(1)
        val out = ArrayList<RectF>(layout.count)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (out.size >= layout.count) return out
                val x = left + c * (cellW + gapX)
                val y = top + r * (cellH + gapY)
                out += RectF(x, y, x + cellW, y + cellH)
            }
        }
        return out
    }

    /**
     * 칸 안에 사진을 자르지 않고 넣은 사각형 — 비율을 지키고 가운데 맞춘다.
     * 크기를 알 수 없으면(imgW·imgH 가 0 이하) 칸을 그대로 쓴다.
     */
    fun fit(box: RectF, imgW: Int, imgH: Int): RectF {
        if (imgW <= 0 || imgH <= 0) return RectF(box)
        val scale = min(box.width() / imgW, box.height() / imgH)
        val w = imgW * scale
        val h = imgH * scale
        val cx = box.centerX()
        val cy = box.centerY()
        return RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    /**
     * 칸 위쪽에 붙여(가로는 가운데) 놓는 사각형 — 사진 바로 아래에 설명이 붙게 한다.
     * 비율이 다른 사진을 나란히 놓을 때 설명이 칸 아래로 떨어지지 않는다.
     */
    fun fitTop(box: RectF, imgW: Int, imgH: Int): RectF {
        if (imgW <= 0 || imgH <= 0) return RectF(box)
        val scale = min(box.width() / imgW, box.height() / imgH)
        val w = imgW * scale
        val h = imgH * scale
        val cx = box.centerX()
        return RectF(cx - w / 2f, box.top, cx + w / 2f, box.top + h)
    }

    /** 사진 묶음을 몇 쪽으로 나눌지 — 앞에서부터 count 장씩 */
    fun pages(total: Int, count: Int): Int {
        val per = normalize(count)
        return if (total <= 0) 0 else (total + per - 1) / per
    }
}
