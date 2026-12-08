package com.ju78young.tdworklog.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryTest {

    @Test
    fun `검색어가 없으면 조건 없음`() {
        val (where, args) = SearchQuery.where("", Categories.ALL)
        assertEquals("1=1", where)
        assertEquals(0, args.size)
    }

    @Test
    fun `한 낱말은 모든 칸을 훑는 OR 묶음이 된다`() {
        val (where, args) = SearchQuery.where("스위처", Categories.ALL)
        assertTrue(where.contains("title LIKE ?"))
        assertTrue(where.contains("keywords LIKE ?"))
        assertTrue(where.contains("FROM tables"))
        assertTrue(where.contains("FROM photos"))
        assertTrue(where.contains(" OR "))
        assertEquals(SearchQuery.CONDITIONS_PER_TOKEN, args.size)
        assertEquals("%스위처%", args[0])
    }

    @Test
    fun `공백으로 나눈 낱말은 모두 만족해야 한다(AND)`() {
        val (where, args) = SearchQuery.where("스위처 스냅샷 24", Categories.ALL)
        assertEquals(3, where.split(") AND (").size)
        assertEquals(SearchQuery.CONDITIONS_PER_TOKEN * 3, args.size)
        assertTrue(where.contains(" AND "))
    }

    @Test
    fun `카테고리 필터가 붙는다`() {
        val (where, args) = SearchQuery.where("", "서버/네트워크")
        assertEquals("category = ?", where)
        assertEquals(listOf("서버/네트워크"), args.toList())
    }

    @Test
    fun `전체 카테고리는 필터하지 않는다`() {
        val (where, _) = SearchQuery.where("자막", Categories.ALL)
        assertTrue(!where.contains("category = ?"))
    }

    @Test
    fun `LIKE 예약 문자를 이스케이프한다`() {
        assertEquals("100\\%", SearchQuery.escape("100%"))
        assertEquals("a\\_b", SearchQuery.escape("a_b"))
        assertEquals("c\\\\d", SearchQuery.escape("c\\d"))
        val (where, args) = SearchQuery.where("100%", Categories.ALL)
        assertTrue(where.contains("ESCAPE"))
        assertEquals("%100\\%%", args[0])
    }

    @Test
    fun `표와 사진 설명도 검색한다`() {
        val (where, _) = SearchQuery.where("10.0.0.4", Categories.ALL)
        assertTrue(where.contains("t.cells LIKE ?"))
        assertTrue(where.contains("p.caption LIKE ?"))
    }

    @Test
    fun `앞뒤 공백과 빈 토큰은 버린다`() {
        assertEquals(listOf("자막", "파일"), SearchQuery.tokens("  자막   파일  "))
    }
}
