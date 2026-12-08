package com.ju78young.tdworklog.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    private val versionJson = """
        {"versionCode":10001,"versionName":"1.0.1",
         "apkUrl":"https://example.com/app-v1.0.1.apk",
         "notes":"PDF 내보내기 추가","size":24117248}
    """.trimIndent()

    private val github = """
        {
          "tag_name": "v1.0.1",
          "name": "v1.0.1 — PDF 내보내기",
          "body": "PDF 내보내기와 표 정리를 넣었습니다.",
          "assets": [
            {"name": "notes.txt", "size": 120, "browser_download_url": "https://github.com/x/y/releases/download/v1.0.1/notes.txt"},
            {"name": "TD-Work-Log-v1.0.1.apk", "size": 24117248, "browser_download_url": "https://github.com/ju78young/TD-Work-Log/releases/download/v1.0.1/TD-Work-Log-v1.0.1.apk"}
          ]
        }
    """.trimIndent()

    @Test
    fun `기본 주소는 GitHub 최신 릴리즈 API 다`() {
        assertEquals(
            "https://api.github.com/repos/ju78young/TD-Work-Log/releases/latest",
            UpdateChecker.GITHUB_URL
        )
    }

    @Test
    fun `GitHub 릴리즈에서 태그와 APK 자산을 읽는다`() {
        val info = UpdateChecker.parse(github)!!
        assertEquals(10001, info.versionCode)
        assertEquals("1.0.1", info.versionName)
        assertEquals(
            "https://github.com/ju78young/TD-Work-Log/releases/download/v1.0.1/TD-Work-Log-v1.0.1.apk",
            info.apkUrl
        )
        assertEquals(24117248L, info.size)
        assertEquals("TD-Work-Log-v1.0.1.apk", info.apkFileName)
        assertTrue(info.notes.contains("PDF"))
    }

    @Test
    fun `APK 자산이 없는 릴리즈는 무시한다`() {
        assertNull(UpdateChecker.parse("""{"tag_name":"v1.2.0","assets":[]}"""))
        assertNull(UpdateChecker.parse("""{"tag_name":"v1.2.0","assets":[{"name":"a.zip","browser_download_url":"https://a/b.zip"}]}"""))
    }

    @Test
    fun `태그에 버전이 없으면 무시한다`() {
        assertNull(UpdateChecker.parse("""{"tag_name":"latest","assets":[{"name":"a.apk","browser_download_url":"https://a/b.apk"}]}"""))
    }

    @Test
    fun `version_json 을 읽는다`() {
        val info = UpdateChecker.parse(versionJson)!!
        assertEquals(10001, info.versionCode)
        assertEquals("1.0.1", info.versionName)
        assertEquals("https://example.com/app-v1.0.1.apk", info.apkUrl)
        assertEquals("PDF 내보내기 추가", info.notes)
        assertEquals(24117248L, info.size)
    }

    @Test
    fun `versionCode 가 없으면 versionName 으로 계산한다`() {
        val info = UpdateChecker.parse("""{"versionName":"2.3.1","apkUrl":"https://a/b.apk"}""")!!
        assertEquals(20301, info.versionCode)
    }

    @Test
    fun `주소가 http(s) 가 아니면 무시한다`() {
        assertNull(UpdateChecker.parse("""{"versionCode":2,"apkUrl":"file:///tmp/x.apk"}"""))
        assertNull(UpdateChecker.parse("""{"versionCode":2}"""))
    }

    @Test
    fun `깨진 json 은 null`() {
        assertNull(UpdateChecker.parse("not json"))
        assertNull(UpdateChecker.parse(""))
    }

    @Test
    fun `버전 비교`() {
        assertEquals(10000, UpdateChecker.versionCodeOf("1.0.0"))
        assertEquals(10002, UpdateChecker.versionCodeOf("1.0.2"))
        assertEquals(20301, UpdateChecker.versionCodeOf("2.3.1"))
        assertEquals(0, UpdateChecker.versionCodeOf("abc"))
        assertTrue(UpdateChecker.isNewer(10000, 10001))
        assertFalse(UpdateChecker.isNewer(10001, 10001))
        assertFalse(UpdateChecker.isNewer(10001, 10000))
    }
}
