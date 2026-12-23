package com.ju78young.tdworklog

import android.app.AlertDialog
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.update.ApkVerifier
import com.ju78young.tdworklog.update.UpdateChecker
import com.ju78young.tdworklog.update.UpdateInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * v1.1.8 업데이트 안정성 —
 * 내려받기 중 연결이 끊기거나 응답이 이상하거나 취소하면 실패로 끝나고 받다 만 파일을 지우며,
 * 받은 APK 가 손상되었거나 서명이 다르면 설치하지 않고 이유를 알려 주는지 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UpdateReliabilityTest {

    private lateinit var ctx: Context
    private lateinit var dir: File

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        dir = File(ctx.cacheDir, "update_test").apply { deleteRecursively(); mkdirs() }
    }

    /** 아주 간단한 HTTP 서버 — 정해진 본문을 한 번 보낸다 */
    private fun serve(
        body: ByteArray,
        declaredLength: Int = body.size,
        status: String = "200 OK",
        sendBytes: Int = body.size
    ): Int {
        val ss = ServerSocket(0)
        val port = ss.localPort
        val t = Thread {
            try {
                val s = ss.accept()
                s.use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.getOutputStream()
                    out.write("HTTP/1.1 $status\r\nContent-Length: $declaredLength\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(body, 0, minOf(sendBytes, body.size))
                    out.flush()
                }
            } catch (t: Throwable) {
                // 시험용 — 닫히면 끝
            } finally {
                runCatching { ss.close() }
            }
        }
        t.isDaemon = true
        t.start()
        return port
    }

    @Test
    fun `온전하게 내려받으면 성공하고 진행률을 알려 준다`() {
        val data = ByteArray(60_000) { (it % 251).toByte() }
        val port = serve(data)
        val dest = File(dir, "ok.apk")
        val seen = ArrayList<Int>()
        val outcome = UpdateChecker.download("http://127.0.0.1:$port/app.apk", dest, { p, _ -> seen += p })
        assertTrue("성공해야 한다: $outcome", outcome is UpdateChecker.DownloadOutcome.Ok)
        assertTrue(dest.exists())
        assertEquals(60_000L, dest.length())
        assertTrue("진행률이 와야 한다: $seen", seen.isNotEmpty())
        assertEquals(100, seen.last())
    }

    @Test
    fun `중간에 연결이 끊기면 실패로 끝나고 받다 만 파일을 지운다`() {
        val data = ByteArray(80_000) { (it % 251).toByte() }
        val port = serve(data, declaredLength = data.size, sendBytes = 30_000)
        val dest = File(dir, "cut.apk")
        val outcome = UpdateChecker.download("http://127.0.0.1:$port/app.apk", dest, { _, _ -> })
        assertTrue("실패여야 한다: $outcome", outcome is UpdateChecker.DownloadOutcome.Failed)
        val reason = (outcome as UpdateChecker.DownloadOutcome.Failed).reason
        assertTrue("이유가 보여야 한다: $reason", reason.contains("끊") || reason.contains("크기"))
        assertFalse("받다 만 파일이 남았다", dest.exists())
    }

    @Test
    fun `서버가 파일을 주지 않으면 HTTP 코드를 알려 준다`() {
        val port = serve(ByteArray(0), declaredLength = 0, status = "404 Not Found")
        val dest = File(dir, "404.apk")
        val outcome = UpdateChecker.download("http://127.0.0.1:$port/app.apk", dest, { _, _ -> })
        assertTrue(outcome is UpdateChecker.DownloadOutcome.Failed)
        assertTrue((outcome as UpdateChecker.DownloadOutcome.Failed).reason.contains("HTTP 404"))
        assertFalse(dest.exists())
    }

    @Test
    fun `취소하면 실패로 끝나고 받다 만 파일을 지운다`() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        val port = serve(data)
        val dest = File(dir, "cancel.apk")
        val cancel = AtomicBoolean(false)
        val outcome = UpdateChecker.download("http://127.0.0.1:$port/app.apk", dest, { _, _ -> cancel.set(true) }) { cancel.get() }
        assertTrue("취소는 실패로 끝난다: $outcome", outcome is UpdateChecker.DownloadOutcome.Failed)
        assertTrue((outcome as UpdateChecker.DownloadOutcome.Failed).reason.contains("취소"))
        assertFalse("받다 만 파일이 남았다", dest.exists())
    }

    @Test
    fun `온전한 APK 모양인지 zip 구조를 끝까지 확인한다`() {
        val good = File(dir, "good.apk")
        // 압축해도 줄지 않는 무작위 같은 바이트로 채운다
        val noise = ByteArray(6000).also { java.util.Random(42).nextBytes(it) }
        ZipOutputStream(good.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("AndroidManifest.xml")); z.write(noise, 0, 100); z.closeEntry()
            z.putNextEntry(ZipEntry("classes.dex")); z.write(noise); z.closeEntry()
        }
        assertTrue("온전한 zip 이어야 한다", ApkVerifier.isIntactZip(good))
        assertTrue("시험 파일 크기: ${good.length()}", good.length() > 3000)

        // 잘린 파일 — zip 의 끝(중앙 디렉터리)이 잘려 있다
        val cut = File(dir, "cut.apk").apply { writeBytes(good.readBytes().copyOf(good.length().toInt() - 200)) }
        assertFalse("잘린 zip 은 거부해야 한다", ApkVerifier.isIntactZip(cut))

        // 그림이 아닌 아무 파일
        val junk = File(dir, "junk.apk").apply { writeText("apk 가 아닙니다") }
        assertFalse(ApkVerifier.isIntactZip(junk))

        // 매니페스트가 없는 zip
        val noManifest = File(dir, "nomanifest.apk")
        ZipOutputStream(noManifest.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("readme.txt")); z.write("x".toByteArray()); z.closeEntry()
        }
        assertFalse("AndroidManifest.xml 이 없으면 APK 가 아니다", ApkVerifier.isIntactZip(noManifest))

        // 비어 있는 파일
        assertFalse(ApkVerifier.isIntactZip(File(dir, "empty.apk").apply { writeBytes(ByteArray(0)) }))
    }

    @Test
    fun `손상되거나 비어 있는 파일은 설치 전에 거부하고 이유를 알려 준다`() {
        val empty = File(dir, "e.apk").apply { writeBytes(ByteArray(0)) }
        val r1 = ApkVerifier.verify(ctx, empty, 10108)
        assertFalse(r1.ok)
        assertTrue(r1.reason.contains("비어"))

        val junk = File(dir, "j.apk").apply { writeText("이건 apk 가 아니다") }
        val r2 = ApkVerifier.verify(ctx, junk, 10108)
        assertFalse(r2.ok)
        assertTrue("이유: ${r2.reason}", r2.reason.contains("손상"))

        // zip 구조는 맞지만 앱 정보가 없는 파일(manifest 가 텍스트)
        val fake = File(dir, "f.apk")
        ZipOutputStream(fake.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("AndroidManifest.xml")); z.write("manifest".toByteArray()); z.closeEntry()
        }
        val r3 = ApkVerifier.verify(ctx, fake, 10108)
        assertFalse("앱 정보를 읽을 수 없으면 거부", r3.ok)
        assertTrue(r3.reason.isNotBlank())
    }

    @Test
    fun `설치 권한이 없으면 설정으로 안내한다`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val apk = File(dir, "perm.apk").apply { writeText("x") }
        UpdateInstaller.install(activity, apk)
        val dialog: AlertDialog? = ShadowAlertDialog.getLatestAlertDialog()
        if (dialog != null) {
            val message = (dialog.findViewById<android.widget.TextView>(android.R.id.message))?.text?.toString() ?: ""
            assertTrue("권한 안내여야 한다: $message", message.contains("출처를 알 수 없는 앱 설치"))
            assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.text?.toString() == "설정 열기")
            // 설정 화면 인텐트가 ACTION_MANAGE_UNKNOWN_APP_SOURCES 인지
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            val started = shadowOf(activity).nextStartedActivity
            assertNotNull(started)
            assertEquals("android.settings.MANAGE_UNKNOWN_APP_SOURCES", started.action)
        } else {
            // 이 흐름에서는 권한이 있는 것으로 본 것 — 설치 화면 인텐트가 나갔는지만 확인
            val started = shadowOf(activity).nextStartedActivity
            assertNotNull(started)
            assertEquals("application/vnd.android.package-archive", started.type)
        }
    }
}
