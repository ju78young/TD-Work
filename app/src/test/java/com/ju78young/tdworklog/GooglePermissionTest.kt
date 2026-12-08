package com.ju78young.tdworklog

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.google.GoogleAuth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 구글 연결이 "잠시 막혔습니다" 로 끝나던 원인은 INTERNET 권한이 없던 것이었다.
 * 권한이 그대로 있는지, 그리고 공개 저장소에 개인 키가 섞이지 않았는지 고정한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GooglePermissionTest {

    private fun requested(): Set<String> {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val info = ctx.packageManager.getPackageInfo(
            ctx.packageName,
            PackageManager.GET_PERMISSIONS
        )
        return (info.requestedPermissions ?: emptyArray()).toSet()
    }

    @Test
    fun `INTERNET 권한이 신고되어 있다`() {
        assertTrue(
            "INTERNET 권한이 없으면 구글 OAuth·드라이브 요청이 SocketException 으로 막힌다",
            requested().contains(android.Manifest.permission.INTERNET)
        )
    }

    @Test
    fun `ACCESS_NETWORK_STATE 권한이 신고되어 있다`() {
        assertTrue(requested().contains(android.Manifest.permission.ACCESS_NETWORK_STATE))
    }

    @Test
    fun `APK 설치 권한이 그대로 있다`() {
        assertTrue(requested().contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES))
    }

    @Test
    fun `드라이브 백업 스코프는 drive_file 하나만 쓴다`() {
        val scope = SettingsActivity.DRIVE_SCOPE
        assertTrue(scope.contains("https://www.googleapis.com/auth/drive.file"))
        assertTrue(!scope.contains("youtube"))
        assertTrue(!scope.contains("include_granted_scopes"))
    }

    @Test
    fun `공개 저장소에는 OAuth 키를 내장하지 않는다`() {
        assertEquals("", GoogleAuth.DEFAULT_CLIENT_ID)
        assertEquals("", GoogleAuth.DEFAULT_CLIENT_SECRET)
        // 설정에 넣은 값만 쓴다
        assertEquals("", GoogleAuth.secretFor("any-client", ""))
        assertEquals("stored-secret", GoogleAuth.secretFor("any-client", "stored-secret"))
    }

    @Test
    fun `패키지 이름에 회사 약칭이 없다`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("com.ju78young.tdworklog", ctx.packageName)
    }
}
