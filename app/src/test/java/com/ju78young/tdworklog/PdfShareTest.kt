package com.ju78young.tdworklog

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.data.LogAttachment
import com.ju78young.tdworklog.pdf.PdfSave
import com.ju78young.tdworklog.util.AttachmentStore
import com.ju78young.tdworklog.util.FileOpener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 공유할 때 첨부 파일까지 어떻게 보낼지 물어보는 흐름.
 * - 첨부가 없으면 그대로 PDF 만
 * - 첨부가 있으면 ①PDF만 ②ZIP 묶음(카톡 추천) ③여러 파일 각각(메일·드라이브) 세 가지
 * - ZIP 은 캐시에 「제목_날짜.zip」으로 만들고 파일 이름이 깨지지 않는 UTF-8 ZIP 으로 쓴다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PdfShareTest {

    private lateinit var ctx: android.content.Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        AttachmentStore.dir(ctx).deleteRecursively()
        AttachmentStore.dir(ctx).mkdirs()
        resetFileProviderCache()
    }

    /**
     * Robolectric 은 시험마다 앱 폴더를 새로 만드는데, androidx FileProvider 는 경로 표를
     * 정적으로 캐시해 두어 앞 시험의 폴더가 남는다. 실제 기기에는 없는 문제이므로 시험에서만 비운다.
     */
    private fun resetFileProviderCache() {
        runCatching {
            val f = FileProvider::class.java.getDeclaredField("sCache")
            f.isAccessible = true
            (f.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    private fun activity() = Robolectric.buildActivity(MainActivity::class.java).setup().get()

    private fun pdfFile(activity: MainActivity): File =
        File(PdfSave.dir(activity), "TD업무일지_2026-12-10_스위처고장.pdf").apply { writeText("%PDF-1.4\n%") }

    private fun attachment(activity: MainActivity, name: String = "자료.xlsx"): LogAttachment {
        val src = File(activity.cacheDir, "src_$name").apply { writeBytes(ByteArray(1024) { 5 }) }
        val imported = AttachmentStore.importFile(activity, src, name)!!
        return LogAttachment(
            id = 1,
            entryId = 1,
            name = imported.name,
            mime = imported.mime,
            size = imported.size,
            path = imported.path
        )
    }

    @Test
    fun `PDF와 첨부를 함께 보내는 인텐트는 SEND_MULTIPLE 과 ClipData 를 갖는다`() {
        val a = activity()
        val pdf = pdfFile(a)
        val att = attachment(a)
        val attFile = AttachmentStore.fileFor(a, att.path)

        val intent = FileOpener.multipleSendIntent(
            a,
            listOf(
                FileOpener.ShareFile(pdf, "application/pdf"),
                FileOpener.ShareFile(attFile, att.mime)
            )
        )
        assertNotNull(intent)
        intent!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, intent.action)
        val stream = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
        assertEquals(2, stream!!.size)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(2, intent.clipData!!.itemCount)
        // PDF 와 XLSX 가 섞였으니 형식은 전체(*/*)
        assertEquals("*/*", intent.type)
    }

    @Test
    fun `모두 PDF 면 형식이 PDF 로 나간다`() {
        val a = activity()
        val pdf1 = pdfFile(a)
        val pdf2 = File(PdfSave.dir(a), "둘째.pdf").apply { writeText("%PDF-1.4") }
        val intent = FileOpener.multipleSendIntent(
            a,
            listOf(FileOpener.ShareFile(pdf1, "application/pdf"), FileOpener.ShareFile(pdf2, "application/pdf"))
        )!!
        assertEquals("application/pdf", intent.type)
        assertEquals(2, intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)!!.size)
    }

    @Test
    fun `파일이 없으면 함께 보내기 인텐트를 만들지 않는다`() {
        val a = activity()
        val gone = File(a.cacheDir, "없는파일.pdf")
        assertNull(FileOpener.multipleSendIntent(a, listOf(FileOpener.ShareFile(gone, "application/pdf"))))
    }

    @Test
    fun `첨부가 없으면 묻지 않고 바로 PDF 만 공유한다`() {
        val a = activity()
        val pdf = pdfFile(a)
        PdfSave.shareWithAttachments(a, pdf, emptyList())
        assertNull("첨부가 없으면 선택창을 띄우지 않는다", ShadowAlertDialog.getLatestAlertDialog())
        val chooser = shadowOf(a).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val inner = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertEquals("application/pdf", inner.type)
    }

    @Test
    fun `첨부가 있으면 PDF만·ZIP 묶음·각각 세 가지를 물어본다`() {
        val a = activity()
        val pdf = pdfFile(a)
        val att = attachment(a)

        PdfSave.shareWithAttachments(a, pdf, listOf(att))
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("첨부가 있으면 무엇을 보낼지 물어야 한다", dialog)
        val list = dialog!!.listView
        assertEquals(3, list.adapter.count)
        val labels = (0 until 3).map { list.adapter.getItem(it).toString() }
        assertTrue(labels.toString(), labels[0].contains("PDF만"))
        assertTrue(labels.toString(), labels[1].contains("ZIP") && labels[1].contains("카톡"))
        assertTrue(labels.toString(), labels[2].contains("각각"))
    }

    @Test
    fun `ZIP 묶음은 제목_날짜 이름으로 PDF와 첨부를 UTF-8 이름 그대로 담는다`() {
        val a = activity()
        val pdf = pdfFile(a)
        val att1 = attachment(a, "방송계획.xlsx")
        val att2 = attachment(a, "품의서.hwp")

        val zip = PdfSave.buildZip(a, pdf, listOf(att1, att2))
        assertNotNull("ZIP 을 만들지 못했다", zip)
        zip!!
        assertTrue("이름이 PDF 이름에서 와야 한다: ${zip.name}", zip.name.startsWith("TD업무일지_2026-12-10_스위처고장"))
        assertTrue(zip.name.endsWith(".zip"))
        assertTrue(zip.length() > 0)

        val names = ArrayList<String>()
        ZipInputStream(zip.inputStream()).use { zin ->
            var e = zin.nextEntry
            while (e != null) {
                names += e.name
                zin.closeEntry()
                e = zin.nextEntry
            }
        }
        assertEquals(names.toString(), 3, names.size)
        assertTrue(names.toString(), names.contains(pdf.name))
        assertTrue(names.toString(), names.contains("방송계획.xlsx"))
        assertTrue(names.toString(), names.contains("품의서.hwp"))
    }

    @Test
    fun `ZIP 묶음 공유는 application zip 하나로 나간다`() {
        val a = activity()
        val pdf = pdfFile(a)
        val att = attachment(a)

        assertTrue(PdfSave.onShareChoice(a, 1, pdf, listOf(att)))
        val chooser = shadowOf(a).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val inner = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertEquals("application/zip", inner.type)
    }

    @Test
    fun `여러 파일 각각 공유는 SEND_MULTIPLE 로 나간다`() {
        val a = activity()
        val pdf = pdfFile(a)
        val att1 = attachment(a, "a.pdf")
        val att2 = attachment(a, "b.docx")

        assertTrue(PdfSave.onShareChoice(a, 2, pdf, listOf(att1, att2)))
        val chooser = shadowOf(a).nextStartedActivity
        val inner = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, inner.action)
        assertEquals(3, inner.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)!!.size)
    }

    @Test
    fun `PDF만 공유를 고르면 PDF 하나만 보낸다`() {
        val a = activity()
        val pdf = pdfFile(a)
        val att = attachment(a)

        PdfSave.onShareChoice(a, 0, pdf, listOf(att))
        val chooser = shadowOf(a).nextStartedActivity
        val inner = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertEquals("application/pdf", inner.type)
    }
}
