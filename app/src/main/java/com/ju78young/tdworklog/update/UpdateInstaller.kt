package com.ju78young.tdworklog.update

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * APK 내려받기(진행률 표시) → 온전성·서명 확인 → 안드로이드 패키지 설치 화면.
 * - 내려받기 실패·중단: 이유를 보여 주고 「다시 시도」를 누를 수 있다
 * - 받은 파일이 손상되었거나 서명이 다르면 설치하지 않고 이유를 알려 준다
 * - 설치 권한(출처를 알 수 없는 앱)이 없으면 설정으로 안내한다
 * - 내려받는 곳은 cacheDir 이고 지울 뿐이라 기존 매뉴얼·사진은 건드리지 않는다
 */
object UpdateInstaller {

    fun downloadAndInstall(activity: Activity, info: UpdateInfo) {
        val pd = ProgressDialog(activity).apply {
            setMessage("새 버전을 내려받는 중…")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = 100
            isIndeterminate = false
            setCancelable(true)
            setCanceledOnTouchOutside(false)
            setButton(ProgressDialog.BUTTON_NEGATIVE, "취소") { _, _ -> cancel() }
            show()
        }
        val cancelled = AtomicBoolean(false)
        pd.setOnCancelListener { cancelled.set(true) }

        Thread {
            val dest = File(activity.cacheDir, "updates/update_${info.versionCode}.apk")
            dest.parentFile?.mkdirs()
            if (dest.exists()) dest.delete()
            val outcome = try {
                UpdateChecker.download(info.apkUrl, dest, { percent, bytes ->
                    activity.runOnUiThread {
                        if (percent >= 0) {
                            pd.progress = percent
                            pd.setMessage("새 버전을 내려받는 중… $percent%")
                        } else {
                            pd.setMessage("새 버전을 내려받는 중… ${bytes / 1024 / 1024}MB")
                        }
                    }
                }, { cancelled.get() })
            } catch (t: Throwable) {
                UpdateChecker.DownloadOutcome.Failed("내려받지 못했습니다 (${t.message ?: "알 수 없는 오류"})")
            }
            activity.runOnUiThread {
                runCatching { pd.dismiss() }
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                when (outcome) {
                    is UpdateChecker.DownloadOutcome.Ok -> verifyThenInstall(activity, info, dest)
                    is UpdateChecker.DownloadOutcome.Failed -> showFailure(activity, info, outcome.reason)
                }
            }
        }.start()
    }

    /** 받은 APK 가 온전하고 서명이 같은지 확인한 뒤에만 설치 화면을 연다 */
    private fun verifyThenInstall(activity: Activity, info: UpdateInfo, apk: File) {
        val check = ApkVerifier.verify(activity, apk, info.versionCode)
        if (!check.ok) {
            runCatching { apk.delete() }
            showFailure(activity, info, "받은 파일이 올바르지 않아 설치하지 않았습니다.\n${check.reason}")
            return
        }
        install(activity, apk)
    }

    private fun showFailure(activity: Activity, info: UpdateInfo, reason: String) {
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("업데이트를 설치하지 못했습니다")
            .setMessage("$reason\n\n지금 앱과 저장된 매뉴얼·사진은 그대로입니다.")
            .setPositiveButton("다시 시도") { _, _ -> downloadAndInstall(activity, info) }
            .setNegativeButton("닫기", null)
            .show()
    }

    fun install(activity: Activity, apk: File) {
        // 출처를 알 수 없는 앱 설치 권한이 없으면 설정으로 안내한다
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val pm = activity.packageManager
            if (!pm.canRequestPackageInstalls()) {
                AlertDialog.Builder(activity, android.R.style.Theme_Material_Light_Dialog_Alert)
                    .setTitle("설치 권한이 필요합니다")
                    .setMessage(
                        "업데이트를 설치하려면 설정에서 이 앱의 「출처를 알 수 없는 앱 설치」를 허용해 주세요.\n" +
                            "허용한 뒤 다시 업데이트를 눌러 주세요."
                    )
                    .setPositiveButton("설정 열기") { _, _ ->
                        runCatching {
                            activity.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:${activity.packageName}")
                                )
                            )
                        }.onFailure {
                            Toast.makeText(activity, "설정 화면을 열 수 없습니다", Toast.LENGTH_LONG).show()
                        }
                    }
                    .setNegativeButton("닫기", null)
                    .show()
                return
            }
        }
        try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(intent)
            Toast.makeText(activity, "설치 화면에서 「설치」를 눌러 주세요", Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            Toast.makeText(activity, "설치 화면을 열 수 없습니다: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }
}
