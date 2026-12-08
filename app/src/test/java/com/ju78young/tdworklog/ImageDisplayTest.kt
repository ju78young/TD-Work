package com.ju78young.tdworklog

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.util.ImageStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.File
import kotlin.math.abs

/**
 * 사진이 회색 빈 박스로만 뜨던 문제(v1.0.0)의 회귀 시험.
 * 실제 Skia 로 JPEG 을 디코딩하는 NATIVE 그래픽 모드에서, 기기에서 담은 사진이
 * 저장·디코딩·화면 표시까지 제대로 이어지는지 확인한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ImageDisplayTest {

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

    /** 시험용 JPEG — 단색이 아닌 그림이라야 '빈 박스'와 구별된다 */
    private fun sampleJpeg(w: Int = 480, h: Int = 640, name: String = "sample.jpg"): File {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF223344.toInt())
        val p = Paint().apply { color = 0xFFEEDD66.toInt() }
        c.drawRect(w * 0.1f, h * 0.1f, w * 0.9f, h * 0.45f, p)
        p.color = 0xFF66CCAA.toInt()
        c.drawCircle(w * 0.5f, h * 0.72f, w * 0.26f, p)
        val f = File(ctx.cacheDir, name)
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        return f
    }

    @Test
    fun `기기에서 담은 사진을 저장하고 다시 읽는다`() {
        val name = ImageStore.importFile(ctx, sampleJpeg())
        assertNotNull("사진 담기를 실패했다", name)
        assertTrue(File(ImageStore.photosDir(ctx), name!!).length() > 0)

        val bmp = ImageStore.loadBitmap(ctx, false, name, 1400)
        assertNotNull("앱 사진 폴더의 사진을 읽지 못했다", bmp)
        bmp!!
        assertTrue(bmp.width > 0 && bmp.height > 0)
        assertTrue("가로세로 비율이 다르다", abs(bmp.width.toDouble() / bmp.height - 480.0 / 640) < 0.03)
        assertTrue("단색이다", luminanceSpread(bmp) > 40)
        bmp.recycle()
    }

    @Test
    fun `사진 크기를 그리기 전에 알 수 있다`() {
        val name = ImageStore.importFile(ctx, sampleJpeg(600, 300, "wide.jpg"))!!
        val bounds = ImageStore.bounds(ctx, false, name)
        assertNotNull(bounds)
        assertEquals(600, bounds!!.first)
        assertEquals(300, bounds.second)
    }

    @Test
    fun `큰 사진은 긴 변 기준으로 줄여 읽는다`() {
        val name = ImageStore.importFile(ctx, sampleJpeg(3000, 2000, "big.jpg"))!!
        val bmp = ImageStore.loadBitmap(ctx, false, name, 1200)
        assertNotNull(bmp)
        assertTrue("긴 변: ${maxOf(bmp!!.width, bmp.height)}", maxOf(bmp.width, bmp.height) in 800..1200)
        assertTrue("가로가 길다", bmp.width > bmp.height)
        bmp.recycle()
    }

    @Test
    fun `없는 파일이나 그림이 아닌 파일은 null 로 끝난다`() {
        assertNull(ImageStore.loadBitmap(ctx, false, "p_없는사진.jpg", 1400))
        File(ctx.filesDir, "photos").mkdirs()
        File(ctx.filesDir, "photos/broken.jpg").writeText("이건 사진이 아니다")
        assertNull(ImageStore.loadBitmap(ctx, false, "broken.jpg", 1400))
    }

    @Test
    fun `상세 화면의 사진 칸에 비트맵이 실제로 걸린다`() {
        val id = db.insert(LogEntry(title = "사진 시험", category = "기타", date = "2026-12-08"))
        db.addPhoto(id, false, ImageStore.importFile(ctx, sampleJpeg(480, 640, "a.jpg"))!!, "첫 사진")
        db.addPhoto(id, false, ImageStore.importFile(ctx, sampleJpeg(640, 480, "b.jpg"))!!, "둘째 사진")

        val activity = Robolectric.buildActivity(
            DetailActivity::class.java,
            Intent().putExtra(DetailActivity.EXTRA_ID, id)
        ).setup().get()

        val images = imageViews(activity.window.decorView)
        val loaded = images.filter { it.drawable != null && it.drawable.intrinsicWidth > 0 }
        assertEquals("사진 칸 2개 모두 그림이 걸려야 한다 (걸린 수: ${loaded.size})", 2, loaded.size)
        for (iv in loaded) {
            val bmp = (iv.drawable as BitmapDrawable).bitmap
            assertNotNull(bmp)
            assertTrue("사진 비트맵 크기 0", bmp.width > 0 && bmp.height > 0)
            assertTrue("회색 빈 박스와 같은 단색이다", distinctColors(bmp) > 20)
        }
    }

    @Test
    fun `수정 화면의 사진 썸네일에도 비트맵이 걸린다`() {
        val id = db.insert(LogEntry(title = "썸네일 시험", category = "기타"))
        db.addPhoto(id, false, ImageStore.importFile(ctx, sampleJpeg(400, 400, "c.jpg"))!!, "")

        val activity = Robolectric.buildActivity(
            EditActivity::class.java,
            Intent().putExtra(EditActivity.EXTRA_ID, id)
        ).setup().get()
        val loaded = imageViews(activity.window.decorView)
            .filter { it.drawable != null && it.drawable.intrinsicWidth > 0 }
        assertEquals(1, loaded.size)
    }

    // ------------------------------------------------------------------- 도움

    private fun imageViews(root: View): List<ImageView> {
        val out = ArrayList<ImageView>()
        fun walk(v: View) {
            if (v is ImageView) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun luminanceSpread(bmp: Bitmap): Int {
        var lo = 255
        var hi = 0
        val stepX = maxOf(1, bmp.width / 32)
        val stepY = maxOf(1, bmp.height / 32)
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                val p = bmp.getPixel(x, y)
                val lum = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                if (lum < lo) lo = lum
                if (lum > hi) hi = lum
                x += stepX
            }
            y += stepY
        }
        return hi - lo
    }

    private fun distinctColors(bmp: Bitmap): Int {
        val colors = HashSet<Int>()
        val stepX = maxOf(1, bmp.width / 24)
        val stepY = maxOf(1, bmp.height / 24)
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                colors += bmp.getPixel(x, y)
                if (colors.size > 40) return colors.size
                x += stepX
            }
            y += stepY
        }
        return colors.size
    }
}
