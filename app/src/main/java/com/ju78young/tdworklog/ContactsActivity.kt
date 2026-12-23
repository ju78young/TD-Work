package com.ju78young.tdworklog

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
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
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.SearchMatch
import com.ju78young.tdworklog.ocr.BusinessCardParser
import com.ju78young.tdworklog.ocr.CardOcr
import com.ju78young.tdworklog.ocr.ParsedCard
import com.ju78young.tdworklog.ui.Highlight
import com.ju78young.tdworklog.ui.Ui
import com.ju78young.tdworklog.ui.dp
import com.ju78young.tdworklog.ui.dpf
import com.ju78young.tdworklog.util.ImageStore
import java.io.File

/**
 * 담당자 명함·연락처 목록. 값은 사용자가 직접 입력하며 기기 안에만 저장한다.
 * 명함 사진을 찍거나 고르면 글자를 읽어(ML Kit, 기기 안에서만) 폼에 채워 주고,
 * 사진 자체도 명함에 붙여 둘 수 있다.
 */
class ContactsActivity : ComponentActivity() {

    companion object {
        /** 메인 검색 결과에서 「명함첩에서 보기」로 열었을 때 그 명함을 표시하고 그 자리로 굴러간다 */
        const val EXTRA_CONTACT_ID = "contact_id"

        /** 명함 카드에 펼쳐 보여 줄 매뉴얼 수(그 이상은 「외 N건」) */
        const val MAX_MANUALS = 5
    }

    private lateinit var db: LogDb
    private lateinit var listBox: LinearLayout
    private lateinit var empty: TextView
    private lateinit var countLabel: TextView
    private lateinit var searchInput: EditText
    private lateinit var bodyScroll: ScrollView

    /** 강조해 보여 줄 명함(메인 검색에서 누르고 들어온 경우) */
    private var targetContactId: Long = 0L
    private var scrolledToTarget = false

    /** 명함 검색어. 비어 있으면 전체 명함을 보여 준다. */
    private var contactQuery: String = ""

    /** 사진을 고른 뒤 어디에 쓸지 — 폼에 붙이기 / 명함 읽어 새 담당자 만들기 */
    private enum class PhotoPurpose { FORM, OCR_ADD }

    private var photoPurpose = PhotoPurpose.FORM
    private var cameraFile: File? = null

    /** 열려 있는 담당자 폼 상태. 사진 고르기 결과가 여기로 돌아온다. */
    private class FormState(
        val existing: ContactPerson?,
        var photoPath: String
    ) {
        val originalPhotoPath: String = existing?.photoPath ?: ""
        val importedPaths = ArrayList<String>()
        var saved = false
        var refreshPhoto: () -> Unit = {}
        var applyParsed: (ParsedCard) -> Unit = {}
    }

    private var activeForm: FormState? = null

    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraFile
        cameraFile = null
        if (ok && f != null && f.length() > 0) {
            importPhoto { ImageStore.importFile(this, f) }
            f.delete()
        } else {
            f?.delete()
        }
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) importPhoto { ImageStore.importUri(this, uri) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = LogDb.get(this)
        targetContactId = intent.getLongExtra(EXTRA_CONTACT_ID, 0L)
        setContentView(buildUi())
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::listBox.isInitialized) render()
    }

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(column, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(16), dp(8))
        }
        bar.addView(
            Ui.outlineBtn(this, "‹  업무메뉴얼", Ui.TEXT, sizeSp = 15f, minHeightDp = 46, padH = 14) {
                finish()
            },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP)
        )
        bar.addView(
            Ui.text(this, "명함", 20f, Ui.TEXT, true),
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(12) }
        )
        bar.addView(Ui.primaryBtn(this, "＋ 명함 추가", sizeSp = 15f, minHeightDp = 48) {
            editContact(null)
        })
        column.addView(bar)

        // 검색창 — 입력하는 즉시 아래 명함 목록을 걸러 낸다(이름 일부만 처도 찾힌다)
        val searchWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(2))
        }
        searchInput = EditText(this).apply {
            hint = "이름·소속·직책·전화·이메일·메모 검색"
            contentDescription = "명함 검색"
            setSingleLine(true)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.HINT)
            background = Ui.round(Ui.CARD, dpf(12), Ui.LINE, dp(1))
            minHeight = dp(56)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    contactQuery = s?.toString() ?: ""
                    if (::listBox.isInitialized) render()
                }
            })
        }
        searchWrap.addView(searchInput, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        countLabel = Ui.text(this, "", 13f, Ui.SUB, true).apply {
            letterSpacing = 0.03f
            setPadding(dp(2), dp(8), dp(2), dp(6))
        }
        searchWrap.addView(countLabel, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        column.addView(searchWrap)

        val scroll = ScrollView(this)
        bodyScroll = scroll
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(40))
        }
        body.addView(
            Ui.text(
                this,
                "장비·업체 담당자의 이름, 소속, 전화번호, 이메일을 모아 두는 명함첩입니다. 매뉴얼을 쓸 때 명함을 골라 붙일 수 있습니다.",
                14f,
                Ui.SUB
            ).apply { setLineSpacing(dp(4).toFloat(), 1f) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = dp(12) }
        )
        body.addView(
            Ui.button(this, "명함 사진으로 추가", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
                setOnClickListener { choosePhotoSource(PhotoPurpose.OCR_ADD) }
            },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = dp(16) }
        )
        empty = Ui.text(
            this,
            "아직 명함이 없습니다.\n위쪽 「＋ 명함 추가」나 「명함 사진으로 추가」로 첫 명함을 만들어 보세요.",
            15f,
            Ui.SUB
        ).apply {
            gravity = Gravity.CENTER
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(16), dp(32), dp(16), dp(32))
        }
        body.addView(empty, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(listBox, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        scroll.addView(body, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        column.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        return root
    }

    private fun render() {
        val byContact = db.entriesByContact()
        val contacts = db.searchContacts(contactQuery)
        val searching = contactQuery.isNotBlank()
        val total = if (searching) db.searchContacts("").size else contacts.size

        countLabel.text = if (searching) {
            "「${contactQuery.trim()}」 검색 ${contacts.size}건 · 전체 명함 ${total}건"
        } else {
            "명함 ${contacts.size}건"
        }

        empty.visibility = if (contacts.isEmpty()) View.VISIBLE else View.GONE
        empty.text = when {
            !searching -> "아직 명함이 없습니다.\n위쪽 「＋ 명함 추가」나 「명함 사진으로 추가」로 첫 명함을 만들어 보세요."
            total == 0 -> "아직 명함이 없습니다.\n위쪽 「＋ 명함 추가」나 「명함 사진으로 추가」로 첫 명함을 만들어 보세요."
            else -> "「${contactQuery.trim()}」에 맞는 명함이 없습니다.\n이름·소속·전화번호 일부만 넣어도 찾을 수 있습니다."
        }
        listBox.removeAllViews()
        var targetView: View? = null
        contacts.forEach { contact ->
            val card = contactCard(contact, byContact[contact.id] ?: emptyList())
            if (contact.id == targetContactId && targetContactId > 0L) {
                card.background = Ui.round(Ui.CARD, dpf(14), Ui.ACCENT, dp(2))
                card.contentDescription = "명함 카드 ${contact.name}"
                targetView = card
            }
            listBox.addView(card, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = dp(12) })
        }
        val target = targetView
        if (target != null && !scrolledToTarget) {
            scrolledToTarget = true
            bodyScroll.post { bodyScroll.smoothScrollTo(0, target.top) }
        }
    }

    private fun contactCard(contact: ContactPerson, manuals: List<LogEntry>): View {
        val card = Ui.card(this)
        card.setPadding(dp(16), dp(16), dp(16), dp(12))

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (contact.photoPath.isNotBlank()) {
            head.addView(
                photoThumb(contact.photoPath, dp(76), dp(52), "${contact.name} 명함 사진"),
                LinearLayout.LayoutParams(dp(76), dp(52)).apply { rightMargin = dp(12) }
            )
        }
        head.addView(
            Ui.text(this, Highlight.of(contact.name, contactQuery), 19f, Ui.TEXT, true),
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f)
        )
        head.addView(Ui.pill(this, "명함", Ui.ACCENT))
        card.addView(head, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        if (contactQuery.isNotBlank()) {
            val kinds = SearchMatch.contactKinds(contact, contactQuery)
            if (kinds.isNotEmpty()) {
                card.addView(
                    Ui.text(this, "일치  ${kinds.joinToString(" · ")}", 12f, Ui.ACCENT, true),
                    LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) }
                )
            }
        }

        if (contact.affiliationLabel().isNotBlank()) {
            card.addView(
                Ui.text(this, Highlight.of(contact.affiliationLabel(), contactQuery), 14f, Ui.SUB, true),
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) }
            )
        }
        if (contact.phone.isNotBlank()) {
            card.addView(contactLine("전화", contact.phone), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12) })
        }
        if (contact.email.isNotBlank()) {
            card.addView(contactLine("이메일", contact.email), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })
        }
        if (contact.memo.isNotBlank()) {
            card.addView(
                Ui.text(this, Highlight.of(contact.memo, contactQuery), 14f, Ui.SUB).apply {
                    setLineSpacing(dp(4).toFloat(), 1f)
                    setTextIsSelectable(true)
                },
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12) }
            )
        }

        // 이 명함이 붙어 있는 매뉴얼(담당 장비) — 이름만 검색해도 어느 장비 담당인지 보이게 한다
        addManuals(card, manuals)

        // 두 줄로 나눠 버튼 글씨가 잘리지 않게 한다
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (contact.phone.isNotBlank()) {
            actions.addView(Ui.tintBtn(this, "전화 걸기", Ui.ACCENT, sizeSp = 15f) {
                dial(contact.phone)
            }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(6) })
        }
        if (contact.email.isNotBlank()) {
            actions.addView(Ui.tintBtn(this, "메일 보내기", Ui.ACCENT, sizeSp = 15f) {
                mail(contact.email)
            }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply {
                leftMargin = if (contact.phone.isNotBlank()) dp(6) else 0
            })
        }
        card.addView(actions, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(14) })

        val editRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        editRow.addView(Ui.outlineBtn(this, "수정", Ui.ACCENT, sizeSp = 15f) {
            editContact(contact)
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(6) })
        editRow.addView(Ui.dangerBtn(this, "삭제", sizeSp = 15f) {
            confirmDelete(contact)
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(6) })
        card.addView(editRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })
        return card
    }

    /** 담당 매뉴얼 목록 — 누르면 그 매뉴얼로 간다. */
    private fun addManuals(card: LinearLayout, manuals: List<LogEntry>) {
        if (manuals.isEmpty()) return
        card.addView(
            Ui.label(this, "담당 매뉴얼 ${manuals.size}건"),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(14) }
        )
        manuals.take(MAX_MANUALS).forEach { entry ->
            card.addView(manualRow(entry), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) })
        }
        if (manuals.size > MAX_MANUALS) {
            val rest = Ui.text(this, "외 ${manuals.size - MAX_MANUALS}건", 13f, Ui.SUB)
            rest.setPadding(dp(2), dp(8), 0, 0)
            card.addView(rest)
        }
    }

    private fun manualRow(entry: LogEntry): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(Ui.alpha(Ui.ACCENT, 0.08f), dpf(10))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            minimumHeight = dp(48)
            isClickable = true
            isFocusable = true
            contentDescription = "매뉴얼 ${entry.title} 열기"
            setOnClickListener {
                startActivity(
                    Intent(this@ContactsActivity, DetailActivity::class.java)
                        .putExtra(DetailActivity.EXTRA_ID, entry.id)
                )
            }
        }
        row.addView(
            Ui.text(this, entry.title, 14f, Ui.ACCENT, true).apply {
                maxLines = 2
                setLineSpacing(dp(2).toFloat(), 1f)
            },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f)
        )
        val category = if (entry.category.isNotBlank()) entry.category else "매뉴얼"
        row.addView(
            Ui.text(this, "$category ›", 12f, Ui.ACCENT, true),
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = dp(8) }
        )
        return row
    }

    /** 명함 사진 작은 그림. 누르면 크게 본다. */    private fun photoThumb(path: String, widthPx: Int, heightPx: Int, description: String): ImageView =
        ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.round(Ui.alpha(Ui.ACCENT, 0.08f), dpf(8), Ui.LINE, dp(1))
            contentDescription = description
            minimumWidth = widthPx
            minimumHeight = heightPx
            Thread {
                val bmp = ImageStore.loadBitmap(this@ContactsActivity, false, path, 600)
                runOnUiThread { if (bmp != null) setImageBitmap(bmp) }
            }.start()
            setOnClickListener {
                startActivity(
                    Intent(this@ContactsActivity, ViewerActivity::class.java)
                        .putExtra(ViewerActivity.EXTRA_PHOTO_PATH, path)
                        .putExtra(ViewerActivity.EXTRA_PHOTO_CAPTION, description)
                )
            }
        }

    private fun contactLine(label: String, value: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(Ui.text(this, label, 13f, Ui.SUB, true), LinearLayout.LayoutParams(dp(56), Ui.WRAP))
        row.addView(
            Ui.text(this, Highlight.of(value, contactQuery), 15f, Ui.TEXT).apply { setTextIsSelectable(true) },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f)
        )
        return row
    }

    // ------------------------------------------------------------------ 사진 고르기·명함 읽기

    private fun choosePhotoSource(purpose: PhotoPurpose) {
        photoPurpose = purpose
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(if (purpose == PhotoPurpose.OCR_ADD) "명함 사진으로 추가" else "명함 사진")
            .setItems(arrayOf("사진 촬영", "갤러리에서 선택")) { _, which ->
                if (which == 0) shoot() else pickImage.launch(arrayOf("image/*"))
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun shoot() {
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "card_${System.currentTimeMillis()}.jpg")
        cameraFile = f
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
        try {
            takePicture.launch(uri)
        } catch (t: Throwable) {
            Toast.makeText(this, "카메라를 열 수 없습니다", Toast.LENGTH_SHORT).show()
            cameraFile = null
        }
    }

    /** 고른 사진을 앱 사진 폴더로 복사한 뒤 용도에 맞게 넘긴다. */
    private fun importPhoto(import: () -> String?) {
        val purpose = photoPurpose
        Toast.makeText(this, "사진 넣는 중…", Toast.LENGTH_SHORT).show()
        Thread {
            val name = import()
            runOnUiThread {
                if (name == null) {
                    Toast.makeText(this, "사진을 넣지 못했습니다", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                when (purpose) {
                    PhotoPurpose.FORM -> {
                        val form = activeForm
                        if (form == null) {
                            ImageStore.delete(this, false, name)
                        } else {
                            form.importedPaths += name
                            form.photoPath = name
                            form.refreshPhoto()
                        }
                    }
                    PhotoPurpose.OCR_ADD -> readCardPhoto(name) { parsed ->
                        val prefill = ContactPerson(
                            name = parsed.name,
                            organization = parsed.organization,
                            title = parsed.title,
                            phone = parsed.phone,
                            email = parsed.email,
                            memo = parsed.memo,
                            photoPath = name
                        )
                        editContact(null, prefill, importedPhoto = name)
                    }
                }
            }
        }.start()
    }

    /** 명함 사진 글자를 읽어 ParsedCard 로 돌려준다. 실패해도 빈 결과로 폼은 연다. */
    private fun readCardPhoto(path: String, onDone: (ParsedCard) -> Unit) {
        Toast.makeText(this, "명함 글자 읽는 중…", Toast.LENGTH_SHORT).show()
        Thread {
            val bmp = ImageStore.loadBitmap(this, false, path, 2400)
            runOnUiThread {
                if (bmp == null) {
                    Toast.makeText(this, "사진을 읽지 못했습니다. 직접 입력해 주세요", Toast.LENGTH_LONG).show()
                    onDone(ParsedCard())
                    return@runOnUiThread
                }
                CardOcr.recognize(
                    bmp,
                    onResult = { lines ->
                        val parsed = BusinessCardParser.parse(lines)
                        val found = parsed.foundLabels()
                        Toast.makeText(
                            this,
                            if (found.isEmpty()) "글자를 읽지 못했습니다. 직접 입력해 주세요"
                            else "명함에서 ${found.joinToString("·")}을(를) 읽었어요. 확인 후 저장해 주세요",
                            Toast.LENGTH_LONG
                        ).show()
                        onDone(parsed)
                    },
                    onError = {
                        Toast.makeText(this, "글자를 읽지 못했습니다. 직접 입력해 주세요", Toast.LENGTH_LONG).show()
                        onDone(ParsedCard())
                    }
                )
            }
        }.start()
    }

    // ------------------------------------------------------------------ 담당자 폼

    private fun editContact(
        existing: ContactPerson?,
        prefill: ContactPerson? = null,
        importedPhoto: String? = null
    ) {
        val initial = prefill ?: existing
        val formState = FormState(existing, initial?.photoPath ?: "")
        if (importedPhoto != null) formState.importedPaths += importedPhoto
        activeForm = formState

        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(24))
        }

        // 사진 미리보기 + 사진 버튼
        form.addView(Ui.label(this, "명함 사진"), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        val photoView = ImageView(this).apply {
            // 명함 전체가 보이게 맞춘다(잘라내지 않음). 누르면 크게 보기에서 전체를 본다.
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            background = Ui.round(Ui.alpha(Ui.ACCENT, 0.08f), dpf(12), Ui.LINE, dp(1))
            contentDescription = "담당자 명함 사진 미리보기. 누르면 크게 봅니다"
            setOnClickListener {
                val path = formState.photoPath
                if (path.isNotBlank()) {
                    startActivity(
                        Intent(this@ContactsActivity, ViewerActivity::class.java)
                            .putExtra(ViewerActivity.EXTRA_PHOTO_PATH, path)
                            .putExtra(ViewerActivity.EXTRA_PHOTO_CAPTION, "명함 사진")
                    )
                }
            }
        }
        form.addView(photoView, LinearLayout.LayoutParams(Ui.MATCH, dp(140)))
        val noPhoto = Ui.text(this, "사진이 없습니다. 명함 사진이나 얼굴 사진을 붙일 수 있어요.", 13f, Ui.SUB)
        form.addView(noPhoto, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })

        val photoButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        photoButtons.addView(
            Ui.button(this, "사진 붙이기", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
                setOnClickListener { choosePhotoSource(PhotoPurpose.FORM) }
            },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(4) }
        )
        val removePhoto = Ui.dangerBtn(this, "사진 지우기", sizeSp = 14f, minHeightDp = 44, padH = 12).apply {
            setOnClickListener {
                formState.photoPath = ""
                formState.refreshPhoto()
            }
        }
        photoButtons.addView(removePhoto)
        form.addView(photoButtons, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })

        val readButton = Ui.button(this, "사진에서 글자 읽어 채우기", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
            setOnClickListener {
                val path = formState.photoPath
                if (path.isBlank()) {
                    Toast.makeText(this@ContactsActivity, "먼저 명함 사진을 붙여 주세요", Toast.LENGTH_SHORT).show()
                } else {
                    readCardPhoto(path) { parsed -> formState.applyParsed(parsed) }
                }
            }
        }
        form.addView(readButton, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })

        fun field(label: String, hint: String, value: String, inputType: Int, lines: Int = 1): EditText {
            form.addView(Ui.label(this, label), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply {
                topMargin = dp(8)
            })
            val input = EditText(this).apply {
                this.hint = hint
                setText(value)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(Ui.TEXT)
                setHintTextColor(Ui.HINT)
                background = Ui.round(Ui.CARD, dpf(12), Ui.LINE, dp(1))
                setPadding(dp(16), dp(12), dp(16), dp(12))
                minHeight = dp(56)
                this.inputType = inputType
                minLines = lines
                gravity = if (lines > 1) Gravity.TOP else Gravity.CENTER_VERTICAL
                setSingleLine(lines == 1)
            }
            form.addView(input, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
            return input
        }

        val name = field("이름 *", "예) 홍길동", initial?.name ?: "", InputType.TYPE_CLASS_TEXT)
        val organization = field("소속 · 회사", "예) 장비 업체 / 부서", initial?.organization ?: "", InputType.TYPE_CLASS_TEXT)
        val title = field("직책", "예) 과장", initial?.title ?: "", InputType.TYPE_CLASS_TEXT)
        val phone = field("전화번호", "예) 010-0000-0000", initial?.phone ?: "", InputType.TYPE_CLASS_PHONE)
        val email = field("이메일", "예) name@example.com", initial?.email ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val memo = field("메모", "담당 장비, 통화 가능 시간 등", initial?.memo ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 3)

        formState.refreshPhoto = {
            val path = formState.photoPath
            val hasPhoto = path.isNotBlank()
            photoView.visibility = if (hasPhoto) View.VISIBLE else View.GONE
            noPhoto.visibility = if (hasPhoto) View.GONE else View.VISIBLE
            removePhoto.visibility = if (hasPhoto) View.VISIBLE else View.GONE
            readButton.visibility = if (hasPhoto) View.VISIBLE else View.GONE
            if (hasPhoto) {
                Thread {
                    val bmp = ImageStore.loadBitmap(this, false, path, 1000)
                    runOnUiThread {
                        if (formState.photoPath == path && bmp != null) photoView.setImageBitmap(bmp)
                    }
                }.start()
            } else {
                photoView.setImageBitmap(null)
            }
        }
        formState.applyParsed = { parsed ->
            // 이미 적은 칸은 덮지 않고 빈 칸만 채운다
            val filled = ArrayList<String>()
            fun fill(label: String, input: EditText, value: String) {
                if (value.isNotBlank() && input.text.toString().isBlank()) {
                    input.setText(value)
                    filled += label
                }
            }
            fill("이름", name, parsed.name)
            fill("소속", organization, parsed.organization)
            fill("직책", title, parsed.title)
            fill("전화", phone, parsed.phone)
            fill("이메일", email, parsed.email)
            fill("메모", memo, parsed.memo)
            if (filled.isNotEmpty()) {
                Toast.makeText(
                    this,
                    "${filled.joinToString("·")} 칸을 채웠습니다. 사진과 대조해 고친 뒤 저장하세요",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        formState.refreshPhoto()

        // 다이얼로그 안 ScrollView 는 높이를 정해 주지 않으면 내용 높이만큼 커져
        // 아래 칸이 화면 밖으로 잘리고 스크롤도 안 된다. 화면 높이의 72% 로 묶는다.
        val scrollHeight = (resources.displayMetrics.heightPixels * 0.72f).toInt()
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            layoutParams = FrameLayout.LayoutParams(Ui.MATCH, scrollHeight)
            addView(form, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(if (existing == null) "명함 추가" else "명함 수정")
            .setView(scroll)
            .setPositiveButton("저장", null)
            .setNegativeButton("취소", null)
            .create()
        dialog.setOnDismissListener {
            // 저장하지 않고 닫으면 새로 들여온 사진 파일은 지운다(원래 사진은 그대로)
            if (!formState.saved) {
                formState.importedPaths
                    .filter { it != formState.originalPhotoPath }
                    .forEach { ImageStore.delete(this, false, it) }
            }
            if (activeForm === formState) activeForm = null
        }
        dialog.setOnShowListener {
            var savingContact = false
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (savingContact) return@setOnClickListener
                val contactName = name.text.toString().trim()
                if (contactName.isEmpty()) {
                    name.error = "이름을 입력해 주세요"
                    name.requestFocus()
                    return@setOnClickListener
                }
                val value = ContactPerson(
                    id = existing?.id ?: 0L,
                    name = contactName,
                    organization = organization.text.toString().trim(),
                    title = title.text.toString().trim(),
                    phone = phone.text.toString().trim(),
                    email = email.text.toString().trim(),
                    memo = memo.text.toString().trim(),
                    photoPath = formState.photoPath,
                    updatedAt = existing?.updatedAt ?: 0L
                )
                savingContact = true
                val ok = try {
                    if (existing == null) db.insertContact(value) > 0 else db.updateContact(value)
                } catch (t: Throwable) {
                    Toast.makeText(this, "명함을 저장하지 못했습니다: ${t.message ?: "알 수 없는 오류"}", Toast.LENGTH_LONG).show()
                    savingContact = false
                    return@setOnClickListener
                }
                if (!ok) {
                    Toast.makeText(this, "명함을 저장하지 못했습니다. 다시 시도해 주세요", Toast.LENGTH_LONG).show()
                    savingContact = false
                    return@setOnClickListener
                }
                formState.saved = true
                // 사진을 바꿨거나 지웠으면 옛 사진 파일을 정리한다
                val old = formState.originalPhotoPath
                if (old.isNotBlank() && old != formState.photoPath) {
                    ImageStore.delete(this, false, old)
                }
                formState.importedPaths
                    .filter { it != formState.photoPath }
                    .forEach { ImageStore.delete(this, false, it) }
                dialog.dismiss()
                render()
            }
        }
        dialog.show()
    }

    private fun confirmDelete(contact: ContactPerson) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("명함 삭제")
            .setMessage("「${contact.name}」 명함을 지울까요?\n연결된 매뉴얼은 명함 없음으로 남습니다.")
            .setPositiveButton("삭제") { _, _ ->
                val ok = runCatching { db.deleteContact(contact.id) }.getOrDefault(false)
                if (ok) {
                    render()
                } else {
                    Toast.makeText(this, "명함을 지우지 못했습니다. 다시 시도해 주세요", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun dial(phone: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}")))
        }.onFailure {
            Toast.makeText(this, "전화 앱을 열 수 없습니다", Toast.LENGTH_SHORT).show()
        }
    }

    private fun mail(email: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(email)}")))
        }.onFailure {
            Toast.makeText(this, "메일 앱을 열 수 없습니다", Toast.LENGTH_SHORT).show()
        }
    }

}
