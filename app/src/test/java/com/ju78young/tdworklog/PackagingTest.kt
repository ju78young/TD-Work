package com.ju78young.tdworklog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 앱 포장(매니페스트·FileProvider 경로·버전) 확인.
 * 안드로이드 11+ 에서 PDF·첨부를 열려면 `<queries>` 가 있어야 하고,
 * PDF 저장 위치(…/files/Documents/pdf)가 FileProvider 경로에 들어 있어야 한다.
 */
class PackagingTest {

    private fun read(path: String): String {
        val f = File(path)
        assertTrue("파일이 없다: $path (작업 폴더 ${File(".").absolutePath})", f.exists())
        return f.readText()
    }

    @Test
    fun `PDF 와 일반 파일을 열고 보낼 수 있도록 queries 가 선언되어 있다`() {
        val manifest = read("src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("<queries>"))
        assertTrue(manifest.contains("android.intent.action.VIEW"))
        assertTrue(manifest.contains("android.intent.action.SEND"))
        assertTrue(manifest.contains("application/pdf"))
        assertTrue(manifest.contains("android:mimeType=\"*/*\""))
    }

    @Test
    fun `FileProvider 경로에 PDF 저장 폴더와 첨부 폴더가 있다`() {
        val paths = read("src/main/res/xml/file_paths.xml")
        assertTrue("PDF 는 getExternalFilesDir(Documents)/pdf 에 만든다", paths.contains("Documents/pdf/"))
        assertTrue("앱 내부 pdf 폴더(외부 저장소가 없을 때)", paths.contains("path=\"pdf/\""))
        assertTrue("일반 파일 첨부 폴더", paths.contains("path=\"attachments/\""))
        assertTrue("공유용 ZIP 을 두는 캐시 폴더", paths.contains("path=\"share/\""))
    }

    @Test
    fun `버전이 1_1_0 이다`() {
        val gradle = read("build.gradle.kts")
        assertTrue(gradle.contains("versionCode = 10100"))
        assertTrue(gradle.contains("versionName = \"1.1.0\""))
        assertEquals("com.ju78young.tdworklog", Regex("applicationId = \"([^\"]+)\"").find(gradle)!!.groupValues[1])
    }
}
