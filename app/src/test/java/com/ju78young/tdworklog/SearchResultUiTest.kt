package com.ju78young.tdworklog

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.LogPhoto
import com.ju78young.tdworklog.data.LogTable
import com.ju78young.tdworklog.data.SearchMatch
import com.ju78young.tdworklog.ui.Highlight
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.time.Duration

/**
 * v1.1.8 검색 결과 —
 * 결과 카드에 무엇이 걸렸는지(매뉴얼·장비·모델명·증상·표·사진 설명·연락처) 구분을 붙이고,
 * 검색어를 강조하고, 관련도순 ↔ 최신순 정렬을 바꾸고, 누르면 그 항목의 상세·명함으로 정확히 가는지 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "ko-rKR-w360dp-h800dp-xxhdpi")
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class SearchResultUiTest {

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

    // ------------------------------------------------------------------ 순수 계산

    @Test
    fun `검색어가 걸린 칸을 매뉴얼·장비·모델명·증상·표·사진 설명·연락처로 나눠 알려 준다`() {
        val contact = ContactPerson(id = 1, name = "홍길동", organization = "한국방송장비", phone = "010-1234-5678", memo = "스위처 담당")
        val entry = LogEntry(
            title = "PGM 먹통 조치",
            category = "트러블슈팅",
            symptom = "생방송 중 모니터가 검게 변함",
            action = "예비 라인으로 대체",
            memo = "다음엔 먼저 케이블 확인",
            keywords = "MVS-8000G"
        )
        val photos = listOf(LogPhoto(caption = "랙 뒤편 케이블 사진"))
        val tables = listOf(LogTable(title = "IP", cells = listOf(listOf("장비", "IP"), listOf("SW-A", "10.0.0.5"))))

        val byTitle = SearchMatch.info(entry, photos, tables, contact, "PGM")
        assertEquals(listOf(SearchMatch.MANUAL), byTitle.kinds)
        assertTrue(byTitle.score >= 100)

        assertEquals(listOf(SearchMatch.KEYWORDS), SearchMatch.info(entry, photos, tables, contact, "MVS").kinds)
        assertEquals(listOf(SearchMatch.SYMPTOM), SearchMatch.info(entry, photos, tables, contact, "검게").kinds)
        assertEquals(listOf(SearchMatch.ACTION), SearchMatch.info(entry, photos, tables, contact, "예비").kinds)
        assertEquals(listOf(SearchMatch.MEMO), SearchMatch.info(entry, photos, tables, contact, "다음엔").kinds)
        assertEquals(listOf(SearchMatch.TABLE), SearchMatch.info(entry, photos, tables, contact, "10.0.0.5").kinds)
        assertEquals(listOf(SearchMatch.PHOTO), SearchMatch.info(entry, photos, tables, contact, "랙 뒤편").kinds)
        assertEquals(listOf(SearchMatch.CONTACT), SearchMatch.info(entry, photos, tables, contact, "010-1234").kinds)
        assertEquals(listOf(SearchMatch.CATEGORY), SearchMatch.info(entry, photos, tables, contact, "트러블슈팅").kinds)

        // 여러 칸에 걸리면 모두 나온다
        val both = SearchMatch.info(entry, photos, tables, contact, "PGM 케이블")
        assertTrue(both.kinds.contains(SearchMatch.MANUAL))
        assertTrue(both.kinds.contains(SearchMatch.MEMO) || both.kinds.contains(SearchMatch.PHOTO))

        // 명함 칸 구분
        assertEquals(listOf("이름"), SearchMatch.contactKinds(contact, "홍길"))
        assertEquals(listOf("전화"), SearchMatch.contactKinds(contact, "1234"))
        assertEquals(listOf("소속"), SearchMatch.contactKinds(contact, "방송장비"))
    }

    @Test
    fun `긴 글 요약은 검색어 앞뒤만 남기고 관련도순으로 정렬한다`() {
        val long = "가".repeat(200) + "찾는말" + "나".repeat(200)
        val cut = SearchMatch.cutAround(long, listOf("찾는말"), 60)
        assertTrue(cut.contains("찾는말"))
        assertTrue(cut.startsWith("…") && cut.endsWith("…"))
        assertTrue(cut.length <= 64)

        val a = LogEntry(id = 1, title = "본문에만 걸림", symptom = "찾는말")
        val b = LogEntry(id = 2, title = "찾는말 제목", symptom = "다른 내용")
        val c = LogEntry(id = 3, title = "장비표기만", keywords = "찾는말")
        val infos = mapOf(
            1L to SearchMatch.info(a, emptyList(), emptyList(), null, "찾는말"),
            2L to SearchMatch.info(b, emptyList(), emptyList(), null, "찾는말"),
            3L to SearchMatch.info(c, emptyList(), emptyList(), null, "찾는말")
        )
        val sorted = SearchMatch.sortByRelevance(listOf(a, b, c), infos).map { it.id }
        assertEquals(listOf(2L, 3L, 1L), sorted)
    }

    // ------------------------------------------------------------------ 화면

    private fun allTexts(root: View): List<TextView> {
        val out = ArrayList<TextView>()
        fun walk(v: View) {
            if (v is TextView) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun findEdit(root: View, description: String): EditText? {
        if (root is EditText && root.contentDescription?.toString() == description) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) findEdit(root.getChildAt(i), description)?.let { return it }
        }
        return null
    }

    private fun findList(root: View): ListView? {
        if (root is ListView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) findList(root.getChildAt(i))?.let { return it }
        }
        return null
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

    private fun seed(): Pair<Long, Long> {
        val contactId = db.insertContact(ContactPerson(name = "홍길동", organization = "한국방송장비", phone = "010-1234-5678", memo = "스위처 담당"))
        val older = db.insert(
            LogEntry(title = "스위처 PGM 먹통", category = "트러블슈팅", date = "2026-12-01", symptom = "모니터가 검게 변함", contactId = contactId)
        )
        val newer = db.insert(
            LogEntry(title = "리피터 고장", category = "스위처", date = "2026-12-20", symptom = "스위처 신호가 끊김", keywords = "MVS-8000G")
        )
        return older to newer
    }

    @Test
    fun `검색 결과 카드에 구분 표시가 붙고 제목에 검색어가 강조된다`() {
        seed()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        layout(activity)
        val search = findEdit(activity.window.decorView, "업무메뉴얼 검색")!!
        search.setText("스위처")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        layout(activity)

        val tv = allTexts(activity.window.decorView)
        val strings = tv.map { it.text.toString() }
        assertTrue("매뉴얼 일치 구분 줄이 없다: $strings", strings.any { it.startsWith("일치") && it.contains("매뉴얼") })
        assertTrue("증상 일치 구분 줄이 없다: $strings", strings.any { it.startsWith("일치") && it.contains("증상") })
        assertTrue("검색 결과 건수 줄이 없다: $strings", strings.any { it.startsWith("검색 결과 매뉴얼 2건") })
        assertTrue("명함 연락처 일치 표시가 없다: $strings", strings.any { it.startsWith("연락처 일치") && it.contains("메모") })

        // 제목 TV 의 「스위처」에 강조 스팬이 붙었다
        val title = tv.firstOrNull { it.text.toString() == "스위처 PGM 먹통" }
        assertNotNull("제목이 보이지 않는다", title)
        assertTrue("제목에 검색어 강조가 없다", Highlight.hasSpans(title!!.text))

        // 관련도순 — 제목에 걸린 「스위처 PGM 먹통」이 먼저
        val list = findList(activity.window.decorView)!!
        val result = strings.filter { it == "스위처 PGM 먹통" || it == "리피터 고장" }
        assertTrue("결과가 보이지 않는다: $strings", result.contains("스위처 PGM 먹통") && result.contains("리피터 고장"))
        val firstTitle = tv.first { it.text.toString() == "스위처 PGM 먹통" || it.text.toString() == "리피터 고장" }
        assertEquals("관련도순이면 제목에 걸린 것이 먼저 와야 한다", "스위처 PGM 먹통", firstTitle.text.toString())
        assertTrue(list.adapter.count >= 3)
    }

    @Test
    fun `정렬을 최신순으로 바꾸면 날짜 순서로 돌아간다`() {
        seed()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        layout(activity)
        findEdit(activity.window.decorView, "업무메뉴얼 검색")!!.setText("스위처")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        layout(activity)

        val sort = allTexts(activity.window.decorView).firstOrNull { it.text.toString() == "정렬: 관련도순" }
        assertNotNull("정렬 버튼이 없다", sort)
        sort!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        layout(activity)

        val tv = allTexts(activity.window.decorView)
        assertTrue(tv.any { it.text.toString() == "정렬: 최신순" })
        val firstTitle = tv.first { it.text.toString() == "스위처 PGM 먹통" || it.text.toString() == "리피터 고장" }
        assertEquals("최신순이면 12-20 일지가 먼저 와야 한다", "리피터 고장", firstTitle.text.toString())
    }

    @Test
    fun `결과가 없으면 검색어를 넣은 안내를 보여 준다`() {
        seed()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        layout(activity)
        findEdit(activity.window.decorView, "업무메뉴얼 검색")!!.setText("없는단어")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        layout(activity)
        val strings = allTexts(activity.window.decorView).map { it.text.toString() }
        assertTrue("빈 결과 안내가 없다: $strings", strings.any { it.contains("「없는단어」에 맞는 매뉴얼이나 명함이 없습니다") })
    }

    @Test
    fun `검색 결과 매뉴얼을 누르면 그 매뉴얼 상세로 간다`() {
        val (older, _) = seed()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        layout(activity)
        findEdit(activity.window.decorView, "업무메뉴얼 검색")!!.setText("스위처")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        layout(activity)

        val list = findList(activity.window.decorView)!!
        // 관련도순 1번 행(헤더) 다음이 「스위처 PGM 먹통」
        list.performItemClick(null, 1, 1L)
        shadowOf(Looper.getMainLooper()).idle()
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("누르면 상세 화면이 열려야 한다", started)
        assertEquals(DetailActivity::class.java.name, started.component?.className)
        assertEquals(older, started.getLongExtra(DetailActivity.EXTRA_ID, 0L))
    }

    @Test
    fun `검색 결과 명함을 누르면 그 명함을 강조한 명함첩으로 간다`() {
        seed()
        val contactId = db.searchContacts("홍길").single().id
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        layout(activity)
        findEdit(activity.window.decorView, "업무메뉴얼 검색")!!.setText("홍길동")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        layout(activity)

        val list = findList(activity.window.decorView)!!
        val last = list.adapter.count - 1
        list.performItemClick(null, last, last.toLong())
        shadowOf(Looper.getMainLooper()).idle()
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("누르면 명함첩이 열려야 한다", started)
        assertEquals(ContactsActivity::class.java.name, started.component?.className)
        assertEquals(contactId, started.getLongExtra(ContactsActivity.EXTRA_CONTACT_ID, 0L))

        // 명함첩에서 그 명함 카드가 강조된다
        val contacts = Robolectric.buildActivity(
            ContactsActivity::class.java,
            Intent().putExtra(ContactsActivity.EXTRA_CONTACT_ID, contactId)
        ).setup().get()
        layout(contacts)
        val marked = allTexts(contacts.window.decorView)
        assertNotNull(marked)
        // contentDescription 이 붙은 강조 카드가 있어야 한다
        var found: View? = null
        fun walk(v: View) {
            if (v.contentDescription?.toString() == "명함 카드 홍길동") found = v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(contacts.window.decorView)
        assertNotNull("강조할 명함 카드를 찾지 못했다", found)
    }

    @Test
    fun `명함첩 검색에서도 검색어가 강조된다`() {
        seed()
        val activity = Robolectric.buildActivity(ContactsActivity::class.java).setup().get()
        layout(activity)
        findEdit(activity.window.decorView, "명함 검색")!!.setText("홍길")
        shadowOf(Looper.getMainLooper()).idle()
        layout(activity)
        val tv = allTexts(activity.window.decorView)
        val name = tv.firstOrNull { it.text.toString() == "홍길동" }
        assertNotNull(name)
        assertTrue("명함 검색어 강조가 없다", Highlight.hasSpans(name!!.text))
        assertTrue(tv.any { it.text.toString().startsWith("일치") && it.text.toString().contains("이름") })
    }
}
