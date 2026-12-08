package com.ju78young.tdworklog.update

import android.app.Activity
import android.app.ProgressDialog
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/** APK 내려받기(진행률 표시) → 안드로이드 패키지 설치 화면 */
object UpdateInstaller {

    /** 업데이트 주소(URL)에서 받는 경우 */
    fun downloadAndInstall(activity: Activity, info: UpdateInfo) {
        downloadAndInstall(activity, info) { dest, onProgress ->
            UpdateChecker.download(info.apkUrl, dest, onProgress)
        }
    }

    private fun downloadAndInstall(
        activity: Activity,
        info: UpdateInfo,
        fetch: (File, (Int, Long) -> Unit) -> Boolean
    ) {
        val pd = ProgressDialog(activity).apply {
            setMessage("새 버전을 내려받는 중…")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = 100
            isIndeterminate = false
            setCancelable(false)
            show()
        }
        Thread {
            val dest = File(activity.cacheDir, "updates/update_${info.versionCode}.apk")
            dest.parentFile?.mkdirs()
            if (dest.exists()) dest.delete()
            val ok = try {
                fetch(dest) { percent, bytes ->
                    activity.runOnUiThread {
                        if (percent >= 0) {
                            pd.progress = percent
                            pd.setMessage("새 버전을 내려받는 중… $percent%")
                        } else {
                            pd.setMessage("새 버전을 내려받는 중… ${bytes / 1024 / 1024}MB")
                        }
                    }
                }
            } catch (t: Throwable) {
                false
            }
            activity.runOnUiThread {
                runCatching { pd.dismiss() }
                if (!ok) {
                    Toast.makeText(activity, "내려받지 못했습니다 (연결·권한 확인)", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                install(activity, dest)
            }
        }.start()
    }

    fun install(activity: Activity, apk: File) {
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
