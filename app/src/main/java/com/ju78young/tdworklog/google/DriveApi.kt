package com.ju78young.tdworklog.google

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class DriveFile(
    val id: String,
    val name: String,
    val size: Long,
    val createdTime: String
)

/** 구글 드라이브 REST v3 최소 기능 — 폴더 찾기/만들기, 올리기, 목록, 내려받기, 지우기 */
object DriveApi {

    private const val FILES = "https://www.googleapis.com/drive/v3/files"
    private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
    private const val FOLDER_MIME = "application/vnd.google-apps.folder"

    fun ensureFolder(token: String, name: String): String {
        val q = "name = '${escapeQuery(name)}' and mimeType = '$FOLDER_MIME' and trashed = false"
        val json = get(token, "$FILES?q=${enc(q)}&fields=files(id,name)&spaces=drive&pageSize=10")
        val arr = json.optJSONArray("files")
        if (arr != null && arr.length() > 0) return arr.getJSONObject(0).getString("id")

        val meta = JSONObject()
            .put("name", name)
            .put("mimeType", FOLDER_MIME)
        return postJson(token, FILES, meta.toString()).getString("id")
    }

    /** 내 드라이브에서 이름이 같은 폴더를 찾기만 한다(없으면 null — 만들지 않는다). */
    fun findFolderId(token: String, name: String): String? {
        val q = "name = '${escapeQuery(name)}' and mimeType = '$FOLDER_MIME' and trashed = false"
        val json = get(token, "$FILES?q=${enc(q)}&fields=files(id,name)&spaces=drive&pageSize=10")
        val arr = json.optJSONArray("files") ?: return null
        if (arr.length() == 0) return null
        return arr.getJSONObject(0).optString("id").ifEmpty { null }
    }

    fun list(token: String, parentId: String): List<DriveFile> {
        val q = "'$parentId' in parents and trashed = false"
        val url = "$FILES?q=${enc(q)}&orderBy=createdTime desc&pageSize=100" +
            "&fields=files(id,name,size,createdTime)"
        val json = get(token, url)
        val out = ArrayList<DriveFile>()
        val arr = json.optJSONArray("files") ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out += DriveFile(
                id = o.optString("id"),
                name = o.optString("name"),
                size = o.optLong("size", 0L),
                createdTime = o.optString("createdTime")
            )
        }
        return out
    }

    fun upload(token: String, parentId: String, fileName: String, mime: String, file: File): String {
        val boundary = "tdworklog_" + System.currentTimeMillis()
        val meta = JSONObject()
            .put("name", fileName)
            .put("parents", JSONArray().put(parentId))
            .toString()

        val conn = URL("$UPLOAD?uploadType=multipart&fields=id,name,size").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 30_000
        conn.readTimeout = 180_000
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        conn.setChunkedStreamingMode(128 * 1024)
        try {
            conn.outputStream.use { out ->
                out.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray())
                out.write(meta.toByteArray(Charsets.UTF_8))
                out.write("\r\n--$boundary\r\nContent-Type: $mime\r\n\r\n".toByteArray())
                file.inputStream().use { it.copyTo(out, 128 * 1024) }
                out.write("\r\n--$boundary--\r\n".toByteArray())
                out.flush()
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IllegalStateException("업로드 실패 (HTTP $code) $text")
            return JSONObject(text).optString("id")
        } finally {
            conn.disconnect()
        }
    }

    fun download(token: String, fileId: String, out: OutputStream) {
        val conn = URL("$FILES/$fileId?alt=media").openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.connectTimeout = 30_000
        conn.readTimeout = 180_000
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                val text = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                throw IllegalStateException("내려받기 실패 (HTTP $code) $text")
            }
            conn.inputStream.use { it.copyTo(out, 128 * 1024) }
        } finally {
            conn.disconnect()
        }
    }

    /** 파일을 텍스트로 읽는다 (version.json 같은 작은 파일용). */
    fun readText(token: String, fileId: String): String {
        val conn = URL("$FILES/$fileId?alt=media").openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                val text = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                throw IllegalStateException("읽기 실패 (HTTP $code) $text")
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** 파일을 내려받아 dest 에 쓴다. onProgress(percent, 받은바이트) — 전체 크기를 모르면 percent -1. */
    fun downloadTo(
        token: String,
        fileId: String,
        dest: File,
        onProgress: (Int, Long) -> Unit
    ): Boolean {
        val conn = URL("$FILES/$fileId?alt=media").openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.connectTimeout = 20_000
        conn.readTimeout = 180_000
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                val text = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                throw IllegalStateException("내려받기 실패 (HTTP $code) $text")
            }
            val total = conn.contentLengthLong
            dest.parentFile?.mkdirs()
            var read = 0L
            var lastPercent = -1
            conn.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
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
            return dest.length() > 0
        } finally {
            conn.disconnect()
        }
    }

    fun delete(token: String, fileId: String) {
        val conn = URL("$FILES/$fileId").openConnection() as HttpURLConnection
        conn.requestMethod = "DELETE"
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        try {
            val code = conn.responseCode
            if (code !in 200..299 && code != 204) {
                val text = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                throw IllegalStateException("삭제 실패 (HTTP $code) $text")
            }
        } finally {
            conn.disconnect()
        }
    }

    // ------------------------------------------------------------------ 내부

    private fun get(token: String, url: String): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        try {
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IllegalStateException("드라이브 오류 (HTTP $code) $text")
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun postJson(token: String, url: String, body: String): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IllegalStateException("드라이브 오류 (HTTP $code) $text")
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun escapeQuery(s: String): String = s.replace("\\", "\\\\").replace("'", "\\'")
}
