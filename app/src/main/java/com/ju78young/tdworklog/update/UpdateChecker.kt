package com.ju78young.tdworklog.update

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val notes: String,
    val size: Long,
    /** 구글 드라이브에서 받을 때의 파일 id — 있으면 주소 대신 이 id 로 내려받는다. */
    val apkFileId: String = "",
    /** 드라이브 폴더의 version.json 에 적힌 APK 파일 이름 */
    val apkFileName: String = ""
)

/**
 * 앱 업데이트 확인.
 *
 * 기본값은 GitHub 공개 저장소의 최신 릴리즈 API 다.
 * https://api.github.com/repos/ju78young/TD-Work/releases/latest
 * → `tag_name`(예: v1.0.1)과 `assets` 의 APK(`browser_download_url`)를 읽는다.
 *
 * 설정에서 주소를 바꾸면 예전 형식의 version.json 도 읽는다.
 * {"versionCode":10001,"versionName":"1.0.1","apkUrl":"https://…/app.apk","notes":"…"}
 */
object UpdateChecker {

    const val GITHUB_URL = "https://api.github.com/repos/ju78young/TD-Work/releases/latest"
    const val GITHUB_RELEASES_PAGE = "https://github.com/ju78young/TD-Work/releases"

    fun parse(json: String): UpdateInfo? {
        return try {
            val o = JSONObject(json)
            if (o.has("tag_name") || o.has("assets")) parseGitHubRelease(o) else parseVersionJson(o)
        } catch (t: Throwable) {
            null
        }
    }

    /** GitHub 릴리즈 API 응답 — tag_name / body / assets[].browser_download_url */
    private fun parseGitHubRelease(o: JSONObject): UpdateInfo? {
        val tag = o.optString("tag_name").trim()
        val name = tag.removePrefix("v").removePrefix("V").trim()
        val code = versionCodeOf(name)
        if (code <= 0) return null

        var apkUrl = ""
        var size = 0L
        var assetName = ""
        val assets = o.optJSONArray("assets")
        if (assets != null) {
            // .apk 자산을 고른다(여러 개면 첫 번째)
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val n = a.optString("name")
                if (!n.endsWith(".apk", ignoreCase = true)) continue
                apkUrl = a.optString("browser_download_url").trim()
                size = a.optLong("size", 0L)
                assetName = n
                break
            }
        }
        if (apkUrl.isEmpty() || (!apkUrl.startsWith("https://") && !apkUrl.startsWith("http://"))) return null

        return UpdateInfo(
            versionCode = code,
            versionName = name.ifEmpty { code.toString() },
            apkUrl = apkUrl,
            notes = o.optString("body").trim(),
            size = size,
            apkFileName = assetName
        )
    }

    private fun parseVersionJson(o: JSONObject): UpdateInfo? {
        val url = o.optString("apkUrl").trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val name = o.optString("versionName").trim()
        var code = o.optInt("versionCode", 0)
        if (code <= 0 && name.isNotEmpty()) code = versionCodeOf(name)
        if (code <= 0) return null
        return UpdateInfo(
            versionCode = code,
            versionName = name.ifEmpty { code.toString() },
            apkUrl = url,
            notes = o.optString("notes"),
            size = o.optLong("size", 0L)
        )
    }

    /** "1.0.2" → 10102 (비교용). 앱의 versionCode 도 같은 규칙으로 매긴다. */
    fun versionCodeOf(name: String): Int {
        val parts = name.trim().split(".")
        val nums = parts.mapNotNull { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() }
        if (nums.isEmpty()) return 0
        val major = nums.getOrElse(0) { 0 }
        val minor = nums.getOrElse(1) { 0 }
        val patch = nums.getOrElse(2) { 0 }
        return major * 10_000 + minor * 100 + patch
    }

    fun isNewer(localCode: Int, remoteCode: Int): Boolean = remoteCode > localCode

    fun fetch(url: String, timeoutMs: Int = 15_000): UpdateInfo? {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Cache-Control", "no-cache")
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "TD-WorkLog")
            val code = conn.responseCode
            if (code !in 200..299) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            parse(text)
        } catch (t: Throwable) {
            null
        }
    }

    /** APK 내려받기 결과 — 실패하면 사람이 읽을 수 있는 이유를 담는다 */
    sealed class DownloadOutcome {
        object Ok : DownloadOutcome()
        data class Failed(val reason: String) : DownloadOutcome()
    }

    /**
     * APK 내려받기. onProgress(percent, 받은바이트)
     * - 중간에 연결이 끊기거나 받은 크기가 서버가 알린 크기와 다르면 실패로 보고, 받다 만 파일을 지운다
     * - shouldCancel() 이 true 가 되면 멈추고 받다 만 파일을 지운다
     */
    fun download(
        url: String,
        dest: File,
        onProgress: (Int, Long) -> Unit,
        shouldCancel: () -> Boolean = { false }
    ): DownloadOutcome {
        var conn: HttpURLConnection? = null
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            conn = c
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "TD-WorkLog")
            val code = c.responseCode
            if (code !in 200..299) {
                dest.delete()
                return DownloadOutcome.Failed("서버가 파일을 보내 주지 않았습니다 (HTTP $code)")
            }
            val total = c.contentLengthLong
            dest.parentFile?.mkdirs()
            var read = 0L
            var cancelled = false
            c.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var lastPercent = -1
                    while (true) {
                        if (shouldCancel()) { cancelled = true; break }
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        out.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val p = ((read * 100) / total).toInt()
                            if (p != lastPercent) {
                                lastPercent = p
                                onProgress(p, read)
                            }
                        } else {
                            onProgress(-1, read)
                        }
                    }
                }
            }
            c.disconnect()
            when {
                cancelled -> {
                    dest.delete()
                    DownloadOutcome.Failed("내려받기를 취소했습니다")
                }
                read <= 0L -> {
                    dest.delete()
                    DownloadOutcome.Failed("빈 파일을 받았습니다")
                }
                total > 0 && read != total -> {
                    dest.delete()
                    DownloadOutcome.Failed("내려받는 중 연결이 끊겼습니다 (${read} / ${total} 바이트) — 다시 시도해 주세요")
                }
                else -> DownloadOutcome.Ok
            }
        } catch (t: Throwable) {
            runCatching { conn?.disconnect() }
            dest.delete()
            DownloadOutcome.Failed("내려받는 중 연결이 끊겼습니다 (${t.message ?: t.javaClass.simpleName}) — 다시 시도해 주세요")
        }
    }
}
