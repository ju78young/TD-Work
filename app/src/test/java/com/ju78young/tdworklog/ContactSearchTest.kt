package com.ju78young.tdworklog

import android.app.Activity
import android.content.Context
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
import com.ju78young.tdworklog.data.SearchQuery
import java.time.Duration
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

/**
 * v1.1.6 명함 검색 — 이름·소속·직책·전화·이메일·메모 어느 칸으로든 찾히고,
 * 이름만 처도 어느 장비(매뉴얼) 담당인지 함께 보이는지 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "ko-rKR-w360dp-h800dp-xxhdpi")
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ContactSearchTest {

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

    private fun seedContacts() {
        db.insertContact(
            ContactPerson(
                name = "홍길동",
                organization = "한국방송장비",
                title = "과장",
                phone = "010-1234-5678",
                email = "hong@example.com",
                memo = "스위처·프롬프터 담당"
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

    private fun names(query: String): List<String> = db.searchContacts(query).map { it.name }

    // ------------------------------------------------------------------ 검색

    @Test
    fun `이름·소속·직책·전화·이메일·메모 어느 칸으로든 찾는다`() {
        seedContacts()
        assertEquals(listOf("홍길동"), names("홍길"))
        assertEquals(listOf("홍길동"), names("한국방송"))
        assertEquals(listOf("김철수"), names("대리"))
        assertEquals(listOf("홍길동"), names("5678"))
        assertEquals(listOf("김철수"), names("kim@example"))
        assertEquals(listOf("홍길동"), names("프롬프터"))
    }

    @Test
    fun `빈 검색어면 전체 명함을 이름 순으로 돌려준다`() {
        seedContacts()
        assertEquals(listOf("김철수", "홍길동"), names(""))
        assertEquals(listOf("김철수", "홍길동"), names("   "))
    }

    @Test
    fun `낱말이 여러 개면 모두 만족해야 한다`() {
        seedContacts()
        assertEquals(listOf("홍길동"), names("홍길동 스위처"))
        assertEquals(listOf("홍길동"), names("한국방송 과장"))
        assertTrue("두 낱말이 다른 사람에게 나뉘면 안 된다", names("홍길동 서버테크").isEmpty())
    }

    @Test
    fun `LIKE 예약 문자가 든 값도 그대로 찾는다`() {
        seedContacts()
        db.insertContact(ContactPerson(name = "100%점검반", organization = "A_B업체"))
        // 예약 문자를 이스케이프하지 않으면 % 가 모든 명함을 긁어 온다
        assertEquals(listOf("100%점검반"), names("%"))
        assertEquals(listOf("100%점검반"), names("100%"))
        assertEquals(listOf("100%점검반"), names("A_B"))
    }

    @Test
    fun `검색 조건은 이름 여섯 칸을 모두 훑는 OR 묶음이다`() {
        val (where, args) = SearchQuery.contactWhere("홍길동")
        assertEquals(SearchQuery.CONTACT_FIELDS.size, args.size)
        SearchQuery.CONTACT_FIELDS.forEach { field ->
            assertTrue("$field 칸을 찾지 않는다: $where", where.contains("c.$field LIKE ?"))
        }
        assertTrue(where.startsWith("("))
        assertEquals("%홍길동%", args[0])
    }

    // ------------------------------------------------------------------ 담당 매뉴얼

    @Test
    fun `이름만 검색해도 담당 매뉴얼 제목이 함께 온다`() {
        seedContacts()
        val hongId = db.searchContacts("홍길").single().id
        val first = db.insert(
            LogEntry(title = "스위처 PGM 먹통", category = "트러블슈팅", date = "2026-12-15", contactId = hongId)
        )
        val second = db.insert(
            LogEntry(title = "프롬프터 분배기 교체", category = "스튜디오/장비", date = "2026-12-14", contactId = hongId)
        )

        val hit = db.searchContactHits("홍길동").single()
        assertEquals("홍길동", hit.contact.name)
        assertEquals(listOf(first, second).sorted(), hit.manuals.map { it.id }.sorted())
        assertTrue(hit.manualTitles().contains("스위처 PGM 먹통"))
        assertEquals(2, db.entriesForContact(hongId).size)
        assertTrue(hit.manualSummary().contains("외 1건"))
        assertEquals("최근 날짜가 앞에 온다", first, db.entriesForContact(hongId).first().id)
    }

    @Test
    fun `매뉴얼에 연결되지 않은 명함도 검색 결과에 나온다`() {
        seedContacts()
        val hongId = db.searchContacts("홍길").single().id
        db.insert(LogEntry(title = "스위처 점검", category = "스위처", date = "2026-12-10", contactId = hongId))

        val hits = db.searchContactHits("김철수")
        assertEquals(1, hits.size)
        assertEquals("김철수", hits[0].contact.name)
        assertTrue("연결된 매뉴얼이 없으면 빈 목록이어야 한다", hits[0].manuals.isEmpty())
        assertEquals("", hits[0].manualSummary())
    }

    @Test
    fun `명함별 담당 매뉴얼을 한 번에 모아 준다`() {
        seedContacts()
        val all = db.searchContacts("")
        val hongId = all.first { it.name == "홍길동" }.id
        val kimId = all.first { it.name == "김철수" }.id
        val a = db.insert(LogEntry(title = "스위처 점검", category = "스위처", contactId = hongId))
        val b = db.insert(LogEntry(title = "서버 용량 정리", category = "서버/네트워크", contactId = kimId))
        db.insert(LogEntry(title = "담당자 없는 일지", category = "기타"))

        val map = db.entriesByContact()
        assertEquals(2, map.size)
        assertEquals(listOf(a), map[hongId]!!.map { it.id })
        assertEquals(listOf(b), map[kimId]!!.map { it.id })
    }

    @Test
    fun `명함을 지우면 담당 매뉴얼 목록에서도 빠진다`() {
        val id = db.insertContact(ContactPerson(name = "홍길동"))
        db.insert(LogEntry(title = "스위처 점검", category = "스위처", contactId = id))
        assertEquals(1, db.entriesByContact().size)
        db.deleteContact(id)
        assertTrue(db.entriesByContact().isEmpty())
        assertTrue(db.searchContactHits("홍길동").isEmpty())
    }

    // ------------------------------------------------------------------ 화면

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

    private fun allTexts(root: View): List<String> {
        val out = ArrayList<String>()
        fun walk(v: View) {
            if (v is TextView) v.text?.toString()?.let { out += it }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun findEdit(root: View, description: String): EditText? {
        var found: EditText? = null
        fun walk(v: View) {
            if (found != null) return
            if (v is EditText && v.contentDescription?.toString() == description) found = v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return found
    }

    @Test
    fun `명함 화면 검색어를 넣으면 목록이 걸러지고 담당 매뉴얼이 보인다`() {
        seedContacts()
        val hongId = db.searchContacts("홍길").single().id
        db.insert(LogEntry(title = "스위처 PGM 먹통", category = "트러블슈팅", date = "2026-12-15", contactId = hongId))

        val activity = Robolectric.buildActivity(ContactsActivity::class.java).setup().get()
        layout(activity)
        val root = activity.window.decorView

        val search = findEdit(root, "명함 검색")
        assertNotNull("명함 화면에 검색창이 없다", search)
        assertEquals("검색창 안내문", "이름·소속·직책·전화·이메일·메모 검색", search!!.hint?.toString())
        assertTrue("검색창이 손가락으로 누르기 좋은 높이여야 한다", search.minHeight >= activity.resources.displayMetrics.density.toInt() * 48)

        // 전체일 때는 둘 다 보인다
        val before = allTexts(root)
        assertTrue(before.contains("홍길동"))
        assertTrue(before.contains("김철수"))
        assertTrue(before.contains("명함 2건"))

        search.setText("홍길")
        shadowOf(Looper.getMainLooper()).idle()
        layout(activity)

        val after = allTexts(root)
        assertTrue("검색한 명함이 안 보인다: $after", after.contains("홍길동"))
        assertTrue("걸러지지 않은 명함이 남았다: $after", !after.contains("김철수"))
        assertTrue("담당 매뉴얼이 안 보인다: $after", after.contains("담당 매뉴얼 1건"))
        assertTrue("담당 매뉴얼 제목이 안 보인다: $after", after.contains("스위처 PGM 먹통"))
        assertTrue("검색 건수가 안 보인다: $after", after.any { it.startsWith("「홍길」 검색 1건") })

        // 맞는 명함이 없을 때
        search.setText("없는이름")
        shadowOf(Looper.getMainLooper()).idle()
        layout(activity)
        val none = allTexts(root)
        assertTrue("빈 결과 안내가 없다: $none", none.any { it.contains("에 맞는 명함이 없습니다") })
    }

    @Test
    fun `메인 검색창에 이름을 넣으면 명함 결과가 함께 나온다`() {
        seedContacts()
        val hongId = db.searchContacts("홍길").single().id
        db.insert(LogEntry(title = "스위처 PGM 먹통", category = "트러블슈팅", date = "2026-12-15", contactId = hongId))

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        layout(activity)
        val root = activity.window.decorView

        // 검색 전에는 명함이 나오지 않는다
        assertTrue(allTexts(root).none { it.startsWith("명함 ") })

        val search = findEdit(root, "업무메뉴얼 검색")
        assertNotNull("메인 검색창이 없다", search)
        search!!.setText("홍길동")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        layout(activity)

        val texts = allTexts(root)
        assertTrue("명함 결과 묶음이 없다: $texts", texts.contains("명함 1건"))
        assertTrue("명함 이름이 안 보인다: $texts", texts.contains("홍길동"))
        assertTrue("담당 매뉴얼 제목이 안 보인다: $texts", texts.contains("스위처 PGM 먹통"))
        assertTrue("연락처가 안 보인다: $texts", texts.any { it.contains("010-1234-5678") })
        assertTrue("연결 매뉴얼로 가는 버튼이 없다: $texts", texts.contains("명함첩에서 보기"))
        // 매뉴얼 본문에 이름이 없어도 명함 쪽에서 걸린다
        assertEquals("검색어가 그대로 남아야 한다", "홍길동", search.text.toString())

        // 검색어를 지우면 다시 매뉴얼 목록만 남는다
        search.setText("")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        layout(activity)
        assertTrue(allTexts(root).none { it.startsWith("명함 ") })
        assertEquals(1, db.list("", Categories.ALL).size)
    }
}
