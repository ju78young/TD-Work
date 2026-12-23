package com.ju78young.tdworklog

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.LogTable
import com.ju78young.tdworklog.data.ManualDraft
import com.ju78young.tdworklog.data.ManualFile
import com.ju78young.tdworklog.data.ManualPhoto
import com.ju78young.tdworklog.data.SaveException
import com.ju78young.tdworklog.util.AttachmentStore
import com.ju78young.tdworklog.util.ImageStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowToast
import java.io.File

/**
 * v1.1.8 저장 안정성 —
 * 일지·사진·표·첨부를 한 트랜잭션으로 저장하고, 실패하면 전부 되돌리며,
 * 저장 버튼을 두 번 눌러도 중복 저장하지 않고, 실패하면 화면을 닫지 않고 이유를 알려 주는지 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "ko-rKR-w360dp-h800dp-xxhdpi")
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class SaveReliabilityTest {

    private lateinit var ctx: Context
    private lateinit var db: LogDb

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        LogDb.resetForTest()
        ctx.deleteDatabase("td_worklog.db")
        db = LogDb.get(ctx)
    }

    @After
    fun tearDown() {
        LogDb.resetForTest()
    }

    private fun draft(
        entry: LogEntry,
        photos: List<ManualPhoto> = emptyList(),
        tables: List<LogTable> = emptyList(),
        files: List<ManualFile> = emptyList(),
        removedPhotos: List<Long> = emptyList(),
        removedAttachments: List<Long> = emptyList()
    ) = ManualDraft(entry, photos, tables, files, removedPhotos, removedAttachments)

    // ------------------------------------------------------------------ DB 트랜잭션

    @Test
    fun `saveManual 은 일지와 사진·표·첨부를 한 번에 저장한다`() {
        val id = db.saveManual(
            draft(
                entry = LogEntry(title = "트랜잭션 시험", category = "트러블슈팅", date = "2026-12-23", symptom = "증상", contactId = 0),
                photos = listOf(
                    ManualPhoto(0, false, "p_tx_1.jpg", "첫 사진"),
                    ManualPhoto(0, false, "p_tx_2.jpg", "둘째 사진")
                ),
                tables = listOf(
                    LogTable(title = "IP 표", pos = 0, hasHeader = true, cells = listOf(listOf("장비", "IP"), listOf("SW-A", "10.0.0.5")))
                ),
                files = listOf(ManualFile(0, "도면.pdf", "application/pdf", 2048, "도면.pdf"))
            )
        )
        assertTrue(id > 0)
        val e = db.get(id)!!
        assertEquals("트랜잭션 시험", e.title)
        assertEquals("증상", e.symptom)
        val photos = db.photos(id)
        assertEquals(listOf("첫 사진", "둘째 사진"), photos.map { it.caption })
        assertEquals(listOf(0, 1), photos.map { it.sortOrder })
        assertEquals("10.0.0.5", db.tables(id).single().cell(1, 1))
        assertEquals("도면.pdf", db.attachments(id).single().name)
        assertEquals(2, e.photoCount)
    }

    @Test
    fun `사진 저장이 실패하면 일지도 남지 않고 사진 파일도 지워지지 않는다`() {
        val keep = File(ImageStore.photosDir(ctx), "p_keep.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        // photos 의 id 99999 는 이 매뉴얼 사진이 아니다 → 저장이 도중에 거부된다
        var failed: Throwable? = null
        try {
            db.saveManual(
                draft(
                    entry = LogEntry(title = "되돌리기 시험", category = "기타", date = "2026-12-23"),
                    photos = listOf(
                        ManualPhoto(0, false, "p_keep.jpg", "새 사진"),
                        ManualPhoto(99999, false, "p_other.jpg", "없는 사진")
                    )
                )
            )
        } catch (t: Throwable) {
            failed = t
        }
        assertTrue("실패해야 한다: $failed", failed is SaveException)
        assertTrue("일지가 되돌려지지 않았다", db.list("", Categories.ALL).isEmpty())
        assertTrue("사진 행이 남았다", db.photos(1).isEmpty())
        assertEquals("되돌릴 때도 사진 파일은 지우지 않는다", true, keep.exists())
        assertEquals(0, db.counts().third)
        assertEquals(0, db.counts().first)
    }

    @Test
    fun `없는 매뉴얼을 수정 저장하면 실패하고 아무 행도 바뀌지 않는다`() {
        val other = db.insert(LogEntry(title = "다른 매뉴얼", category = "기타"))
        var failed: Throwable? = null
        try {
            db.saveManual(
                draft(
                    entry = LogEntry(id = 424242, title = "고친 제목", category = "기타", date = "2026-12-23"),
                    photos = listOf(ManualPhoto(0, false, "p_x.jpg", "사진"))
                )
            )
        } catch (t: Throwable) {
            failed = t
        }
        assertTrue(failed is SaveException)
        assertTrue(failed!!.message!!.contains("찾을 수 없습니다"))
        assertTrue(db.photos(424242).isEmpty())
        assertEquals("다른 매뉴얼", db.get(other)!!.title)
    }

    @Test
    fun `지우기로 한 사진은 저장이 끝난 뒤에만 파일을 지운다`() {
        val id = db.insert(LogEntry(title = "사진 삭제 시험", category = "기타"))
        val photoFile = File(ImageStore.photosDir(ctx), "p_del.jpg").apply { writeBytes(byteArrayOf(1, 2)) }
        val pid = db.addPhoto(id, false, "p_del.jpg", "지울 사진")
        val src = File(ctx.cacheDir, "del.txt").apply { writeText("첨부") }
        val imported = AttachmentStore.importFile(ctx, src, "지울첨부.txt")!!
        val aid = db.addAttachment(id, imported.name, imported.mime, imported.size, imported.path)
        val attachFile = AttachmentStore.fileFor(ctx, imported.path)
        assertTrue(photoFile.exists() && attachFile.exists())

        // 일단 실패하는 저장(매뉴얼 id 를 바꿔치워 실패) — 지우기로 한 파일이 그대로 있어야 한다
        var failed: Throwable? = null
        try {
            db.saveManual(
                draft(
                    entry = LogEntry(id = 999999, title = "없는 매뉴얼", category = "기타"),
                    removedPhotos = listOf(pid),
                    removedAttachments = listOf(aid)
                )
            )
        } catch (t: Throwable) {
            failed = t
        }
        assertTrue(failed != null)
        assertTrue("되돌렸는데 사진 파일이 지워졌다", photoFile.exists())
        assertTrue("되돌렸는데 첨부 파일이 지워졌다", attachFile.exists())
        assertEquals(1, db.photos(id).size)
        assertEquals(1, db.attachments(id).size)

        // 이번에는 제대로 저장 — 이제는 행과 파일이 모두 지워진다
        db.saveManual(
            draft(
                entry = LogEntry(id = id, title = "사진 삭제 시험", category = "기타"),
                removedPhotos = listOf(pid),
                removedAttachments = listOf(aid)
            )
        )
        assertTrue(db.photos(id).isEmpty())
        assertTrue(db.attachments(id).isEmpty())
        assertFalse("커밋 뒤에는 사진 파일이 지워져야 한다", photoFile.exists())
        assertFalse("커밋 뒤에는 첨부 파일이 지워져야 한다", attachFile.exists())
        assertNotNull(db.get(id))
    }

    @Test
    fun `매뉴얼과 명함을 지우면 성공 여부를 돌려주고 남은 행을 정리한다`() {
        val cid = db.insertContact(ContactPerson(name = "홍길동", phone = "010-0000-0000"))
        val id = db.insert(LogEntry(title = "지울 매뉴얼", category = "기타", contactId = cid))
        assertTrue(db.delete(id))
        assertNull(db.get(id))
        assertFalse("없는 매뉴얼을 또 지우면 false", db.delete(id))

        val cid2 = db.insertContact(ContactPerson(name = "김철수"))
        val e2 = db.insert(LogEntry(title = "남을 매뉴얼", category = "기타", contactId = cid2))
        assertTrue(db.deleteContact(cid2))
        assertNull(db.contact(cid2))
        assertEquals("담당자 없음", 0L, db.get(e2)!!.contactId)
        assertFalse(db.deleteContact(cid2))
    }

    // ------------------------------------------------------------------ 수정 화면

    private fun findText(root: View, text: String): TextView? {
        if (root is TextView && root.text?.toString() == text) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) findText(root.getChildAt(i), text)?.let { return it }
        }
        return null
    }

    private fun findEdit(root: View, hint: String): EditText? {
        if (root is EditText && root.hint?.toString() == hint) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) findEdit(root.getChildAt(i), hint)?.let { return it }
        }
        return null
    }

    @Test
    fun `저장 버튼을 두 번 빨리 눌러도 매뉴얼은 하나만 생긴다`() {
        val activity = Robolectric.buildActivity(EditActivity::class.java).setup().get()
        findEdit(activity.window.decorView, "예) W/B-2 리피터 고장 시 대체 조치")!!.setText("두 번 눌러도 하나")
        val save = findText(activity.window.decorView, "저장")!!
        save.performClick()
        save.performClick()
        save.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val all = db.list("", Categories.ALL)
        assertEquals("매뉴얼이 하나만 있어야 한다: ${all.map { it.title }}", 1, all.size)
        assertEquals("두 번 눌러도 하나", all.single().title)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `저장이 실패하면 화면을 닫지 않고 원인과 다시 시도를 보여 준다`() {
        val id = db.insert(LogEntry(title = "사라질 매뉴얼", category = "기타", date = "2026-12-23"))
        val activity = Robolectric.buildActivity(
            EditActivity::class.java,
            Intent().putExtra(EditActivity.EXTRA_ID, id)
        ).setup().get()
        // 화면을 연 뒤 다른 곳에서 매뉴얼이 지워진 상황
        db.delete(id)

        findText(activity.window.decorView, "저장")!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse("저장이 실패했는데 화면이 닫혔다", activity.isFinishing)
        val dialog: AlertDialog? = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("실패 안내 창이 없다", dialog)
        val message = (dialog!!.findViewById(android.R.id.message) as? TextView)?.text?.toString() ?: ""
        assertTrue("원인이 보여야 한다: $message", message.contains("찾을 수 없습니다"))
        assertTrue("입력이 남아 있다는 안내가 있어야 한다", message.contains("그대로 남아"))
        assertTrue("다시 시도 버튼이 있어야 한다", dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.text?.toString() == "다시 시도")

        // 다시 시도 — 여전히 실패해도 앱이 죽지 않고 같은 안내를 다시 보여 준다
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(activity.isFinishing)
        assertNotNull(ShadowAlertDialog.getLatestAlertDialog())
        // 입력한 제목이 그대로 남아 있다
        assertEquals("사라질 매뉴얼", findEdit(activity.window.decorView, "예) W/B-2 리피터 고장 시 대체 조치")!!.text.toString())
    }

    @Test
    fun `매뉴얼이 이미 없으면 수정 화면은 안내하고 닫힌다`() {
        val activity = Robolectric.buildActivity(
            EditActivity::class.java,
            Intent().putExtra(EditActivity.EXTRA_ID, 987654L)
        ).setup().get()
        assertTrue(activity.isFinishing)
        val toast = ShadowToast.getTextOfLatestToast() ?: ""
        assertTrue("안내가 보여야 한다: $toast", toast.contains("찾을 수 없습니다"))
    }

    @Test
    fun `저장하면 제목·분류·날짜·본문이 그대로 저장되고 수정 화면을 다시 열면 그대로다`() {
        val activity = Robolectric.buildActivity(EditActivity::class.java).setup().get()
        val root = activity.window.decorView
        findEdit(root, "예) W/B-2 리피터 고장 시 대체 조치")!!.setText("긴 문서 시험")
        findEdit(root, "예) 052 생방송 중 프롬프터 글씨가 안 보임")!!.setText("줄1\n".repeat(400) + "끝 줄")
        findEdit(root, "모르면 비워 두세요")!!.setText("원인")
        findEdit(root, "이렇게 했다 (사진 설명과 별개로 글로 적는 조치)")!!.setText("조치")
        findEdit(root, "그 밖에 기억해 둘 것")!!.setText("메모")
        // 분류 칩 하나 고르기
        findText(root, "스위처")!!.performClick()
        findText(root, "저장")!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val saved = db.list("", Categories.ALL).single()
        assertEquals("긴 문서 시험", saved.title)
        assertEquals("스위처", saved.category)
        assertEquals(400 + 1, saved.symptom.split("\n").size)
        assertTrue(saved.symptom.endsWith("끝 줄"))
        assertEquals("원인", saved.cause)
        assertEquals("조치", saved.action)
        assertEquals("메모", saved.memo)

        // 다시 열어도 그대로다
        val edit2 = Robolectric.buildActivity(
            EditActivity::class.java,
            Intent().putExtra(EditActivity.EXTRA_ID, saved.id)
        ).setup().get()
        assertEquals("긴 문서 시험", findEdit(edit2.window.decorView, "예) W/B-2 리피터 고장 시 대체 조치")!!.text.toString())
        assertTrue(findEdit(edit2.window.decorView, "예) 052 생방송 중 프롬프터 글씨가 안 보임")!!.text.toString().endsWith("끝 줄"))
    }
}
