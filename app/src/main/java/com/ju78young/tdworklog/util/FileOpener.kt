package com.ju78young.tdworklog.util

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/**
 * 앱 안의 파일(PDF·첨부)을 다른 앱에 넘겨 열거나 공유한다.
 *
 * 안드로이드 11(API 30)부터는 앱이 다른 앱을 "볼 수 있는지"를 매니페스트의 `<queries>` 로
 * 밝혀야 한다. 여기서는 FileProvider content:// URI + 읽기 허용 플래그 + 선택창(createChooser)을
 * 함께 써서, PDF 뷰어(삼성 노트·드라이브 PDF·아크로벳)나 카카오톡·메일·드라이브로 넘긴다.
 * 형식을 알아보는 앱이 없으면 전체 형식으로 한 번 더 시도한다.
 */
object FileOpener {

    fun uriFor(activity: Activity, file: File): Uri =
        FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)

    /** 바로 열기 — 뷰어 선택창을 띄운다. 열 수 있는 앱이 없으면 false */
    fun open(activity: Activity, file: File, mime: String, title: String = "열기"): Boolean {
        if (!file.exists() || file.length() <= 0L) {
            Toast.makeText(activity, "파일이 없습니다", Toast.LENGTH_SHORT).show()
            return false
        }
        val uri = runCatching { uriFor(activity, file) }.getOrNull()
        if (uri == null) {
            Toast.makeText(activity, "파일을 열 준비를 하지 못했습니다", Toast.LENGTH_SHORT).show()
            return false
        }
        val types = listOfNotNull(mime.ifBlank { "*/*" }, "*/*").distinct()
        for (type in types) {
            try {
                val view = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                view.clipData = ClipData.newRawUri("", uri)
                activity.startActivity(Intent.createChooser(view, title))
                return true
            } catch (t: ActivityNotFoundException) {
                // 이 형식을 아는 앱이 없다 — 다음 형식(전체)으로
            } catch (t: Throwable) {
                break
            }
        }
        Toast.makeText(activity, "이 파일을 열 수 있는 앱이 없습니다. 「공유」로 보내 보세요.", Toast.LENGTH_LONG).show()
        return false
    }

    /** 공유 — 카카오톡·메일·드라이브 등 보낼 앱 선택창 */
    fun share(activity: Activity, file: File, mime: String, title: String = "공유"): Boolean {
        if (!file.exists() || file.length() <= 0L) {
            Toast.makeText(activity, "파일이 없습니다", Toast.LENGTH_SHORT).show()
            return false
        }
        val uri = runCatching { uriFor(activity, file) }.getOrNull()
        if (uri == null) {
            Toast.makeText(activity, "파일을 보낼 준비를 하지 못했습니다", Toast.LENGTH_SHORT).show()
            return false
        }
        return try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mime.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri("", uri)
            }
            activity.startActivity(Intent.createChooser(send, title))
            true
        } catch (t: Throwable) {
            Toast.makeText(activity, "공유 창을 열 수 없습니다", Toast.LENGTH_SHORT).show()
            false
        }
    }

    /** 함께 보낼 파일 한 건 */
    data class ShareFile(val file: File, val mime: String)

    /**
     * 여러 파일(PDF + 첨부)을 한 번에 보내는 인텐트.
     * ACTION_SEND_MULTIPLE 에 EXTRA_STREAM(ArrayList<Uri>) · 읽기 허용 · ClipData 를 모두 넣는다.
     * (ClipData 까지 넣어야 카카오톡·메일 등이 안드로이드 11+ 에서도 파일을 읽을 수 있다)
     */
    fun multipleSendIntent(activity: Activity, items: List<ShareFile>): Intent? {
        val sending = items.filter { it.file.exists() && it.file.length() > 0L }
        if (sending.isEmpty()) return null
        val uris = ArrayList<Uri>()
        var clip: ClipData? = null
        for (item in sending) {
            val uri = runCatching { uriFor(activity, item.file) }.getOrNull() ?: continue
            uris += uri
            if (clip == null) clip = ClipData.newRawUri("", uri) else clip.addItem(ClipData.Item(uri))
        }
        if (uris.isEmpty()) return null
        val types = sending.map { it.mime.ifBlank { "*/*" } }.distinct()
        return Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = if (types.size == 1) types.first() else "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (clip != null) clipData = clip
        }
    }

    /** 여러 파일을 한 번에 공유 — PDF + 첨부파일 함께 보내기 */
    fun shareMultiple(activity: Activity, items: List<ShareFile>, title: String = "공유"): Boolean {
        val send = multipleSendIntent(activity, items)
        if (send == null) {
            Toast.makeText(activity, "보낼 파일이 없습니다", Toast.LENGTH_SHORT).show()
            return false
        }
        return try {
            activity.startActivity(Intent.createChooser(send, title))
            true
        } catch (t: Throwable) {
            Toast.makeText(activity, "공유 창을 열 수 없습니다", Toast.LENGTH_SHORT).show()
            false
        }
    }
}
