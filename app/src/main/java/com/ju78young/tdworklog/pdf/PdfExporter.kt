package com.ju78young.tdworklog.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogAttachment
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.LogPhoto
import com.ju78young.tdworklog.data.LogTable
import com.ju78young.tdworklog.util.ImageStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * 일지를 PDF 로 만든다. 기기 안에서 바로(오프라인) 만든다.
 *
 * - 일지 한 건: 제목·날짜·분류, 본문 내 칸, 표, 사진(아래 설명), 첨부 파일 목록을 A4 로 이어 붙인다.
 * - 사진은 한 쪽에 [PdfPhotoGrid] 로 정한 수만큼 격자로 놓는다(기본 2장, 1·2·4·6장 선택).
 *   2장은 좌우로 나란히 놓아 페이지 폭을 꽉 채우고, 비율을 지켜 자르지 않으며, 사진마다 설명을 아래에 붙인다.
 * - 전체: 표지 + 목차 + 일지마다 새 쪽으로 이어 한 권을 만든다.
 *
 * 글자는 안드로이드 기본 글꼴(sans-serif, 한글은 시스템 대체 글꼴)로 그려서 한글이 깨지지 않는다.
 * 쪽 나눔은 두 번 그려서 맞춘다 — 처음에는 쪽 수만 세리고, 두 번째에 "3 / 12" 처럼 전체 쪽 수를 넣어 그린다.
 */
class PdfExporter(
    private val ctx: Context,
    private val db: LogDb,
    photosPerPage: Int = PdfPhotoGrid.DEFAULT
) {

    /** 한 쪽에 넣을 사진 수 — 1·2·4·6 중 하나 */
    val photosPerPage: Int = PdfPhotoGrid.normalize(photosPerPage)

    companion object {
        const val PAGE_W = 595
        const val PAGE_H = 842
        private const val MARGIN_X = 48f
        private const val MARGIN_TOP = 54f
        private const val MARGIN_BOTTOM = 50f
        private const val CONTENT_W = PAGE_W - 2 * MARGIN_X

        /** 줄 간격 — 본문이 빼빼해 보이지 않게 넉넉히 */
        private const val LINE_SPACING = 1.40f

        /** 사진 설명 줄 간격 */
        private const val CAPTION_SPACING = 1.35f

        private val TEXT = 0xFF14181F.toInt()
        private val SUB = 0xFF5F6B7A.toInt()
        private val LINE = 0xFFD8DEE7.toInt()
        private val ACCENT = 0xFF2B5CE6.toInt()

        /** 파일 이름에 쓸 수 없는 글자를 지운다. */
        fun safeName(raw: String): String {
            val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]"), " ").trim()
            return if (cleaned.length > 40) cleaned.substring(0, 40).trim() else cleaned
        }

        fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmm", Locale.KOREA).format(Date())

        /** PDF 본문에 인쇄할 첨부 파일 목록(번호 · 파일명 · 용량) */
        fun attachmentLines(files: List<LogAttachment>): List<String> =
            files.mapIndexed { i, f -> "${i + 1}. ${f.name}   (${f.sizeLabel()})" }

        /** PDF 담당자 명함에 인쇄할 줄. 빈 칸은 빼고, 연락처 란을 따로 둔다. */
        fun contactLines(contact: ContactPerson): List<String> {
            val lines = ArrayList<String>()
            lines += contact.name
            if (contact.affiliationLabel().isNotBlank()) lines += contact.affiliationLabel()
            if (contact.phone.isNotBlank()) lines += "전화  ${contact.phone}"
            if (contact.email.isNotBlank()) lines += "이메일  ${contact.email}"
            if (contact.memo.isNotBlank()) lines += contact.memo
            return lines
        }
    }

    data class Result(val file: File, val pages: Int, val entries: Int)

    private data class Doc(
        val entry: LogEntry,
        val photos: List<LogPhoto>,
        val tables: List<LogTable>,
        val files: List<LogAttachment> = emptyList(),
        val contact: ContactPerson? = null
    )

    /** 사진 설명 한 장 — 그릴 레이아웃과 실제로 잡아 둘 높이(최대 2줄) */
    private data class Caption(val layout: StaticLayout, val height: Float)

    /** 일지 한 건을 PDF 로. 실패하면 null */
    fun exportEntry(entryId: Long, out: File): Result? {
        val e = db.get(entryId) ?: return null
        return write(listOf(Doc(e, db.photos(e.id), db.tables(e.id), db.attachments(e.id), db.contact(e.contactId))), out, cover = false)
    }

    /** 전체(또는 고른) 일지를 한 권으로. onProgress(끝난 일지 수, 전체) */
    fun exportAll(
        out: File,
        ids: List<Long>? = null,
        onProgress: ((Int, Int) -> Unit)? = null
    ): Result {
        val entries = if (ids == null) db.list("", Categories.ALL) else ids.mapNotNull { db.get(it) }
        val docs = entries.map { Doc(it, db.photos(it.id), db.tables(it.id), db.attachments(it.id), db.contact(it.contactId)) }
        return write(docs, out, cover = true, onProgress = onProgress)
    }

    // ------------------------------------------------------------------ 두 번 그리기

    private fun write(
        docs: List<Doc>,
        out: File,
        cover: Boolean,
        onProgress: ((Int, Int) -> Unit)? = null
    ): Result {
        val starts = HashMap<Long, Int>()

        // 1단계 — 쪽 수와 일지마다 시작 쪽을 센다
        val counter = Sheet(null, dry = true)
        counter.book(docs, cover, starts, null, null)
        val total = counter.pageCount

        // 2단계 — 전체 쪽 수를 넣어 실제로 그린다
        // (기본은 안드로이드 PdfDocument, 쓸 수 없는 환경에서는 쪽을 그림으로 그린다)
        val backend = PdfDocumentBackend.createIfAvailable(PAGE_W, PAGE_H)
            ?: RasterBackend(PAGE_W, PAGE_H)
        val sheet = Sheet(backend, dry = false)
        sheet.totalPages = total
        sheet.book(docs, cover, starts, total, onProgress)
        out.parentFile?.mkdirs()
        out.outputStream().use { backend.writeTo(it) }
        return Result(out, sheet.pageCount, docs.size)
    }

    // ------------------------------------------------------------------ 쪽 그리기

    private inner class Sheet(private val backend: PageBackend?, private val dry: Boolean) {

        var pageCount = 0
        var totalPages = 0

        private var canvas: Canvas? = null
        private var y = MARGIN_TOP
        private var head = ""

        // 글자는 A4·폰 화면 어디서나 시원하게 읽히도록 넉넉히 잡는다(본문 11.5pt).
        private val pTitle = paint(21f, TEXT, true)
        private val pCover = paint(31f, TEXT, true)
        private val pCoverSub = paint(13f, SUB)
        private val pSub = paint(13f, TEXT, true)
        private val pBody = paint(11.5f, TEXT)
        private val pMeta = paint(10f, SUB)
        private val pCaption = paint(9.5f, SUB)
        private val pCell = paint(9.5f, TEXT)
        private val pCellHead = paint(9.5f, TEXT, true)
        private val pFoot = paint(8.5f, SUB)
        private val pSection = paint(10f, ACCENT, true)

        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LINE
            strokeWidth = 0.7f
        }
        private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.6f }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        private fun paint(size: Float, color: Int, bold: Boolean = false): TextPaint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }

        // -------------------------------------------------------------- 쪽 뼈대

        private fun startPage(newHead: String) {
            finishPage()
            pageCount++
            head = newHead
            if (!dry) {
                val c = backend?.openPage()
                canvas = c
                if (c != null) drawFrame(c)
            }
            y = MARGIN_TOP
        }

        private fun finishPage() {
            if (canvas == null) return
            backend?.endPage()
            canvas = null
        }

        private fun newPage() = startPage(head)

        private fun close() = finishPage()

        private fun drawFrame(c: Canvas) {
            // 위: 앱 이름 · 지금 보고 있는 일지 제목
            c.drawText("업무메뉴얼", MARGIN_X, 30f, pFoot)
            if (head.isNotBlank()) {
                val label = TextUtils.ellipsize(head, pFoot, CONTENT_W * 0.62f, TextUtils.TruncateAt.END).toString()
                c.drawText(label, PAGE_W - MARGIN_X - pFoot.measureText(label), 30f, pFoot)
            }
            c.drawLine(MARGIN_X, 38f, PAGE_W - MARGIN_X, 38f, linePaint)

            // 아래: 쪽 번호
            c.drawLine(MARGIN_X, PAGE_H - 38f, PAGE_W - MARGIN_X, PAGE_H - 38f, linePaint)
            val label = if (totalPages > 0) "$pageCount / $totalPages" else "$pageCount"
            val w = pFoot.measureText(label)
            c.drawText(label, (PAGE_W - w) / 2f, PAGE_H - 26f, pFoot)
        }

        private fun ensure(h: Float) {
            if (y + h > PAGE_H - MARGIN_BOTTOM) newPage()
        }

        private fun layout(
            tp: TextPaint,
            text: String,
            width: Float,
            spacing: Float = LINE_SPACING,
            maxLines: Int = Int.MAX_VALUE
        ): StaticLayout {
            val builder = StaticLayout.Builder.obtain(text, 0, text.length, tp, max(1f, width).toInt())
                .setLineSpacing(0f, spacing)
                .setIncludePad(false)
                .setBreakStrategy(StaticLayout.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(StaticLayout.HYPHENATION_FREQUENCY_NONE)
            if (maxLines != Int.MAX_VALUE) {
                builder.setMaxLines(maxLines)
                builder.setEllipsize(TextUtils.TruncateAt.END)
            }
            return builder.build()
        }

        /** 제목(한 덩어리)과 그 뒤에 이어질 첫 줄이 이 쪽에 함께 들어갈 자리가 있는지 — 없으면 새 쪽 */
        private fun ensureRoomForNext(gapBefore: Float, headingH: Float, firstLineH: Float) {
            if (y + gapBefore + headingH + firstLineH > PAGE_H - MARGIN_BOTTOM) newPage()
        }

        private fun drawLayout(sl: StaticLayout, x: Float, top: Float) {
            val c = canvas ?: return
            c.save()
            c.translate(x, top)
            sl.draw(c)
            c.restore()
        }

        /** 글을 흘려 그린다. 한 쪽에 다 들어가지 않으면 줄 단위로 끊어 다음 쪽으로 넘긴다. */
        private fun flow(
            tp: TextPaint,
            raw: String,
            x: Float = MARGIN_X,
            width: Float = CONTENT_W,
            gapAfter: Float = 0f,
            gapBefore: Float = 0f,
            spacing: Float = LINE_SPACING
        ) {
            val text = raw.trim()
            if (text.isEmpty()) return
            if (gapBefore > 0f) {
                if (y + gapBefore > PAGE_H - MARGIN_BOTTOM) newPage() else y += gapBefore
            }
            var rest = text
            val minLine = tp.textSize * 1.1f
            while (rest.isNotEmpty()) {
                if (PAGE_H - MARGIN_BOTTOM - y < minLine) {
                    newPage()
                    continue
                }
                val sl = layout(tp, rest, width, spacing)
                var fit = sl.lineCount
                while (fit > 0 && y + sl.getLineBottom(fit - 1) > PAGE_H - MARGIN_BOTTOM) fit--
                if (fit <= 0) {
                    newPage()
                    continue
                }
                if (dry) {
                    // 쪽 나눔만 계산한다
                    if (fit == sl.lineCount) {
                        y += sl.height
                        rest = ""
                    } else {
                        y += sl.getLineBottom(fit - 1)
                        rest = rest.substring(sl.getLineStart(fit)).trimStart('\n', ' ')
                        newPage()
                    }
                    continue
                }
                if (fit == sl.lineCount) {
                    drawLayout(sl, x, y)
                    y += sl.height
                    rest = ""
                } else {
                    val c = canvas!!
                    c.save()
                    c.clipRect(x, y - 1f, x + width, y + sl.getLineBottom(fit - 1))
                    drawLayout(sl, x, y)
                    c.restore()
                    y += sl.getLineBottom(fit - 1)
                    rest = rest.substring(sl.getLineStart(fit)).trimStart('\n', ' ')
                    newPage()
                }
            }
            y += gapAfter
        }

        private fun rule(gapBefore: Float = 6f, gapAfter: Float = 10f) {
            if (y + gapBefore > PAGE_H - MARGIN_BOTTOM) newPage() else y += gapBefore
            canvas?.drawLine(MARGIN_X, y, PAGE_W - MARGIN_X, y, linePaint)
            y += gapAfter
        }

        // -------------------------------------------------------------- 한 권 짜기

        fun book(
            docs: List<Doc>,
            cover: Boolean,
            starts: MutableMap<Long, Int>,
            total: Int?,
            onProgress: ((Int, Int) -> Unit)?
        ) {
            if (cover) {
                coverPage(docs)
                tocPage(docs, starts, total)
            }
            docs.forEachIndexed { index, d ->
                entryPages(d, starts)
                onProgress?.invoke(index + 1, docs.size)
            }
            if (docs.isEmpty() && !cover) startPage("")
            close()
        }

        private fun coverPage(docs: List<Doc>) {
            startPage("")
            val c = canvas
            if (!dry && c != null) {
                fillPaint.color = ACCENT
                c.drawRect(0f, 0f, PAGE_W.toFloat(), 8f, fillPaint)
            }
            y = 170f
            flow(pCover, "업무메뉴얼", gapAfter = 10f)
            flow(pCoverSub, "현장에서 쌓은 업무 기록 모음", gapAfter = 34f)

            val dated = docs.mapNotNull { it.entry.date.takeIf { d -> d.length >= 10 } }.sorted()
            val range = if (dated.isEmpty()) "날짜 없음" else "${dated.first()} ~ ${dated.last()}"
            flow(pSub, "매뉴얼 ${docs.size}건 · $range", gapAfter = 6f)
            flow(
                pMeta,
                "만든 날 " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(Date()),
                gapAfter = 26f
            )
            rule(gapBefore = 2f, gapAfter = 16f)
            flow(
                pMeta,
                "이 PDF 는 업무메뉴얼 앱에서 기기 안에서 바로 만들었습니다. " +
                    "사진과 표는 매뉴얼에 적힌 순서대로 들어 있습니다."
            )
        }

        private fun tocPage(docs: List<Doc>, starts: Map<Long, Int>, total: Int?) {
            startPage("목차")
            flow(pTitle, "목차", gapAfter = 14f)
            rule(gapBefore = 0f, gapAfter = 12f)
            for ((i, d) in docs.withIndex()) {
                val pageLabel = "p." + (if (total != null) starts[d.entry.id]?.toString() ?: "-" else "-")
                val numberW = pMeta.measureText(pageLabel)
                val titleW = CONTENT_W - numberW - 18f
                val titleLayout = layout(pBody, "${i + 1}. ${d.entry.title}", titleW)
                val meta = buildString {
                    if (d.entry.category.isNotBlank()) append(d.entry.category)
                    if (d.entry.date.isNotBlank()) {
                        if (isNotEmpty()) append(" · ")
                        append(d.entry.date)
                    }
                }
                val metaH = if (meta.isEmpty()) 0f else pCaption.textSize * 1.5f
                ensure(titleLayout.height + metaH + 14f)
                drawLayout(titleLayout, MARGIN_X, y)
                canvas?.drawText(pageLabel, PAGE_W - MARGIN_X - numberW, y + pBody.textSize, pMeta)
                y += titleLayout.height + 1f
                if (meta.isNotEmpty()) flow(pCaption, meta, x = MARGIN_X, width = titleW, gapAfter = 0f)
                y += 11f
            }
        }

        // -------------------------------------------------------------- 일지 한 건

        private fun entryPages(d: Doc, starts: MutableMap<Long, Int>) {
            val e = d.entry
            startPage(e.title)
            starts[e.id] = pageCount

            // 분류 · 날짜
            val meta = buildString {
                if (e.category.isNotBlank()) append(e.category)
                if (e.date.isNotBlank()) {
                    if (isNotEmpty()) append("   ·   ")
                    append(e.date)
                }
            }
            if (meta.isNotBlank()) flow(pMeta, meta, gapAfter = 6f)
            flow(pTitle, e.title, gapAfter = 4f)
            rule(gapBefore = 2f, gapAfter = 14f)

            d.contact?.let { contactBlock(it) }

            section("현상 · 상황", e.symptom)
            section("원인 · 배경", e.cause)
            section("조치 · 내용", e.action)
            section("메모", e.memo)

            // 첨부 목록은 본문 쪽 아래에 먼저 인쇄한다(사진 뒤에 두면 첨부만 있는 빈 쪽이 생긴다).
            if (d.files.isNotEmpty()) {
                ensureRoomForNext(10f, pSection.textSize * LINE_SPACING + 6f, pBody.textSize * 1.3f)
                flow(pSection, "첨부 파일 ${d.files.size}개", gapBefore = 10f, gapAfter = 6f)
                for (line in attachmentLines(d.files)) {
                    flow(pBody, line, gapAfter = 1f, spacing = 1.3f)
                }
            }

            val blocks = ArrayList<Triple<Int, LogPhoto?, LogTable?>>()
            d.photos.forEach { blocks += Triple(it.sortOrder, it, null) }
            d.tables.forEach { blocks += Triple(it.pos, null, it) }
            blocks.sortBy { it.first }
            if (blocks.isNotEmpty()) {
                var photoNo = 0
                var tableNo = 0
                val queue = ArrayList<LogPhoto>()

                // 사진은 이어진 것끼리 묶어 한 쪽에 여러 장을 놓는다.
                // 표가 사이에 끼면 거기서 사진 쪽을 마감한다(순서는 그대로 지킨다).
                fun flushPhotos() {
                    if (queue.isEmpty()) return
                    val list = ArrayList(queue)
                    queue.clear()
                    photoPages(list, photoNo - list.size + 1)
                }

                for ((_, photo, table) in blocks) {
                    if (photo != null) {
                        photoNo++
                        queue += photo
                    } else if (table != null) {
                        flushPhotos()
                        tableNo++
                        tableBlock(table, tableNo)
                    }
                }
                flushPhotos()
            }
            y += 6f
        }

        /** 담당자 명함 — 이름·소속·직책과 연락처(전화·이메일), 명함 사진을 상자 안에 인쇄한다. */
        private fun contactBlock(contact: ContactPerson) {
            val lines = contactLines(contact)
            if (lines.isEmpty()) return
            // 명함 사진이 있으면 오른쪽에 작게 넣고 글자 폭을 그만큼 줄인다
            val photoBounds = if (contact.photoPath.isNotBlank()) {
                ImageStore.bounds(ctx, false, contact.photoPath)
            } else null
            val photoW = if (photoBounds != null) 118f else 0f
            val photoH = if (photoBounds != null && photoBounds.first > 0) {
                (photoW * photoBounds.second / photoBounds.first).coerceIn(36f, 84f)
            } else 0f
            val innerW = CONTENT_W - 24f - if (photoW > 0f) photoW + 12f else 0f
            val layouts = lines.mapIndexed { index, line ->
                layout(if (index == 0) pSub else pBody, line, innerW, 1.35f)
            }
            val textH = layouts.sumOf { it.height } + (layouts.size - 1) * 3
            val boxH = max(textH.toFloat(), photoH) + 20f
            // 「담당자」 제목과 상자가 함께 들어갈 자리가 없으면 새 쪽에서 시작(제목만 남지 않게)
            ensureRoomForNext(4f, pSection.textSize * LINE_SPACING + 6f, boxH)
            flow(pSection, "담당자", gapBefore = 4f, gapAfter = 6f)
            val top = y
            val c = canvas
            if (!dry && c != null) {
                fillPaint.color = 0xFFF7F9FC.toInt()
                val rect = RectF(MARGIN_X, top, PAGE_W - MARGIN_X, top + boxH)
                c.drawRoundRect(rect, 8f, 8f, fillPaint)
                boxPaint.color = LINE
                c.drawRoundRect(rect, 8f, 8f, boxPaint)
                fillPaint.color = ACCENT
                c.drawRoundRect(RectF(MARGIN_X, top, MARGIN_X + 4f, top + boxH), 2f, 2f, fillPaint)
                var lineY = top + 10f
                layouts.forEach { layout ->
                    drawLayout(layout, MARGIN_X + 14f, lineY)
                    lineY += layout.height + 3f
                }
                if (photoBounds != null) {
                    val bmp = ImageStore.loadBitmap(ctx, false, contact.photoPath, 900)
                    if (bmp != null) {
                        val dst = RectF(
                            PAGE_W - MARGIN_X - 12f - photoW, top + 10f,
                            PAGE_W - MARGIN_X - 12f, top + 10f + photoH
                        )
                        c.drawBitmap(bmp, null, dst, imagePaint)
                        boxPaint.color = LINE
                        c.drawRect(dst, boxPaint)
                        bmp.recycle()
                    }
                }
            }
            y += boxH + 8f
        }

        private fun section(label: String, body: String) {
            if (body.isBlank()) return
            // 제목만 쪽 아래에 남고 본문이 다음 쪽으로 떨어지지 않게 — 제목 + 본문 첫 줄이 함께 들어갈 자리를 본다
            val labelH = pSection.textSize * LINE_SPACING + 4f
            val firstLineH = pBody.textSize * (LINE_SPACING + 0.1f)
            ensureRoomForNext(12f, labelH, firstLineH)
            flow(pSection, label, gapBefore = 12f, gapAfter = 4f)
            flow(pBody, body, gapAfter = 2f, spacing = LINE_SPACING + 0.1f)
        }

        // -------------------------------------------------------------- 사진

        private fun captionFor(photo: LogPhoto, no: Int, cellW: Float): Caption {
            val text = photo.caption.trim().ifEmpty { "사진 $no" }
            // 긴 설명은 두 줄까지 — 넘치면 잘려 보이지 않게 「…」로 줄인다
            val lay = layout(pCaption, text, (cellW - 6f).coerceAtLeast(10f), CAPTION_SPACING, maxLines = 2)
            val lineH = pCaption.textSize * CAPTION_SPACING
            return Caption(lay, min(lay.height.toFloat(), lineH * 2) + 4f)
        }

        /**
         * 사진 여러 장을 photosPerPage 장씩 격자로 놓는다.
         * 장수와 사진 비율에 따라 좌우(2×1)·상하(1×2)·2×2·2×3 중 알맞은 배치를 고르고,
         * 격자 높이는 사진이 꽉 차는 만큼만 쓴다(아래 빈 공간 없이).
         * 본문 아래 남은 자리가 새 쪽 못잖게 넓으면 그 자리에 이어 놓고(빈 쪽을 줄인다),
         * 좁아서 사진이 작아질 상황이면 새 쪽에서 시작한다.
         * 쪽 나눔이 y 값만으로 정해져 쪽 수를 세는 단계(dry)와 그리는 단계의 배치가 같다.
         */
        private fun photoPages(photos: List<LogPhoto>, startNo: Int) {
            val per = PdfPhotoGrid.normalize(photosPerPage)
            val total = photos.size
            photos.chunked(per).forEachIndexed { pageIndex, chunk ->
                val from = startNo + pageIndex * per
                val label = if (total <= per) "사진" else "사진 $from–${from + chunk.size - 1}"
                val labelH = pSection.textSize * LINE_SPACING + 7f

                // 사진 비율(가로/세로)로 배치를 고르고, 칸 폭·설명 높이로 격자 높이를 정한다
                val sizes = chunk.map { ImageStore.bounds(ctx, it.isAsset, it.path) }
                val aspects = sizes.map { b ->
                    if (b != null && b.second > 0) b.first.toFloat() / b.second else 0f
                }
                val layout = PdfPhotoGrid.layoutFor(chunk.size, aspects)
                val cellW = PdfPhotoGrid.cellWidth(CONTENT_W, layout.cols)
                val caps = chunk.mapIndexed { i, photo -> captionFor(photo, from + i, cellW) }
                val needed = caps.map { it.height }

                // 새 쪽에서 놓을 때와 본문 아래 남은 자리에 놓을 때를 견줘, 사진이 작아지면 새 쪽으로
                val room = PAGE_H - MARGIN_BOTTOM - MARGIN_TOP - labelH
                val whole = PdfPhotoGrid.gridHeight(layout, CONTENT_W, aspects, needed, room)
                val stay = PdfPhotoGrid.gridHeight(layout, CONTENT_W, aspects, needed, PAGE_H - MARGIN_BOTTOM - y)
                if (pageIndex > 0 || stay < whole * 0.85f) startPage(head) else y += 12f
                flow(pSection, label, gapAfter = 7f)

                val top = y
                val heights = PdfPhotoGrid.rowHeights(
                    layout, CONTENT_W, aspects, needed, PAGE_H - MARGIN_BOTTOM - top
                )
                val cells = PdfPhotoGrid.cellRects(layout, MARGIN_X, top, CONTENT_W, heights)
                chunk.forEachIndexed { i, photo ->
                    drawPhotoInCell(photo, cells[i], caps[i], sizes[i])
                }
                // 이 쪽은 사진으로 다 썼다 — 다음 내용은 새 쪽에서
                y = PAGE_H - MARGIN_BOTTOM
            }
        }

        /** 칸 안에 사진(비율 유지·위쪽 맞춤)과 그 바로 아래 설명을 그린다. */
        private fun drawPhotoInCell(
            photo: LogPhoto,
            cell: RectF,
            caption: Caption,
            own: Pair<Int, Int>?
        ) {
            val box = RectF(cell.left, cell.top, cell.right, cell.bottom - caption.height)
            val fit = if (own != null) PdfPhotoGrid.fitTop(box, own.first, own.second) else RectF(box)

            val c = canvas
            if (!dry && c != null) {
                // 그리는 크기에 맞춘 해상도로 읽는다(한 쪽에 크게 들어가는 사진은 더 선명하게)
                val wantPx = max(1200, (fit.width() * 4.2f).toInt()).coerceAtMost(2600)
                val bmp = ImageStore.loadBitmap(ctx, photo.isAsset, photo.path, wantPx)
                if (bmp != null) {
                    c.drawBitmap(bmp, null, fit, imagePaint)
                    bmp.recycle()
                } else {
                    boxPaint.color = LINE
                    c.drawRect(fit, boxPaint)
                    c.drawText("사진을 읽지 못했습니다", fit.left + 6f, fit.top + 14f, pCaption)
                }
                // 사진 바로 아래에 설명을 붙인다(사진이 작아도 설명이 떨어져 보이지 않게)
                val capTop = min(fit.bottom + 5f, cell.bottom - caption.height + 2f)
                c.save()
                c.clipRect(cell.left, capTop - 1f, cell.right, cell.bottom)
                drawLayout(caption.layout, cell.left + 3f, capTop)
                c.restore()
            }
        }

        // -------------------------------------------------------------- 표

        private fun tableBlock(table: LogTable, no: Int) {
            if (table.rows == 0 || table.cols == 0) return
            val widths = tableWidths(table)
            // 표 제목 + 머리글 줄(또는 첫 줄)이 함께 들어갈 자리가 없으면 새 쪽에서 시작 —
            // 제목만 쪽 아래에 남고 표가 다음 쪽으로 넘어가는 일을 막는다
            val titleH = pSub.textSize * LINE_SPACING + 5f
            val firstLineH = pCell.textSize * 1.25f + 9f
            ensureRoomForNext(8f, titleH, firstLineH)
            flow(
                pSub,
                table.title.ifBlank { "표 $no" },
                gapBefore = 8f,
                gapAfter = 5f
            )
            var r = 0
            while (r < table.rows) {
                val isHead = table.hasHeader && r == 0
                val tp = if (isHead) pCellHead else pCell
                val texts = Array(table.cols) { c -> table.cell(r, c) }
                drawRowAcrossPages(table, r, widths, tp, isHead, texts)
                r++
            }
            y += 12f
        }

        /**
         * 표 한 줄(행)을 그린다. 쪽 아래 자리가 모자라면 줄 단위로 끊어 다음 쪽에 이어 그리고,
         * 쪽이 바뀔 때는 머리글 줄을 다시 그린다(행이 아무리 길어도 쪽 밖으로 넘치지 않는다).
         */
        private fun drawRowAcrossPages(
            table: LogTable,
            row: Int,
            widths: FloatArray,
            tp: TextPaint,
            head: Boolean,
            initial: Array<String>
        ) {
            var rest = initial
            var firstPart = true
            while (true) {
                val layouts = rest.mapIndexed { c, s -> layout(tp, s, widths[c] - 8f, 1.25f) }
                val fullH = layouts.maxOf { it.height } + 9f
                val avail = PAGE_H - MARGIN_BOTTOM - y
                if (fullH <= avail) {
                    drawTableRowLayouts(layouts, widths, fullH, head && firstPart)
                    return
                }
                // 이 쪽 남은 자리에 들어가는 줄 수(칸마다)
                val take = IntArray(layouts.size) { c ->
                    var n = 0
                    while (n < layouts[c].lineCount && layouts[c].getLineBottom(n) + 9f <= avail) n++
                    n
                }
                if ((take.maxOrNull() ?: 0) <= 0) {
                    // 한 줄도 못 넣으면 새 쪽으로 (머리글은 다시 그린다)
                    newPage()
                    if (table.hasHeader && row > 0) drawTableRow(table, 0, widths, head = true)
                    continue
                }
                val h = layouts.indices.filter { take[it] > 0 }
                    .maxOf { layouts[it].getLineBottom(take[it] - 1) } + 9f
                drawTableRowLayouts(layouts, widths, h, head && firstPart)
                val next = Array(rest.size) { c ->
                    val sl = layouts[c]
                    if (take[c] >= sl.lineCount) "" else rest[c].substring(sl.getLineStart(take[c])).trimStart('\n', ' ')
                }
                rest = next
                firstPart = false
                if (rest.all { it.isBlank() }) return
                newPage()
                if (table.hasHeader && row > 0) drawTableRow(table, 0, widths, head = true)
            }
        }

        private fun drawTableRow(table: LogTable, row: Int, widths: FloatArray, head: Boolean) {
            val tp = if (head) pCellHead else pCell
            val layouts = (0 until table.cols).map { c -> layout(tp, table.cell(row, c), widths[c] - 8f, 1.25f) }
            val h = layouts.maxOf { it.height } + 9f
            drawTableRowLayouts(layouts, widths, h, head)
        }

        private fun drawTableRowLayouts(
            layouts: List<StaticLayout>,
            widths: FloatArray,
            h: Float,
            head: Boolean
        ) {
            val c = canvas
            var x = MARGIN_X
            if (!dry && c != null) {
                boxPaint.color = LINE
                for (i in layouts.indices) {
                    if (head) {
                        fillPaint.color = 0xFFF1F5FF.toInt()
                        c.drawRect(x, y, x + widths[i], y + h, fillPaint)
                    }
                    c.drawRect(x, y, x + widths[i], y + h, boxPaint)
                    c.save()
                    c.clipRect(x + 1f, y + 1f, x + widths[i] - 1f, y + h - 1f)
                    c.translate(x + 4f, y + 4f)
                    layouts[i].draw(c)
                    c.restore()
                    x += widths[i]
                }
            }
            y += h
        }

        private fun tableWidths(t: LogTable): FloatArray {
            val cols = t.cols
            val raw = FloatArray(cols) { c ->
                val longest = t.cells.mapNotNull { row -> row.getOrNull(c) }
                    .maxByOrNull { pCell.measureText(it) } ?: ""
                (pCell.measureText(longest) + 10f).coerceIn(52f, 260f)
            }
            val sum = raw.sum().coerceAtLeast(1f)
            return FloatArray(cols) { raw[it] * CONTENT_W / sum }
        }
    }
}
