package com.ju78young.tdworklog

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.ui.Ui
import com.ju78young.tdworklog.ui.dp
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * v1.1.5 화면 규칙 확인 — 앱 이름은 「업무메뉴얼」이고,
 * 상단·상세·설정·명함·편집 화면의 동작 버튼은 모두 44dp 이상 네모 상자 안에 있다.
 * (v1.1.4까지는 「설정」「PDF」「담당자」「수정」「삭제」가 테두리 없는 작은 글자였다)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "ko-rKR-w360dp-h800dp-xxhdpi")
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class UiLayoutTest {

    private lateinit var db: LogDb

    @Before
    fun setUp() {
        LogDb.resetForTest()
        db = LogDb.get(androidx.test.core.app.ApplicationProvider.getApplicationContext())
    }

    @After
    fun tearDown() {
        LogDb.resetForTest()
    }

    private fun texts(root: View): List<TextView> {
        val out = ArrayList<TextView>()
        fun walk(v: View) {
            if (v is TextView) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun find(root: View, text: String): TextView? =
        texts(root).firstOrNull { it.text?.toString() == text }

    private fun assertBigButton(ctx: android.content.Context, view: TextView?, label: String) {
        assertNotNull("$label 버튼이 없다", view)
        val minHeight = view!!.minHeight
        assertTrue(
            "$label 버튼 높이가 ${minHeight / ctx.resources.displayMetrics.density}dp — 44dp 이상이어야 한다",
            minHeight >= ctx.dp(44)
        )
        assertNotNull("$label 버튼에 배경(상자)이 없다", view.background)
    }

    @Test
    fun `메인 제목은 업무메뉴얼이고 명함·설정 버튼이 큼직하다`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = activity.window.decorView

        assertNotNull("앱 제목이 「업무메뉴얼」이어야 한다", find(root, "업무메뉴얼"))
        assertBigButton(activity, find(root, "명함"), "명함")
        assertBigButton(activity, find(root, "설정"), "설정")
        // PDF 출력은 설정 화면으로 옮겼다
        assertTrue(
            "메인 상단에 PDF 버튼이 남았다",
            texts(root).none { it.text?.toString() == "PDF" || it.text?.toString() == "PDF 출력" }
        )
    }

    @Test
    fun `상세 화면의 뒤로·PDF·수정·삭제가 모두 큼직한 버튼이다`() {
        val id = db.insert(LogEntry(title = "스위처 출력 점검", category = "트러블슈팅", date = "2026-12-15"))
        val activity = Robolectric.buildActivity(
            DetailActivity::class.java,
            Intent().putExtra(DetailActivity.EXTRA_ID, id)
        ).setup().get()
        val root = activity.window.decorView

        assertBigButton(activity, find(root, "‹  업무메뉴얼"), "뒤로(업무메뉴얼)")
        assertBigButton(activity, find(root, "PDF 출력"), "PDF 출력")
        assertBigButton(activity, find(root, "수정"), "수정")
        assertBigButton(activity, find(root, "삭제"), "삭제")
    }

    @Test
    fun `편집 화면의 취소·저장이 큼직한 버튼이다`() {
        val activity = Robolectric.buildActivity(EditActivity::class.java).setup().get()
        val root = activity.window.decorView
        assertBigButton(activity, find(root, "취소"), "취소")
        assertBigButton(activity, find(root, "저장"), "저장")
        assertNotNull("새 매뉴얼 제목이 보여야 한다", find(root, "새 매뉴얼"))
    }

    @Test
    fun `설정 화면에 전체 PDF 출력 큰 버튼이 있다`() {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val root = activity.window.decorView
        assertBigButton(activity, find(root, "전체 매뉴얼 PDF 출력"), "전체 매뉴얼 PDF 출력")
        assertBigButton(activity, find(root, "‹  업무메뉴얼"), "뒤로(업무메뉴얼)")
    }

    @Test
    fun `명함 화면 제목과 추가·수정·삭제 버튼이 큼직하다`() {
        db.insertContact(ContactPerson(name = "홍길동", organization = "장비 업체", title = "과장", phone = "010-0000-0000"))
        val activity = Robolectric.buildActivity(ContactsActivity::class.java).setup().get()
        val root = activity.window.decorView

        assertNotNull("화면 제목이 「명함」이어야 한다", find(root, "명함"))
        assertBigButton(activity, find(root, "＋ 명함 추가"), "명함 추가")
        assertBigButton(activity, find(root, "수정"), "명함 수정")
        assertBigButton(activity, find(root, "삭제"), "명함 삭제")
    }

    @Test
    fun `작은 글자만 있는 옛 버튼 자리가 남아 있지 않다`() {
        // 공용 도구 자체가 48dp 상자를 기본으로 그린다
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val probe = Ui.textButton(activity, "시험")
        assertTrue("textButton 이 상자를 그리지 않는다", probe.background != null)
        assertTrue(probe.minHeight >= activity.dp(44))
        assertTrue(Ui.TOUCH_DP >= 44)
    }
}
