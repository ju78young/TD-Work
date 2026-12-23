package com.ju78young.tdworklog.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

/**
 * 내려받은 업데이트 APK 가 설치해도 되는 파일인지 확인한다.
 *
 * 1. zip(APK) 구조가 끝까지 온전한지 — 모든 항목을 읽어 CRC 까지 확인하고 AndroidManifest.xml 이 있는지 본다
 * 2. 같은 앱(패키지 이름)이고 버전이 안내된 버전 이상인지
 * 3. 서명 인증서가 지금 설치된 앱과 같은지 — 다르면 덮어 설치할 수 없으므로 설치 화면을 열지 않고 이유를 알려 준다
 * 4. 데이터 보호: 내려받는 곳은 cacheDir 이고, 기존 DB·사진은 건드리지 않는다
 */
object ApkVerifier {

    data class Result(val ok: Boolean, val reason: String = "")

    /** APK(zip) 를 끝까지 읽어 온전한지 확인한다. 항목이 깨졌거나 잘렸으면 false */
    fun isIntactZip(apk: File): Boolean {
        if (!apk.exists() || apk.length() <= 0L) return false
        return try {
            ZipFile(apk).use { zip ->
                if (zip.getEntry("AndroidManifest.xml") == null) return false
                val entries = zip.entries()
                var count = 0
                val buf = ByteArray(64 * 1024)
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    count++
                    if (!e.isDirectory) {
                        zip.getInputStream(e).use { ins -> while (ins.read(buf) >= 0) { /* 읽으며 CRC 확인 */ } }
                    }
                }
                count > 0
            }
        } catch (t: Throwable) {
            false
        }
    }

    fun verify(context: Context, apk: File, expectedVersionCode: Int): Result {
        if (!apk.exists() || apk.length() <= 0L) return Result(false, "받은 파일이 비어 있습니다")
        if (!isIntactZip(apk)) return Result(false, "받은 파일이 손상되었습니다 (APK 구조가 깨졌거나 잘렸습니다)")
        val pm = context.packageManager
        val flags = signingFlags()
        val archive: PackageInfo = try {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: return Result(false, "받은 파일에서 앱 정보를 읽을 수 없습니다")
        } catch (t: Throwable) {
            return Result(false, "받은 파일에서 앱 정보를 읽지 못했습니다 (${t.message ?: "오류"})")
        }
        if (archive.packageName != context.packageName) {
            return Result(false, "다른 앱의 APK 입니다 (${archive.packageName})")
        }
        val archiveCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else {
            @Suppress("DEPRECATION")
            archive.versionCode.toLong()
        }
        if (archiveCode < expectedVersionCode) {
            return Result(false, "받은 APK 의 버전($archiveCode)이 안내된 버전($expectedVersionCode)보다 낮습니다")
        }
        val mine = try {
            @Suppress("DEPRECATION")
            signerDigests(pm.getPackageInfo(context.packageName, flags))
        } catch (t: Throwable) {
            emptySet()
        }
        if (mine.isEmpty()) return Result(false, "지금 설치된 앱의 서명을 읽을 수 없습니다")
        val theirs = signerDigests(archive)
        if (theirs.isEmpty()) return Result(false, "받은 APK 에서 서명을 찾지 못했습니다")
        if (mine.intersect(theirs).isEmpty()) {
            return Result(false, "서명이 지금 앱과 달라 덮어 설치할 수 없습니다 (앱을 지우지 않고는 설치되지 않음)")
        }
        return Result(true)
    }

    private fun signingFlags(): Int =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES

    /** 서명 인증서 지문(SHA-256) 모음 — 키를 바꿔 온 이력이 있어도 겹치는 것이 있으면 같은 서명으로 본다 */
    fun signerDigests(info: PackageInfo): Set<String> {
        val out = HashSet<String>()
        if (Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo ?: return out
            si.apkContentsSigners?.forEach { out += sha256Hex(it.toByteArray()) }
            si.signingCertificateHistory?.forEach { out += sha256Hex(it.toByteArray()) }
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.forEach { out += sha256Hex(it.toByteArray()) }
        }
        return out
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { String.format(Locale.US, "%02x", it) }
}
