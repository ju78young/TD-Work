package com.ju78young.tdworklog.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 명함 OCR 줄 나누기 — 전화·이메일은 패턴, 이름·소속·직책은 추정. */
class BusinessCardParserTest {

    private fun lines(vararg texts: String) = texts.map { CardLine(it) }

    @Test
    fun `한국 명함에서 이름 소속 직책 전화 이메일을 뽑는다`() {
        val parsed = BusinessCardParser.parse(
            listOf(
                CardLine("테스트방송 미디어기술국", 30),
                CardLine("홍길동", 60),
                CardLine("기술팀 과장", 28),
                CardLine("010-1234-5678", 26),
                CardLine("gildong@example.com", 26)
            )
        )
        assertEquals("홍길동", parsed.name)
        assertTrue(parsed.organization.contains("테스트방송"))
        assertEquals("과장", parsed.title)
        assertEquals("010-1234-5678", parsed.phone)
        assertEquals("gildong@example.com", parsed.email)
    }

    @Test
    fun `이름과 직책이 한 줄이어도 나눈다`() {
        val parsed = BusinessCardParser.parse(
            lines("장비솔루션 주식회사", "김철수 부장", "M. 010 9876 5432", "T. 02-123-4567")
        )
        assertEquals("김철수", parsed.name)
        assertEquals("부장", parsed.title)
        // 휴대폰을 사무실 전화보다 먼저 쓴다
        assertEquals("010-9876-5432", parsed.phone)
        assertTrue(parsed.organization.contains("장비솔루션"))
    }

    @Test
    fun `팩스 번호는 전화로 쓰지 않고 주소와 홈페이지는 메모로 간다`() {
        val parsed = BusinessCardParser.parse(
            lines(
                "이영희",
                "대표이사",
                "FAX 052-123-4567",
                "울산광역시 남구 삼산로 123",
                "www.example.com"
            )
        )
        assertEquals("이영희", parsed.name)
        assertEquals("대표이사", parsed.title)
        assertEquals("", parsed.phone)
        assertTrue(parsed.memo.contains("삼산로"))
        assertTrue(parsed.memo.contains("www.example.com"))
    }

    @Test
    fun `띄어 쓴 이름과 +82 전화번호를 정리한다`() {
        val parsed = BusinessCardParser.parse(
            lines("박 민 수", "선임 엔지니어", "+82-10-1111-2222", "minsu.park@example.co.kr")
        )
        assertEquals("박민수", parsed.name)
        assertEquals("010-1111-2222", parsed.phone)
        assertEquals("minsu.park@example.co.kr", parsed.email)
    }

    @Test
    fun `빈 줄만 있으면 빈 결과다`() {
        assertTrue(BusinessCardParser.parse(lines("", "  ")).isEmpty())
        assertTrue(BusinessCardParser.parse(emptyList()).isEmpty())
    }

    @Test
    fun `직책이 이름 앞에 있어도 이름 칸에 직책이 들어가지 않는다`() {
        val parsed = BusinessCardParser.parse(
            lines("가나다시스템(주)", "상무이사 홍길동", "010-1234-5678", "gildong@example.com")
        )
        assertEquals("홍길동", parsed.name)
        assertEquals("상무이사", parsed.title)
        assertTrue(parsed.organization.contains("가나다시스템"))
    }

    @Test
    fun `전무이사와 계장도 직책으로 나눈다`() {
        val a = BusinessCardParser.parse(lines("예시전자 주식회사", "김철수 전무이사"))
        assertEquals("김철수", a.name)
        assertEquals("전무이사", a.title)
        val b = BusinessCardParser.parse(lines("예시전자 주식회사", "계장 이영희"))
        assertEquals("이영희", b.name)
        assertEquals("계장", b.title)
    }

    @Test
    fun `이름이 잘려 일부만 읽혀도 직책이 이름이 되지 않는다`() {
        // 사진 오른쪽이 잘려 이름이 한 글자만 남은 경우
        val parsed = BusinessCardParser.parse(
            listOf(
                CardLine("가나다시스템(주)", 30),
                CardLine("상무이사 홍", 60),
                CardLine("010-1234-5678", 26)
            )
        )
        assertEquals("상무이사", parsed.title)
        assertTrue(parsed.name != "상무이사")
        assertEquals("", parsed.name)
    }

    @Test
    fun `직책만 읽히면 이름 칸은 비워 둔다`() {
        val parsed = BusinessCardParser.parse(
            lines("가나다시스템(주)", "상무이사", "010-1234-5678")
        )
        assertEquals("", parsed.name)
        assertEquals("상무이사", parsed.title)
    }

    @Test
    fun `이름과 직책이 붙어 있어도 나눈다`() {
        val parsed = BusinessCardParser.parse(lines("예시솔루션 주식회사", "홍길동상무이사"))
        assertEquals("홍길동", parsed.name)
        assertEquals("상무이사", parsed.title)
    }

    @Test
    fun `회사명 줄은 이름 후보가 되지 않는다`() {
        val parsed = BusinessCardParser.parse(lines("주식회사", "010-1234-5678"))
        assertEquals("", parsed.name)
    }

    @Test
    fun `전화번호 하이픈을 한국 꼴로 넣는다`() {
        assertEquals("010-1234-5678", BusinessCardParser.formatPhone("01012345678"))
        assertEquals("02-123-4567", BusinessCardParser.formatPhone("021234567"))
        assertEquals("052-123-4567", BusinessCardParser.formatPhone("0521234567"))
        assertEquals("1588-1234", BusinessCardParser.formatPhone("15881234"))
    }
}
