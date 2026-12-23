package com.ju78young.tdworklog

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.ju78young.tdworklog.backup.BackupManager
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.pdf.PdfExportFlow
import com.ju78young.tdworklog.pdf.PdfPhotoGrid
import com.ju78young.tdworklog.settings.AppPrefs
import com.ju78young.tdworklog.ui.Ui
import com.ju78young.tdworklog.ui.dp
import com.ju78young.tdworklog.ui.dpf
import com.ju78young.tdworklog.update.UpdateChecker
import com.ju78young.tdworklog.update.UpdateInfo
import com.ju78young.tdworklog.update.UpdateInstaller
import com.ju78young.tdworklog.util.ImageStore
import java.io.File

class SettingsActivity : ComponentActivity() {

    private lateinit var db: LogDb
    private lateinit var info: TextView
    private lateinit var updateState: TextView

    private val createDoc = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) exportTo(uri)
    }

    private val openDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) confirmImport(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = LogDb.get(this)
        setContentView(buildUi())
        refreshInfo()
    }

    // ------------------------------------------------------------------ 화면

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(column, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(2))
        }
        bar.addView(
            Ui.outlineBtn(this, "‹  업무메뉴얼", Ui.TEXT, sizeSp = 15f, minHeightDp = 46, padH = 14) {
                finish()
            },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP)
        )
        bar.addView(
            Ui.text(this, "설정 · 백업 · PDF 출력", 20f, Ui.TEXT, true),
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = dp(10) }
        )
        column.addView(bar)

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(36))
        }
        scroll.addView(body, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        column.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        // 현황
        val infoCard = Ui.card(this)
        infoCard.setPadding(dp(16), dp(14), dp(16), dp(14))
        infoCard.addView(Ui.label(this, "저장 현황"))
        info = Ui.text(this, "", 15f, Ui.TEXT).apply { setLineSpacing(dp(4).toFloat(), 1f) }
        infoCard.addView(info, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(4) })
        body.addView(infoCard, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        // PDF 출력 — 메인에서 옮겨 온 전체 출력
        body.addView(Ui.label(this, "PDF 출력"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(20) })
        body.addView(
            Ui.primaryBtn(this, "전체 매뉴얼 PDF 출력", sizeSp = 17f, minHeightDp = 56) {
                PdfExportFlow.book(this)
            },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP)
        )
        body.addView(
            Ui.text(
                this,
                "표지·목차를 앞에 두고 매뉴얼을 차례로 묶어 한 권 PDF 로 만듭니다. 표와 사진(아래 설명)도 함께 들어갑니다.",
                13f, Ui.SUB
            ).apply { setLineSpacing(dp(3).toFloat(), 1f) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) }
        )
        body.addView(
            Ui.text(this, "매뉴얼 한 건만 필요하면 그 매뉴얼을 열고 위쪽 「PDF 출력」을 누르면 됩니다.", 13f, Ui.SUB),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) }
        )

        // PDF 사진 배치 — 한 페이지에 몇 장
        val perPageCard = Ui.card(this)
        perPageCard.setPadding(dp(14), dp(12), dp(14), dp(12))
        perPageCard.addView(Ui.text(this, "한 페이지에 사진", 15f, Ui.TEXT, true))
        perPageCard.addView(
            Ui.text(
                this,
                "PDF 로 저장할 때 사진을 한 쪽에 몇 장씩 놓을지 정합니다. 2장은 좌우로 나란히 놓아 페이지 폭을 꽉 채우고, 비율을 지키며 자르지 않습니다. 마지막에 고른 값을 기억합니다.",
                12f, Ui.SUB
            ).apply { setLineSpacing(dp(2).toFloat(), 1f) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(4) }
        )
        // 2장씩 두 줄로 놓아 「2장 (2×1)」 같은 이름이 잘리지 않게 한다
        val perPageBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val perPageChips = HashMap<Int, TextView>()
        fun paintPerPage() {
            val now = AppPrefs.pdfPhotosPerPage(this)
            for ((n, chip) in perPageChips) {
                val on = n == now
                chip.background = if (on) Ui.round(Ui.ACCENT, dpf(10)) else Ui.round(Ui.CARD, dpf(10), Ui.LINE, dp(1))
                chip.setTextColor(if (on) android.graphics.Color.WHITE else Ui.SUB)
            }
        }
        PdfPhotoGrid.COUNTS.chunked(2).forEachIndexed { rowIndex, pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { i, n ->
                val label = when (n) {
                    1 -> "1장"
                    2 -> "2장 (2×1)"
                    4 -> "4장 (2×2)"
                    else -> "6장 (2×3)"
                }
                val chip = Ui.text(this, label, 14f, Ui.SUB, true).apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(Ui.TOUCH_DP)
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                    contentDescription = "한 페이지에 $label"
                    setOnClickListener {
                        AppPrefs.setPdfPhotosPerPage(this@SettingsActivity, n)
                        paintPerPage()
                        toast("한 페이지에 $label 으로 정했습니다")
                    }
                }
                perPageChips[n] = chip
                row.addView(chip, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply {
                    leftMargin = if (i == 0) 0 else dp(8)
                })
            }
            if (pair.size == 1) {
                row.addView(View(this), LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(8) })
            }
            perPageBox.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply {
                topMargin = if (rowIndex == 0) 0 else dp(8)
            })
        }
        perPageCard.addView(perPageBox, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12) })
        paintPerPage()
        body.addView(perPageCard, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })

        // 기기 안 zip 백업
        body.addView(Ui.label(this, "기기 안 zip 백업"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(20) })
        body.addView(actionCard(
            "백업 내보내기 (ZIP)",
            "매뉴얼 전체·명함(사진 포함)·사진·표·첨부 파일을 zip 한 파일로 저장합니다. 이전 판의 백업도 그대로 읽습니다."
        ) { createDoc.launch(BackupManager.suggestedFileName()) }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        body.addView(actionCard(
            "백업 가져오기 (ZIP)",
            "내보낸 zip 을 불러옵니다. 지금 매뉴얼에 더해지고, 같은 기본 자료(쪽 번호)와 이미 같은 내용의 매뉴얼은 건너뜁니다. 복원 중 오류가 나면 이전 상태로 모두 되돌립니다."
        ) { openDoc.launch(arrayOf("*/*")) }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })

        // 업데이트
        body.addView(Ui.label(this, "업데이트"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(20) })
        val upCard = Ui.card(this)
        upCard.setPadding(dp(16), dp(14), dp(16), dp(14))
        upCard.addView(
            Ui.text(this, "현재 버전 v${BuildConfig.VERSION_NAME}", 16f, Ui.TEXT, true)
        )
        upCard.addView(
            Ui.text(
                this,
                "GitHub 저장소의 최신 릴리즈에서 새 버전을 확인합니다. 앱을 열 때도 자동으로 확인합니다.",
                12f, Ui.SUB
            ).apply { setLineSpacing(dp(3).toFloat(), 1f) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(4) }
        )
        upCard.addView(rowButton("업데이트 확인") { checkUpdate() },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })

        updateState = Ui.text(this, "", 13f, Ui.SUB)
        upCard.addView(updateState, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) })
        body.addView(upCard, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        // 안내
        body.addView(Ui.label(this, "안내"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(20) })
        body.addView(
            Ui.text(
                this,
                "· 매뉴얼과 사진·첨부 파일은 이 기기 안에만 저장됩니다. 백업은 zip 파일로만 합니다.\n" +
                    "· PDF·zip 백업에는 매뉴얼 내용과 사진·첨부 파일이 그대로 들어 있습니다. 공개 링크로 두지 마세요.\n" +
                    "· 앱을 지우면 앱 안의 자료도 함께 지워집니다. 지우기 전에 꼭 백업하세요.",
                13f, Ui.SUB
            ).apply { setLineSpacing(dp(4).toFloat(), 1f) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(2) }
        )

        body.addView(Ui.text(this, "업무메뉴얼 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", 13f, Ui.SUB),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(22) })

        return root
    }

    private fun actionCard(title: String, desc: String, onClick: () -> Unit): View {
        val card = Ui.card(this).apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            setOnClickListener { onClick() }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(Ui.text(this, title, 16f, Ui.TEXT, true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(
            Ui.tintBtn(this, "열기", Ui.ACCENT, sizeSp = 14f, minHeightDp = 44, padH = 14),
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP)
        )
        card.addView(head, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        card.addView(Ui.text(this, desc, 13f, Ui.SUB).apply { setLineSpacing(dp(3).toFloat(), 1f) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(5) })
        return card
    }

    private fun rowButton(label: String, onClick: () -> Unit): TextView =
        Ui.button(this, label, Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
            setOnClickListener { onClick() }
        }

    // ------------------------------------------------------------------ 업데이트

    private fun checkUpdate() {
        updateState.text = "확인하는 중…"
        Thread {
            val found = UpdateChecker.fetch(UpdateChecker.GITHUB_URL)
            AppPrefs.setLastCheck(this, System.currentTimeMillis())
            runOnUiThread {
                if (found == null) {
                    updateState.text = "업데이트 정보를 읽지 못했습니다 (인터넷 연결을 확인해 주세요)"
                    toast("업데이트 정보를 읽지 못했습니다")
                    return@runOnUiThread
                }
                if (!UpdateChecker.isNewer(BuildConfig.VERSION_CODE, found.versionCode)) {
                    updateState.text = "최신 버전입니다 · v${BuildConfig.VERSION_NAME}"
                    toast("최신 버전입니다")
                    return@runOnUiThread
                }
                updateState.text = "새 버전 v${found.versionName} 이 있습니다"
                showUpdateDialog(found)
            }
        }.start()
    }

    private fun showUpdateDialog(found: UpdateInfo) {
        val notes = found.notes.ifBlank { "새 버전이 있습니다." }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("새 버전 v${found.versionName}")
            .setMessage("$notes\n\n지금 내려받아 설치할까요?")
            .setPositiveButton("지금 업데이트") { _, _ -> UpdateInstaller.downloadAndInstall(this, found) }
            .setNegativeButton("나중에", null)
            .show()
    }

    // ------------------------------------------------------------------ 로컬 zip

    private fun refreshInfo() {
        val (mine, builtin, photos) = db.counts()
        val dir = ImageStore.photosDir(this)
        val bytes = dir.listFiles()?.sumOf { it.length() } ?: 0L
        val mb = bytes / 1024.0 / 1024.0
        info.text = "내 매뉴얼 ${mine}건" + (if (builtin > 0) " · 기본 자료 ${builtin}쪽" else "") +
            " · 명함 ${db.contacts().size}장 · 사진 ${photos}장\n" +
            "사진 용량 ${String.format("%.1f", mb)}MB · 앱 버전 ${BuildConfig.VERSION_NAME}"
    }

    private fun exportTo(uri: Uri) {
        toast("백업 만드는 중…")
        Thread {
            val count = runCatching {
                contentResolver.openOutputStream(uri)?.use { out -> BackupManager.exportZip(this, db, out) }
            }.getOrNull()
            runOnUiThread {
                if (count != null) toast("매뉴얼 ${count}건을 백업했습니다")
                else toast("백업하지 못했습니다 (저장 위치 확인)")
            }
        }.start()
    }

    private fun confirmImport(uri: Uri) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("백업 가져오기")
            .setMessage(
                "지금 매뉴얼에 더해집니다.\n" +
                    "· 같은 기본 자료(쪽 번호)와 이미 같은 내용의 매뉴얼은 건너뜁니다.\n" +
                    "· zip 안의 사진·첨부 파일이 없거나 손상되었으면 아무것도 바꾸지 않고 이유를 보여 줍니다.\n" +
                    "· 복원 중 오류가 나면 이전 상태로 모두 되돌립니다."
            )
            .setPositiveButton("가져오기") { _, _ -> importFrom(uri) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun importFrom(uri: Uri) {
        toast("가져오는 중…")
        Thread {
            val outcome = runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    BackupManager.importZip(this, db, input)
                } ?: throw BackupManager.ImportException("백업 파일을 열 수 없습니다 (파일이 없거나 읽을 수 없음)")
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshInfo()
                val result = outcome.getOrNull()
                if (result == null) {
                    val error = outcome.exceptionOrNull()
                    val reason = (error as? BackupManager.ImportException)?.message
                        ?: "가져오지 못했습니다: ${error?.message ?: error?.javaClass?.simpleName ?: "알 수 없는 오류"}"
                    AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
                        .setTitle("복원하지 못했습니다")
                        .setMessage("$reason\n\n지금 매뉴얼과 사진·첨부 파일은 그대로입니다.")
                        .setPositiveButton("닫기", null)
                        .show()
                } else {
                    showImportResult(result)
                }
            }
        }.start()
    }

    /** 복원 성공·건너뜀·확인이 필요한 항목을 구체적으로 보여 준다 */
    private fun showImportResult(r: BackupManager.ImportResult) {
        val lines = ArrayList<String>()
        lines += "추가된 매뉴얼 ${r.added}건"
        if (r.skipped > 0) {
            val parts = ArrayList<String>()
            if (r.skippedBuiltin > 0) parts += "이미 있는 기본 자료 ${r.skippedBuiltin}건"
            if (r.skippedDuplicate > 0) parts += "이미 있는 매뉴얼 ${r.skippedDuplicate}건"
            val rest = r.skipped - r.skippedBuiltin - r.skippedDuplicate
            if (rest > 0) parts += "건너뜀 ${rest}건"
            lines += "건너뜀 ${r.skipped}건" + (if (parts.isNotEmpty()) " (${parts.joinToString(" · ")})" else "")
        }
        if (r.photos > 0) lines += "사진 ${r.photos}장"
        if (r.files > 0) lines += "첨부 파일 ${r.files}개"
        if (r.contactsAdded > 0 || r.contactsReused > 0) {
            lines += "명함 새로 ${r.contactsAdded}건" +
                (if (r.contactsReused > 0) " · 이미 있어 재사용 ${r.contactsReused}건" else "")
        }
        val msg = buildString {
            append(lines.joinToString("\n"))
            if (r.warnings.isNotEmpty()) {
                append("\n\n확인이 필요한 항목 ${r.warnings.size}건\n")
                r.warnings.take(8).forEach { append("· $it\n") }
                if (r.warnings.size > 8) append("… 외 ${r.warnings.size - 8}건")
            }
            if (r.failed.isNotEmpty()) {
                append("\n\n건너뛴 항목 ${r.failed.size}건\n")
                r.failed.take(8).forEach { append("· $it\n") }
                if (r.failed.size > 8) append("… 외 ${r.failed.size - 8}건")
            }
        }.trim()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("백업 복원 결과")
            .setMessage(msg)
            .setPositiveButton("닫기", null)
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
