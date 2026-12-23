package com.ju78young.tdworklog

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.widget.Toast
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogAttachment
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.LogPhoto
import com.ju78young.tdworklog.data.LogTable
import com.ju78young.tdworklog.pdf.PdfExportFlow
import com.ju78young.tdworklog.ui.Ui
import com.ju78young.tdworklog.ui.dp
import com.ju78young.tdworklog.ui.dpf
import com.ju78young.tdworklog.util.AttachmentStore
import com.ju78young.tdworklog.util.FileOpener
import com.ju78young.tdworklog.util.ImageStore

class DetailActivity : ComponentActivity() {

    companion object {
        const val EXTRA_ID = "entry_id"
    }

    private lateinit var db: LogDb
    private var entryId: Long = 0L
    private lateinit var content: LinearLayout

    private val editLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = LogDb.get(this)
        entryId = intent.getLongExtra(EXTRA_ID, 0L)
        setContentView(buildUi())
        render()
    }

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(column, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        // 위 막대 — 「업무메뉴얼」로 돌아가기, 그 아래 큼직한 PDF 출력·수정·삭제
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(2))
        }
        val backRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        backRow.addView(
            Ui.outlineBtn(this, "‹  업무메뉴얼", Ui.TEXT, sizeSp = 15f, minHeightDp = 46, padH = 14) {
                finish()
            },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP)
        )
        backRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(backRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(
            Ui.tintBtn(this, "PDF 출력", Ui.ACCENT, sizeSp = 15f, minHeightDp = 48) {
                PdfExportFlow.single(this@DetailActivity, entryId)
            },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(5) }
        )
        actions.addView(
            Ui.tintBtn(this, "수정", Ui.ACCENT, sizeSp = 15f, minHeightDp = 48) {
                editLauncher.launch(Intent(this@DetailActivity, EditActivity::class.java).putExtra(EditActivity.EXTRA_ID, entryId))
            },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(5); rightMargin = dp(5) }
        )
        actions.addView(
            Ui.dangerBtn(this, "삭제", sizeSp = 15f, minHeightDp = 48) { confirmDelete() },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(5) }
        )
        bar.addView(actions, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })
        column.addView(bar)

        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(4), dp(18), dp(36))
        }
        scroll.addView(content, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        column.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        return root
    }

    // ------------------------------------------------------------------ 본문

    private fun render() {
        val entry = db.get(entryId)
        if (entry == null) {
            finish()
            return
        }
        content.removeAllViews()

        // 카테고리 + 날짜/쪽
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(Ui.pill(this, entry.category, Categories.color(entry.category)))
        val meta = if (entry.isBuiltin) {
            val page = if (entry.page > 0) "PDF ${entry.page}쪽 · 기본 자료" else "기본 자료"
            if (entry.date.isNotBlank()) "$page · ${Ui.fmtDate(entry.date)}" else page
        } else {
            Ui.fmtDate(entry.date)
        }
        if (meta.isNotBlank()) {
            top.addView(
                Ui.text(this, meta, 12f, Ui.SUB),
                LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { gravity = Gravity.END; leftMargin = dp(8) }
            )
        }
        content.addView(top, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        // 제목
        val title = Ui.text(this, entry.title, 23f, Ui.TEXT, true).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        content.addView(title, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })

        db.contact(entry.contactId)?.let { contact ->
            content.addView(
                contactCard(contact),
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(16) }
            )
        }

        addSection("현상 · 상황", entry.symptom)
        addSection("원인 · 배경", entry.cause)
        addSection("조치 · 내용", entry.action)
        addSection("메모", entry.memo)

        addBlocks(entry)
        addAttachments(entry)

        if (entry.isBuiltin && entry.keywords.isNotBlank()) {
            content.addView(Ui.label(this, "장비 표기 (도면 라벨 · 검색용)"),
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(22) })
            val kw = Ui.text(this, entry.keywords, 12f, Ui.SUB).apply {
                setLineSpacing(dp(2).toFloat(), 1f)
                alpha = 0.85f
            }
            content.addView(kw)
        }

        // 아래 수정 버튼
        val bottom = Ui.button(this, "이 매뉴얼 수정하기", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
            gravity = Gravity.CENTER
            setOnClickListener {
                editLauncher.launch(Intent(this@DetailActivity, EditActivity::class.java).putExtra(EditActivity.EXTRA_ID, entryId))
            }
        }
        content.addView(bottom, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(26) })
    }

    private fun contactCard(contact: ContactPerson): View {
        val card = Ui.card(this)
        card.setPadding(dp(16), dp(16), dp(16), dp(12))
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (contact.photoPath.isNotBlank()) {
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Ui.round(Ui.alpha(Ui.ACCENT, 0.08f), dpf(8), Ui.LINE, dp(1))
                contentDescription = "${contact.name} 명함 사진"
                val path = contact.photoPath
                Thread {
                    val bmp = ImageStore.loadBitmap(this@DetailActivity, false, path, 600)
                    runOnUiThread { if (bmp != null) setImageBitmap(bmp) }
                }.start()
                setOnClickListener {
                    startActivity(
                        Intent(this@DetailActivity, ViewerActivity::class.java)
                            .putExtra(ViewerActivity.EXTRA_PHOTO_PATH, path)
                            .putExtra(ViewerActivity.EXTRA_PHOTO_CAPTION, "${contact.name} 명함 사진")
                    )
                }
            }
            head.addView(thumb, LinearLayout.LayoutParams(dp(76), dp(52)).apply { rightMargin = dp(12) })
        }
        head.addView(Ui.text(this, contact.name, 19f, Ui.TEXT, true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(Ui.pill(this, "명함", Ui.ACCENT))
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
        if (contact.phone.isNotBlank() || contact.email.isNotBlank()) {
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (contact.phone.isNotBlank()) {
                actions.addView(Ui.button(this, "전화 걸기", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
                    setOnClickListener { dial(contact.phone) }
                }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(4) })
            }
            if (contact.email.isNotBlank()) {
                actions.addView(Ui.button(this, "메일 보내기", Ui.alpha(Ui.ACCENT, 0.10f), Ui.ACCENT).apply {
                    setOnClickListener { mail(contact.email) }
                }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(4) })
            }
            card.addView(actions, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12) })
        }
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

    private fun dial(phone: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}")))
        }.onFailure { Toast.makeText(this, "전화 앱을 열 수 없습니다", Toast.LENGTH_SHORT).show() }
    }

    private fun mail(email: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(email)}")))
        }.onFailure { Toast.makeText(this, "메일 앱을 열 수 없습니다", Toast.LENGTH_SHORT).show() }
    }

    private fun addSection(label: String, body: String) {
        if (body.isBlank()) return
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(Ui.label(this, label))
        val tv = Ui.text(this, body, 16f, Ui.TEXT).apply {
            setLineSpacing(dp(5).toFloat(), 1f)
            setTextIsSelectable(true)
        }
        box.addView(tv, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        content.addView(box, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(18) })
    }

    /** 사진 블록과 표 블록을 일지에 적힌 순서(pos)대로 섞어 그린다. */
    private fun addBlocks(entry: LogEntry) {
        val photoList = db.photos(entry.id)
        val tableList = db.tables(entry.id)
        if (photoList.isEmpty() && tableList.isEmpty()) return

        val count = buildString {
            append("기록")
            if (photoList.isNotEmpty()) append(" · 사진 ${photoList.size}장")
            if (tableList.isNotEmpty()) append(" · 표 ${tableList.size}개")
        }
        content.addView(Ui.label(this, count),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(24) })

        data class Block(val pos: Int, val photo: LogPhoto?, val table: LogTable?)
        val blocks = ArrayList<Block>()
        photoList.forEach { blocks += Block(it.sortOrder, it, null) }
        tableList.forEach { blocks += Block(it.pos, null, it) }
        blocks.sortBy { it.pos }

        var photoIndex = 0
        var tableNo = 0
        for (b in blocks) {
            if (b.photo != null) {
                content.addView(photoBlock(b.photo, photoIndex))
                photoIndex++
            } else if (b.table != null) {
                tableNo++
                content.addView(tableBlock(b.table, tableNo))
            }
        }
    }

    private fun photoBlock(photo: LogPhoto, index: Int): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val screenW = resources.displayMetrics.widthPixels - dp(36)
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = Ui.round(0xFFE9EDF2.toInt(), dpf(10))
            clipToOutline = true
            setOnClickListener { openViewer(index) }
        }
        val bmp = ImageStore.loadBitmap(this, photo.isAsset, photo.path, 1400)
        val height = if (bmp != null && bmp.width > 0) {
            (screenW.toFloat() * bmp.height / bmp.width).toInt().coerceIn(dp(110), dp(430))
        } else {
            dp(150)
        }
        if (bmp != null) {
            image.setImageBitmap(bmp)
        } else {
            // 파일이 없거나 그림이 아닌 파일 — 빈 회색 칸 대신 이유를 보여 준다
            image.background = Ui.round(0xFFF1F3F6.toInt(), dpf(10))
            image.contentDescription = "사진을 불러올 수 없습니다"
        }
        val holder = FrameLayout(this)
        holder.addView(image, FrameLayout.LayoutParams(Ui.MATCH, height))
        if (bmp == null) {
            holder.addView(
                Ui.text(this, "사진을 불러올 수 없습니다\n(파일이 없거나 그림 파일이 아닙니다)", 13f, Ui.SUB)
                    .apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(Ui.MATCH, height)
            )
        }
        box.addView(holder, LinearLayout.LayoutParams(Ui.MATCH, height).apply { topMargin = dp(8) })

        val caption = photo.caption.trim()
        if (caption.isNotEmpty()) {
            val tv = Ui.text(this, caption, 14f, Ui.SUB).apply {
                setLineSpacing(dp(4).toFloat(), 1f)
                setPadding(dp(2), dp(8), dp(2), dp(2))
            }
            box.addView(tv, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        } else {
            box.addView(Ui.text(this, "사진 ${index + 1} · 눌러서 크게 보기", 12f, Ui.SUB).apply {
                setPadding(dp(2), dp(6), dp(2), dp(2))
            })
        }
        return box
    }

    private fun tableBlock(table: LogTable, no: Int): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = table.title.ifBlank { "표 $no" }
        box.addView(
            Ui.text(this, title, 14f, Ui.TEXT, true).apply { setPadding(dp(2), dp(14), dp(2), dp(6)) },
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP)
        )

        val cols = table.cols
        val widths = IntArray(cols) { 1 }
        for (row in table.cells) {
            for (c in row.indices) if (c < cols) widths[c] = maxOf(widths[c], row[c].length)
        }

        val scroller = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = true }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        table.cells.forEachIndexed { r, row ->
            val rowView = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until cols) {
                val isHead = table.hasHeader && r == 0
                val cell = Ui.text(this, row.getOrNull(c) ?: "", 13f, if (isHead) Ui.TEXT else Ui.TEXT, isHead)
                cell.setPadding(dp(8), dp(7), dp(8), dp(7))
                cell.background = Ui.round(
                    if (isHead) Ui.alpha(Ui.ACCENT, 0.09f) else Color.WHITE,
                    0f, Ui.LINE, dp(1)
                )
                val w = dp((widths[c] * 8 + 24).coerceIn(64, 210))
                rowView.addView(cell, LinearLayout.LayoutParams(w, Ui.WRAP))
            }
            grid.addView(rowView, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
        }
        scroller.addView(grid)
        box.addView(scroller, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        return box
    }

    // ------------------------------------------------------------------ 첨부 파일

    /**
     * 일반 파일 첨부 목록 — 이름·종류·용량을 보여 주고,
     * 누르면 외부 앱(FileProvider + createChooser)으로 열린다. 공유·삭제도 여기서.
     */
    private fun addAttachments(entry: LogEntry) {
        val files = db.attachments(entry.id)
        if (files.isEmpty()) return

        content.addView(
            Ui.label(this, "첨부 파일 · ${files.size}개"),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(24) }
        )
        content.addView(
            Ui.text(this, "파일 이름을 누르면 엽니다.", 11f, Ui.SUB),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(2) }
        )
        for (a in files) {
            content.addView(
                attachmentRow(a),
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) }
            )
        }
    }

    private fun attachmentRow(a: LogAttachment): View {
        val card = Ui.card(this)
        card.setPadding(dp(16), dp(12), dp(8), dp(12))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { openAttachment(a) }
        }

        // 종류 배지 (PDF · HWP · DOCX …)
        val badge = Ui.pill(this, a.typeLabel(), Ui.ACCENT)
        row.addView(badge, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = dp(10) })

        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(Ui.text(this, a.name, 14f, Ui.TEXT, true).apply {
            maxLines = 2
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        info.addView(
            Ui.text(this, a.sizeLabel(), 11f, Ui.SUB),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(2) }
        )
        row.addView(info, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))

        val share = Ui.tintBtn(this, "공유", Ui.ACCENT, sizeSp = 14f, minHeightDp = 44, padH = 14) {
            shareAttachment(a)
        }
        row.addView(share, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = dp(6) })

        val del = Ui.dangerBtn(this, "삭제", sizeSp = 14f, minHeightDp = 44, padH = 14) {
            confirmDeleteAttachment(a)
        }
        row.addView(del, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = dp(6) })

        card.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        return card
    }

    private fun attachmentFile(a: LogAttachment) = AttachmentStore.fileFor(this, a.path)

    private fun openAttachment(a: LogAttachment) {
        val mime = a.mime.ifBlank { AttachmentStore.mimeFor(a.name) }
        // 열 수 있는 앱이 없으면 FileOpener 가 「공유로 보내 보세요」를 알려 준다.
        FileOpener.open(this, attachmentFile(a), mime, "${a.typeLabel()} 열기")
    }

    private fun shareAttachment(a: LogAttachment) {
        val mime = a.mime.ifBlank { AttachmentStore.mimeFor(a.name) }
        FileOpener.share(this, attachmentFile(a), mime, "${a.name} 보내기")
    }

    private fun confirmDeleteAttachment(a: LogAttachment) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("첨부 삭제")
            .setMessage("「${a.name}」을(를) 지울까요?\n앱 안에 복사해 둔 파일도 함께 지워집니다.")
            .setPositiveButton("삭제") { _, _ ->
                val ok = runCatching { db.deleteAttachment(a.id) }.getOrDefault(false)
                if (!ok) {
                    Toast.makeText(this, "첨부를 지우지 못했습니다. 다시 시도해 주세요", Toast.LENGTH_LONG).show()
                }
                render()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun openViewer(index: Int) {
        startActivity(
            Intent(this, ViewerActivity::class.java)
                .putExtra(ViewerActivity.EXTRA_ENTRY_ID, entryId)
                .putExtra(ViewerActivity.EXTRA_INDEX, index)
        )
    }

    private fun confirmDelete() {
        val entry: LogEntry = db.get(entryId) ?: return
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("매뉴얼 삭제")
            .setMessage("「${entry.title}」을(를) 삭제할까요?\n붙인 사진과 첨부 파일도 함께 지워집니다.")
            .setPositiveButton("삭제") { _, _ ->
                val ok = runCatching { db.delete(entryId) }.getOrDefault(false)
                if (!ok) {
                    Toast.makeText(this, "매뉴얼을 삭제하지 못했습니다. 다시 시도해 주세요", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                setResult(RESULT_OK)
                finish()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (::content.isInitialized) render()
    }
}
