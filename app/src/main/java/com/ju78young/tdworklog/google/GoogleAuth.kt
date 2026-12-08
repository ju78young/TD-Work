package com.ju78young.tdworklog.google

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * 구글 OAuth(PKCE) — 인증은 Custom Tabs(실제 브라우저)에서 받고,
 * 리디렉션은 앱 안의 127.0.0.1 루프백 서버가 받는다.
 * Google Cloud Console 의 OAuth 클라이언트를 "데스크톱 앱"으로 만들면
 * 리디렉션 URI 를 따로 등록하지 않아도 된다.
 */
class GoogleAuth(private val activity: Activity) {

    companion object {
        /**
         * OAuth 클라이언트 ID. 공개 저장소라 기본값을 넣지 않는다.
         * 구글 드라이브 백업을 쓰려면 설정에서 본인이 만든 「데스크톱 앱」 OAuth 클라이언트 ID 를 넣는다.
         */
        const val DEFAULT_CLIENT_ID = ""

        /** client_secret — 어떤 값도 코드·저장소에 넣지 않는다. 설정에서 넣은 값만 쓴다. */
        const val DEFAULT_CLIENT_SECRET = ""

        private const val PREFS = "tdworklog_google"

        /** client_id 에 맞는 client_secret — 저장된 값만 쓴다(내장 값 없음). */
        fun secretFor(clientId: String, stored: String): String = stored

        /** 승인 요청한 스코프가 원하는 스코프를 모두 담고 있는지 */
        fun hasAllScopes(granted: String, wanted: String): Boolean {
            val have = granted.split(' ').filter { it.isNotEmpty() }.toSet()
            return wanted.split(' ').filter { it.isNotEmpty() }.all { it in have }
        }

        /** 승인 코드 → 토큰 교환 요청 본문. secret 이 있을 때만 client_secret 을 넣는다. */
        fun tokenParams(
            clientId: String,
            code: String,
            verifier: String,
            redirect: String,
            secret: String
        ): Map<String, String> {
            val params = linkedMapOf(
                "client_id" to clientId,
                "code" to code,
                "code_verifier" to verifier,
                "grant_type" to "authorization_code",
                "redirect_uri" to redirect
            )
            if (secret.isNotEmpty()) params["client_secret"] = secret
            return params
        }

        /**
         * 승인 요청(query) 파라미터.
         *
         * `include_granted_scopes` 는 **넣지 않는다**. 넣으면 구글이 이 OAuth 클라이언트로 예전에 승인한
         * 스코프(예: 유튜브 업로드 `youtube.upload`)까지 이번 요청에 함께 묶어 판단해서
         * `400 invalid_request — This request contains scopes that cannot be requested together:
         * [drive.file, youtube.upload]` 로 승인 화면이 열리지 않는다. (v1.0.3 수정)
         */
        fun authParams(
            clientId: String,
            redirect: String,
            scope: String,
            challenge: String,
            state: String,
            emailHint: String
        ): Map<String, String> {
            val params = linkedMapOf(
                "client_id" to clientId,
                "redirect_uri" to redirect,
                "response_type" to "code",
                "scope" to scope,
                "code_challenge" to challenge,
                "code_challenge_method" to "S256",
                "access_type" to "offline",
                "prompt" to "consent",
                "login_hint" to emailHint,
                "state" to state
            )
            // 빈 값(로그인 힌트 없음)은 쿼리에서 뺀다
            return params.filterValues { it.isNotEmpty() }
        }

        /** 구글 승인 화면 주소 */
        fun authUrl(
            clientId: String,
            redirect: String,
            scope: String,
            challenge: String,
            state: String,
            emailHint: String
        ): String {
            val query = authParams(clientId, redirect, scope, challenge, state, emailHint)
                .entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
            return "https://accounts.google.com/o/oauth2/v2/auth?$query"
        }

        /** 리프레시 토큰으로 액세스 토큰을 다시 받을 때의 요청 본문 */
        fun refreshParams(clientId: String, refreshToken: String, secret: String): Map<String, String> {
            val params = linkedMapOf(
                "client_id" to clientId,
                "refresh_token" to refreshToken,
                "grant_type" to "refresh_token"
            )
            if (secret.isNotEmpty()) params["client_secret"] = secret
            return params
        }
        private const val FOREGROUND_WAIT_MS = 150_000L

        @Volatile
        private var foreground: Boolean = true

        fun onAppForeground() {
            foreground = true
        }

        fun onAppBackground() {
            foreground = false
        }
    }

    private val prefs: SharedPreferences =
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isConnected(clientId: String): Boolean =
        clientId.isNotEmpty() && prefs.contains("at_$clientId")

    fun account(): String = prefs.getString("email", "") ?: ""

    fun disconnect(clientId: String) {
        prefs.edit()
            .remove("at_$clientId")
            .remove("rt_$clientId")
            .remove("exp_$clientId")
            .remove("sec_$clientId")
            .remove("scope_$clientId")
            .remove("email")
            .apply()
    }

    /** 지난번 연결 때 승인 요청한 스코프 — v1.0.1 처럼 drive.file 만 받은 연결을 가려낸다. */
    fun grantedScope(clientId: String): String =
        prefs.getString("scope_$clientId", "") ?: ""

    /** 원하는 스코프를 아직 받지 않은 연결이면 true (다시 승인 받아야 함) */
    fun needsConsent(clientId: String, scope: String): Boolean =
        isConnected(clientId) && !hasAllScopes(grantedScope(clientId), scope)

    /** 유효한 액세스 토큰. 만료됐으면 리프레시 토큰으로 갱신한다. */
    fun accessToken(clientId: String): String? {
        if (clientId.isEmpty()) return null
        val token = prefs.getString("at_$clientId", null) ?: return null
        val expiresAt = prefs.getLong("exp_$clientId", 0L)
        if (System.currentTimeMillis() < expiresAt - 60_000L) return token

        val refresh = prefs.getString("rt_$clientId", null) ?: return token
        val secret = secretFor(clientId, prefs.getString("sec_$clientId", "") ?: "")
        return try {
            val params = refreshParams(clientId, refresh, secret)
            val json = postForm("https://oauth2.googleapis.com/token", params)
            saveTokens(clientId, secret, json, refresh)
            json.optString("access_token").ifEmpty { token }
        } catch (t: Throwable) {
            token
        }
    }

    /** 인증 플로우. onDone 은 작업 스레드에서 불린다. */
    fun connect(
        clientId: String,
        clientSecret: String,
        scope: String,
        emailHint: String,
        onDone: (Boolean, String) -> Unit
    ) {
        Thread {
            var server: ServerSocket? = null
            try {
                val verifier = randomUrlSafe(48)
                val challenge = sha256Base64Url(verifier)
                val state = randomUrlSafe(12)

                server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
                val port = server.localPort
                val redirect = "http://127.0.0.1:$port/oauth2redirect"

                // include_granted_scopes 는 넣지 않는다 — 예전에 승인한 youtube.upload 스코프가
                // 함께 요청되어 400 invalid_request 가 나던 원인 (authParams 주석 참고)
                val authUrl = authUrl(clientId, redirect, scope, challenge, state, emailHint)

                activity.runOnUiThread { openCustomTab(authUrl) }

                server.soTimeout = 170_000
                val socket = server.accept()
                val code: String = socket.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream(), "UTF-8"))
                    val requestLine = reader.readLine() ?: ""
                    val target = requestLine.split(" ").getOrNull(1) ?: ""
                    val params = parseQuery(target)
                    val failed = params["error"] != null
                    val html = buildResultPage(if (failed) "연결이 취소되었습니다" else "연결되었습니다", failed)
                    val out = s.getOutputStream()
                    val bytes = html.toByteArray(Charsets.UTF_8)
                    out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray(Charsets.UTF_8)
                    )
                    out.write(bytes)
                    out.flush()

                    if (params["state"] != state) throw IllegalStateException("보안 확인(state) 불일치")
                    params["code"] ?: throw IllegalStateException(params["error"] ?: "승인 코드를 받지 못했습니다")
                }

                // 데스크톱 앱 클라이언트는 client_secret 을 함께 보내야 토큰이 발급된다
                // (비어 있으면 예전처럼 공개 클라이언트로 보낸다)
                val params = tokenParams(clientId, code, verifier, redirect, clientSecret)

                // 브라우저에서 앱으로 돌아온 뒤에 토큰을 교환한다(백그라운드 네트워크 차단 회피)
                awaitForeground(FOREGROUND_WAIT_MS)
                val json = postFormWithRetry("https://oauth2.googleapis.com/token", params)
                saveTokens(clientId, clientSecret, json, null)
                // 이번에 승인 요청한 스코프를 기억해 둔다(나중에 스코프가 늘면 다시 승인 안내)
                prefs.edit().putString("scope_$clientId", scope).apply()
                val email = fetchEmail(json.optString("access_token"))
                if (email.isNotEmpty()) prefs.edit().putString("email", email).apply()
                onDone(true, "")
            } catch (t: Throwable) {
                onDone(false, friendlyError(t))
            } finally {
                runCatching { server?.close() }
            }
        }.start()
    }

    private fun fetchEmail(accessToken: String): String {
        if (accessToken.isEmpty()) return ""
        return try {
            val conn = URL("https://www.googleapis.com/oauth2/v3/userinfo").openConnection() as HttpURLConnection
            conn.setRequestProperty("Authorization", "Bearer $accessToken")
            conn.connectTimeout = 20_000
            conn.readTimeout = 20_000
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            JSONObject(text).optString("email")
        } catch (t: Throwable) {
            ""
        }
    }

    private fun awaitForeground(limitMs: Long) {
        val until = System.currentTimeMillis() + limitMs
        while (!foreground && System.currentTimeMillis() < until) {
            Thread.sleep(200)
        }
    }

    private fun postFormWithRetry(url: String, params: Map<String, String>, tries: Int = 25): JSONObject {
        var last: Throwable? = null
        for (i in 1..tries) {
            try {
                return postForm(url, params)
            } catch (t: Throwable) {
                last = t
                if (i == tries || !isTransient(t)) throw t
                Thread.sleep(800)
            }
        }
        throw last ?: IllegalStateException("토큰을 받지 못했습니다")
    }

    private fun isTransient(t: Throwable): Boolean {
        var c: Throwable? = t
        while (c != null) {
            if (c is UnknownHostException || c is ConnectException ||
                c is SocketTimeoutException || c is SocketException
            ) return true
            c = c.cause
        }
        val m = t.message ?: ""
        return m.contains("Unable to resolve host", true) ||
            m.contains("Network is unreachable", true) || m.contains("timeout", true)
    }

    private fun friendlyError(t: Throwable): String {
        val raw = (t.message ?: "").trim()
        if (t is SocketTimeoutException && raw.contains("accept", true)) {
            return "승인 시간이 지났습니다. 다시 연결해 주세요"
        }
        if (isTransient(t)) {
            return "구글과 연결이 잠시 막혔습니다. 와이파이·모바일 데이터를 확인하고 다시 연결해 주세요"
        }
        return raw.ifEmpty { "연결에 실패했습니다" }
    }

    private fun saveTokens(clientId: String, secret: String, json: JSONObject, keepRefresh: String?) {
        val access = json.optString("access_token")
        if (access.isEmpty()) {
            throw IllegalStateException(json.optString("error_description").ifEmpty { "토큰을 받지 못했습니다" })
        }
        val expiresIn = json.optLong("expires_in", 3600L)
        val refresh = json.optString("refresh_token").ifEmpty { keepRefresh ?: "" }
        prefs.edit()
            .putString("at_$clientId", access)
            .putLong("exp_$clientId", System.currentTimeMillis() + expiresIn * 1000L)
            .putString("rt_$clientId", refresh)
            .putString("sec_$clientId", secret)
            .apply()
    }

    private fun postForm(url: String, params: Map<String, String>): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 30_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        val body = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (text.isBlank()) throw IllegalStateException("응답이 비어 있습니다 (HTTP $code)")
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun openCustomTab(url: String) {
        try {
            val intent = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .setUrlBarHidingEnabled(true)
                .build()
            intent.launchUrl(activity, Uri.parse(url))
        } catch (t: Throwable) {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    private fun buildResultPage(title: String, failed: Boolean): String {
        val color = if (failed) "#B4482F" else "#1F4B99"
        return """
            <!doctype html><html lang="ko"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>$title</title></head>
            <body style="margin:0;font-family:-apple-system,'Noto Sans KR',sans-serif;background:#F3F5F8;color:#12161C;display:flex;align-items:center;justify-content:center;height:100vh;text-align:center">
              <div style="padding:28px 22px;border-radius:18px;background:#FFFFFF;border:1px solid #E2E6EC;max-width:320px">
                <h2 style="margin:6px 0 8px;font-size:18px;color:$color">$title</h2>
                <p style="margin:0;font-size:13px;color:#5F6B7A;line-height:1.55">
                  이 창이 저절로 닫히지 않으면 <b>위쪽 X</b> 를 눌러 주세요.<br>
                  TD 업무일지로 돌아오면 자동으로 마무리됩니다.
                </p>
              </div>
            </body></html>
        """.trimIndent()
    }

    private fun parseQuery(target: String): Map<String, String> {
        val q = target.substringAfter('?', "")
        if (q.isEmpty()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (part in q.split("&")) {
            if (part.isEmpty()) continue
            val k = part.substringBefore('=').let { URLDecoder.decode(it, "UTF-8") }
            val v = part.substringAfter('=', "").let { URLDecoder.decode(it, "UTF-8") }
            map[k] = v
        }
        return map
    }

    private fun randomUrlSafe(bytes: Int): String {
        val buf = ByteArray(bytes)
        SecureRandom().nextBytes(buf)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf)
    }

    private fun sha256Base64Url(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }
}
