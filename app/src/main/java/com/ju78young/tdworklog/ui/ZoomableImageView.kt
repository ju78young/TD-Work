package com.ju78young.tdworklog.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 두 손가락 확대/축소 + 끌어서 이동 + 두 번 두드려 확대.
 * 확대하지 않은 상태에서 좌우로 튕기면 다음/이전 사진으로 넘어간다.
 */
class ZoomableImageView(context: Context) : View(context) {

    private var bitmap: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()

    private var fit = 1f
    private var zoom = 1f
    private var tx = 0f
    private var ty = 0f

    var onSwipe: ((Int) -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            applyZoom(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (zoom > 1.05f) {
                zoom = 1f
                tx = 0f
                ty = 0f
            } else {
                applyZoom(2.5f, e.x, e.y)
            }
            invalidate()
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (!scaleDetector.isInProgress && zoom > 1.001f) {
                tx -= distanceX
                ty -= distanceY
                clamp()
                invalidate()
            }
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (zoom <= 1.02f && e1 != null && e2 != null) {
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (abs(dx) > 90 && abs(dx) > abs(dy)) {
                    onSwipe?.invoke(if (dx < 0) 1 else -1)
                    return true
                }
            }
            return false
        }
    })

    fun setBitmap(bmp: Bitmap?) {
        if (bitmap !== bmp) bitmap?.recycle()
        bitmap = bmp
        zoom = 1f
        tx = 0f
        ty = 0f
        computeFit()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeFit()
        invalidate()
    }

    private fun computeFit() {
        val b = bitmap ?: return
        if (width == 0 || height == 0 || b.width == 0 || b.height == 0) return
        // 사진 전체가 화면 안에 다 보이게 맞춘다(잘라내지 않음). 가장자리에 작은 여백을 둔다.
        val margin = resources.displayMetrics.density * 8f
        val availW = (width - margin * 2).coerceAtLeast(1f)
        val availH = (height - margin * 2).coerceAtLeast(1f)
        fit = min(availW / b.width, availH / b.height)
        clamp()
    }

    private fun applyZoom(target: Float, focusX: Float, focusY: Float) {
        val b = bitmap ?: return
        val old = zoom
        val next = target.coerceIn(1f, 9f)
        if (abs(next - old) < 0.0001f) return

        val sOld = fit * old
        val originX = (width - b.width * sOld) / 2f + tx
        val originY = (height - b.height * sOld) / 2f + ty
        if (sOld <= 0f) return

        val ux = (focusX - originX) / sOld
        val uy = (focusY - originY) / sOld

        zoom = next
        val sNew = fit * zoom
        tx = focusX - ux * sNew - (width - b.width * sNew) / 2f
        ty = focusY - uy * sNew - (height - b.height * sNew) / 2f
        clamp()
        invalidate()
    }

    private fun clamp() {
        val b = bitmap ?: return
        val s = fit * zoom
        val w = b.width * s
        val h = b.height * s
        val maxX = max((w - width) / 2f, 0f)
        val maxY = max((h - height) / 2f, 0f)
        tx = tx.coerceIn(-maxX, maxX)
        ty = ty.coerceIn(-maxY, maxY)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = bitmap ?: return
        val s = fit * zoom
        val w = b.width * s
        val h = b.height * s
        matrix.setScale(s, s)
        matrix.postTranslate((width - w) / 2f + tx, (height - h) / 2f + ty)
        canvas.drawBitmap(b, matrix, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }
}
