package com.ju78young.tdworklog.ui

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import com.ju78young.tdworklog.data.SearchQuery

/**
 * 검색 결과에서 검색어를 눈에 띄게 표시한다.
 * 글자색(파란색)과 굵게를 함께 입혀 작은 글씨에서도 바로 보이게 한다.
 * 스팬을 입혀도 toString() 은 원래 글자 그대로라 기존 화면 시험과 맞다.
 */
object Highlight {

    fun of(text: CharSequence, query: String?, color: Int = Ui.ACCENT): CharSequence {
        val raw = text.toString()
        val tokens = SearchQuery.tokens(query ?: "")
        if (raw.isEmpty() || tokens.isEmpty()) return text
        val ss = SpannableString(raw)
        val lower = raw.lowercase()
        for (token in tokens) {
            val t = token.lowercase()
            if (t.isEmpty()) continue
            var from = 0
            while (from <= lower.length - t.length) {
                val idx = lower.indexOf(t, from)
                if (idx < 0) break
                ss.setSpan(ForegroundColorSpan(color), idx, idx + t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ss.setSpan(StyleSpan(Typeface.BOLD), idx, idx + t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                from = idx + t.length
            }
        }
        return ss
    }

    /** 글자에 강조 표시가 실제로 붙었는지 — TextView 가 SpannedString 으로 복사해도 스팬은 남는다 */
    fun hasSpans(text: CharSequence?): Boolean {
        val spanned = text as? Spanned ?: return false
        return spanned.getSpans(0, spanned.length, ForegroundColorSpan::class.java).isNotEmpty()
    }
}
