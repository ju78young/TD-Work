package com.ju78young.tdworklog

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.data.ContactPerson
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.LogTable
import com.ju78young.tdworklog.util.AttachmentStore
import com.ju78young.tdworklog.util.ImageStore
import org.junit.After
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
import java.io.File

/**
 * 실제 화면을 그려 PNG 로 남긴다 — docs/ 의 화면 그림과 같은 방식(360×800dp, xxhdpi → 1080×2400px).
 * 버튼이 잘리거나 겹치지 않는지 눈으로 확인하려고 테스트에서 바로 그린다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "ko-rKR-w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ScreenshotTest {

    private lateinit var ctx: Context
    private lateinit var db: LogDb

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        LogDb.resetForTest()
        db = LogDb.get(ctx)
    }

    @After
    fun tearDown() {
        LogDb.resetForTest()
    }

    private fun sampleJpeg(w: Int, h: Int, name: String, base: Int): String {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(base)
        val p = Paint().apply { color = 0xFFEEDD66.toInt() }
        c.drawRect(w * 0.08f, h * 0.1f, w * 0.92f, h * 0.42f, p)
        p.color = 0xFF66CCAA.toInt()
        c.drawCircle(w * 0.45f, h * 0.7f, w * 0.22f, p)
        p.color = 0xFFFFFFFF.toInt()
        c.drawRect(w * 0.1f, h * 0.88f, w * 0.7f, h * 0.93f, p)
        File(ImageStore.photosDir(ctx), name).outputStream().use {
            bmp.compress(Bitmap.CompressFormat.JPEG, 88, it)
        }
        bmp.recycle()
        return name
    }

    private fun seed() {
        val contactId = db.insertContact(
            ContactPerson(
                name = "홍길동",
                organization = "한국방송장비",
                title = "과장",
                phone = "010-1234-5678",
                email = "hong@example.com",
                memo = "스위처·프롬프터 장비 담당",
                photoPath = sampleJpeg(640, 400, "card_shot.jpg", 0xFF334455.toInt())
            )
        )
        val first = db.insert(
            LogEntry(
                title = "스위처 PGM 출력이 검게 나옴",
                category = "트러블슈팅",
                date = "2026-12-15",
                symptom = "생방송 시작 3분 전, PGM 모니터가 갑자기 검게 변했습니다.",
                cause = "스위처 출력 카드 한 장이 응답을 멈췄습니다.",
                action = "예비 SDI 라인으로 대체 송출하고, 방송이 끝난 뒤 카드를 교체했습니다.",
                memo = "카드 재고 1장 남음 · 다음 주 발주",
                contactId = contactId
            )
        )
        db.addPhoto(first, false, sampleJpeg(900, 700, "shot_a.jpg", 0xFF223344.toInt()), "검게 변한 PGM 모니터")
        db.addPhoto(first, false, sampleJpeg(700, 900, "shot_b.jpg", 0xFF2E4053.toInt()), "예비 라인으로 대체한 뒤 화면")
        db.replaceTables(
            first,
            listOf(
                LogTable(
                    entryId = first,
                    title = "출력 계통 점검표",
                    pos = 2,
                    hasHeader = true,
                    cells = listOf(
                        listOf("장비", "출력", "상태"),
                        listOf("SW-A PGM", "SDI 1", "정상"),
                        listOf("SW-A AUX", "SDI 2", "교체")
                    )
                )
            )
        )
        val pdf = File(ctx.cacheDir, "check.pdf").apply { writeBytes(ByteArray(2400) { 7 }) }
        AttachmentStore.importFile(ctx, pdf, "출력계통_점검표.pdf")?.let {
            db.addAttachment(first, it.name, it.mime, it.size, it.path)
        }

        db.insert(LogEntry(title = "프롬프터 계통 점검", category = "스튜디오/장비", date = "2026-12-14", symptom = "프롬프터 화면이 늦게 뜨는 증상이 있어 분배기를 교체했습니다."))
        db.insert(LogEntry(title = "영상 서버 용량 정리", category = "서버/네트워크", date = "2026-12-13", symptom = "오래된 프로젝트를 지워 여유 공간을 확보했습니다."))
    }

    private fun capture(activity: Activity, name: String, scrollPx: Int = 0) {
        val decor: View = activity.window.decorView
        val w = activity.resources.displayMetrics.widthPixels
        val h = activity.resources.displayMetrics.heightPixels
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        decor.layout(0, 0, w, h)
        shadowOf(Looper.getMainLooper()).idle()
        if (scrollPx > 0) {
            val sv = findScroll(decor)
            sv?.scrollTo(0, scrollPx)
            shadowOf(Looper.getMainLooper()).idle()
        }

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFFF1F3F6.toInt())
        decor.draw(canvas)
        val dir = File("../docs").apply { mkdirs() }
        val out = File(dir, "$name.png")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        assertTrue("화면 그림을 만들지 못했다: ${out.absolutePath}", out.length() > 5_000)
    }

    private fun findScroll(root: View): android.widget.ScrollView? {
        if (root is android.widget.ScrollView) return root
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) findScroll(root.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun findEdit(root: View, description: String): android.widget.EditText? {
        if (root is android.widget.EditText && root.contentDescription?.toString() == description) return root
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) findEdit(root.getChildAt(i), description)?.let { return it }
        }
        return null
    }

    /** v1.1.6 — 메인 검색창에 이름을 넣었을 때와 명함 화면 검색창을 그린다 */
    @Test
    fun `명함 검색 화면을 그린다`() {
        seed()

        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        findEdit(main.window.decorView, "업무메뉴얼 검색")!!.setText("홍길동")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        capture(main, "main_search")

        val contacts = Robolectric.buildActivity(ContactsActivity::class.java).setup().get()
        findEdit(contacts.window.decorView, "명함 검색")!!.setText("홍")
        shadowOf(Looper.getMainLooper()).idle()
        capture(contacts, "contacts_search")
    }

    @Test
    fun `메인·상세·명함·설정 화면을 그린다`() {
        seed()
        val entries = db.list("", com.ju78young.tdworklog.data.Categories.ALL)
        capture(Robolectric.buildActivity(MainActivity::class.java).setup().get(), "main")
        capture(
            Robolectric.buildActivity(
                DetailActivity::class.java,
                Intent().putExtra(DetailActivity.EXTRA_ID, entries.first().id)
            ).setup().get(),
            "detail"
        )
        capture(Robolectric.buildActivity(ContactsActivity::class.java).setup().get(), "contacts")
        capture(Robolectric.buildActivity(SettingsActivity::class.java).setup().get(), "settings")
        capture(Robolectric.buildActivity(EditActivity::class.java).setup().get(), "edit")
        // 사진·표 블록의 큼적한 조절 버튼이 보이도록 아래로 굴려 본다
        capture(
            Robolectric.buildActivity(
                EditActivity::class.java,
                Intent().putExtra(EditActivity.EXTRA_ID, entries.first().id)
            ).setup().get(),
            "edit_blocks",
            scrollPx = 4400
        )
    }
}
