package com.ju78young.tdworklog

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogPhoto
import com.ju78young.tdworklog.ui.Ui
import com.ju78young.tdworklog.ui.ZoomableImageView
import com.ju78young.tdworklog.ui.dp
import com.ju78young.tdworklog.util.ImageStore

/** 사진·도면 확대 보기 — 핀치 줌, 끌어서 이동, 두 번 두드려 확대, 좌우로 넘기기 */
class ViewerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_ENTRY_ID = "entry_id"
        const val EXTRA_INDEX = "index"
        /** 담당자 명함 사진처럼 일지에 속하지 않은 사진 한 장을 볼 때 */
        const val EXTRA_PHOTO_PATH = "photo_path"
        const val EXTRA_PHOTO_CAPTION = "photo_caption"
    }

    private lateinit var db: LogDb
    private var photos: List<LogPhoto> = emptyList()
    private var index = 0

    private lateinit var zoom: ZoomableImageView
    private lateinit var counter: TextView
    private lateinit var caption: TextView
    private lateinit var prev: TextView
    private lateinit var next: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = LogDb.get(this)
        val entryId = intent.getLongExtra(EXTRA_ENTRY_ID, 0L)
        index = intent.getIntExtra(EXTRA_INDEX, 0)
        val singlePath = intent.getStringExtra(EXTRA_PHOTO_PATH).orEmpty()
        photos = if (singlePath.isNotBlank()) {
            listOf(
                LogPhoto(
                    isAsset = false,
                    path = singlePath,
                    caption = intent.getStringExtra(EXTRA_PHOTO_CAPTION).orEmpty()
                )
            )
        } else {
            db.photos(entryId)
        }
        setContentView(buildUi())
        show(index)
    }

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        zoom = ZoomableImageView(this).apply {
            onSwipe = { dir -> step(dir) }
        }
        root.addView(zoom, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        // 위 막대
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0x99000000.toInt())
            setPadding(dp(6), dp(8), dp(14), dp(8))
        }
        val close = Ui.btn(this, "✕  닫기", 0x33FFFFFF, Color.WHITE, sizeSp = 15f, minHeightDp = 44, padH = 14) {
            finish()
        }
        top.addView(close)
        counter = Ui.text(this, "", 14f, 0xFFDDDDDD.toInt(), true)
        top.addView(counter, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val hint = Ui.text(this, "두 손가락으로 확대", 13f, 0xFFE5E7EB.toInt())
        top.addView(hint)
        root.addView(
            top,
            FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP).apply { topMargin = dp(8) }
        )

        // 아래 막대
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0x99000000.toInt())
            setPadding(dp(14), dp(8), dp(14), dp(12))
        }
        caption = Ui.text(this, "", 13f, 0xFFE5E7EB.toInt()).apply { maxLines = 2 }
        bottom.addView(caption, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        prev = Ui.btn(this, "‹  이전 사진", 0x33FFFFFF, Color.WHITE, sizeSp = 15f, minHeightDp = 44, padH = 14) {
            step(-1)
        }
        nav.addView(prev)
        nav.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        next = Ui.btn(this, "다음 사진  ›", 0x33FFFFFF, Color.WHITE, sizeSp = 15f, minHeightDp = 44, padH = 14) {
            step(1)
        }
        nav.addView(next)
        bottom.addView(nav, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        root.addView(
            bottom,
            FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM)
        )
        return root
    }

    private fun step(dir: Int) {
        val target = index + dir
        if (target in photos.indices) show(target)
    }

    private fun show(i: Int) {
        if (photos.isEmpty()) {
            finish()
            return
        }
        index = i.coerceIn(0, photos.size - 1)
        val photo = photos[index]
        counter.text = "${index + 1} / ${photos.size}"
        caption.text = photo.caption.ifBlank { "사진 ${index + 1}" }
        prev.alpha = if (index > 0) 1f else 0.45f
        next.alpha = if (index < photos.size - 1) 1f else 0.45f
        prev.isEnabled = index > 0
        next.isEnabled = index < photos.size - 1

        // 도면은 확대해 읽어야 하므로 긴 변 3600px 로 읽는다
        val bmp = ImageStore.loadBitmap(this, photo.isAsset, photo.path, 3600)
        if (bmp == null) {
            // 파일이 없거나 그림이 아닌 파일 — 캄캄한 화면 대신 이유를 보여 준다
            caption.text = "사진을 불러올 수 없습니다 (파일이 없거나 그림 파일이 아닙니다)"
        }
        zoom.setBitmap(bmp)
    }

    override fun onDestroy() {
        super.onDestroy()
        zoom.setBitmap(null)
    }
}
