package com.ju78young.tdworklog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 공개 저장소 안전 검사 — 앱 코드·리소스에 사내 이름·사내 주소·개인 키가 한 건도 남지 않았는지,
 * 미리 담아 두는 자료(assets)가 없는지 확인한다.
 */
class PrivacyGuardTest {

    private val roots = listOf(
        File("src/main"),
        File("build.gradle.kts"),
        File("proguard-rules.pro")
    )

    private fun files(): List<File> {
        val out = ArrayList<File>()
        fun walk(f: File) {
            if (!f.exists()) return
            if (f.isDirectory) f.listFiles()?.forEach { walk(it) }
            else if (f.isFile && f.length() < 2_000_000) out += f
        }
        roots.forEach { walk(it) }
        return out
    }

    private fun offenders(pattern: Regex): List<String> =
        files().flatMap { f ->
            val text = runCatching { f.readText(Charsets.UTF_8) }.getOrDefault("")
            pattern.findAll(text).map { "${f.path}: ${it.value}" }.toList()
        }

    @Test
    fun `앱에 미리 담아 두는 자료가 없다`() {
        assertTrue("assets 폴더가 남아 있다", !File("src/main/assets").exists())
    }

    @Test
    fun `사내 주소·계정이 남아 있지 않다`() {
        val found = offenders(Regex("192\\.168\\.[0-9]+\\.[0-9]+|10\\.10\\.[0-9]+\\.[0-9]+"))
        assertEquals("사내 IP 로 보이는 값이 남았다: $found", emptyList<String>(), found)
    }

    @Test
    fun `OAuth 키가 남아 있지 않다`() {
        val found = offenders(Regex("GOCS" + "PX-[A-Za-z0-9_-]+|apps\\.googleusercontent\\.com"))
        assertEquals("OAuth 키·클라이언트가 남았다: $found", emptyList<String>(), found)
    }

    @Test
    fun `개인 계정·메일이 남아 있지 않다`() {
        val found = offenders(Regex("[A-Za-z0-9._%+-]+@(gmail|naver|hanmail)\\.com"))
        assertEquals("개인 메일이 남았다: $found", emptyList<String>(), found)
    }
}
