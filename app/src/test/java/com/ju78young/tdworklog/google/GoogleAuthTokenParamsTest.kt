package com.ju78young.tdworklog.google

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 토큰 요청 본문을 네트워크 없이 확인한다.
 * 데스크톱 앱 클라이언트는 client_secret 이 있어야 토큰이 나오므로, 넣은 값이 있을 때만 본문에 담긴다.
 */
class GoogleAuthTokenParamsTest {

    private val clientId = "1234-abc.apps.googleusercontent.com"

    @Test
    fun `승인 코드 교환 요청에 client_secret 이 들어간다`() {
        val p = GoogleAuth.tokenParams(clientId, "CODE", "VERIFIER", "http://127.0.0.1:9999/oauth2redirect", "test-secret")
        assertEquals(clientId, p["client_id"])
        assertEquals("CODE", p["code"])
        assertEquals("VERIFIER", p["code_verifier"])
        assertEquals("authorization_code", p["grant_type"])
        assertEquals("http://127.0.0.1:9999/oauth2redirect", p["redirect_uri"])
        assertEquals("test-secret", p["client_secret"])
    }

    @Test
    fun `리프레시 요청에도 client_secret 이 들어간다`() {
        val p = GoogleAuth.refreshParams(clientId, "REFRESH", "test-secret")
        assertEquals(clientId, p["client_id"])
        assertEquals("REFRESH", p["refresh_token"])
        assertEquals("refresh_token", p["grant_type"])
        assertEquals("test-secret", p["client_secret"])
    }

    @Test
    fun `secret 이 비어 있으면 요청에 넣지 않는다`() {
        assertFalse(GoogleAuth.tokenParams(clientId, "C", "V", "r", "").containsKey("client_secret"))
        assertFalse(GoogleAuth.refreshParams(clientId, "R", "").containsKey("client_secret"))
    }

    @Test
    fun `코드에 내장한 secret 없이 설정 값만 쓴다`() {
        assertEquals("", GoogleAuth.DEFAULT_CLIENT_ID)
        assertEquals("", GoogleAuth.DEFAULT_CLIENT_SECRET)
        assertEquals("", GoogleAuth.secretFor(GoogleAuth.DEFAULT_CLIENT_ID, ""))
        assertEquals("stored-secret", GoogleAuth.secretFor(GoogleAuth.DEFAULT_CLIENT_ID, "stored-secret"))
        assertEquals("", GoogleAuth.secretFor("other-client", ""))
    }

    @Test
    fun `스코프가 늘면 다시 승인이 필요하다고 판단한다`() {
        val old = "openid email https://www.googleapis.com/auth/drive.file"
        val now = "openid email https://www.googleapis.com/auth/drive.file https://www.googleapis.com/auth/drive.readonly"
        // v1.0.1 처럼 drive.file 만 받은 연결
        assertFalse(GoogleAuth.hasAllScopes(old, now))
        assertTrue(GoogleAuth.hasAllScopes(now, now))
        assertTrue(GoogleAuth.hasAllScopes(now, "openid email"))
        assertFalse(GoogleAuth.hasAllScopes("", now))
    }
}
