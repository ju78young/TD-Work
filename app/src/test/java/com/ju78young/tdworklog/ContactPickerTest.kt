package com.ju78young.tdworklog

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.util.ImageStore
import java.io.File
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowAlertDialog

/**
 * v1.1.7 명함 고르기 창 — 텍스트 한 줄 목록이 아니라 「명함」 화면처럼 사진·이름·소속·연락처·메모가
 * 카드로 구분되고, 검색으로 걸러지고, 카드를 누르면 그 명함이 매뉴얼 담당자로 붙는지 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "ko-rKR-w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ContactPickerTest {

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

    private fun sampleJpeg(name: String): String {
        val bmp = Bitmap.createBitmap(640, 400, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF334455.toInt())
        val p = Paint().apply { color = 0xFFEEDD66.toInt() }
        c.drawRect(40f, 40f, 600f, 200f, p)
        File(ImageStore.photosDir(ctx), name).outputStream().use {
            bmp.compress(Bitmap.CompressFormat.JPEG, 88, it)
        }
        bmp.recycle()
        return name
    }

    /** 사진 있는 명함 하나 + 사진 없는 명함 하나 */
    private fun seedContacts() {
        db.insertContact(
            ContactPerson(
                name = "홍길동",
                organization = "한국방송장비",
                title = "과장",
                phone = "010-1234-5678",
                email = "hong@example.com",
                memo = "스위처·프롬프터 장비 담당",
                photoPath = sampleJpeg("pick_card.jpg")
            )
        )
        db.insertContact(
            ContactPerson(
                name = "김철수",
                organization = "서버테크",
                title = "대리",
                phone = "010-9999-0000",
                email = "kim@example.com",
                memo = "영상 서버 담당"
            )
        )
    }

    private fun layout(activity: Activity) {
        val decor: View = activity.window.decorView
        val w = activity.resources.displayMetrics.widthPixels
        val h = activity.resources.displayMetrics.heightPixels
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        decor.layout(0, 0, w, h)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** 명함 고르기 창을 열고, 그 창의 화면 뿌리를 돌려준다 */
    private fun openPicker(activity: EditActivity): View {
        layout(activity)
        val trigger = findByDescription(activity.window.decorView, "명함 고르기")
        assertNotNull("매뉴얼 작성 화면에 명함 고르기 칸이 없다", trigger)
        trigger!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("명함 고르기 창을 띄우지 않았다", dialog)
        val root = dialogRoot(dialog!!)
        layoutView(root)
        return root
    }

    private fun dialogRoot(dialog: AlertDialog): View {
        val decor = dialog.window?.decorView
        assertNotNull("명함 고르기 창의 화면을 찾지 못했다", decor)
        return decor!!
    }

    /** 다이얼로그 창은 화면 크기로 재면 안 되고 자기 폭(화면의 92%)으로 잰다 */
    private fun layoutView(root: View) {
        val w = ctx.resources.displayMetrics.widthPixels
        val h = ctx.resources.displayMetrics.heightPixels
        val dialogWidth = (w * 0.92f).toInt()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(dialogWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST)
        )
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun findByDescription(root: View, description: String): View? {
        var found: View? = null
        fun walk(v: View) {
            if (found != null) return
            if (v.contentDescription?.toString() == description) found = v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return found
    }

    private fun findTagged(root: View, tag: String): View? {
        var found: View? = null
        fun walk(v: View) {
            if (found != null) return
            if (v.tag == tag) found = v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return found
    }

    private fun findEdit(root: View, description: String): EditText? =
        findByDescription(root, description) as? EditText

    private fun imageViews(root: View): List<ImageView> {
        val out = ArrayList<ImageView>()
        fun walk(v: View) {
            if (v is ImageView) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun allTexts(root: View): List<String> {
        val out = ArrayList<String>()
        fun walk(v: View) {
            if (v is TextView) v.text?.toString()?.let { out += it }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun countTexts(root: View, value: String): Int = allTexts(root).count { it.trim() == value }

    // ------------------------------------------------------------------ 카드 표시

    @Test
    fun `명함 고르기 창이 이름·소속·연락처·메모를 카드로 나눠 보여 준다`() {
        seedContacts()
        val activity = Robolectric.buildActivity(EditActivity::class.java).setup().get()
        val root = openPicker(activity)

        val texts = allTexts(root)
        // 사람마다 이름·소속·직책·전화·이메일·메모가 따로 줄로 보인다
        assertTrue("이름이 없다: $texts", texts.contains("홍길동"))
        assertTrue("소속·직책이 없다: $texts", texts.contains("한국방송장비 · 과장"))
        assertTrue("전화번호가 없다: $texts", texts.contains("010-1234-5678"))
        assertTrue("이메일이 없다: $texts", texts.contains("hong@example.com"))
        assertTrue("메모(담당 장비)가 없다: $texts", texts.contains("스위처·프롬프터 장비 담당"))
        assertTrue("전화 줄 이름표가 없다: $texts", texts.contains("전화"))
        assertTrue("이메일 줄 이름표가 없다: $texts", texts.contains("이메일"))
        assertTrue("두 번째 명함이 없다: $texts", texts.contains("김철수"))
        assertTrue("명함 건수가 없다: $texts", texts.any { it.startsWith("명함 2건") })

        // 한 줄 텍스트 목록이 아니라 카드(테두리 있는 상자)로 그린다
        val hongCard = findByDescription(root, "명함 홍길동 선택")
        assertNotNull("홍길동 명함 카드를 찾지 못했다", hongCard)
        assertTrue("카드를 눌러도 반응이 없다", hongCard!!.isClickable)
        assertTrue(
            "카드가 손가락으로 누르기 좋은 높이여야 한다",
            hongCard.height >= ctx.resources.displayMetrics.density.toInt() * 56
        )
        assertNotNull("사진 있는 명함에 사진 썸네일이 없다", findByDescription(root, "홍길동 명함 사진"))
        assertNull("사진 없는 명함에 빈 사진 칸이 생겼다", findByDescription(root, "김철수 명함 사진"))
        assertEquals(
            "사진 썸네일은 사진이 있는 명함에만 한 장",
            1,
            imageViews(root).count { it.contentDescription?.toString()?.endsWith("명함 사진") == true }
        )

        // 목록 위에 「명함 없음」, 아래에 「명함 관리 · 추가」
        assertNotNull("명함 없음 선택 칸이 없다", findByDescription(root, "명함 없음 선택"))
        assertTrue("명함 관리 버튼이 없다", texts.contains("＋ 명함 관리 · 추가"))
        val search = findEdit(root, "명함 선택 검색")
        assertNotNull("검색창이 없다", search)
        assertFalse("창을 열자마자 검색창에 초점이 가 키보드가 목록을 가린다", search!!.isFocused)
        assertEquals("모르는 명함이 섞였다", 2, texts.count { it == "홍길동" || it == "김철수" })
    }

    @Test
    fun `지금 붙어 있는 명함에만 선택됨 표시가 붙는다`() {
        seedContacts()
        val hongId = db.searchContacts("홍길").single().id
        // 담당자를 붙인 채로 매뉴얼 수정 화면을 연다
        val entryId = db.insert(
            com.ju78young.tdworklog.data.LogEntry(
                title = "스위처 PGM 먹통",
                category = "트러블슈팅",
                date = "2026-12-15",
                contactId = hongId
            )
        )
        val activity = Robolectric.buildActivity(
            EditActivity::class.java,
            android.content.Intent().putExtra(EditActivity.EXTRA_ID, entryId)
        ).setup().get()
        val root = openPicker(activity)

        assertEquals("선택됨 표시가 한 곳이어야 한다", 1, countTexts(root, "선택됨"))
        val texts = allTexts(root)
        assertTrue("매뉴얼에 붙은 이름이 안 보인다", texts.contains("홍길동"))
        assertFalse("명함 없음이 선택된 것으로 나온다", countTexts(root, "선택됨") > 1)
    }

    // ------------------------------------------------------------------ 검색

    @Test
    fun `검색어를 넣으면 명함 카드가 바로 걸러진다`() {
        seedContacts()
        val activity = Robolectric.buildActivity(EditActivity::class.java).setup().get()
        val root = openPicker(activity)

        val search = findEdit(root, "명함 선택 검색")!!
        assertEquals("검색창 안내문", "이름·소속·직책·전화·메모 검색", search.hint?.toString())
        assertTrue(
            "검색창이 손가락으로 누르기 좋은 높이여야 한다",
            search.minHeight >= ctx.resources.displayMetrics.density.toInt() * 48
        )

        search.setText("서버")
        shadowOf(Looper.getMainLooper()).idle()
        layoutView(root)
        val filtered = allTexts(root)
        assertTrue("찾은 명함이 없다: $filtered", filtered.contains("김철수"))
        assertFalse("걸러지지 않은 명함이 남았다: $filtered", filtered.contains("홍길동"))
        assertNull(findByDescription(root, "명함 홍길동 선택"))
        assertTrue("검색 건수가 없다: $filtered", filtered.any { it.startsWith("「서버」 검색 1건") })

        search.setText("없는이름")
        shadowOf(Looper.getMainLooper()).idle()
        layoutView(root)
        val none = allTexts(root)
        assertTrue("빈 결과 안내가 없다: $none", none.any { it.contains("맞는 명함이 없습니다") })

        // 검색어를 지우면 전체 명함이 다시 나온다
        search.setText("")
        shadowOf(Looper.getMainLooper()).idle()
        layoutView(root)
        val all = allTexts(root)
        assertTrue(all.contains("홍길동"))
        assertTrue(all.contains("김철수"))
    }

    @Test
    fun `명함이 많으면 목록이 창 안에서 굴러간다`() {
        repeat(12) { i -> db.insertContact(ContactPerson(name = "담당자$i", organization = "업체$i")) }
        val activity = Robolectric.buildActivity(EditActivity::class.java).setup().get()
        val root = openPicker(activity)

        val h = ctx.resources.displayMetrics.heightPixels
        assertTrue("창이 화면 밖으로 나간다: ${root.measuredHeight} > $h", root.measuredHeight <= h)
        assertTrue("명함 건수가 안 보인다", allTexts(root).any { it.startsWith("명함 12건") })

        val scroll = findTagged(root, "명함 목록") as? android.widget.ScrollView
        assertNotNull("명함 목록 스크롤 상자가 없다", scroll)
        val listHeight = scroll!!.getChildAt(0).measuredHeight
        assertTrue("명함이 많으면 목록이 창 높이를 넘어 굴러가야 한다: $listHeight / ${scroll.height}", listHeight > scroll.height)
        assertNotNull("마지막 명함이 목록에 없다", findByDescription(root, "명함 담당자11 선택"))
    }

    // ------------------------------------------------------------------ 선택 반영

    @Test
    fun `카드를 누르면 그 명함이 담당자로 붙고 창이 닫힌다`() {
        seedContacts()
        val activity = Robolectric.buildActivity(EditActivity::class.java).setup().get()
        val root = openPicker(activity)

        findByDescription(root, "명함 김철수 선택")!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertFalse("카드를 골랐으면 창이 닫혀야 한다", dialog!!.isShowing)

        layout(activity)
        val shown = allTexts(activity.window.decorView)
        assertTrue("고른 명함이 칸에 반영되지 않았다: $shown", shown.any { it.startsWith("김철수 · ") })
        assertTrue("소속·연락처가 함께 보여야 한다: $shown", shown.any { it.contains("서버테크 · 대리") })

        // 다시 열면 그 명함에 「선택됨」 이 붙어 있다
        val again = openPicker(activity)
        assertEquals(1, countTexts(again, "선택됨"))
    }

    @Test
    fun `명함 없음을 누르면 담당자를 비운다`() {
        seedContacts()
        val kimId = db.searchContacts("김철").single().id
        val entryId = db.insert(
            com.ju78young.tdworklog.data.LogEntry(
                title = "영상 서버 점검",
                category = "서버/네트워크",
                date = "2026-12-14",
                contactId = kimId
            )
        )
        val activity = Robolectric.buildActivity(
            EditActivity::class.java,
            android.content.Intent().putExtra(EditActivity.EXTRA_ID, entryId)
        ).setup().get()
        val root = openPicker(activity)

        findByDescription(root, "명함 없음 선택")!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        layout(activity)
        val texts = allTexts(activity.window.decorView)
        assertTrue("담당자가 비워지지 않았다: $texts", texts.any { it.trim() == "명함 없음" })
    }

    // ------------------------------------------------------------------ 화면 그림

    @Test
    fun `명함 고르기 창을 실제 화면처럼 그려 남긴다`() {
        seedContacts()
        val activity = Robolectric.buildActivity(EditActivity::class.java).setup().get()
        val root = openPicker(activity)

        val w = activity.resources.displayMetrics.widthPixels
        val h = activity.resources.displayMetrics.heightPixels
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFFF1F3F6.toInt())
        // 뒤의 매뉴얼 작성 화면
        val decor = activity.window.decorView
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        decor.layout(0, 0, w, h)
        shadowOf(Looper.getMainLooper()).idle()
        decor.draw(canvas)
        // 창 뒤를 어둡게
        canvas.drawColor(0x66000000)
        // 가운데에 명함 고르기 창
        canvas.drawBitmap(
            renderView(root, w, h),
            (w - root.measuredWidth) / 2f,
            ((h - root.measuredHeight) / 2f).coerceAtLeast(0f),
            null
        )

        val out = File("../docs", "contact_picker.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        assertTrue("명함 고르기 창 그림을 만들지 못했다: ${out.absolutePath}", out.length() > 5_000)
    }

    private fun renderView(view: View, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(
            view.measuredWidth.coerceAtLeast(1),
            view.measuredHeight.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bmp)
        view.draw(canvas)
        return bmp
    }
}
