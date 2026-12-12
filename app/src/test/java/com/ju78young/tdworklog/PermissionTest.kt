package com.ju78young.tdworklog

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 업데이트 확인(GitHub)·APK 설치에 필요한 권한이 그대로 있는지 고정한다.
 * 백업은 기기 안 zip 만 쓰므로 구글 계정 연결은 없다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PermissionTest {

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
            "INTERNET 권한이 없으면 업데이트 확인이 막힌다",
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
    fun `패키지 이름에 회사 약칭이 없다`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("com.ju78young.tdworklog", ctx.packageName)
    }
}
