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

    /**
     * 모든 버튼의 바탕 — 둥근 네모 상자 안에 굵은 글씨를 넣고,
     * 높이를 최소 [minHeightDp](기본 48dp)로 잡아 손가락으로 편하게 누르게 한다.
     */
    fun btn(
        ctx: Context,
        value: String,
        bg: Int,
        fg: Int,
        stroke: Int = 0,
        sizeSp: Float = 15f,
        minHeightDp: Int = TOUCH_DP,
        minWidthDp: Int = 0,
        widthDp: Int = 0,
        radiusDp: Int = 12,
        padH: Int = 16,
        onClick: (() -> Unit)? = null
    ): TextView = text(ctx, value, sizeSp, fg, true).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        background = round(bg, dpf(ctx, radiusDp), stroke, if (stroke != 0) dp(ctx, 1) else 0)
        setPadding(dp(ctx, padH), dp(ctx, 10), dp(ctx, padH), dp(ctx, 10))
        minHeight = dp(ctx, minHeightDp)
        if (minWidthDp > 0) minWidth = dp(ctx, minWidthDp)
        if (widthDp > 0) minWidth = dp(ctx, widthDp)
        isClickable = true
        isFocusable = true
        contentDescription = value
        if (onClick != null) setOnClickListener { onClick() }
    }

    /** 가장 중요한 버튼 — 파란 바탕에 흰 글씨 */
    fun primaryBtn(
        ctx: Context,
        value: String,
        sizeSp: Float = 16f,
        minHeightDp: Int = 52,
        onClick: (() -> Unit)? = null
    ): TextView = btn(
        ctx, value, ACCENT, Color.WHITE,
        sizeSp = sizeSp, minHeightDp = minHeightDp, radiusDp = 13, onClick = onClick
    )

    /** 보조 동작 — 옅은 파란 바탕 */
    fun tintBtn(
        ctx: Context,
        value: String,
        color: Int = ACCENT,
        sizeSp: Float = 15f,
        minHeightDp: Int = TOUCH_DP,
        minWidthDp: Int = 0,
        padH: Int = 16,
        onClick: (() -> Unit)? = null
    ): TextView = btn(
        ctx, value, alpha(color, 0.10f), color,
        sizeSp = sizeSp, minHeightDp = minHeightDp, minWidthDp = minWidthDp, padH = padH, onClick = onClick
    )

    /** 흰 바탕에 테두리 — 대부분의 보조 버튼 */
    fun outlineBtn(
        ctx: Context,
        value: String,
        color: Int = TEXT,
        sizeSp: Float = 15f,
        minHeightDp: Int = TOUCH_DP,
        minWidthDp: Int = 0,
        padH: Int = 16,
        onClick: (() -> Unit)? = null
    ): TextView = btn(
        ctx, value, CARD, color, stroke = LINE,
        sizeSp = sizeSp, minHeightDp = minHeightDp, minWidthDp = minWidthDp, padH = padH, onClick = onClick
    )

    /** 지우기처럼 되돌리기 어려운 동작 — 붉은 테두리·붉은 글씨 */
    fun dangerBtn(
        ctx: Context,
        value: String,
        sizeSp: Float = 15f,
        minHeightDp: Int = TOUCH_DP,
        padH: Int = 16,
        onClick: (() -> Unit)? = null
    ): TextView = btn(
        ctx, value, alpha(RED, 0.07f), RED, stroke = alpha(RED, 0.42f),
        sizeSp = sizeSp, minHeightDp = minHeightDp, padH = padH, onClick = onClick
    )

    fun button(ctx: Context, value: String, bg: Int, fg: Int): TextView =
        btn(ctx, value, bg, fg)

    /** 글자만 있던 옛 버튼 자리 — 이제 같은 규칙의 네모 상자로 그린다 */
    fun textButton(ctx: Context, value: String, color: Int = TEXT, sizeSp: Float = 15f): TextView =
        btn(ctx, value, CARD, color, stroke = LINE, sizeSp = sizeSp, minHeightDp = TOUCH_DP, padH = 12)

    fun hline(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(LINE)
    }

    /** "2026-12-08" → "2026.12.08" */
    fun fmtDate(iso: String): String = if (iso.isBlank()) "" else iso.trim().replace("-", ".")
}

fun Context.dp(v: Number): Int = Ui.dp(this, v)
fun Context.dpf(v: Number): Float = Ui.dpf(this, v)
