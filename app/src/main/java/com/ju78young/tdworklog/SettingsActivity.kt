package com.ju78young.tdworklog

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.ju78young.tdworklog.backup.BackupManager
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.google.DriveBackup
import com.ju78young.tdworklog.google.DriveFile
import com.ju78young.tdworklog.google.GoogleAuth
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

    companion object {
        // drive.file: 이 앱이 만든 백업 파일만 올리기·지우기·읽기
        const val DRIVE_SCOPE = "openid email https://www.googleapis.com/auth/drive.file"
    }

    private lateinit var db: LogDb
    private lateinit var info: TextView
    private lateinit var googleStatus: TextView
    private lateinit var driveBusy: TextView
    private lateinit var updateState: TextView
    private lateinit var googleButtons: LinearLayout
    private lateinit var clientIdEt: EditText
    private lateinit var clientSecretEt: EditText

    private val auth by lazy { GoogleAuth(this) }
    private var clientId = ""

    private val createDoc = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) exportTo(uri)
    }

    private val openDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) confirmImport(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = LogDb.get(this)
        clientId = AppPrefs.clientId(this)
        setContentView(buildUi())
        refreshInfo()
        refreshGoogle()
    }

    override fun onResume() {
        super.onResume()
        GoogleAuth.onAppForeground()
        refreshGoogle()
    }

    override fun onPause() {
        GoogleAuth.onAppBackground()
        super.onPause()
    }

    // ------------------------------------------------------------------ 화면

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(column, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(16), dp(4))
        }
        bar.addView(Ui.textButton(this, "뒤로", Ui.SUB).apply {
            contentDescription = "뒤로 가기"
            setOnClickListener { finish() }
        })
        bar.addView(Ui.text(this, "설정 · 백업 · PDF · 업데이트", 16f, Ui.TEXT, true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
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

        // PDF 내보내기
        body.addView(Ui.label(this, "PDF 내보내기"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(20) })
        body.addView(actionCard(
            "전체 일지 PDF 내보내기",
            "표지·목차를 앞에 두고 일지를 차례로 묶어 한 권 PDF 로 만듭니다. 표와 사진(아래 설명)도 함께 들어갑니다."
        ) { PdfExportFlow.book(this) }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        body.addView(
            Ui.text(this, "일지 한 건만 필요하면 그 일지를 열고 위쪽 「PDF」를 누르면 됩니다.", 13f, Ui.SUB),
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
        val perPageRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val perPageChips = HashMap<Int, TextView>()
        fun paintPerPage() {
            val now = AppPrefs.pdfPhotosPerPage(this)
            for ((n, chip) in perPageChips) {
                val on = n == now
                chip.background = if (on) Ui.round(Ui.ACCENT, dpf(8)) else Ui.round(Ui.CARD, dpf(8), Ui.LINE, dp(1))
                chip.setTextColor(if (on) android.graphics.Color.WHITE else Ui.SUB)
            }
        }
        for (n in PdfPhotoGrid.COUNTS) {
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
            perPageRow.addView(chip, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = if (n == PdfPhotoGrid.COUNTS.last()) 0 else dp(8) })
        }
        perPageCard.addView(perPageRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })
        paintPerPage()
        body.addView(perPageCard, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })

        // 구글 드라이브
        body.addView(Ui.label(this, "구글 드라이브 백업"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(20) })
        val driveCard = Ui.card(this)
        driveCard.setPadding(dp(16), dp(14), dp(16), dp(14))
        googleStatus = Ui.text(this, "", 14f, Ui.TEXT).apply { setLineSpacing(dp(3).toFloat(), 1f) }
        driveCard.addView(googleStatus, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        driveBusy = Ui.text(this, "", 13f, Ui.SUB)
        driveCard.addView(driveBusy, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(3) })

        googleButtons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        driveCard.addView(googleButtons, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })

        driveCard.addView(
            Ui.text(this, "OAuth 클라이언트 ID", 12f, Ui.SUB, true),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12) }
        )
        clientIdEt = EditText(this).apply {
            setText(clientId)
            hint = "OAuth 클라이언트 ID 붙여넣기"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Ui.SUB)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            background = Ui.round(0xFFF7F8FA.toInt(), dpf(12), Ui.LINE, dp(1))
            minHeight = dp(56)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setSingleLine(true)
        }
        driveCard.addView(clientIdEt, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(4) })
        driveCard.addView(miniButton("이 ID로 저장") {
            AppPrefs.setClientId(this, clientIdEt.text.toString())
            clientId = AppPrefs.clientId(this)
            refreshGoogle()
            toast("저장했습니다. 계정을 다시 연결해 주세요")
        }, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = dp(6) })

        driveCard.addView(
            Ui.text(this, "OAuth client secret (있을 때만 · 화면에 저장 값은 보이지 않음)", 12f, Ui.SUB, true),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12) }
        )
        clientSecretEt = EditText(this).apply {
            setText("")
            hint = "필요할 때만 입력"
            setHintTextColor(Ui.HINT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Ui.SUB)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = Ui.round(0xFFF7F8FA.toInt(), dpf(12), Ui.LINE, dp(1))
            minHeight = dp(56)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setSingleLine(true)
        }
        driveCard.addView(clientSecretEt, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(4) })
        driveCard.addView(miniButton("이 secret 으로 저장") {
            val v = clientSecretEt.text.toString().trim()
            AppPrefs.setClientSecret(this, v)
            clientSecretEt.setText("")
            toast(if (v.isEmpty()) "저장된 secret 을 지웠습니다" else "저장했습니다. 계정을 다시 연결해 주세요")
        }, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = dp(6) })
        driveCard.addView(
            Ui.text(
                this,
                "구글 드라이브 백업은 본인이 만든 OAuth 클라이언트가 있어야 합니다. " +
                    "Google Cloud Console → API 및 서비스 → 사용자 인증 정보 → OAuth 클라이언트 ID 만들기(데스크톱 앱) 에서 " +
                    "ID 와 secret 을 만들어 위에 넣으면, 이 기기에서만 쓰입니다. 넣지 않아도 일지·사진·PDF 기능은 모두 그대로 됩니다.",
                11f, Ui.SUB
            ).apply { setLineSpacing(dp(3).toFloat(), 1f) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) }
        )

        body.addView(driveCard, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        // 기기 안 zip 백업
        body.addView(Ui.label(this, "기기 안 zip 백업"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(20) })
        body.addView(actionCard(
            "백업 내보내기 (ZIP)",
            "일지 전체·담당자 명함·사진·표·첨부 파일을 zip 한 파일로 저장합니다. 이전 판의 백업도 그대로 읽습니다."
        ) { createDoc.launch(BackupManager.suggestedFileName()) }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        body.addView(actionCard(
            "백업 가져오기 (ZIP)",
            "내보낸 zip 을 불러옵니다. 지금 일지에 더해지고, 같은 기본 자료(쪽 번호)는 건너뜁니다."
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
                "· 일지와 사진·첨부 파일은 이 기기 안에 먼저 저장되고, 구글 드라이브 백업은 내가 누를 때만 올라갑니다.\n" +
                    "· PDF·zip 백업에는 일지 내용과 사진·첨부 파일이 그대로 들어 있습니다. 공개 링크로 두지 마세요.\n" +
                    "· 앱을 지우면 앱 안의 자료도 함께 지워집니다. 지우기 전에 꼭 백업하세요.",
                13f, Ui.SUB
            ).apply { setLineSpacing(dp(4).toFloat(), 1f) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(2) }
        )

        body.addView(Ui.text(this, "TD 업무일지 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", 13f, Ui.SUB),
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
        head.addView(Ui.text(this, "열기", 14f, Ui.ACCENT, true))
        card.addView(head, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        card.addView(Ui.text(this, desc, 13f, Ui.SUB).apply { setLineSpacing(dp(3).toFloat(), 1f) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(5) })
        return card
    }

    private fun miniButton(label: String, onClick: () -> Unit): TextView =
        Ui.text(this, label, 14f, Ui.SUB, true).apply {
            background = Ui.round(0xFFF2F4F7.toInt(), dpf(12), Ui.LINE, dp(1))
            gravity = Gravity.CENTER
            minHeight = dp(Ui.TOUCH_DP)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            contentDescription = label
            setOnClickListener { onClick() }
        }

    private fun rowButton(label: String, onClick: () -> Unit): TextView =
        Ui.button(this, label, Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
            setOnClickListener { onClick() }
        }

    // ------------------------------------------------------------------ 구글 드라이브

    private fun refreshGoogle() {
        if (!::googleStatus.isInitialized) return
        val hasClient = clientId.isNotEmpty()
        val connected = hasClient && auth.isConnected(clientId)
        val email = auth.account()
        googleStatus.text = when {
            !hasClient ->
                "아직 OAuth 클라이언트 ID 가 없습니다.\n" +
                    "구글 드라이브 백업을 쓰려면 아래에 본인 클라이언트 ID 를 넣어 주세요. " +
                    "넣지 않아도 앱의 다른 기능은 모두 됩니다."
            connected ->
                (if (email.isNotEmpty()) "연결됨 · $email" else "구글 계정에 연결되어 있습니다") +
                    "\n백업은 내 드라이브의 「${DriveBackup.FOLDER_NAME}」 폴더에 올립니다."
            else ->
                "아직 연결하지 않았습니다.\n" +
                    "연결하면 내 드라이브의 「${DriveBackup.FOLDER_NAME}」 폴더에 백업합니다."
        }

        googleButtons.removeAllViews()
        if (!hasClient) return
        if (!connected) {
            googleButtons.addView(rowButton("구글 계정 연결") { connectGoogle() },
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
            return
        }
        googleButtons.addView(rowButton("드라이브에 지금 백업") { driveBackup() },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        googleButtons.addView(rowButton("드라이브에서 복원") { driveRestore() },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })
        if (auth.needsConsent(clientId, DRIVE_SCOPE)) {
            googleButtons.addView(rowButton("권한 다시 승인") { connectGoogle() },
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })
        }
        googleButtons.addView(miniButton("연결 해제") {
            auth.disconnect(clientId)
            refreshGoogle()
            toast("구글 연결을 해제했습니다")
        }, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = dp(10) })
    }

    private fun connectGoogle() {
        if (clientId.isEmpty()) {
            toast("먼저 OAuth 클라이언트 ID 를 넣어 주세요")
            return
        }
        driveBusy.text = "구글 승인 화면을 여는 중…"
        // 데스크톱 앱 클라이언트는 client_secret 도 함께 보내야 토큰이 발급된다
        auth.connect(clientId, AppPrefs.clientSecret(this), DRIVE_SCOPE, "") { ok, msg ->
            runOnUiThread {
                driveBusy.text = ""
                refreshGoogle()
                toast(if (ok) "구글 계정이 연결되었습니다" else msg)
            }
        }
    }

    private fun driveBackup() {
        // 토큰이 만료됐으면 갱신 통신이 일어나므로 화면 스레드 밖에서 받는다
        driveBusy.text = "구글 연결을 확인하는 중…"
        Thread {
            val token = auth.accessToken(clientId)
            runOnUiThread {
                if (token == null) {
                    driveBusy.text = ""
                    toast("먼저 구글 계정을 연결해 주세요")
                    return@runOnUiThread
                }
                uploadBackup(token)
            }
        }.start()
    }

    private fun uploadBackup(token: String) {
        driveBusy.text = "드라이브에 올리는 중… (사진이 많으면 시간이 걸립니다)"
        Thread {
            val result = runCatching { DriveBackup.upload(this, db, token) }
            runOnUiThread {
                driveBusy.text = ""
                result.onSuccess { r ->
                    toast("드라이브에 백업했습니다 · ${r.fileName}" + if (r.pruned > 0) " (오래된 ${r.pruned}개 정리)" else "")
                }.onFailure { e ->
                    toast("백업 실패: " + (e.message ?: "알 수 없는 오류").take(90))
                }
            }
        }.start()
    }

    private fun driveRestore() {
        driveBusy.text = "구글 연결을 확인하는 중…"
        Thread {
            val token = auth.accessToken(clientId)
            runOnUiThread {
                if (token == null) {
                    driveBusy.text = ""
                    toast("먼저 구글 계정을 연결해 주세요")
                    return@runOnUiThread
                }
                listBackups(token)
            }
        }.start()
    }

    private fun listBackups(token: String) {
        driveBusy.text = "드라이브 목록을 보는 중…"
        Thread {
            val result = runCatching { DriveBackup.list(token) }
            runOnUiThread {
                driveBusy.text = ""
                result.onSuccess { list ->
                    if (list.isEmpty()) toast("드라이브에 백업이 없습니다")
                    else pickBackup(list)
                }.onFailure { e ->
                    toast("목록을 읽지 못했습니다: " + (e.message ?: "").take(90))
                }
            }
        }.start()
    }

    private fun pickBackup(list: List<DriveFile>) {
        val labels = list.map { "${it.name}\n${prettyTime(it.createdTime)} · ${mb(it.size)}" }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("복원할 백업")
            .setItems(labels) { _, i -> confirmRestore(list[i]) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun confirmRestore(file: DriveFile) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("백업에서 복원")
            .setMessage("${file.name}\n\n지금 일지에 더해집니다. 이미 있는 기본 자료는 건너뜁니다.")
            .setPositiveButton("복원") { _, _ -> doRestore(file) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun doRestore(file: DriveFile) {
        val token = auth.accessToken(clientId) ?: return
        driveBusy.text = "내려받아 복원하는 중…"
        Thread {
            val result = runCatching { DriveBackup.restore(this, db, token, file.id) }
            runOnUiThread {
                driveBusy.text = ""
                refreshInfo()
                result.onSuccess { r ->
                    toast("일지 ${r.added}건 · 사진 ${r.photos}장 추가" + if (r.skipped > 0) " (건너뜀 ${r.skipped})" else "")
                }.onFailure { e ->
                    toast("복원 실패: " + (e.message ?: "").take(90))
                }
            }
        }.start()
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
        info.text = "내 일지 ${mine}건" + (if (builtin > 0) " · 기본 자료 ${builtin}쪽" else "") +
            " · 담당자 ${db.contacts().size}명 · 사진 ${photos}장\n" +
            "사진 용량 ${String.format("%.1f", mb)}MB · 앱 버전 ${BuildConfig.VERSION_NAME}"
    }

    private fun exportTo(uri: Uri) {
        toast("백업 만드는 중…")
        Thread {
            val count = runCatching {
                contentResolver.openOutputStream(uri)?.use { out -> BackupManager.exportZip(this, db, out) }
            }.getOrNull()
            runOnUiThread {
                if (count != null) toast("일지 ${count}건을 백업했습니다")
                else toast("백업하지 못했습니다 (저장 위치 확인)")
            }
        }.start()
    }

    private fun confirmImport(uri: Uri) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("백업 가져오기")
            .setMessage("지금 일지에 더해집니다. 같은 기본 자료는 중복되지 않습니다.")
            .setPositiveButton("가져오기") { _, _ -> importFrom(uri) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun importFrom(uri: Uri) {
        toast("가져오는 중…")
        Thread {
            val result = runCatching {
                contentResolver.openInputStream(uri)?.use { input -> BackupManager.importZip(this, db, input) }
            }.getOrNull()
            runOnUiThread {
                refreshInfo()
                if (result == null) {
                    toast("가져오지 못했습니다 (zip 파일인지 확인)")
                } else {
                    toast("일지 ${result.added}건 · 사진 ${result.photos}장 추가" +
                        if (result.skipped > 0) " (건너뜀 ${result.skipped}건)" else "")
                }
            }
        }.start()
    }

    private fun prettyTime(iso: String): String {
        if (iso.length < 16) return iso
        return iso.substring(0, 16).replace("T", " ")
    }

    private fun mb(bytes: Long): String =
        if (bytes <= 0) "" else String.format("%.1fMB", bytes / 1024.0 / 1024.0)

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
