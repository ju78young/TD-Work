package com.ju78young.tdworklog

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.ju78young.tdworklog.data.Categories
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.ui.Ui
import com.ju78young.tdworklog.ui.dp
import com.ju78young.tdworklog.ui.dpf
import com.ju78young.tdworklog.google.GoogleAuth
import com.ju78young.tdworklog.pdf.PdfExportFlow
import com.ju78young.tdworklog.settings.AppPrefs
import com.ju78young.tdworklog.update.UpdateChecker
import com.ju78young.tdworklog.update.UpdateInfo
import com.ju78young.tdworklog.update.UpdateInstaller

class MainActivity : ComponentActivity() {

    private lateinit var db: LogDb
    private lateinit var listView: ListView
    private lateinit var adapter: LogAdapter
    private lateinit var emptyView: TextView
    private lateinit var subtitle: TextView
    private val chips = HashMap<String, TextView>()

    private var query: String = ""
    private var category: String = Categories.ALL

    private val handler = Handler(Looper.getMainLooper())
    private val reloadRunnable = Runnable { reload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = LogDb.get(this)
        setContentView(buildUi())
        maybeAutoCheckUpdate()
    }

    override fun onResume() {
        super.onResume()
        GoogleAuth.onAppForeground()
        reload()
    }

    override fun onPause() {
        GoogleAuth.onAppBackground()
        super.onPause()
    }

    /** 앱을 열 때마다 GitHub 최신 릴리즈를 조용히 확인한다(1시간에 한 번). */
    private fun maybeAutoCheckUpdate() {
        val url = UpdateChecker.GITHUB_URL
        if (System.currentTimeMillis() - AppPrefs.lastCheck(this) < 60 * 60 * 1000L) return
        Thread {
            val found: UpdateInfo? = UpdateChecker.fetch(url)
            AppPrefs.setLastCheck(this, System.currentTimeMillis())
            if (found == null) return@Thread
            if (!UpdateChecker.isNewer(BuildConfig.VERSION_CODE, found.versionCode)) return@Thread
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
                    .setTitle("새 버전 v${found.versionName}")
                    .setMessage((found.notes.ifBlank { "새 버전이 있습니다." }) + "\n\n지금 내려받아 설치할까요?")
                    .setPositiveButton("지금 업데이트") { _, _ ->
                        UpdateInstaller.downloadAndInstall(this, found)
                    }
                    .setNegativeButton("나중에", null)
                    .show()
            }
        }.start()
    }

    override fun onDestroy() {
        handler.removeCallbacks(reloadRunnable)
        super.onDestroy()
    }

    // ------------------------------------------------------------------ 화면 구성

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(column, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        // 제목 줄
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(8), dp(4))
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(Ui.text(this, "TD 업무일지", 23f, Ui.TEXT, true))
        subtitle = Ui.text(this, "", 13f, Ui.SUB)
        titles.addView(subtitle, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = dp(3) })
        header.addView(titles, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val contacts = Ui.textButton(this, "담당자", Ui.ACCENT, 14f).apply {
            contentDescription = "담당자 명함 열기"
            setOnClickListener { startActivity(Intent(this@MainActivity, ContactsActivity::class.java)) }
        }
        header.addView(contacts)
        val settings = Ui.textButton(this, "설정", Ui.SUB, 14f).apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        header.addView(settings)
        val pdf = Ui.textButton(this, "PDF", Ui.ACCENT, 14f).apply {
            contentDescription = "전체 일지 PDF 내보내기"
            setOnClickListener { PdfExportFlow.book(this@MainActivity) }
        }
        header.addView(pdf)
        column.addView(header)

        // 검색창
        val searchWrap = LinearLayout(this).apply { setPadding(dp(16), dp(4), dp(16), dp(8)) }
        val search = EditText(this).apply {
            hint = "제목·내용·표 값·담당자 검색"
            contentDescription = "업무일지 검색"
            setSingleLine(true)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.HINT)
            background = Ui.round(Ui.CARD, dpf(12), Ui.LINE, dp(1))
            minHeight = dp(56)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString() ?: ""
                    handler.removeCallbacks(reloadRunnable)
                    handler.postDelayed(reloadRunnable, 140)
                }
            })
        }
        searchWrap.addView(search, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        column.addView(searchWrap)

        // 카테고리 칩
        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        for (name in listOf(Categories.ALL) + Categories.list) {
            val chip = Ui.text(this, name, 14f, Ui.SUB, true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(Ui.TOUCH_DP)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                contentDescription = "$name 분류"
                setOnClickListener {
                    category = name
                    paintChips()
                    reload()
                }
            }
            chips[name] = chip
            chipRow.addView(chip, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = dp(8) })
        }
        chipScroll.addView(chipRow)
        column.addView(chipScroll, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        // 목록
        val listAdapter = LogAdapter()
        listView = ListView(this).apply {
            divider = null
            dividerHeight = 0
            setSelector(ColorDrawable(Color.TRANSPARENT))
            clipToPadding = false
            setPadding(dp(12), dp(2), dp(12), dp(104))
            adapter = listAdapter
            setOnItemClickListener { _, _, position, _ ->
                val row = listAdapter.rows.getOrNull(position)
                if (row is Row.Item) openDetail(row.entry.id)
            }
        }
        adapter = listAdapter
        column.addView(listView, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        // 결과 없음
        emptyView = Ui.text(this, "", 15f, Ui.SUB).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        root.addView(
            emptyView,
            FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER).apply {
                leftMargin = dp(32); rightMargin = dp(32)
            }
        )

        // 새 일지 버튼
        val fab = Ui.text(this, "새 일지", 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(56)
            contentDescription = "새 업무일지 작성"
            background = Ui.round(Ui.ACCENT, dpf(26))
            setPadding(dp(24), dp(16), dp(24), dp(16))
            elevation = dpf(6)
            setOnClickListener { startActivity(Intent(this@MainActivity, EditActivity::class.java)) }
        }
        root.addView(
            fab,
            FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(16); bottomMargin = dp(22)
            }
        )

        paintChips()
        return root
    }

    private fun paintChips() {
        for ((name, chip) in chips) {
            val on = name == category
            chip.background = if (on) {
                Ui.round(Ui.ACCENT, dpf(20))
            } else {
                Ui.round(Ui.CARD, dpf(20), Ui.LINE, dp(1))
            }
            chip.setTextColor(if (on) Color.WHITE else Ui.SUB)
        }
    }

    // ------------------------------------------------------------------ 목록 갱신

    private fun reload() {
        val all = db.list(query, category)
        val mine = all.filter { !it.isBuiltin }
        val builtin = all.filter { it.isBuiltin }
        val searching = query.isNotBlank() || category != Categories.ALL

        val rows = ArrayList<Row>()
        if (mine.isNotEmpty()) {
            rows += Row.Header(if (searching) "내 업무일지 · 검색 ${mine.size}건" else "내 업무일지 ${mine.size}건")
            mine.forEach { rows += Row.Item(it) }
        }
        if (builtin.isNotEmpty()) {
            rows += Row.Header(if (searching) "기본 자료 · 검색 ${builtin.size}건" else "기본 자료 · PDF ${builtin.size}쪽")
            builtin.forEach { rows += Row.Item(it) }
        }

        adapter.rows = rows
        adapter.notifyDataSetChanged()

        emptyView.text = if (searching) {
            "검색 결과가 없습니다.\n다른 낱말로 찾아보세요."
        } else {
            "아직 내 일지가 없습니다.\n새 일지로 첫 기록을 남겨 보세요."
        }
        emptyView.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE

        val (myCount, builtinCount, _) = db.counts()
        subtitle.text = when {
            query.isNotBlank() -> "「$query」 검색 ${all.size}건"
            category != Categories.ALL -> "$category · ${all.size}건"
            builtinCount > 0 -> "내 일지 ${myCount}건 · 기본 자료 ${builtinCount}쪽"
            else -> "내 일지 ${myCount}건"
        }
    }

    private fun openDetail(id: Long) {
        startActivity(Intent(this, DetailActivity::class.java).putExtra(DetailActivity.EXTRA_ID, id))
    }

    // ------------------------------------------------------------------ 목록 어댑터

    private sealed class Row {
        data class Header(val text: String) : Row()
        data class Item(val entry: LogEntry) : Row()
    }

    private inner class LogAdapter : BaseAdapter() {

        var rows: List<Row> = emptyList()

        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Any = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getViewTypeCount(): Int = 2
        override fun getItemViewType(position: Int): Int = if (rows[position] is Row.Header) 0 else 1
        override fun isEnabled(position: Int): Boolean = rows[position] is Row.Item

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            return when (val row = rows[position]) {
                is Row.Header -> headerView(row.text)
                is Row.Item -> itemView(row.entry)
            }
        }

        private fun headerView(text: String): View {
            val tv = Ui.text(this@MainActivity, text, 13f, Ui.SUB, true)
            tv.setPadding(dp(6), dp(16), dp(6), dp(7))
            tv.letterSpacing = 0.04f
            return tv
        }

        private fun itemView(entry: LogEntry): View {
            val holder = FrameLayout(this@MainActivity)
            val card = Ui.card(this@MainActivity)
            card.setPadding(dp(16), dp(16), dp(16), dp(16))

            val top = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val color = Categories.color(entry.category)
            top.addView(Ui.pill(this@MainActivity, entry.category, color))
            val meta = if (entry.isBuiltin) {
                if (entry.page > 0) "PDF p.${entry.page}" else "기본 자료"
            } else {
                Ui.fmtDate(entry.date)
            }
            if (meta.isNotBlank()) {
                val metaTv = Ui.text(this@MainActivity, meta, 12f, Ui.SUB)
                top.addView(metaTv, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply {
                    gravity = Gravity.END
                    leftMargin = dp(8)
                })
            } else {
                top.addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            }
            card.addView(top, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

            val title = Ui.text(this@MainActivity, entry.title, 17f, Ui.TEXT, true).apply {
                maxLines = 2
            }
            card.addView(title, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })

            val preview = entry.preview()
            if (preview.isNotBlank()) {
                val pv = Ui.text(this@MainActivity, preview, 14f, Ui.SUB).apply { maxLines = 2 }
                card.addView(pv, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(5) })
            }

            if (entry.photoCount > 0) {
                val photo = Ui.text(this@MainActivity, "사진 ${entry.photoCount}장", 12f, color, true)
                card.addView(photo, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = dp(7) })
            }

            holder.addView(card, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
            holder.setPadding(0, 0, 0, dp(12))
            return holder
        }
    }
}
