package com.ju78young.tdworklog.data

/**
 * 검색 조건을 SQL 조각으로 바꾼다.
 * 안드로이드에 기대지 않는 순수 함수라 JVM 단위 테스트로 그대로 검증한다.
 *
 * 일지 본문뿐 아니라 표 칸 값, 사진 설명, 담당자 명함 정보도 함께 찾는다.
 * (예: "10.0.0.4", "장비-A")
 */
object SearchQuery {

    /** 검색 대상 칸 — 제목·카테고리·현상·원인·조치·메모·장비표기 */
    val FIELDS = arrayOf("title", "category", "symptom", "cause", "action", "memo", "keywords")

    /** 한 낱말이 찾는 자리 수 — FIELDS + 표 칸 + 사진 설명 + 담당자 6칸 */
    const val CONDITIONS_PER_TOKEN = 15

    fun tokens(query: String): List<String> =
        query.trim().split(Regex("\\s+")).map { it.trim() }.filter { it.isNotEmpty() }

    /** LIKE 에서 뜻이 있는 문자(% _ \)를 그대로 찾도록 이스케이프 */
    fun escape(token: String): String =
        token.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    /**
     * @param query 검색어 (공백으로 나눈 토큰은 모두 만족해야 한다)
     * @param category 카테고리 필터. null/빈 값/"전체" 면 필터 없음
     * @param alias entries 테이블 별칭 (LogDb 는 "e" 를 쓴다)
     * @return WHERE 절과 바인딩 인자
     */
    fun where(query: String, category: String?, alias: String = "e"): Pair<String, Array<String>> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (!category.isNullOrBlank() && category != Categories.ALL) {
            clauses += "category = ?"
            args += category
        }

        for (token in tokens(query)) {
            val like = "%" + escape(token) + "%"
            val parts = mutableListOf<String>()
            for (field in FIELDS) parts += "$field LIKE ? ESCAPE '\\'"
            parts += "EXISTS (SELECT 1 FROM tables t WHERE t.entry_id = $alias.id AND t.cells LIKE ? ESCAPE '\\')"
            parts += "EXISTS (SELECT 1 FROM photos p WHERE p.entry_id = $alias.id AND p.caption LIKE ? ESCAPE '\\')"
            parts += "EXISTS (SELECT 1 FROM contacts c WHERE c.id = $alias.contact_id AND " +
                "(c.name LIKE ? ESCAPE '\\' OR c.organization LIKE ? ESCAPE '\\' OR " +
                "c.title LIKE ? ESCAPE '\\' OR c.phone LIKE ? ESCAPE '\\' OR " +
                "c.email LIKE ? ESCAPE '\\' OR c.memo LIKE ? ESCAPE '\\'))"
            clauses += "(" + parts.joinToString(" OR ") + ")"
            repeat(CONDITIONS_PER_TOKEN) { args += like }
        }

        val where = if (clauses.isEmpty()) "1=1" else clauses.joinToString(" AND ")
        return where to args.toTypedArray()
    }
}
