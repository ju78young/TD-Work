package com.ju78young.tdworklog.data

/**
 * 검색 결과 카드에 붙일 「무엇이 걸렸는지」 구분 표시와 관련도·요약.
 * 화면 코드와 상관없는 순수 계산이라 JVM 단위 시험으로 그대로 검증한다.
 *
 * 구분: 매뉴얼(제목) · 장비·모델명(keywords) · 증상 · 원인 · 조치 · 메모 · 표 · 사진 설명 · 연락처(명함)
 */
object SearchMatch {

    const val MANUAL = "매뉴얼"
    const val CATEGORY = "분류"
    const val SYMPTOM = "증상"
    const val CAUSE = "원인"
    const val ACTION = "조치"
    const val MEMO = "메모"
    const val KEYWORDS = "장비·모델명"
    const val TABLE = "표"
    const val PHOTO = "사진 설명"
    const val CONTACT = "연락처"

    /** 카드 한 건에 붙일 구분들, 검색어가 걸린 칸의 앞뒤 요약, 관련도 점수 */
    data class Info(
        val kinds: List<String> = emptyList(),
        val snippet: String = "",
        val score: Int = 0
    )

    private fun has(text: String, token: String): Boolean =
        token.isNotEmpty() && text.contains(token, ignoreCase = true)

    private fun anyToken(parts: List<String>, tokens: List<String>): Boolean =
        parts.any { p -> p.isNotBlank() && tokens.any { has(p, it) } }

    /** 명함의 칸 이름으로 값 꺼내기 */
    fun contactField(c: ContactPerson, field: String): String = when (field) {
        "name" -> c.name
        "organization" -> c.organization
        "title" -> c.title
        "phone" -> c.phone
        "email" -> c.email
        else -> c.memo
    }

    /**
     * 일지 한 건이 검색어에 어디서 걸렸는지 계산한다.
     * 제목·장비명에 걸릴수록 점수가 높아 관련도순 정렬에 쓴다.
     */
    fun info(
        entry: LogEntry,
        photos: List<LogPhoto>,
        tables: List<LogTable>,
        contact: ContactPerson?,
        query: String
    ): Info {
        val tokens = SearchQuery.tokens(query)
        if (tokens.isEmpty()) return Info(emptyList(), entry.preview(), 0)

        val kinds = ArrayList<String>()
        var score = 0
        if (anyToken(listOf(entry.title), tokens)) { kinds += MANUAL; score += 100 }
        if (anyToken(listOf(entry.keywords), tokens)) { kinds += KEYWORDS; score += 60 }
        if (anyToken(listOf(entry.category), tokens)) { kinds += CATEGORY; score += 40 }
        if (anyToken(listOf(entry.symptom), tokens)) { kinds += SYMPTOM; score += 50 }
        if (anyToken(listOf(entry.cause), tokens)) { kinds += CAUSE; score += 30 }
        if (anyToken(listOf(entry.action), tokens)) { kinds += ACTION; score += 30 }
        if (anyToken(listOf(entry.memo), tokens)) { kinds += MEMO; score += 20 }
        val tableHit = tables.any { t -> t.cells.any { row -> row.any { cell -> tokens.any { has(cell, it) } } } }
        if (tableHit) { kinds += TABLE; score += 25 }
        val photoHit = photos.any { p -> tokens.any { has(p.caption, it) } }
        if (photoHit) { kinds += PHOTO; score += 15 }
        val contactHit = contact != null && tokens.any { t ->
            SearchQuery.CONTACT_FIELDS.any { f -> has(contactField(contact, f), t) }
        }
        if (contactHit) { kinds += CONTACT; score += 20 }
        // 모든 낱말이 제목에 들어 있으면 맨 위로
        if (tokens.all { has(entry.title, it) }) score += 50

        return Info(kinds, snippet(entry, photos, tables, contact, tokens), score)
    }

    /** 검색어가 걸린 칸에서 앞뒤를 잘라 보여 줄 요약을 고른다(없으면 본문 첫 부분). */
    fun snippet(
        entry: LogEntry,
        photos: List<LogPhoto>,
        tables: List<LogTable>,
        contact: ContactPerson?,
        tokens: List<String>,
        max: Int = 90
    ): String {
        val sources = ArrayList<String>()
        if (entry.symptom.isNotBlank()) sources += entry.symptom
        if (entry.action.isNotBlank()) sources += entry.action
        if (entry.cause.isNotBlank()) sources += entry.cause
        if (entry.memo.isNotBlank()) sources += entry.memo
        if (entry.keywords.isNotBlank()) sources += entry.keywords
        tables.forEach { t -> t.cells.forEach { row -> sources += row.filter { it.isNotBlank() }.joinToString(" · ") } }
        photos.forEach { p -> if (p.caption.isNotBlank()) sources += p.caption }
        if (contact != null) {
            sources += listOf(contact.name, contact.organization, contact.title, contact.phone, contact.email, contact.memo)
                .filter { it.isNotBlank() }
        }
        val hit = sources.firstOrNull { s -> tokens.any { has(s, it) } }
        val source = hit ?: entry.preview()
        return cutAround(source.ifBlank { entry.title }, tokens, max)
    }

    /** 긴 글에서 검색어가 처음 나오는 곳 주변만 잘라 낸다. 잘린 쪽에는 「…」 */
    fun cutAround(text: String, tokens: List<String>, max: Int = 90): String {
        val flat = text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (flat.length <= max) return flat
        val lower = flat.lowercase()
        val idx = tokens.map { lower.indexOf(it.lowercase()) }.filter { it >= 0 }.minOrNull() ?: 0
        val start = (idx - max / 3).coerceAtLeast(0)
        val end = (start + max).coerceAtMost(flat.length)
        return (if (start > 0) "…" else "") + flat.substring(start, end) + (if (end < flat.length) "…" else "")
    }

    /** 명함 카드에 붙일 구분 — 이름·소속·직책·전화·이메일·메모 중 검색어가 걸린 칸 */
    fun contactKinds(contact: ContactPerson, query: String): List<String> {
        val tokens = SearchQuery.tokens(query)
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        if (anyToken(listOf(contact.name), tokens)) out += "이름"
        if (anyToken(listOf(contact.organization), tokens)) out += "소속"
        if (anyToken(listOf(contact.title), tokens)) out += "직책"
        if (anyToken(listOf(contact.phone), tokens)) out += "전화"
        if (anyToken(listOf(contact.email), tokens)) out += "이메일"
        if (anyToken(listOf(contact.memo), tokens)) out += "메모"
        return out
    }

    /** 관련도순 정렬 — 점수가 높은 것이 앞, 같으면 원래 순서(날짜 최신순)를 지킨다. */
    fun sortByRelevance(entries: List<LogEntry>, infos: Map<Long, Info>): List<LogEntry> =
        entries.sortedByDescending { infos[it.id]?.score ?: 0 }
}
