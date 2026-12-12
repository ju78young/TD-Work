package com.ju78young.tdworklog.ocr

/** OCR 이 읽은 한 줄. height 는 글자 상자 높이(px) — 이름처럼 큰 글자를 가려낼 때 쓴다. */
data class CardLine(val text: String, val height: Int = 0)

/** 명함 사진에서 뽑아낸 담당자 정보. 못 뽑은 칸은 빈 문자열이다. */
data class ParsedCard(
    val name: String = "",
    val organization: String = "",
    val title: String = "",
    val phone: String = "",
    val email: String = "",
    val memo: String = ""
) {
    fun foundLabels(): List<String> = buildList {
        if (name.isNotBlank()) add("이름")
        if (organization.isNotBlank()) add("소속")
        if (title.isNotBlank()) add("직책")
        if (phone.isNotBlank()) add("전화번호")
        if (email.isNotBlank()) add("이메일")
    }

    fun isEmpty(): Boolean =
        name.isBlank() && organization.isBlank() && title.isBlank() &&
            phone.isBlank() && email.isBlank() && memo.isBlank()
}

/**
 * 명함 OCR 줄들을 이름·소속·직책·전화·이메일로 나눈다(순수 Kotlin, 단위 테스트 가능).
 *
 * 전화·이메일은 패턴으로 정확히 뽑고, 이름·소속·직책은 줄 모양과 낱말로 추정한다.
 * 추정이 틀릴 수 있어 결과는 바로 저장하지 않고 담당자 폼에 채워 사용자가 확인하게 한다.
 */
object BusinessCardParser {

    private val EMAIL = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val URL = Regex("""(?i)(https?://|www\.)[^\s]+""")
    // +82-10-1234-5678 / 010-1234-5678 / 02-123-4567 / 052.123.4567 / 1588-1234
    private val PHONE = Regex(
        """(?:\+82[\s.\-]?\d{1,2}|0\d{1,2}|1[5-8]\d{2})[\s.\-]?\d{3,4}[\s.\-]?\d{4}"""
    )
    private val FAX_LABEL = Regex("""(?i)\b(fax|f)\s*[.:]?\s*$|팩스""")
    private val PHONE_LABEL = Regex(
        """(?i)^\s*(tel|telephone|mobile|cell|phone|hp|m|t|전화|휴대폰|핸드폰|연락처)\s*[.:]?\s*"""
    )

    private val TITLES = listOf(
        "대표이사", "상무이사", "전무이사", "상임이사", "사외이사", "부회장", "회장", "부사장",
        "대표", "사장", "전무", "상무", "이사", "감사", "고문", "본부장", "센터장",
        "실장", "팀장", "부장", "차장", "과장", "대리", "주임", "사원", "계장", "소장", "원장", "국장",
        "처장", "단장", "부장급", "수석연구원", "책임연구원", "선임연구원", "연구원",
        "수석", "선임", "책임", "교수", "박사", "기술사", "기사", "엔지니어", "매니저",
        "감독", "기자", "아나운서", "프로듀서", "PD", "변호사", "세무사", "회계사",
        "개발자", "디자이너", "컨설턴트", "영업담당", "기술담당", "담당"
    ).sortedByDescending { it.length }

    private val ORG_WORDS = listOf(
        "주식회사", "(주)", "㈜", "유한회사", "방송", "미디어", "테크", "시스템", "솔루션",
        "엔지니어링", "전자", "통신", "네트워크", "스튜디오", "프로덕션", "연구소", "병원",
        "대학교", "대학", "시청", "도청", "구청", "공사", "공단", "협회", "재단", "센터",
        "Inc", "Corp", "Ltd", "Company", "Group", "Technologies", "Technology", "Systems",
        "Media", "Broadcast", "Studio", "Networks", "Solutions"
    )

    private val DEPT_WORDS = listOf(
        "기술국", "미디어기술국", "보도국", "제작국", "편성국", "총무국", "사업본부", "기술본부",
        "본부", "부서", "사업부", "영업부", "기술부", "관리부", "지원부", "개발팀", "기술팀",
        "영업팀", "지원팀", "운영팀", "기획팀", "제작팀", "보도팀", "팀", "센터", "연구소"
    ).sortedByDescending { it.length }

    // 이름으로 오인하기 쉬운 업무 낱말
    private val NON_NAME_WORDS = listOf(
        "영업", "기술", "관리", "지원", "개발", "기획", "제작", "보도", "운영", "총무",
        "사업", "고객", "상담", "문의", "안내", "대표전화", "고객센터", "고객지원"
    )

    private val ADDRESS_HINT = Regex(
        """(특별시|광역시|특별자치시|특별자치도|[가-힣]+[시군구]\s|[가-힣]+[읍면동리]\s|로\s*\d|길\s*\d|번지|우편번호|\(\d{5}\))"""
    )

    fun parse(rawLines: List<CardLine>): ParsedCard {
        val lines = rawLines
            .map { CardLine(it.text.replace(Regex("""\s+"""), " ").trim(), it.height) }
            .filter { it.text.isNotBlank() }
            .distinctBy { it.text }
        if (lines.isEmpty()) return ParsedCard()

        var email = ""
        var phone = ""
        val memoParts = ArrayList<String>()
        val rest = ArrayList<CardLine>()

        for (line in lines) {
            var text = line.text
            EMAIL.find(text)?.let {
                if (email.isEmpty()) email = it.value.lowercase()
                text = text.replace(it.value, " ").trim()
            }
            URL.find(text)?.let {
                memoParts += it.value.trimEnd('.', ',', ')')
                text = text.replace(it.value, " ").trim()
            }
            val isFax = FAX_LABEL.containsMatchIn(text.substringBeforeLast(' ', text)) ||
                text.contains("팩스") || Regex("""(?i)^\s*fax\b""").containsMatchIn(text)
            val phoneMatch = PHONE.find(text)
            if (phoneMatch != null) {
                val found = formatPhone(phoneMatch.value)
                if (!isFax && (phone.isEmpty() || isMobile(found) && !isMobile(phone))) {
                    phone = found
                }
                text = text.replace(phoneMatch.value, " ").trim()
            }
            text = text.replace(PHONE_LABEL, "").trim().trim('|', '·', '-', ':', ' ')
            if (text.isBlank()) continue
            if (isFax) continue
            if (ADDRESS_HINT.containsMatchIn(text) && !ORG_WORDS.any { text.contains(it) }) {
                memoParts += text
                continue
            }
            rest += CardLine(text, line.height)
        }

        // 직책: 직책 낱말이 든 줄에서 직책만 떼어 낸다. 이름과 한 줄이면 이름 부분만 남긴다.
        // 직책을 이미 찾았어도 다른 줄의 직책 낱말은 떼어 내, 이름 후보로 새지 않게 한다.
        var title = ""
        var name = ""
        val afterTitle = ArrayList<CardLine>()
        for (line in rest) {
            val (foundTitle, remainder) = splitTitle(line.text)
            if (foundTitle != null) {
                if (title.isEmpty()) title = foundTitle
                if (remainder.isNotBlank()) afterTitle += CardLine(remainder, line.height)
            } else {
                afterTitle += line
            }
        }

        // 이름: 한글 2~4자(띄어 쓴 이름 포함) 또는 영문 이름 꼴. 큰 글자일수록 이름일 확률이 높다.
        val maxHeight = afterTitle.maxOfOrNull { it.height } ?: 0
        val nameCandidates = afterTitle.mapNotNull { line ->
            val candidate = nameCandidate(line.text) ?: return@mapNotNull null
            var score = 0
            if (maxHeight > 0) score += line.height * 100 / maxHeight
            if (candidate.length in 2..4) score += 30
            if (ORG_WORDS.any { line.text.contains(it) }) score -= 60
            if (DEPT_WORDS.any { line.text.endsWith(it) }) score -= 40
            Triple(line, candidate, score)
        }
        val bestName = nameCandidates.maxByOrNull { it.third }
        if (bestName != null && bestName.third > 0) {
            name = bestName.second
        }

        // 소속: 회사 낱말이 든 줄 + 부서 줄을 합친다. 이름 줄은 뺀다.
        val orgLines = afterTitle.filter { it !== bestName?.first }
        var organization = orgLines.firstOrNull { line -> ORG_WORDS.any { line.text.contains(it) } }?.text ?: ""
        val dept = orgLines.firstOrNull { line ->
            line.text != organization && DEPT_WORDS.any { line.text.endsWith(it) } &&
                line.text.length <= 20
        }?.text
        if (organization.isEmpty() && dept != null) {
            organization = dept
        } else if (dept != null && !organization.contains(dept)) {
            organization = "$organization · $dept"
        }
        if (organization.isEmpty()) {
            // 남은 줄 중 이름이 아닌 첫 줄을 소속으로 추정한다.
            organization = orgLines.firstOrNull { it.text.length in 2..30 }?.text ?: ""
        }

        return ParsedCard(
            name = name,
            organization = organization,
            title = title,
            phone = phone,
            email = email,
            memo = memoParts.distinct().joinToString("\n")
        )
    }

    /**
     * 한 줄에서 직책 낱말을 떼어 낸다. 직책이 없으면 (null, 원래 줄).
     * "상무이사 홍길동", "홍길동 상무이사", 붙여 쓴 "홍길동상무이사" 모두 나눈다.
     * 회사 낱말이 든 줄은 회사명으로 보고 직책을 떼지 않는다.
     */
    private fun splitTitle(text: String): Pair<String?, String> {
        if (ORG_WORDS.any { text.contains(it) }) return null to text
        val tokens = text.split(' ').filter { it.isNotBlank() }
        for ((index, token) in tokens.withIndex()) {
            val cleaned = token.trim('|', '·', '-', '/', '(', ')')
            if (cleaned in TITLES) {
                val remainder = tokens.filterIndexed { i, _ -> i != index }
                    .joinToString(" ").trim().trim('|', '·', '-', '/', ' ')
                return cleaned to remainder
            }
            // 이름과 직책이 붙어 한 낱말이 된 경우: 앞뒤 어느 쪽이든 직책을 떼고
            // 남은 부분이 한글 2~4자(이름 꼴)일 때만 나눈다.
            for (t in TITLES) {
                if (cleaned.length <= t.length) continue
                val restPart = when {
                    cleaned.startsWith(t) -> cleaned.removePrefix(t)
                    cleaned.endsWith(t) -> cleaned.removeSuffix(t)
                    else -> continue
                }
                if (restPart.matches(Regex("""[가-힣]{2,4}""")) && restPart !in TITLES) {
                    val others = tokens.filterIndexed { i, _ -> i != index }
                    val remainder = (listOf(restPart) + others).joinToString(" ").trim()
                    return t to remainder
                }
            }
        }
        return null to text
    }

    /** 한 줄에서 이름으로 볼 만한 부분을 뽑는다. 없으면 null. 직책·회사·부서 낱말은 이름이 아니다. */
    private fun nameCandidate(text: String): String? {
        val cleaned = text.trim().trim('|', '·', '-', '/', '(', ')')
        if (cleaned in TITLES) return null
        // 소속·부서 낱말이 든 줄은 이름이 아니다
        if (ORG_WORDS.any { cleaned.contains(it) } || DEPT_WORDS.any { cleaned.endsWith(it) }) return null
        // 직책 낱말이 섞인 줄은 이름 후보로 쓰지 않는다(직책은 splitTitle 에서 이미 뗐다)
        val tokens = cleaned.split(' ').filter { it.isNotBlank() }
        if (tokens.any { it.trim('|', '·', '-', '/', '(', ')') in TITLES }) return null
        // 띄어 쓴 한글 이름: "홍 길 동" → "홍길동"
        val spaced = cleaned.replace(" ", "")
        if (spaced.matches(Regex("""[가-힣]{2,4}""")) && spaced !in TITLES &&
            spaced !in NON_NAME_WORDS
        ) return spaced
        // 영문 이름: "Gildong Hong" / "Hong Gil Dong"
        if (cleaned.matches(Regex("""[A-Z][a-z]+(?:\s[A-Z][a-z]+){1,2}"""))) return cleaned
        // 낱말 중 한글 2~4자 이름 꼴이 있으면 그 낱말을 이름으로 본다
        val word = tokens.firstOrNull {
            it.matches(Regex("""[가-힣]{2,4}""")) && it !in TITLES && it !in NON_NAME_WORDS
        }
        if (word != null && cleaned.length <= 12) return word
        return null
    }

    private fun isMobile(phone: String): Boolean = phone.startsWith("010") || phone.startsWith("011") ||
        phone.startsWith("016") || phone.startsWith("017") || phone.startsWith("018") || phone.startsWith("019")

    /** 숫자만 뽑아 한국 전화번호 꼴로 하이픈을 넣는다. +82 는 0 으로 바꾼다. */
    fun formatPhone(raw: String): String {
        var digits = raw.filter { it.isDigit() }
        if (raw.trimStart().startsWith("+82") || digits.startsWith("82") && digits.length >= 11) {
            digits = "0" + digits.removePrefix("82")
        }
        return when {
            digits.length == 11 -> "${digits.substring(0, 3)}-${digits.substring(3, 7)}-${digits.substring(7)}"
            digits.length == 10 && digits.startsWith("02") ->
                "${digits.substring(0, 2)}-${digits.substring(2, 6)}-${digits.substring(6)}"
            digits.length == 10 -> "${digits.substring(0, 3)}-${digits.substring(3, 6)}-${digits.substring(6)}"
            digits.length == 9 && digits.startsWith("02") ->
                "${digits.substring(0, 2)}-${digits.substring(2, 5)}-${digits.substring(5)}"
            digits.length == 8 -> "${digits.substring(0, 4)}-${digits.substring(4)}"
            else -> raw.trim()
        }
    }
}
