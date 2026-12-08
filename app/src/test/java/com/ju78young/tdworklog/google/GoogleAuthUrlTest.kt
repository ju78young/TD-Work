package com.ju78young.tdworklog.google

import com.ju78young.tdworklog.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

/**
 * 승인 화면이 400 `invalid_request` 로 열리지 않던 원인은 승인 요청에 `include_granted_scopes=true` 를
 * 넣은 것이었다 — 같은 OAuth 클라이언트로 예전에 승인한 다른 스코프까지 이번 요청에 묶여 판단된다.
 * 승인 주소를 만드는 곳에서 그 파라미터와 불필요한 스코프가 다시 생기지 않게 고정한다.
 */
class GoogleAuthUrlTest {

    private val clientId = "1234567890-sample.apps.googleusercontent.com"
    private val redirect = "http://127.0.0.1:41234/oauth2redirect"
    private val challenge = "CHALLENGE_VALUE"

    private fun build(emailHint: String = ""): String =
        GoogleAuth.authUrl(clientId, redirect, SettingsActivity.DRIVE_SCOPE, challenge, "STATE123", emailHint)

    private fun query(url: String): Map<String, String> {
        val q = url.substringAfter('?', "")
        assertTrue("승인 주소에 쿼리가 없습니다", q.isNotEmpty())
        return q.split('&').filter { it.isNotEmpty() }.associate { part ->
            URLDecoder.decode(part.substringBefore('='), "UTF-8") to
                URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
        }
    }

    @Test
    fun `승인 주소에 include_granted_scopes 가 없다`() {
        val url = build()
        assertFalse(
            "include_granted_scopes 가 있으면 예전에 승인한 youtube.upload 가 함께 요청되어 400 이 난다",
            url.contains("include_granted_scopes")
        )
        assertFalse(query(url).containsKey("include_granted_scopes"))
    }

    @Test
    fun `승인 주소 파라미터에도 include_granted_scopes 가 없다`() {
        val params = GoogleAuth.authParams(clientId, redirect, SettingsActivity.DRIVE_SCOPE, challenge, "STATE123", "")
        assertFalse(params.containsKey("include_granted_scopes"))
        assertFalse(params.values.any { it.contains("include_granted_scopes") })
    }

    @Test
    fun `승인 주소는 구글 인증 엔드포인트와 PKCE 파라미터를 갖는다`() {
        val url = build()
        assertTrue(url.startsWith("https://accounts.google.com/o/oauth2/v2/auth?"))
        val p = query(url)
        assertEquals(clientId, p["client_id"])
        assertEquals(redirect, p["redirect_uri"])
        assertEquals("code", p["response_type"])
        assertEquals(challenge, p["code_challenge"])
        assertEquals("S256", p["code_challenge_method"])
        assertEquals("offline", p["access_type"])
        assertEquals("consent", p["prompt"])
        assertEquals("STATE123", p["state"])
    }

    @Test
    fun `승인 주소의 스코프는 drive_file 하나만 담는다`() {
        val scope = query(build())["scope"] ?: ""
        val scopes = scope.split(' ').filter { it.isNotEmpty() }.toSet()
        assertEquals(
            setOf(
                "openid",
                "email",
                "https://www.googleapis.com/auth/drive.file"
            ),
            scopes
        )
        assertFalse(scope.contains("youtube"))
        assertFalse(scope.contains("drive.readonly"))
    }

    @Test
    fun `로그인 힌트는 있을 때만 붙는다`() {
        assertFalse(query(build("")).containsKey("login_hint"))
        assertEquals("user@example.com", query(build("user@example.com"))["login_hint"])
    }
}
