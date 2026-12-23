package com.ju78young.tdworklog

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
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
import com.ju78young.tdworklog.data.ContactHit
import com.ju78young.tdworklog.data.LogDb
import com.ju78young.tdworklog.data.LogEntry
import com.ju78young.tdworklog.data.SearchMatch
import com.ju78young.tdworklog.ui.Highlight
import com.ju78young.tdworklog.ui.Ui
import com.ju78young.tdworklog.ui.dp
import com.ju78young.tdworklog.ui.dpf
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

    /** 검색 결과 정렬 — 관련도순(기본) ↔ 최신순 */
    private var sortByRelevance = true
    private lateinit var searchMetaRow: LinearLayout
    private lateinit var metaInfo: TextView
    private lateinit var sortBtn: TextView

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
        reload()
    }

    override fun onPause() {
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

        // 제목 줄 — 제목은 왼쪽, 오른쪽 끝에 「명함」「설정」큼직한 버튼
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(2))
        }
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow.addView(
            Ui.text(this, "업무메뉴얼", 25f, Ui.TEXT, true),
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f)
        )
        headRow.addView(
            Ui.tintBtn(this, "명함", Ui.ACCENT, sizeSp = 15f, minHeightDp = 46, minWidthDp = 64) {
                startActivity(Intent(this@MainActivity, ContactsActivity::class.java))
            },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = dp(8) }
        )
        headRow.addView(
            Ui.outlineBtn(this, "설정", Ui.TEXT, sizeSp = 15f, minHeightDp = 46, minWidthDp = 64) {
                startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
            },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP)
        )
        header.addView(headRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        subtitle = Ui.text(this, "", 13f, Ui.SUB)
        header.addView(subtitle, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) })
        column.addView(header)

        // 검색창
        val searchWrap = LinearLayout(this).apply { setPadding(dp(16), dp(4), dp(16), dp(8)) }
        val search = EditText(this).apply {
            hint = "제목·내용·표 값·명함 검색"
            contentDescription = "업무메뉴얼 검색"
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

        // 검색 중일 때만 보이는 줄 — 걸린 건수와 정렬 바꾸기(관련도순 ↔ 최신순)
        searchMetaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), dp(6))
            visibility = View.GONE
        }
        metaInfo = Ui.text(this, "", 13f, Ui.SUB, true)
        searchMetaRow.addView(metaInfo, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        sortBtn = Ui.outlineBtn(this, "정렬: 관련도순", Ui.ACCENT, sizeSp = 13f, minHeightDp = 40, padH = 12) {
            sortByRelevance = !sortByRelevance
            reload()
        }
        searchMetaRow.addView(sortBtn, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
        column.addView(searchMetaRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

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
                if (row is Row.Contact) openContacts(row.hit.contact.id)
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

        // 새 매뉴얼 버튼
        val fab = Ui.text(this, "＋ 새 매뉴얼", 17f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(56)
            contentDescription = "새 매뉴얼 작성"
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
        val searching = query.isNotBlank()
        val hits = if (searching) db.searchContactHits(query) else emptyList()

        // 검색 중이면 일지마다 어디에 걸렸는지(구분·요약·관련도)를 계산한다
        val infos = HashMap<Long, SearchMatch.Info>()
        if (searching) {
            for (e in all) {
                infos[e.id] = SearchMatch.info(e, db.photos(e.id), db.tables(e.id), db.contact(e.contactId), query)
            }
        }
        val orderedMine = if (searching && sortByRelevance) SearchMatch.sortByRelevance(mine, infos) else mine
        val orderedBuiltin = if (searching && sortByRelevance) SearchMatch.sortByRelevance(builtin, infos) else builtin

        // 검색어가 있으면 분류 칩과 상관없이 명함도 함께 보여 준다
        val chipFiltered = category != Categories.ALL
        val rows = ArrayList<Row>()
        if (orderedMine.isNotEmpty()) {
            rows += Row.Header(if (searching || chipFiltered) "내 매뉴얼 · 검색 ${orderedMine.size}건" else "내 매뉴얼 ${orderedMine.size}건")
            orderedMine.forEach { rows += Row.Item(it, infos[it.id]) }
        }
        if (orderedBuiltin.isNotEmpty()) {
            rows += Row.Header(if (searching || chipFiltered) "기본 자료 · 검색 ${orderedBuiltin.size}건" else "기본 자료 · PDF ${orderedBuiltin.size}쪽")
            orderedBuiltin.forEach { rows += Row.Item(it, infos[it.id]) }
        }
        if (hits.isNotEmpty()) {
            rows += Row.Header("명함 ${hits.size}건")
            hits.forEach { rows += Row.Contact(it) }
        }

        adapter.rows = rows
        adapter.notifyDataSetChanged()

        // 검색 결과 줄 — 건수와 정렬
        searchMetaRow.visibility = if (searching) View.VISIBLE else View.GONE
        if (searching) {
            metaInfo.text = "검색 결과 매뉴얼 ${all.size}건" + (if (hits.isNotEmpty()) " · 명함 ${hits.size}건" else "")
            sortBtn.text = if (sortByRelevance) "정렬: 관련도순" else "정렬: 최신순"
        }

        emptyView.text = when {
            searching -> "「${query.trim()}」에 맞는 매뉴얼이나 명함이 없습니다.\n다른 낱말로 찾아보세요."
            chipFiltered -> "$category 분류에 매뉴얼이 없습니다.\n다른 분류를 골라 보세요."
            else -> "아직 내 매뉴얼이 없습니다.\n＋ 새 매뉴얼로 첫 기록을 남겨 보세요."
        }
        emptyView.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE

        val (myCount, builtinCount, _) = db.counts()
        subtitle.text = when {
            searching -> listOf("「$query」", "매뉴얼 ${all.size}건")
                .plus(if (hits.isNotEmpty()) listOf("명함 ${hits.size}건") else emptyList())
                .joinToString(" · ")
            chipFiltered -> "$category · ${all.size}건"
            builtinCount > 0 -> "내 매뉴얼 ${myCount}건 · 기본 자료 ${builtinCount}쪽"
            else -> "내 매뉴얼 ${myCount}건"
        }
    }

    private fun openContacts(contactId: Long = 0L) {
        val intent = Intent(this, ContactsActivity::class.java)
        if (contactId > 0L) intent.putExtra(ContactsActivity.EXTRA_CONTACT_ID, contactId)
        startActivity(intent)
    }

    private fun openDetail(id: Long) {
        startActivity(Intent(this, DetailActivity::class.java).putExtra(DetailActivity.EXTRA_ID, id))
    }

    // ------------------------------------------------------------------ 목록 어댑터

    private sealed class Row {
        data class Header(val text: String) : Row()
        data class Item(val entry: LogEntry, val info: SearchMatch.Info? = null) : Row()
        data class Contact(val hit: ContactHit) : Row()
    }

    private inner class LogAdapter : BaseAdapter() {

        var rows: List<Row> = emptyList()

        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Any = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getViewTypeCount(): Int = 3
        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is Row.Header -> 0
            is Row.Item -> 1
            is Row.Contact -> 2
        }
        override fun isEnabled(position: Int): Boolean = rows[position] !is Row.Header

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            return when (val row = rows[position]) {
                is Row.Header -> headerView(row.text)
                is Row.Item -> itemView(row.entry, row.info)
                is Row.Contact -> contactView(row.hit)
            }
        }

        private fun headerView(text: String): View {
            val tv = Ui.text(this@MainActivity, text, 13f, Ui.SUB, true)
            tv.setPadding(dp(6), dp(16), dp(6), dp(7))
            tv.letterSpacing = 0.04f
            return tv
        }

        private fun itemView(entry: LogEntry, info: SearchMatch.Info?): View {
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

            // 검색 중이면 무엇에 걸렸는지(매뉴얼·장비·모델명·증상·원인·조치·표·사진 설명·연락처)를 먼저 보여 준다
            val searching = query.isNotBlank()
            if (searching && info != null && info.kinds.isNotEmpty()) {
                val kinds = Ui.text(
                    this@MainActivity,
                    "일치  ${info.kinds.joinToString(" · ")}",
                    12f,
                    Ui.ACCENT,
                    true
                )
                kinds.contentDescription = "검색 일치 구분 ${info.kinds.joinToString(", ")}"
                card.addView(kinds, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })
            }

            val title = Ui.text(this@MainActivity, Highlight.of(entry.title, query), 17f, Ui.TEXT, true).apply {
                maxLines = 2
            }
            card.addView(title, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })

            val preview = if (searching) info?.snippet ?: entry.preview() else entry.preview()
            if (preview.isNotBlank()) {
                val pv = Ui.text(this@MainActivity, Highlight.of(preview, query), 14f, Ui.SUB).apply { maxLines = 3 }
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

        /** 검색으로 걸린 명함 — 이름만 처도 담당 매뉴얼(장비)이 함께 보인다. */
        private fun contactView(hit: ContactHit): View {
            val contact = hit.contact
            val holder = FrameLayout(this@MainActivity)
            val card = Ui.card(this@MainActivity)
            card.setPadding(dp(16), dp(16), dp(16), dp(16))

            val head = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            head.addView(
                Ui.text(this@MainActivity, Highlight.of(contact.name, query), 18f, Ui.TEXT, true),
                LinearLayout.LayoutParams(0, Ui.WRAP, 1f)
            )
            head.addView(Ui.pill(this@MainActivity, "명함", Ui.ACCENT))
            card.addView(head, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

            if (query.isNotBlank()) {
                val ck = SearchMatch.contactKinds(contact, query)
                card.addView(
                    Ui.text(
                        this@MainActivity,
                        if (ck.isEmpty()) "연락처 일치" else "연락처 일치  ${ck.joinToString(" · ")}",
                        12f,
                        Ui.ACCENT,
                        true
                    ),
                    LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) }
                )
            }

            if (contact.affiliationLabel().isNotBlank()) {
                card.addView(
                    Ui.text(this@MainActivity, Highlight.of(contact.affiliationLabel(), query), 14f, Ui.SUB, true),
                    LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) }
                )
            }
            if (contact.memo.isNotBlank()) {
                card.addView(
                    Ui.text(this@MainActivity, Highlight.of(contact.memo, query), 14f, Ui.SUB).apply {
                        maxLines = 2
                        setLineSpacing(dp(3).toFloat(), 1f)
                    },
                    LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) }
                )
            }
            val contactLine = listOf(
                if (contact.phone.isNotBlank()) "전화  ${contact.phone}" else "",
                if (contact.email.isNotBlank()) "이메일  ${contact.email}" else ""
            ).filter { it.isNotBlank() }
            contactLine.forEach { line ->
                card.addView(
                    Ui.text(this@MainActivity, Highlight.of(line, query), 14f, Ui.TEXT).apply { setTextIsSelectable(true) },
                    LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(4) }
                )
            }

            if (hit.manuals.isNotEmpty()) {
                card.addView(
                    Ui.label(this@MainActivity, "담당 매뉴얼 ${hit.manuals.size}건"),
                    LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12) }
                )
                hit.manuals.take(MAX_MANUAL_ROWS).forEach { entry ->
                    card.addView(
                        manualRow(entry),
                        LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) }
                    )
                }
                if (hit.manuals.size > MAX_MANUAL_ROWS) {
                    card.addView(
                        Ui.text(this@MainActivity, "외 ${hit.manuals.size - MAX_MANUAL_ROWS}건은 명함첩에서 모두 볼 수 있습니다", 12f, Ui.SUB),
                        LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) }
                    )
                }
            } else {
                card.addView(
                    Ui.text(this@MainActivity, "연결된 매뉴얼 없음", 13f, Ui.SUB),
                    LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) }
                )
            }

            if (contact.phone.isNotBlank() || contact.email.isNotBlank()) {
                val actions = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                if (contact.phone.isNotBlank()) {
                    actions.addView(
                        Ui.tintBtn(this@MainActivity, "전화 걸기", Ui.ACCENT, sizeSp = 15f) { dial(contact.phone) },
                        LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(6) }
                    )
                }
                if (contact.email.isNotBlank()) {
                    actions.addView(
                        Ui.tintBtn(this@MainActivity, "메일 보내기", Ui.ACCENT, sizeSp = 15f) { mail(contact.email) },
                        LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply {
                            leftMargin = if (contact.phone.isNotBlank()) dp(6) else 0
                        }
                    )
                }
                card.addView(actions, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(14) })
            }

            card.addView(
                Ui.outlineBtn(this@MainActivity, "명함첩에서 보기", Ui.ACCENT, sizeSp = 15f) { openContacts(contact.id) },
                LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) }
            )

            holder.addView(card, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
            holder.setPadding(0, 0, 0, dp(12))
            return holder
        }

        /** 담당 매뉴얼 한 줄 — 누르면 그 매뉴얼로 간다. */
        private fun manualRow(entry: LogEntry): View {
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.round(Ui.alpha(Ui.ACCENT, 0.08f), dpf(10))
                setPadding(dp(12), dp(12), dp(12), dp(12))
                minimumHeight = dp(48)
                isClickable = true
                isFocusable = true
                contentDescription = "매뉴얼 ${entry.title} 열기"
                setOnClickListener { openDetail(entry.id) }
            }
            row.addView(
                Ui.text(this@MainActivity, Highlight.of(entry.title, query), 14f, Ui.ACCENT, true).apply {
                    maxLines = 2
                    setLineSpacing(dp(2).toFloat(), 1f)
                },
                LinearLayout.LayoutParams(0, Ui.WRAP, 1f)
            )
            val category = if (entry.category.isNotBlank()) entry.category else "매뉴얼"
            row.addView(
                Ui.text(this@MainActivity, "$category ›", 12f, Ui.ACCENT, true),
                LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = dp(8) }
            )
            return row
        }
    }

    private fun dial(phone: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}")))
        }.onFailure {
            Toast.makeText(this, "전화 앱을 열 수 없습니다", Toast.LENGTH_SHORT).show()
        }
    }

    private fun mail(email: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(email)}")))
        }.onFailure {
            Toast.makeText(this, "메일 앱을 열 수 없습니다", Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        /** 메인 검색 결과 카드에 펼쳐 보여 줄 담당 매뉴얼 수 */
        const val MAX_MANUAL_ROWS = 3
    }
}
