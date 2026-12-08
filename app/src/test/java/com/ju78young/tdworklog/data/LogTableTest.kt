package com.ju78young.tdworklog.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogTableTest {

    @Test
    fun `표 값은 JSON 으로 저장하고 그대로 읽는다`() {
        val table = LogTable(
            title = "장비별 IP",
            hasHeader = true,
            cells = listOf(
                listOf("IP 주소", "사용자", "ID", "Pass"),
                listOf("10.0.0.12", "user-a", "acct1", "pass1"),
                listOf("10.0.0.13", "user-b", "acct2", "pass2")
            )
        )
        val json = table.toJson()
        val back = LogTable.parseCells(json)
        assertEquals(3, back.size)
        assertEquals(4, back[0].size)
        assertEquals("10.0.0.13", back[2][0])
        assertEquals("Pass", back[0][3])
    }

    @Test
    fun `행과 열을 늘리고 줄인다`() {
        val base = listOf(listOf("a", "b"), listOf("c", "d"))
        val grown = LogTable.resize(base, 3, 3)
        assertEquals(3, grown.size)
        assertEquals(listOf("a", "b", ""), grown[0])
        assertEquals(listOf("", "", ""), grown[2])

        val shrunk = LogTable.resize(base, 1, 1)
        assertEquals(1, shrunk.size)
        assertEquals(listOf("a"), shrunk[0])
    }

    @Test
    fun `깨진 값은 빈 표로`() {
        assertTrue(LogTable.parseCells("{oops").isEmpty())
        assertTrue(LogTable.parseCells("").isEmpty())
    }

    @Test
    fun `표가 백업 JSON 을 오가도 그대로`() {
        val entry = LogEntry(title = "표 있는 일지", category = "서버/네트워크")
        val table = LogTable(title = "장비별 IP", hasHeader = true, cells = listOf(listOf("장비", "IP"), listOf("SW-A", "10.0.0.5")))
        val json = BackupFormat.toJson(listOf(entry), emptyMap(), "지금", mapOf(0L to listOf(table)))
        val parsed = BackupFormat.parse(json)
        val t = parsed.entries[0].tables.single()
        assertEquals("장비별 IP", t.title)
        assertTrue(t.hasHeader)
        assertEquals("10.0.0.5", t.cell(1, 1))
        assertEquals(2, t.cols)
    }
}
