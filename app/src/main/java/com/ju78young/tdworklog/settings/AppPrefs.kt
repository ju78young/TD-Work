package com.ju78young.tdworklog.settings

import android.content.Context
import com.ju78young.tdworklog.pdf.PdfPhotoGrid
import com.ju78young.tdworklog.update.UpdateChecker

/** 설정값 — 마지막 업데이트 확인 시각, 구글 클라이언트 */
object AppPrefs {

    private const val PREFS = "tdworklog_settings"

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 업데이트는 늘 GitHub 최신 릴리즈를 본다. */
    fun updateUrl(): String = UpdateChecker.GITHUB_URL

    fun lastCheck(ctx: Context): Long = p(ctx).getLong("update_last", 0L)

    fun setLastCheck(ctx: Context, value: Long) {
        p(ctx).edit().putLong("update_last", value).apply()
    }

    /** 사용자가 설정에 넣은 구글 OAuth 클라이언트 ID (기본값 없음) */
    fun clientId(ctx: Context): String = p(ctx).getString("google_client_id", "") ?: ""

    fun setClientId(ctx: Context, value: String) {
        p(ctx).edit().putString("google_client_id", value.trim()).apply()
    }

    /** 함께 쓰는 client_secret — 설정에서 넣은 값만 쓴다. */
    fun clientSecret(ctx: Context): String {
        val v = p(ctx).getString("google_client_secret", "") ?: ""
        return com.ju78young.tdworklog.google.GoogleAuth.secretFor(clientId(ctx), v)
    }

    fun setClientSecret(ctx: Context, value: String) {
        p(ctx).edit().putString("google_client_secret", value.trim()).apply()
    }

    /** PDF 한 쪽에 넣을 사진 수 — 1·2·4·6, 기본 2장. 마지막으로 고른 값을 기억한다. */
    fun pdfPhotosPerPage(ctx: Context): Int =
        PdfPhotoGrid.normalize(p(ctx).getInt("pdf_photos_per_page", PdfPhotoGrid.DEFAULT))

    fun setPdfPhotosPerPage(ctx: Context, count: Int) {
        p(ctx).edit().putInt("pdf_photos_per_page", PdfPhotoGrid.normalize(count)).apply()
    }
}
