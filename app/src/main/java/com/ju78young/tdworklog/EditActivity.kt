package com.ju78young.tdworklog

import android.app.DatePickerDialog
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogAttachment
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.LogTable
import com.ju78young.tdworklog.data.ManualDraft
import com.ju78young.tdworklog.data.ManualFile
import com.ju78young.tdworklog.data.ManualPhoto
import com.ju78young.tdworklog.ui.Ui
import com.ju78young.tdworklog.ui.dp
import com.ju78young.tdworklog.ui.dpf
import com.ju78young.tdworklog.util.AttachmentStore
import com.ju78young.tdworklog.util.ImageStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 새 매뉴얼 작성 · 기존 매뉴얼 수정.
 * 사진은 「사진 + 하단 설명」 블록으로, 표는 칸을 직접 고치는 표 블록으로,
 * 일반 파일(PDF·HWP·DOCX 등)은 이름·용량을 보여 주는 첨부 블록으로 붙인다.
 */
class EditActivity : ComponentActivity() {

    companion object {
        const val EXTRA_ID = "entry_id"
    }

    private sealed class Block {
        data class Photo(
            val dbId: Long,
            val isAsset: Boolean,
            val path: String,
            var caption: String
        ) : Block()

        data class Table(
            var title: String,
            var hasHeader: Boolean,
            val cells: MutableList<MutableList<String>>
        ) : Block()

        /** 일반 파일 첨부 — dbId 가 0 이면 아직 저장하지 않은 새 파일 */
        data class File(
            val dbId: Long,
            val name: String,
            val mime: String,
            val size: Long,
            val path: String
        ) : Block()
    }

    private lateinit var db: LogDb
    private var entryId = 0L
    private var isBuiltin = false
    private var page = 0
    private var keywords = ""
    private var sortOrder = 0
    private var date = ""

    private lateinit var titleEt: EditText
    private lateinit var symptomEt: EditText
    private lateinit var causeEt: EditText
    private lateinit var actionEt: EditText
    private lateinit var memoEt: EditText
    private lateinit var dateTv: TextView
    private lateinit var contactTv: TextView
    private var contactId: Long = 0L
    private lateinit var blocksBox: LinearLayout
    private lateinit var busy: TextView
    private lateinit var saveBtn: TextView

    /** 저장 중 중복 클릭(두 번 누르기)을 막는다 */
    private var saving = false

    /** 사진·파일을 가져오는 중인 수 — 가져오는 동안에는 저장하지 않게 한다 */
    private var importing = 0

    /** 화면을 처음 열었을 때의 입력 상태 — 나가기 전에 정말 바뀐 것이 있는지 견줄 때 쓴다 */
    private var initialSnapshot: String = ""

    /** 열려 있는 명함 고르기 창 — 카드를 골랐을 때 이 창만 닫는다 */
    private var pickDialog: AlertDialog? = null

    private var category = "트러블슈팅"
    private val chips = HashMap<String, TextView>()
    private val blocks = ArrayList<Block>()
    private val removedPhotoIds = ArrayList<Long>()
    private val removedAttachmentIds = ArrayList<Long>()
    private val newFiles = ArrayList<String>()
    private val newAttachmentPaths = ArrayList<String>()
    private var cameraFile: File? = null

    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraFile
        cameraFile = null
        if (ok && f != null && f.length() > 0) importFiles(listOf(f)) else f?.delete()
    }

    private val pickImages =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
            if (uris.isNotEmpty()) importUris(uris)
        }

    /** 문서 선택기 — PDF·HWP·DOCX·XLSX·TXT·ZIP 등 아무 파일이나
     *  (기기 파일 앱이 형식을 잘못 알려 주는 경우가 있어 전체 형식으로 연다) */
    private val pickAttachment =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) importAttachment(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = LogDb.get(this)
        entryId = intent.getLongExtra(EXTRA_ID, 0L)
        setContentView(buildUi())
        if (entryId > 0L) {
            if (!loadExisting()) return
        } else {
            date = today()
        }
        renderDate()
        renderBlocks()
        initialSnapshot = snapshot()
    }

    /** 화면에 적힌 값과 블록 상태를 한 줄로 — 처음 상태와 다르면 저장하지 않은 변경이 있다 */
    private fun snapshot(): String = buildString {
        append(titleEt.text).append('\u0001')
        append(category).append('\u0001')
        append(date).append('\u0001')
        append(contactId).append('\u0001')
        append(symptomEt.text).append('\u0001')
        append(causeEt.text).append('\u0001')
        append(actionEt.text).append('\u0001')
        append(memoEt.text).append('\u0001')
        blocks.forEach { b ->
            when (b) {
                is Block.Photo -> append("P:").append(b.dbId).append(':').append(b.path).append(':').append(b.caption).append('\u0002')
                is Block.Table -> {
                    append("T:").append(b.title).append(':').append(b.hasHeader)
                    b.cells.forEach { row -> append('['); row.forEach { append(it).append('|') }; append(']') }
                    append('\u0002')
                }
                is Block.File -> append("F:").append(b.dbId).append(':').append(b.path).append('\u0002')
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::contactTv.isInitialized) renderContact()
    }

    // ------------------------------------------------------------------ 화면

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(column, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(6))
        }
        bar.addView(
            Ui.outlineBtn(this, "취소", Ui.SUB, sizeSp = 15f, minHeightDp = 48, padH = 14) {
                askCancel()
            },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP)
        )
        val barTitle = Ui.text(this, "새 매뉴얼", 17f, Ui.TEXT, true)
        bar.addView(barTitle, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { gravity = Gravity.CENTER })
        saveBtn = Ui.primaryBtn(this, "저장", sizeSp = 16f, minHeightDp = 48) { save() }
        bar.addView(
            saveBtn,
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP)
        )
        column.addView(bar)
        if (entryId > 0L) barTitle.text = "매뉴얼 수정"

        val scroll = ScrollView(this)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(48))
        }
        scroll.addView(form, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        column.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        // 제목
        form.addView(Ui.label(this, "제목"))
        titleEt = field("예) W/B-2 리피터 고장 시 대체 조치", false)
        form.addView(titleEt, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        form.addView(Ui.text(this, "무엇이 안 됐는지·고장인지 한 줄로 적습니다.", 13f, Ui.SUB),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(5) })

        // 카테고리
        form.addView(Ui.label(this, "카테고리"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(16) })
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chipScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        chipScroll.addView(chipRow)
        for (name in Categories.list) {
            val chip = Ui.text(this, name, 14f, Ui.SUB, true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(Ui.TOUCH_DP)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                contentDescription = "$name 분류"
                setOnClickListener {
                    category = name
                    paintChips()
                }
            }
            chips[name] = chip
            chipRow.addView(chip, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = dp(8) })
        }
        form.addView(chipScroll, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        paintChips()

        // 날짜
        form.addView(Ui.label(this, "날짜"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(16) })
        dateTv = Ui.text(this, "", 16f, Ui.TEXT).apply {
            background = Ui.round(Ui.CARD, dpf(12), Ui.LINE, dp(1))
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(56)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            contentDescription = "날짜 선택"
            setOnClickListener { pickDate() }
        }
        form.addView(dateTv, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        // 담당자 명함 연결
        form.addView(Ui.label(this, "명함"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(16) })
        contactTv = Ui.text(this, "명함 고르기", 16f, Ui.TEXT).apply {
            background = Ui.round(Ui.CARD, dpf(12), Ui.LINE, dp(1))
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(56)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            contentDescription = "명함 고르기"
            setOnClickListener { pickContact() }
        }
        form.addView(contactTv, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        form.addView(
            Ui.text(this, "명함을 붙이면 상세 화면과 PDF에 이름·연락처가 함께 나옵니다.", 13f, Ui.SUB)
                .apply { setLineSpacing(dp(4).toFloat(), 1f) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) }
        )

        // 내용
        form.addView(Ui.label(this, "증상 · 상황"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(16) })
        symptomEt = field("예) 052 생방송 중 프롬프터 글씨가 안 보임", true)
        form.addView(symptomEt, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        form.addView(Ui.label(this, "원인 · 배경"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(16) })
        causeEt = field("모르면 비워 두세요", true)
        form.addView(causeEt, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        form.addView(Ui.label(this, "조치 · 내용"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(16) })
        actionEt = field("이렇게 했다 (사진 설명과 별개로 글로 적는 조치)", true)
        form.addView(actionEt, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        form.addView(Ui.label(this, "메모"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(16) })
        memoEt = field("그 밖에 기억해 둘 것", true)
        form.addView(memoEt, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        // 기록 블록
        form.addView(Ui.label(this, "조치 기록 — 사진 · 표"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(20) })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Ui.button(this, "사진 촬영", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
            setOnClickListener { shoot() }
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(4) })
        buttons.addView(Ui.button(this, "갤러리", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
            setOnClickListener { pickImages.launch(arrayOf("image/*")) }
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        buttons.addView(Ui.button(this, "표 추가", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
            setOnClickListener { addTable() }
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(4) })
        form.addView(buttons, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(2) })

        form.addView(Ui.button(this, "파일 첨부 (PDF·HWP·DOCX·XLSX·TXT·ZIP)", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
            gravity = Gravity.CENTER
            setOnClickListener { pickAttachment.launch(arrayOf("*/*")) }
        }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })
        form.addView(
            Ui.text(this, "고른 파일은 원본 이름·확장자 그대로 앱 안에 복사되고, 상세 화면에서 바로 열거나 공유할 수 있습니다.", 13f, Ui.SUB),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(5) }
        )

        busy = Ui.text(this, "", 13f, Ui.SUB)
        form.addView(busy, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) })

        blocksBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        form.addView(blocksBox, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        return root
    }

    private fun field(hint: String, multiline: Boolean): EditText = EditText(this).apply {
        this.hint = hint
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(Ui.TEXT)
        setHintTextColor(Ui.HINT)
        background = Ui.round(Ui.CARD, dpf(12), Ui.LINE, dp(1))
        minHeight = dp(56)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        if (multiline) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            gravity = Gravity.TOP
            setLineSpacing(dp(3).toFloat(), 1f)
        } else {
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
    }

    private fun smallField(hint: String, value: String, lines: Int = 1): EditText = EditText(this).apply {
        this.hint = hint
        setText(value)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(Ui.TEXT)
        setHintTextColor(Ui.HINT)
        background = Ui.round(0xFFF7F8FA.toInt(), dpf(12), Ui.LINE, dp(1))
        minHeight = dp(Ui.TOUCH_DP)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        minLines = lines
        gravity = Gravity.TOP
    }

    private fun miniButton(label: String, onClick: () -> Unit): TextView =
        Ui.btn(
            this, label, 0xFFF2F4F7.toInt(), Ui.SUB, stroke = Ui.LINE,
            sizeSp = 14f, minHeightDp = 46, minWidthDp = Ui.TOUCH_DP, radiusDp = 10, padH = 12,
            onClick = onClick
        )

    private fun paintChips() {
        for ((name, chip) in chips) {
            val on = name == category
            chip.background = if (on) Ui.round(Ui.ACCENT, dpf(20)) else Ui.round(Ui.CARD, dpf(20), Ui.LINE, dp(1))
            chip.setTextColor(if (on) Color.WHITE else Ui.SUB)
        }
    }

    private fun renderContact() {
        val contact = db.contact(contactId)
        if (contact == null) {
            contactId = 0L
            contactTv.text = "명함 없음"
            contactTv.setTextColor(Ui.SUB)
            return
        }
        val detail = listOf(contact.affiliationLabel(), contact.contactLabel())
            .filter { it.isNotBlank() }.joinToString(" · ")
        contactTv.text = if (detail.isBlank()) contact.name else "${contact.name} · $detail"
        contactTv.setTextColor(Ui.TEXT)
    }

    /**
     * 명함 고르기 — 「명함」 화면처럼 사진·이름·소속·직책·연락처·메모가 또렷한 카드로 구분되고,
     * 위 검색창에 한 글자씩 넣을 때마다 목록이 바로 걸러지는 선택 창.
     * 카드를 누르면 그 명함이 이 매뉴얼의 담당자로 붙고 창이 닫힌다.
     */
    private fun pickContact() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(2))
        }

        // 검색창 — 이름·소속·직책·전화·메모 어느 칸이든 한 글자만 넣어도 걸러진다
        val search = EditText(this).apply {
            hint = "이름·소속·직책·전화·메모 검색"
            contentDescription = "명함 선택 검색"
            setSingleLine(true)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.HINT)
            background = Ui.round(Ui.CARD, dpf(12), Ui.LINE, dp(1))
            minHeight = dp(56)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        content.addView(search, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val countTv = Ui.text(this, "", 13f, Ui.SUB, true).apply {
            letterSpacing = 0.03f
            setPadding(dp(2), dp(8), dp(2), dp(6))
        }
        content.addView(countTv, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        // 「명함 없음」 — 목록 맨 위에 고정해 스크롤하지 않고도 바로 고를 수 있게 한다
        content.addView(
            pickCard(
                title = "명함 없음",
                detail = "담당자를 비웁니다",
                lines = emptyList(),
                memo = "",
                photoPath = "",
                selected = contactId <= 0L,
                description = "명함 없음 선택"
            ) {
                contactId = 0L
                renderContact()
                pickDialog?.dismiss()
            },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = dp(10) }
        )

        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val empty = Ui.text(
            this,
            "맞는 명함이 없습니다.\n이름·소속·전화번호 일부만 넣어도 찾을 수 있습니다.",
            14f,
            Ui.SUB
        ).apply {
            gravity = Gravity.CENTER
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }
        listBox.addView(empty, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        // 다이얼로그 안 ScrollView 는 높이를 정해 주지 않으면 내용만큼 커져 창이 화면 밖으로 나간다.
        // 명함이 적으면 창이 그만큼 작아지고, 많으면 화면 높이의 절반까지만 커져 안에서 굴러간다.
        val screenPx = resources.displayMetrics.heightPixels
        val maxListHeight = (screenPx * 0.50f).toInt()
            .coerceAtMost(screenPx - dp(320))
            .coerceAtLeast(dp(160))
        val scroll = MaxHeightScrollView(this, maxListHeight).apply {
            // 읽어 주기(TalkBack)를 막지 않도록 설명 대신 꼬리표만 달아 둔다(테스트에서도 찾는다)
            tag = "명함 목록"
            addView(listBox, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }
        content.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        content.addView(
            Ui.tintBtn(this, "＋ 명함 관리 · 추가", Ui.ACCENT, sizeSp = 15f) {
                pickDialog?.dismiss()
                startActivity(Intent(this, ContactsActivity::class.java))
            },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) }
        )

        fun renderList() {
            val query = search.text.toString()
            val contacts = db.searchContacts(query)
            val total = db.searchContacts("").size
            countTv.text = if (query.isBlank()) {
                "명함 ${total}건"
            } else {
                "「${query.trim()}」 검색 ${contacts.size}건 · 전체 명함 ${total}건"
            }
            empty.visibility = if (contacts.isEmpty()) View.VISIBLE else View.GONE
            while (listBox.childCount > 1) listBox.removeViewAt(1)
            contacts.forEach { contact ->
                val lines = ArrayList<Pair<String, String>>()
                if (contact.phone.isNotBlank()) lines += "전화" to contact.phone
                if (contact.email.isNotBlank()) lines += "이메일" to contact.email
                listBox.addView(
                    pickCard(
                        title = contact.name,
                        detail = contact.affiliationLabel(),
                        lines = lines,
                        memo = contact.memo,
                        photoPath = contact.photoPath,
                        selected = contact.id == contactId,
                        description = "명함 ${contact.name} 선택"
                    ) {
                        contactId = contact.id
                        renderContact()
                        pickDialog?.dismiss()
                    },
                    LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) }
                )
            }
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = renderList()
        })
        renderList()

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("명함 고르기")
            .setView(content)
            .setNegativeButton("닫기", null)
            .create()
        pickDialog = dialog
        dialog.setOnDismissListener { if (pickDialog === dialog) pickDialog = null }
        // 검색창이 먼저 잡히면 키보드가 올라와 명함 목록을 가린다.
        // 창 자체가 처음 초점을 갖게 하고, 키보드는 검색창을 눌렀을 때만 띄운다.
        content.isFocusableInTouchMode = true
        content.requestFocus()
        dialog.window?.setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        )
        dialog.show()
    }

    /**
     * 명함 고르기 창의 카드 한 장.
     * 사진 썸네일 + 이름(크게·굵게) + 소속·직책 + 전화·이메일 + 메모를 줄을 나눠 보여 주고,
     * 지금 붙어 있는 명함이면 「선택됨」 배지와 파란 테두리로 표시한다.
     */
    private fun pickCard(
        title: String,
        detail: String,
        lines: List<Pair<String, String>>,
        memo: String,
        photoPath: String,
        selected: Boolean,
        description: String,
        onClick: () -> Unit
    ): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = if (selected) {
                Ui.round(Ui.alpha(Ui.ACCENT, 0.07f), dpf(14), Ui.ACCENT, dp(2))
            } else {
                Ui.round(Ui.CARD, dpf(14), Ui.LINE, dp(1))
            }
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            isFocusable = true
            contentDescription = description
            setOnClickListener { onClick() }
        }

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (photoPath.isNotBlank()) {
            head.addView(
                pickPhotoThumb(photoPath, dp(68), dp(46), "${title} 명함 사진"),
                LinearLayout.LayoutParams(dp(68), dp(46)).apply { rightMargin = dp(12) }
            )
        }
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(Ui.text(this, title, 18f, Ui.TEXT, true))
        if (detail.isNotBlank()) {
            titleBox.addView(
                Ui.text(this, detail, 14f, Ui.SUB, true),
                LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = dp(5) }
            )
        }
        head.addView(titleBox, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (selected) {
            head.addView(
                Ui.pill(this, "선택됨", Ui.ACCENT),
                LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = dp(8) }
            )
        }
        card.addView(head, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        for ((label, value) in lines) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(Ui.text(this, label, 13f, Ui.SUB, true), LinearLayout.LayoutParams(dp(52), Ui.WRAP))
            row.addView(Ui.text(this, value, 15f, Ui.TEXT), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            card.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(9) })
        }
        if (memo.isNotBlank()) {
            card.addView(
                Ui.text(this, memo, 13f, Ui.SUB).apply { setLineSpacing(dp(3).toFloat(), 1f) },
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) }
            )
        }
        return card
    }

    /** 명함 사진 작은 그림 */
    private fun pickPhotoThumb(path: String, widthPx: Int, heightPx: Int, description: String): ImageView =
        ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.round(Ui.alpha(Ui.ACCENT, 0.08f), dpf(8), Ui.LINE, dp(1))
            contentDescription = description
            minimumWidth = widthPx
            minimumHeight = heightPx
            Thread {
                val bmp = ImageStore.loadBitmap(this@EditActivity, false, path, 600)
                runOnUiThread { if (bmp != null) setImageBitmap(bmp) }
            }.start()
        }

    // ------------------------------------------------------------------ 기존 값

    /** 기존 매뉴얼을 폼에 채운다. 매뉴얼이 없으면(이미 지워졌으면) 안내하고 닫는다. */
    private fun loadExisting(): Boolean {
        val e: LogEntry = db.get(entryId) ?: run {
            toast("매뉴얼을 찾을 수 없습니다 (이미 삭제되었을 수 있습니다)")
            setResult(RESULT_CANCELED)
            finish()
            return false
        }
        isBuiltin = e.isBuiltin
        page = e.page
        keywords = e.keywords
        sortOrder = e.sortOrder
        category = e.category
        date = e.date
        contactId = e.contactId
        titleEt.setText(e.title)
        symptomEt.setText(e.symptom)
        causeEt.setText(e.cause)
        actionEt.setText(e.action)
        memoEt.setText(e.memo)

        blocks.clear()
        val loaded = ArrayList<Pair<Int, Block>>()
        db.photos(entryId).forEach { loaded += it.sortOrder to Block.Photo(it.id, it.isAsset, it.path, it.caption) }
        db.tables(entryId).forEach { t ->
            loaded += t.pos to Block.Table(t.title, t.hasHeader, ArrayList(t.cells.map { row -> ArrayList(row) }))
        }
        // 첨부는 사진·표 뒤에 붙인다(첨부에는 자리(pos) 개념이 없어 목록 끝에 모인다)
        var attachIndex = loaded.size
        db.attachments(entryId).forEach { a ->
            loaded += (1000 + attachIndex) to Block.File(a.id, a.name, a.mime, a.size, a.path)
            attachIndex++
        }
        loaded.sortedBy { it.first }.forEach { blocks += it.second }
        paintChips()
        return true
    }

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(Date())

    private fun renderDate() {
        dateTv.text = if (date.isBlank()) "날짜 선택" else Ui.fmtDate(date)
    }

    private fun pickDate() {
        val cal = Calendar.getInstance()
        if (date.length >= 10) {
            runCatching { cal.time = SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).parse(date)!! }
        }
        DatePickerDialog(
            this,
            { _, y, m, d ->
                date = String.format(Locale.KOREA, "%04d-%02d-%02d", y, m + 1, d)
                renderDate()
            },
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    // ------------------------------------------------------------------ 블록 그리기

    private fun renderBlocks() {
        blocksBox.removeAllViews()
        if (blocks.isEmpty()) {
            blocksBox.addView(
                Ui.text(this, "사진 촬영·갤러리로 사진을 붙이면 사진 아래에 설명을 적을 수 있고, 표 추가로 표를 넣을 수 있습니다.", 13f, Ui.SUB),
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) }
            )
            return
        }
        blocks.forEachIndexed { index, block ->
            val view = when (block) {
                is Block.Photo -> photoEditor(block, index)
                is Block.Table -> tableEditor(block, index)
                is Block.File -> attachmentEditor(block)
            }
            blocksBox.addView(view, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })
        }
    }

    private fun photoEditor(block: Block.Photo, index: Int): View {
        val card = Ui.card(this)
        card.setPadding(dp(10), dp(10), dp(10), dp(8))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.round(0xFFE9EDF2.toInt(), dpf(8))
            clipToOutline = true
        }
        val bmp = ImageStore.loadBitmap(this, block.isAsset, block.path, 320)
        if (bmp != null) thumb.setImageBitmap(bmp)
        top.addView(thumb, LinearLayout.LayoutParams(dp(76), dp(76)).apply { rightMargin = dp(10) })

        val caption = smallField("이 사진 설명 — 이러이러해서 이렇게 했다", block.caption, 3)
        caption.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                block.caption = s?.toString() ?: ""
            }
        })
        top.addView(caption, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        card.addView(top, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        controls.addView(miniButton("↑") { move(index, -1) }, LinearLayout.LayoutParams(dp(54), Ui.WRAP))
        controls.addView(miniButton("↓") { move(index, 1) }, LinearLayout.LayoutParams(dp(54), Ui.WRAP).apply { leftMargin = dp(6) })
        controls.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        controls.addView(
            Ui.dangerBtn(this, "사진 삭제", sizeSp = 14f, minHeightDp = 46, padH = 14) {
                removePhotoBlock(block)
            }
        )
        card.addView(controls, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })
        return card
    }

    private fun tableEditor(block: Block.Table, index: Int): View {        val card = Ui.card(this)
        card.setPadding(dp(10), dp(10), dp(10), dp(8))

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = smallField("표 제목 (예: 장비별 IP)", block.title, 1)
        title.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                block.title = s?.toString() ?: ""
            }
        })
        head.addView(title, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(miniButton("표 삭제") { removeTableBlock(block) },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = dp(6) })
        card.addView(head, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val scroller = android.widget.HorizontalScrollView(this)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        block.cells.forEachIndexed { r, row ->
            val rowView = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val isHead = block.hasHeader && r == 0
            for (c in 0 until maxOf(row.size, 1)) {
                val cell = EditText(this).apply {
                    setText(row.getOrNull(c) ?: "")
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(Ui.TEXT)
                    setSingleLine(true)
                    minHeight = dp(Ui.TOUCH_DP)
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                    background = Ui.round(
                        if (isHead) Ui.alpha(Ui.ACCENT, 0.09f) else Color.WHITE,
                        0f, Ui.LINE, dp(1)
                    )
                    if (isHead) typeface = Typeface.DEFAULT_BOLD
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                        override fun afterTextChanged(s: Editable?) {
                            if (r < block.cells.size && c < block.cells[r].size) {
                                block.cells[r][c] = s?.toString() ?: ""
                            }
                        }
                    })
                }
                rowView.addView(cell, LinearLayout.LayoutParams(dp(108), Ui.WRAP))
            }
            grid.addView(rowView, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
        }
        scroller.addView(grid)
        card.addView(scroller, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })

        // 표 크기 — 한 줄에 네 버튼이 칸을 나눠 갖는다
        val sizeControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val sizeButtons = listOf(
            "행 ＋" to { resize(block, +1, 0) },
            "행 －" to { resize(block, -1, 0) },
            "열 ＋" to { resize(block, 0, +1) },
            "열 －" to { resize(block, 0, -1) }
        )
        sizeButtons.forEachIndexed { i, entry ->
            val (label, action) = entry
            sizeControls.addView(miniButton(label) { action() },
                LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply {
                    leftMargin = if (i == 0) 0 else dp(5)
                })
        }
        card.addView(sizeControls, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })

        val order = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        order.addView(miniButton(if (block.hasHeader) "머리글 끔" else "머리글 켬") {
            block.hasHeader = !block.hasHeader
            renderBlocks()
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        order.addView(miniButton("↑ 위로") { move(index, -1) },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(5) })
        order.addView(miniButton("↓ 아래로") { move(index, 1) },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(5) })
        card.addView(order, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) })
        card.addView(
            Ui.text(this, "${block.cells.size}행 × ${block.cells.maxOfOrNull { it.size } ?: 0}열", 12f, Ui.SUB),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) }
        )
        return card
    }

    /** 첨부 파일 한 건 — 이름·용량을 보여 주고 지울 수 있다. */
    private fun attachmentEditor(block: Block.File): View {
        val card = Ui.card(this)
        card.setPadding(dp(10), dp(10), dp(10), dp(10))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(
            Ui.pill(this, LogAttachment.typeLabelOf(block.name, block.mime), Ui.ACCENT),
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = dp(10) }
        )
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(Ui.text(this, block.name, 14f, Ui.TEXT, true).apply {
            maxLines = 2
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        info.addView(
            Ui.text(this, "${LogAttachment.typeLabelOf(block.name, block.mime)} · ${LogAttachment.formatSize(block.size)}", 11f, Ui.SUB),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(3) }
        )
        row.addView(info, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        row.addView(miniButton("삭제") { removeAttachmentBlock(block) },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = dp(8) })
        card.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        return card
    }

    private fun move(index: Int, delta: Int) {
        val target = index + delta
        if (index !in blocks.indices || target !in blocks.indices) return
        val b = blocks.removeAt(index)
        blocks.add(target, b)
        renderBlocks()
    }

    private fun resize(block: Block.Table, dRows: Int, dCols: Int) {
        val nowRows = block.cells.size
        val nowCols = block.cells.maxOfOrNull { it.size } ?: 0
        val rows = (nowRows + dRows).coerceIn(1, 40)
        val cols = (nowCols + dCols).coerceIn(1, 8)
        if (rows == nowRows && cols == nowCols) return
        val resized = LogTable.resize(block.cells, rows, cols)
        block.cells.clear()
        resized.forEach { block.cells += ArrayList(it) }
        renderBlocks()
    }

    private fun addTable() {
        val cells = ArrayList<MutableList<String>>()
        cells += mutableListOf("항목", "값", "비고")
        cells += mutableListOf("", "", "")
        cells += mutableListOf("", "", "")
        blocks += Block.Table("", true, cells)
        renderBlocks()
        blocksBox.post {
            val sv = blocksBox.parent?.parent as? ScrollView
            sv?.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun removePhotoBlock(block: Block.Photo) {
        if (block.dbId > 0L) removedPhotoIds += block.dbId
        else {
            runCatching { File(ImageStore.photosDir(this), block.path).delete() }
            newFiles.remove(block.path)
        }
        val i = blocks.indexOfFirst { it === block }
        if (i >= 0) blocks.removeAt(i)
        renderBlocks()
    }

    private fun removeTableBlock(block: Block.Table) {        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setMessage("이 표를 지울까요?")
            .setPositiveButton("지우기") { _, _ ->
                val j = blocks.indexOfFirst { it === block }
                if (j >= 0) blocks.removeAt(j)
                renderBlocks()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun removeAttachmentBlock(block: Block.File) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setMessage("「${block.name}」 첨부를 지울까요?")
            .setPositiveButton("지우기") { _, _ ->
                if (block.dbId > 0L) removedAttachmentIds += block.dbId
                else {
                    AttachmentStore.delete(this, block.path)
                    newAttachmentPaths.remove(block.path)
                }
                val i = blocks.indexOfFirst { it === block }
                if (i >= 0) blocks.removeAt(i)
                renderBlocks()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    // ------------------------------------------------------------------ 사진 넣기

    private fun shoot() {
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "cam_${System.currentTimeMillis()}.jpg")
        cameraFile = f
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
        try {
            takePicture.launch(uri)
        } catch (t: Throwable) {
            toast("카메라를 열 수 없습니다")
            cameraFile = null
        }
    }

    private fun importUris(uris: List<Uri>) {
        busy.text = "사진 넣는 중… (${uris.size}장)"
        importing++
        Thread {
            val names = ArrayList<String>()
            var failed = 0
            for (u in uris) {
                val n = ImageStore.importUri(this, u)
                if (n != null) names += n else failed++
            }
            runOnUiThread {
                importing--
                for (n in names) {
                    newFiles += n
                    blocks += Block.Photo(0L, false, n, "")
                }
                busy.text = when {
                    names.isEmpty() -> "사진을 넣지 못했습니다 (그림 파일인지 확인해 주세요)"
                    failed > 0 -> "사진 ${names.size}장을 넣었고 ${failed}장은 넣지 못했습니다"
                    else -> ""
                }
                renderBlocks()
            }
        }.start()
    }

    private fun importFiles(files: List<File>) {
        busy.text = "사진 넣는 중…"
        importing++
        Thread {
            val names = ArrayList<String>()
            for (f in files) {
                val n = ImageStore.importFile(this, f)
                if (n != null) names += n
                f.delete()
            }
            runOnUiThread {
                importing--
                for (n in names) {
                    newFiles += n
                    blocks += Block.Photo(0L, false, n, "")
                }
                busy.text = if (names.isEmpty()) "사진을 넣지 못했습니다 (그림 파일인지 확인해 주세요)" else ""
                renderBlocks()
            }
        }.start()
    }

    // ------------------------------------------------------------------ 파일 첨부

    /** 고른 일반 파일을 앱 전용 첨부 폴더(filesDir/attachments)로 복사한다. */
    private fun importAttachment(uri: Uri) {
        busy.text = "파일 넣는 중…"
        importing++
        Thread {
            val imported = AttachmentStore.importUri(this, uri)
            runOnUiThread {
                importing--
                if (imported == null) {
                    busy.text = ""
                    toast("파일을 넣지 못했습니다 (파일을 읽을 수 있는지 확인해 주세요)")
                    renderBlocks()
                    return@runOnUiThread
                }
                newAttachmentPaths += imported.path
                blocks += Block.File(0L, imported.name, imported.mime, imported.size, imported.path)
                busy.text = ""
                renderBlocks()
                blocksBox.post {
                    val sv = blocksBox.parent?.parent as? ScrollView
                    sv?.fullScroll(View.FOCUS_DOWN)
                }
            }
        }.start()
    }

    // ------------------------------------------------------------------ 저장

    /**
     * 저장 — 일지·사진·표·첨부를 한 트랜잭션으로 저장한다.
     * - 저장하는 동안 한 번만 실행된다(두 번 눌러도 중복 저장하지 않음)
     * - DB 반영이 실패하면 화면을 닫지 않고, 원인을 알려 주고 다시 시도하게 한다
     * - 성공했을 때만 입력한 내용을 비우고 결과를 돌려준다
     */
    private fun save() {
        if (saving) return
        if (importing > 0) {
            toast("사진·파일을 넣는 중입니다. 잠시 후 다시 저장해 주세요")
            return
        }
        val title = titleEt.text.toString().trim()
        if (title.isEmpty()) {
            toast("제목을 입력해 주세요")
            titleEt.requestFocus()
            return
        }

        val entry = LogEntry(
            id = entryId,
            title = title,
            category = category,
            date = date,
            symptom = symptomEt.text.toString().trim(),
            cause = causeEt.text.toString().trim(),
            action = actionEt.text.toString().trim(),
            memo = memoEt.text.toString().trim(),
            keywords = keywords,
            page = page,
            isBuiltin = isBuiltin,
            sortOrder = sortOrder,
            contactId = contactId
        )
        val draft = buildDraft(entry)

        saving = true
        saveBtn.isEnabled = false
        saveBtn.alpha = 0.6f
        saveBtn.text = "저장 중…"

        val id: Long = try {
            db.saveManual(draft)
        } catch (t: Throwable) {
            saving = false
            saveBtn.isEnabled = true
            saveBtn.alpha = 1f
            saveBtn.text = "저장"
            showSaveFailure(t)
            return
        }

        newFiles.clear()
        newAttachmentPaths.clear()
        setResult(RESULT_OK, Intent().putExtra(EXTRA_ID, id))
        finish()
    }

    /** 화면의 일지·사진·표·첨부를 저장용 초안으로 묶는다 */
    private fun buildDraft(entry: LogEntry): ManualDraft {
        val photos = ArrayList<ManualPhoto>()
        val tables = ArrayList<LogTable>()
        val files = ArrayList<ManualFile>()
        blocks.forEachIndexed { index, block ->
            when (block) {
                is Block.Photo -> photos += ManualPhoto(block.dbId, block.isAsset, block.path, block.caption)
                is Block.Table -> tables += LogTable(
                    entryId = entry.id,
                    title = block.title.trim(),
                    pos = index,
                    hasHeader = block.hasHeader,
                    cells = block.cells
                )
                is Block.File -> files += ManualFile(block.dbId, block.name, block.mime, block.size, block.path)
            }
        }
        return ManualDraft(entry, photos, tables, files, removedPhotoIds.toList(), removedAttachmentIds.toList())
    }

    /** 저장 실패 안내 — 원인을 보여 주고, 입력한 내용은 그대로 둔 채 다시 시도하게 한다. */
    private fun showSaveFailure(t: Throwable) {
        val reason = LogDb.saveErrorReason(t)
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("저장하지 못했습니다")
            .setMessage("$reason\n\n입력한 내용은 그대로 남아 있습니다. 다시 저장해 보세요.")
            .setPositiveButton("다시 시도") { _, _ -> save() }
            .setNegativeButton("닫기", null)
            .setCancelable(true)
            .show()
    }

    private fun askCancel() {
        if (saving) return
        val dirty = snapshot() != initialSnapshot
        if (!dirty) {
            cancel()
            return
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("저장하지 않고 나갈까요?")
            .setMessage("적은 내용이 저장되지 않습니다.")
            .setPositiveButton("나가기") { _, _ -> cancel() }
            .setNegativeButton("계속 쓰기", null)
            .show()
    }

    private fun cancel() {
        newFiles.forEach { runCatching { File(ImageStore.photosDir(this), it).delete() } }
        newFiles.clear()
        newAttachmentPaths.forEach { AttachmentStore.delete(this, it) }
        newAttachmentPaths.clear()
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onBackPressed() {
        askCancel()
    }
}

/**
 * 내용 높이만큼만 커지되 [maxHeightPx] 를 넘으면 그 안에서 굴러가는 스크롤 상자.
 * 명함 고르기 창이 명함이 적을 때는 작게, 많을 때는 화면 절반까지 커지게 한다.
 */
private class MaxHeightScrollView(context: Context, private val maxHeightPx: Int) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            widthMeasureSpec,
            MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
        )
    }
}
