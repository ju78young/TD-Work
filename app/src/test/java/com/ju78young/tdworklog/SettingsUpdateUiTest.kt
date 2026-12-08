package com.ju78young.tdworklog

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.pdf.PdfSave
import com.ju78young.tdworklog.settings.AppPrefs
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowToast

/** 설정 화면 — PDF·업데이트·구글 안내가 실제로 보이는지 확인한다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class SettingsUpdateUiTest {

    @Before
    fun setUp() {
        LogDb.resetForTest()
    }

    @After
    fun tearDown() {
        LogDb.resetForTest()
    }

    private fun texts(root: View): List<String> {
        val out = ArrayList<String>()
        fun walk(v: View) {
            if (v is TextView) v.text?.toString()?.let { out += it }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun findText(root: View, text: String): TextView? {
        if (root is TextView && root.text?.toString() == text) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) findText(root.getChildAt(i), text)?.let { return it }
        }
        return null
    }

    @Test
    fun `업데이트 칸에는 현재 버전과 확인 버튼만 있다`() {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val all = texts(activity.window.decorView)
        assertTrue(
            "현재 버전이 보여야 한다: $all",
            all.any { it.contains("현재 버전 v") }
        )
        assertTrue("업데이트 확인 버튼이 있어야 한다", all.any { it == "업데이트 확인" })
        assertTrue("GitHub 릴리즈 안내가 있어야 한다", all.any { it.contains("릴리즈") })
        // 주소 입력칸·저장 버튼은 없다
        assertTrue("업데이트 주소 입력 UI 가 남았다", all.none { it.contains("업데이트 확인 주소") })
        assertTrue(all.none { it == "주소 저장" })
    }

    @Test
    fun `전체 PDF 내보내기 항목이 있다`() {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val all = texts(activity.window.decorView)
        assertTrue(all.any { it.contains("전체 일지 PDF 내보내기") })
        assertTrue(all.any { it.contains("PDF") })
    }

    @Test
    fun `일지가 없는데 전체 PDF 를 누르면 안내만 하고 끝난다`() {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val card = findText(activity.window.decorView, "전체 일지 PDF 내보내기")
        assertNotNull(card)
        // 제목 글자의 두 단계 위가 누를 수 있는 카드다
        val clickable = (card!!.parent as? View)?.let { it.parent as? View }
        assertNotNull(clickable)
        clickable!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val toast = ShadowToast.getTextOfLatestToast() ?: ""
        assertTrue("안내 문구가 떠야 한다: $toast", toast.contains("내보낼 일지가 없습니다"))
    }

    @Test
    fun `구글 클라이언트가 없으면 연결을 시도하지 않고 안내한다`() {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        AppPrefs.setClientId(activity, "")
        val all = texts(activity.window.decorView)
        assertTrue("클라이언트 ID 안내가 있어야 한다", all.any { it.contains("OAuth 클라이언트 ID") })
        assertTrue(all.any { it.contains("구글 드라이브 백업") })
    }

    @Test
    fun `PDF 파일 이름이 기기에서 쓸 수 있는 글자로 만들어진다`() {
        val name = PdfSave.singleFileName("스위처: 출력/점검 *긴급*", "2026-12-08")
        assertTrue(name.startsWith("TD업무일지_2026-12-08_"))
        assertTrue(name.endsWith(".pdf"))
        assertTrue("쓸 수 없는 글자가 남았다: $name", !name.contains(":") && !name.contains("/") && !name.contains("*"))
    }
}
