package com.ju78young.tdworklog.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** 화면을 코드로 그릴 때 쓰는 공통 색·모양·글자 도구 */
object Ui {

    val BG = 0xFFF1F3F6.toInt()
    val CARD = 0xFFFFFFFF.toInt()
    val LINE = 0xFFCBD5E1.toInt()
    val TEXT = 0xFF14181F.toInt()
    val SUB = 0xFF4B5563.toInt()
    val ACCENT = 0xFF2B5CE6.toInt()
    val RED = 0xFFB91C1C.toInt()
    val HINT = 0xFF64748B.toInt()
    const val TOUCH_DP = 48

    const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    fun dp(ctx: Context, v: Number): Int =
        (v.toFloat() * ctx.resources.displayMetrics.density + 0.5f).toInt()

    fun dpf(ctx: Context, v: Number): Float = dp(ctx, v).toFloat()

    fun alpha(color: Int, factor: Float): Int = Color.argb(
        (255 * factor).toInt().coerceIn(0, 255),
        Color.red(color), Color.green(color), Color.blue(color)
    )

    fun round(color: Int, radiusPx: Float, strokeColor: Int = 0, strokePx: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx
            if (strokeColor != 0 && strokePx > 0) setStroke(strokePx, strokeColor)
        }

    fun text(
        ctx: Context,
        value: CharSequence,
        sizeSp: Float,
        color: Int = TEXT,
        bold: Boolean = false
    ): TextView = TextView(ctx).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }

    fun label(ctx: Context, value: String): TextView =
        text(ctx, value, 13f, SUB, true).apply {
            letterSpacing = 0.04f
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 8))
        }

    fun pill(ctx: Context, value: String, color: Int): TextView =
        text(ctx, value, 12f, color, true).apply {
            background = round(alpha(color, 0.10f), dpf(ctx, 20))
            setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
        }

    fun card(ctx: Context, bgColor: Int = CARD): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            background = round(bgColor, dpf(ctx, 14), LINE, dp(ctx, 1))
            elevation = dpf(ctx, 1)
        }

    fun button(ctx: Context, value: String, bg: Int, fg: Int): TextView =
        text(ctx, value, 15f, fg, true).apply {
            background = round(bg, dpf(ctx, 12))
            gravity = Gravity.CENTER
            minHeight = dp(ctx, TOUCH_DP)
            setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12))
            contentDescription = value
        }

    /** 상단 막대처럼 글자만 있는 버튼도 48dp 터치 영역을 확보한다. */
    fun textButton(ctx: Context, value: String, color: Int = TEXT, sizeSp: Float = 15f): TextView =
        text(ctx, value, sizeSp, color, true).apply {
            gravity = Gravity.CENTER
            minWidth = dp(ctx, TOUCH_DP)
            minHeight = dp(ctx, TOUCH_DP)
            setPadding(dp(ctx, 12), dp(ctx, 12), dp(ctx, 12), dp(ctx, 12))
            contentDescription = value
        }

    fun hline(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(LINE)
    }

    /** "2026-12-08" → "2026.12.08" */
    fun fmtDate(iso: String): String = if (iso.isBlank()) "" else iso.trim().replace("-", ".")
}

fun Context.dp(v: Number): Int = Ui.dp(this, v)
fun Context.dpf(v: Number): Float = Ui.dpf(this, v)
