package com.ju78young.tdworklog.settings

import android.content.Context
import com.ju78young.tdworklog.pdf.PdfPhotoGrid
import com.ju78young.tdworklog.update.UpdateChecker

/** 설정값 — 마지막 업데이트 확인 시각, PDF 사진 수 */
object AppPrefs {

    private const val PREFS = "tdworklog_settings"

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 업데이트는 늘 GitHub 최신 릴리즈를 본다. */
    fun updateUrl(): String = UpdateChecker.GITHUB_URL

    fun lastCheck(ctx: Context): Long = p(ctx).getLong("update_last", 0L)

    fun setLastCheck(ctx: Context, value: Long) {
        p(ctx).edit().putLong("update_last", value).apply()
    }

    /** PDF 한 쪽에 넣을 사진 수 — 1·2·4·6, 기본 2장. 마지막으로 고른 값을 기억한다. */
    fun pdfPhotosPerPage(ctx: Context): Int =
        PdfPhotoGrid.normalize(p(ctx).getInt("pdf_photos_per_page", PdfPhotoGrid.DEFAULT))

    fun setPdfPhotosPerPage(ctx: Context, count: Int) {
        p(ctx).edit().putInt("pdf_photos_per_page", PdfPhotoGrid.normalize(count)).apply()
    }
}
