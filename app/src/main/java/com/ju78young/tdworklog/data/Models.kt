package com.ju78young.tdworklog.data

/** 일지 한 건. 기본 자료(isBuiltin)는 PDF 쪽 번호(page)를 갖는다. */
data class LogEntry(
    val id: Long = 0L,
    val title: String = "",
    val category: String = "",
    val date: String = "",
    val symptom: String = "",
    val cause: String = "",
    val action: String = "",
    val memo: String = "",
    val keywords: String = "",
    val page: Int = 0,
    val isBuiltin: Boolean = false,
    val sortOrder: Int = 0,
    val updatedAt: Long = 0L,
    val photoCount: Int = 0
) {
    fun isEmpty(): Boolean = title.isBlank()

    /** 카드에 보여 줄 한두 줄 요약 */
    fun preview(): String {
        val src = when {
            symptom.isNotBlank() -> symptom
            action.isNotBlank() -> action
            cause.isNotBlank() -> cause
            memo.isNotBlank() -> memo
            else -> ""
        }
        return src.replace("\n", " ").trim()
    }

    fun hasBody(): Boolean =
        symptom.isNotBlank() || cause.isNotBlank() || action.isNotBlank() || memo.isNotBlank()
}

/** 사진 한 장. isAsset=true 이면 앱에 기본 탑재된 assets/seed/ 안의 파일이다. */
data class LogPhoto(
    val id: Long = 0L,
    val entryId: Long = 0L,
    val isAsset: Boolean = true,
    val path: String = "",
    val caption: String = "",
    val sortOrder: Int = 0
)

/**
 * 표 블록. 칸 값은 2차원 배열 그대로 JSON 문자열로 저장한다.
 * 예) [["장비명","IP"],["장비-A","10.0.0.5"]]
 */
data class LogTable(
    val id: Long = 0L,
    val entryId: Long = 0L,
    val title: String = "",
    val pos: Int = 0,
    val hasHeader: Boolean = true,
    val cells: List<List<String>> = emptyList()
) {
    val cols: Int get() = cells.maxOfOrNull { it.size } ?: 0
    val rows: Int get() = cells.size

    fun cell(r: Int, c: Int): String = cells.getOrNull(r)?.getOrNull(c) ?: ""

    fun toJson(): String {
        val arr = org.json.JSONArray()
        for (row in cells) {
            val r = org.json.JSONArray()
            row.forEach { r.put(it) }
            arr.put(r)
        }
        return arr.toString()
    }

    companion object {
        fun parseCells(json: String): List<List<String>> {
            val out = ArrayList<List<String>>()
            try {
                val arr = org.json.JSONArray(json)
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONArray(i) ?: continue
                    val cells = ArrayList<String>(row.length())
                    for (j in 0 until row.length()) cells += row.optString(j, "")
                    out += cells
                }
            } catch (t: Throwable) {
                // 깨진 값은 빈 표로 본다
            }
            return out
        }

        /** 행·열을 늘리거나 줄인 사본 */
        fun resize(cells: List<List<String>>, rows: Int, cols: Int): List<List<String>> {
            val out = ArrayList<List<String>>()
            for (r in 0 until rows) {
                val row = ArrayList<String>(cols)
                for (c in 0 until cols) row += cells.getOrNull(r)?.getOrNull(c) ?: ""
                out += row
            }
            return out
        }
    }
}

object Categories {
    const val ALL = "전체"

    val list = listOf("계통도", "스위처", "서버/네트워크", "유튜브/송출", "스튜디오/장비", "트러블슈팅", "기타")

    fun color(category: String): Int = when (category) {
        "계통도" -> 0xFF6C4CF1.toInt()
        "스위처" -> 0xFF2B7DE9.toInt()
        "서버/네트워크" -> 0xFF128C6E.toInt()
        "유튜브/송출" -> 0xFFD93B3B.toInt()
        "스튜디오/장비" -> 0xFFD97706.toInt()
        "트러블슈팅" -> 0xFFC0268C.toInt()
        else -> 0xFF64748B.toInt()
    }

    fun normalize(raw: String?): String {
        val v = (raw ?: "").trim()
        return if (list.contains(v)) v else "기타"
    }
}
