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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.ui.Ui
import com.ju78young.tdworklog.ui.dp
import com.ju78young.tdworklog.ui.dpf

/** 담당자 명함·연락처 목록. 값은 사용자가 직접 입력하며 기기 안에만 저장한다. */
class ContactsActivity : ComponentActivity() {

    private lateinit var db: LogDb
    private lateinit var listBox: LinearLayout
    private lateinit var empty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = LogDb.get(this)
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
        bar.addView(Ui.textButton(this, "뒤로", Ui.SUB).apply {
            contentDescription = "뒤로 가기"
            setOnClickListener { finish() }
        })
        bar.addView(
            Ui.text(this, "담당자 명함", 20f, Ui.TEXT, true),
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f)
        )
        bar.addView(Ui.button(this, "담당자 추가", Ui.ACCENT, android.graphics.Color.WHITE).apply {
            setOnClickListener { editContact(null) }
        })
        column.addView(bar)

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(40))
        }
        body.addView(
            Ui.text(
                this,
                "장비·업체 담당자의 이름, 소속, 전화번호, 이메일을 적어 두는 곳입니다. 일지를 쓸 때 담당자를 골라 붙일 수 있습니다.",
                14f,
                Ui.SUB
            ).apply { setLineSpacing(dp(4).toFloat(), 1f) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = dp(16) }
        )
        empty = Ui.text(
            this,
            "아직 담당자가 없습니다.\n위쪽 「담당자 추가」로 첫 명함을 만들어 보세요.",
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
        val contacts = db.contacts()
        empty.visibility = if (contacts.isEmpty()) View.VISIBLE else View.GONE
        listBox.removeAllViews()
        contacts.forEach { contact ->
            listBox.addView(
                contactCard(contact),
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = dp(12) }
            )
        }
    }

    private fun contactCard(contact: ContactPerson): View {
        val card = Ui.card(this)
        card.setPadding(dp(16), dp(16), dp(16), dp(12))

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            Ui.text(this, contact.name, 19f, Ui.TEXT, true),
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f)
        )
        head.addView(Ui.pill(this, "담당자", Ui.ACCENT))
        card.addView(head, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        if (contact.affiliationLabel().isNotBlank()) {
            card.addView(
                Ui.text(this, contact.affiliationLabel(), 14f, Ui.SUB, true),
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
                Ui.text(this, contact.memo, 14f, Ui.SUB).apply {
                    setLineSpacing(dp(4).toFloat(), 1f)
                    setTextIsSelectable(true)
                },
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12) }
            )
        }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (contact.phone.isNotBlank()) {
            actions.addView(Ui.button(this, "전화 걸기", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
                setOnClickListener { dial(contact.phone) }
            }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(4) })
        }
        if (contact.email.isNotBlank()) {
            actions.addView(Ui.button(this, "메일 보내기", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
                setOnClickListener { mail(contact.email) }
            }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        }
        actions.addView(Ui.textButton(this, "수정", Ui.ACCENT).apply {
            setOnClickListener { editContact(contact) }
        })
        actions.addView(Ui.textButton(this, "삭제", Ui.RED).apply {
            setOnClickListener { confirmDelete(contact) }
        })
        card.addView(actions, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12) })
        return card
    }

    private fun contactLine(label: String, value: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(Ui.text(this, label, 13f, Ui.SUB, true), LinearLayout.LayoutParams(dp(56), Ui.WRAP))
        row.addView(
            Ui.text(this, value, 15f, Ui.TEXT).apply { setTextIsSelectable(true) },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f)
        )
        return row
    }

    private fun editContact(existing: ContactPerson?) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        fun field(label: String, hint: String, value: String, inputType: Int, lines: Int = 1): EditText {
            form.addView(Ui.label(this, label), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply {
                if (form.childCount > 0) topMargin = dp(8)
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

        val name = field("이름 *", "예) 홍길동", existing?.name ?: "", InputType.TYPE_CLASS_TEXT)
        val organization = field("소속 · 회사", "예) 장비 업체 / 부서", existing?.organization ?: "", InputType.TYPE_CLASS_TEXT)
        val title = field("직책", "예) 과장", existing?.title ?: "", InputType.TYPE_CLASS_TEXT)
        val phone = field("전화번호", "예) 010-0000-0000", existing?.phone ?: "", InputType.TYPE_CLASS_PHONE)
        val email = field("이메일", "예) name@example.com", existing?.email ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val memo = field("메모", "담당 장비, 통화 가능 시간 등", existing?.memo ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 3)

        val scroll = ScrollView(this).apply {
            addView(form, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(if (existing == null) "담당자 추가" else "담당자 수정")
            .setView(scroll)
            .setPositiveButton("저장", null)
            .setNegativeButton("취소", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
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
                    updatedAt = existing?.updatedAt ?: 0L
                )
                val ok = if (existing == null) db.insertContact(value) > 0 else db.updateContact(value)
                if (!ok) {
                    Toast.makeText(this, "담당자를 저장하지 못했습니다", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                render()
            }
        }
        dialog.show()
    }

    private fun confirmDelete(contact: ContactPerson) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("담당자 삭제")
            .setMessage("「${contact.name}」 명함을 지울까요?\n연결된 일지는 담당자 없음으로 남습니다.")
            .setPositiveButton("삭제") { _, _ ->
                db.deleteContact(contact.id)
                render()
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
