package com.ju78young.tdworklog.pdf

import android.graphics.RectF
import kotlin.math.min

/**
 * PDF 한 쪽에 사진을 몇 장씩 놓을지 정하고, 각 사진이 들어갈 칸과
 * 칸 안에서 비율을 지켜(자르지 않고) 가운데 놓일 사각형을 계산한다.
 *
 * 화면 코드와 상관없는 순수 계산이라 단위 테스트로 검증한다.
 * 1장: 1×1 · 2장: 1열×2행 · 4장: 2×2 · 6장: 2열×3행
 * (세로 A4 에서 사진이 가로로 길어도, 세로로 길어도 칸 안에 온전히 들어간다)
 */
object PdfPhotoGrid {

    val COUNTS = listOf(1, 2, 4, 6)
    const val DEFAULT = 2

    fun normalize(count: Int): Int = if (COUNTS.contains(count)) count else DEFAULT

    fun columns(count: Int): Int = when (normalize(count)) {
        1 -> 1
        2 -> 1
        4 -> 2
        6 -> 2
        else -> 1
    }

    fun rows(count: Int): Int = when (normalize(count)) {
        1 -> 1
        2 -> 2
        4 -> 2
        6 -> 3
        else -> 1
    }

    /**
     * 칸 사각형들. left/top 에서 시작해 width×height 영역을 격자로 나눈다.
     * gapX·gapY 는 칸 사이 여백(마지막 칸 뒤에는 넣지 않는다).
     */
    fun cellRects(
        count: Int,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        gapX: Float = 10f,
        gapY: Float = 12f
    ): List<RectF> {
        val cols = columns(count)
        val rows = rows(count)
        val cellW = (width - gapX * (cols - 1)) / cols
        val cellH = (height - gapY * (rows - 1)) / rows
        val out = ArrayList<RectF>(normalize(count))
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (out.size >= normalize(count)) return out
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

    /** 사진 묶음을 몇 쪽으로 나눌지 — 앞에서부터 count 장씩 */
    fun pages(total: Int, count: Int): Int {
        val per = normalize(count)
        return if (total <= 0) 0 else (total + per - 1) / per
    }
}
