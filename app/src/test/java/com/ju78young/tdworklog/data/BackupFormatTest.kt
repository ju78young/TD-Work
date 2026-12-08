package com.ju78young.tdworklog.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupFormatTest {

    private fun sample() = listOf(
        LogEntry(
            id = 7,
            title = "생방송 중 \"자막기\" 글씨 안 보임",
            category = "트러블슈팅",
            date = "2026-12-08",
            symptom = "모니터에 글씨가 안 나옴\n두 번째 줄",
            cause = "중계 장비 고장",
            action = "예비 라인으로 대체",
            memo = "백슬래시 \\ 와 퍼센트 % 도 그대로",
            keywords = "",
            page = 0,
            isBuiltin = false,
            sortOrder = 0,
            updatedAt = 1765200000000L,
            photoCount = 2
        ),
        LogEntry(
            id = 9,
            title = "영상 서버 관리 — 파일 삭제",
            category = "서버/네트워크",
            isBuiltin = true,
            page = 9,
            sortOrder = 9,
            keywords = "파일 삭제 Taker",
            updatedAt = 1765200000000L,
            photoCount = 5
        )
    )

    private fun photos() = mapOf(
        7L to listOf(
            LogPhoto(id = 1, entryId = 7, isAsset = false, path = "p_1765200000_123.jpg", caption = "사진 1"),
            LogPhoto(id = 2, entryId = 7, isAsset = true, path = "img/p09_1.jpg", caption = "화면 캡처")
        ),
        9L to listOf(
            LogPhoto(id = 3, entryId = 9, isAsset = true, path = "img/p09.jpg", caption = "PDF p.9 원본 쪽")
        )
    )

    @Test
    fun `JSON 으로 내보내고 그대로 다시 읽는다`() {
        val json = BackupFormat.toJson(sample(), photos(), "2026-12-08 14:00")
        val parsed = BackupFormat.parse(json)

        assertEquals(BackupFormat.VERSION, parsed.version)
        assertEquals("2026-12-08 14:00", parsed.exportedAt)
        assertEquals(2, parsed.entries.size)

        val log = parsed.entries[0].entry
        assertEquals("생방송 중 \"자막기\" 글씨 안 보임", log.title)
        assertEquals("트러블슈팅", log.category)
        assertEquals("2026-12-08", log.date)
        assertTrue(log.symptom.contains("\n"))
        assertEquals("백슬래시 \\ 와 퍼센트 % 도 그대로", log.memo)
        assertTrue(!log.isBuiltin)

        val pics = parsed.entries[0].photos
        assertEquals(2, pics.size)
        assertEquals("p_1765200000_123.jpg", pics[0].path)
        assertTrue(!pics[0].isAsset)
        assertTrue(pics[1].isAsset)
        assertEquals("img/p09_1.jpg", pics[1].path)

        val builtin = parsed.entries[1].entry
        assertTrue(builtin.isBuiltin)
        assertEquals(9, builtin.page)
        assertEquals("파일 삭제 Taker", builtin.keywords)
    }

    @Test
    fun `가져온 일지는 새 id 로 만들어지도록 id 를 비운다`() {
        val parsed = BackupFormat.parse(BackupFormat.toJson(sample(), photos(), "지금"))
        assertTrue(parsed.entries.all { it.entry.id == 0L })
    }

    @Test
    fun `사진 없는 일지도 읽힌다`() {
        val json = BackupFormat.toJson(listOf(LogEntry(title = "사진 없음", category = "기타")), emptyMap(), "지금")
        val parsed = BackupFormat.parse(json)
        assertEquals(1, parsed.entries.size)
        assertTrue(parsed.entries[0].photos.isEmpty())
    }

    @Test
    fun `형식이 다르면 예외`() {
        try {
            BackupFormat.parse("[]")
            assertTrue("예외가 나야 한다", false)
        } catch (e: Exception) {
            assertTrue(true)
        }
    }
}
