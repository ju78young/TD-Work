package com.ju78young.tdworklog.data

import java.util.Locale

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
    val photoCount: Int = 0,
    val contactId: Long = 0L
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

/** 담당자 명함·연락처. 실제 값은 사용자가 앱에서 입력한다. photoPath 는 files/photos/ 안 파일 이름. */
data class ContactPerson(
    val id: Long = 0L,
    val name: String = "",
    val organization: String = "",
    val title: String = "",
    val phone: String = "",
    val email: String = "",
    val memo: String = "",
    val photoPath: String = "",
    val updatedAt: Long = 0L
) {
    fun affiliationLabel(): String = listOf(organization, title)
        .map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")

    fun contactLabel(): String = listOf(phone, email)
        .map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")

    fun isSamePerson(other: ContactPerson): Boolean =
        name.trim() == other.name.trim() &&
            organization.trim() == other.organization.trim() &&
            title.trim() == other.title.trim() &&
            phone.trim() == other.phone.trim() &&
            email.trim() == other.email.trim() &&
            memo.trim() == other.memo.trim()
}

/**
 * 검색 결과로 보여 줄 명함 한 건과, 이 명함이 붙어 있는 매뉴얼 목록.
 * 이름만 검색해도 어느 장비(매뉴얼) 담당인지 한눈에 보이도록 manuals 를 함께 들고 다닌다.
 * 매뉴얼이 하나도 없으면 빈 목록이다(연결되지 않은 명함도 검색 결과에 나온다).
 */
data class ContactHit(
    val contact: ContactPerson = ContactPerson(),
    val manuals: List<LogEntry> = emptyList()
) {
    fun manualTitles(): List<String> = manuals.map { it.title }.filter { it.isNotBlank() }

    /** 카드에 한 줄로 넣을 요약 — "스위처 점검 외 2건" */
    fun manualSummary(): String {
        val titles = manualTitles()
        if (titles.isEmpty()) return ""
        val first = titles.first()
        return if (titles.size == 1) first else "$first 외 ${titles.size - 1}건"
    }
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
 * 일반 파일 첨부(PDF·HWP·DOCX·XLSX·TXT·ZIP 등).
 * path 는 filesDir/attachments/ 안에 원본 파일명 그대로(중복이면 뒤에 번호) 복사해 둔 이름이다.
 */
data class LogAttachment(
    val id: Long = 0L,
    val entryId: Long = 0L,
    val name: String = "",
    val mime: String = "",
    val size: Long = 0L,
    val path: String = "",
    val addedAt: Long = 0L
) {
    /** 화면·PDF 에 쓰는 용량 표기 */
    fun sizeLabel(): String = formatSize(size)

    /** 목록에 함께 보여 줄 짧은 형식 이름 (PDF · HWP …) */
    fun typeLabel(): String = typeLabelOf(name, mime)

    companion object {
        fun formatSize(bytes: Long): String = when {
            bytes >= 1024L * 1024L * 1024L -> String.format(Locale.KOREA, "%.1f GB", bytes / 1073741824.0)
            bytes >= 1024L * 1024L -> String.format(Locale.KOREA, "%.1f MB", bytes / 1048576.0)
            bytes >= 1024L -> String.format(Locale.KOREA, "%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }

        fun extensionOf(name: String): String =
            name.substringAfterLast('.', "").trim().uppercase(Locale.KOREA).take(5)

        fun typeLabelOf(name: String, mime: String): String {
            val ext = extensionOf(name)
            if (ext.isNotEmpty()) return ext
            return mime.substringAfterLast('/').uppercase(Locale.KOREA).take(8).ifEmpty { "파일" }
        }
    }
}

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

// ---------------------------------------------------------------- 저장 초안 (한 트랜잭션으로 묶을 값)

/** 수정 화면의 사진 블록 한 장 — id > 0 이면 이미 저장된 사진, 0 이면 새로 붙인 사진 */
data class ManualPhoto(
    val id: Long,
    val isAsset: Boolean,
    val path: String,
    val caption: String
)

/** 수정 화면의 첨부 파일 블록 한 건 — id > 0 이면 이미 저장된 첨부, 0 이면 새로 붙인 파일 */
data class ManualFile(
    val id: Long,
    val name: String,
    val mime: String,
    val size: Long,
    val path: String
)

/** 일지 한 건과 사진·표·첨부의 변경을 한 번에 저장할 내용 */
data class ManualDraft(
    val entry: LogEntry,
    val photos: List<ManualPhoto>,
    val tables: List<LogTable>,
    val files: List<ManualFile>,
    val removedPhotoIds: List<Long>,
    val removedAttachmentIds: List<Long>
)

/** 저장이 거부된 이유를 사람이 읽을 수 있는 말로 전하는 예외 */
class SaveException(message: String) : Exception(message)

object Categories {
    const val ALL = "전체"

    val list = listOf("계통도", "스위처", "서버/네트워크", "유튜브/송출", "스튜디오/장비", "트러블슈팅", "기타")

    fun color(category: String): Int = when (category) {
        "계통도" -> 0xFF5B21B6.toInt()
        "스위처" -> 0xFF1D4ED8.toInt()
        "서버/네트워크" -> 0xFF047857.toInt()
        "유튜브/송출" -> 0xFFB91C1C.toInt()
        "스튜디오/장비" -> 0xFF92400E.toInt()
        "트러블슈팅" -> 0xFF9D174D.toInt()
        else -> 0xFF475569.toInt()
    }

    fun normalize(raw: String?): String {
        val v = (raw ?: "").trim()
        return if (list.contains(v)) v else "기타"
    }
}
