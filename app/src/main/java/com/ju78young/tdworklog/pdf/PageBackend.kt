package com.ju78young.tdworklog.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale
import kotlin.math.max

/**
 * PDF 쪽을 받아 두는 곳. 기본은 안드로이드 `android.graphics.pdf.PdfDocument` 로 벡터 글자를 쓰고,
 * 그 기능이 없는 환경(일부 테스트 런타임·아주 오래된 기기)에서는 쪽을 그림으로 그려 PDF 에 담는
 * [RasterBackend] 로 대신한다. 두 경우 모두 같은 그리기 코드([PdfExporter])를 쓴다.
 */
interface PageBackend {
    /** 새 쪽을 열고 그 Canvas 를 준다. 좌표계는 A4 포인트(595×842) 그대로다. */
    fun openPage(): Canvas

    /** 지금 쪽을 마감한다. */
    fun endPage()

    /** 만든 PDF 를 out 에 쓴다. */
    fun writeTo(out: OutputStream)
}

/** 안드로이드 기본 PDF 문서 — 글자가 벡터라 확대해도 깨지지 않고 파일이 작다. */
class PdfDocumentBackend(private val pageW: Int, private val pageH: Int) : PageBackend {

    private val doc = PdfDocument()
    private var page: PdfDocument.Page? = null

    override fun openPage(): Canvas {
        val info = PdfDocument.PageInfo.Builder(pageW, pageH, doc.pages.size + 1).create()
        val p = doc.startPage(info)
        page = p
        return p.canvas
    }

    override fun endPage() {
        val p = page ?: return
        doc.finishPage(p)
        page = null
    }

    override fun writeTo(out: OutputStream) {
        doc.writeTo(out)
        doc.close()
    }

    companion object {
        /** 이 기기에서 PdfDocument 를 쓸 수 있는지 확인한다(안 되면 null). */
        fun createIfAvailable(pageW: Int, pageH: Int): PdfDocumentBackend? = try {
            val probe = PdfDocument()
            val info = PdfDocument.PageInfo.Builder(pageW, pageH, 1).create()
            val p = probe.startPage(info)
            probe.finishPage(p)
            probe.close()
            PdfDocumentBackend(pageW, pageH)
        } catch (t: Throwable) {
            null
        }
    }
}

/**
 * 쪽을 그림(JPEG)으로 그려 PDF 에 담는다. `PdfDocument` 가 없는 환경에서도 진짜 PDF 파일이 나온다.
 * A4 150dpi 로 그리므로 인쇄·확대에도 무리가 없다.
 */
class RasterBackend(
    private val pageW: Int,
    private val pageH: Int,
    private val dpi: Int = 168
) : PageBackend {

    private class Shot(val jpeg: ByteArray, val w: Int, val h: Int)

    private val scale = dpi / 72f
    private val shots = ArrayList<Shot>()
    private var bitmap: Bitmap? = null

    override fun openPage(): Canvas {
        val b = Bitmap.createBitmap(
            max(1, (pageW * scale).toInt()),
            max(1, (pageH * scale).toInt()),
            Bitmap.Config.ARGB_8888
        )
        val c = Canvas(b)
        c.drawColor(Color.WHITE)
        c.scale(scale, scale)
        bitmap = b
        return c
    }

    override fun endPage() {
        val b = bitmap ?: return
        val bytes = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 92, bytes)
        shots += Shot(bytes.toByteArray(), b.width, b.height)
        b.recycle()
        bitmap = null
    }

    override fun writeTo(out: OutputStream) {
        val objects = ArrayList<ByteArray>()
        val kids = (0 until shots.size).joinToString(" ") { "${3 + it * 3} 0 R" }
        objects += ascii("<< /Type /Catalog /Pages 2 0 R >>")
        objects += ascii("<< /Type /Pages /Count ${shots.size} /Kids [ $kids ] >>")

        for ((i, shot) in shots.withIndex()) {
            val pageNo = 3 + i * 3
            val contentNo = pageNo + 1
            val imageNo = pageNo + 2

            objects += ascii(
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $pageW $pageH] " +
                    "/Resources << /XObject << /Im0 $imageNo 0 R >> >> /Contents $contentNo 0 R >>"
            )
            val content = "q $pageW 0 0 $pageH 0 0 cm /Im0 Do Q"
            objects += ascii("<< /Length ${content.length} >>\nstream\n$content\nendstream")

            val head = "<< /Type /XObject /Subtype /Image /Width ${shot.w} /Height ${shot.h} " +
                "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode " +
                "/Length ${shot.jpeg.size} >>\nstream\n"
            val imageObj = ByteArrayOutputStream().apply {
                write(ascii(head))
                write(shot.jpeg)
                write(ascii("\nendstream"))
            }.toByteArray()
            objects += imageObj
        }

        val file = ByteArrayOutputStream()
        file.write(ascii("%PDF-1.4\n"))
        file.write(byteArrayOf(0x25, 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), 0x0A))

        val offsets = IntArray(objects.size + 1)
        for ((i, body) in objects.withIndex()) {
            offsets[i + 1] = file.size()
            file.write(ascii("${i + 1} 0 obj\n"))
            file.write(body)
            file.write(ascii("\nendobj\n"))
        }
        val xref = file.size()
        file.write(ascii("xref\n0 ${objects.size + 1}\n"))
        file.write(ascii("0000000000 65535 f \n"))
        for (i in 1..objects.size) {
            file.write(ascii(String.format(Locale.US, "%010d 00000 n \n", offsets[i])))
        }
        file.write(
            ascii(
                "trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n" +
                    "startxref\n$xref\n%%EOF\n"
            )
        )
        out.write(file.toByteArray())
    }

    private fun ascii(s: String): ByteArray = s.toByteArray(Charsets.ISO_8859_1)
}
