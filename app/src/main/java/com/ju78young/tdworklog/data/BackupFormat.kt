package com.ju78young.tdworklog.data

import org.json.JSONArray
import org.json.JSONObject

data class BackupPhoto(
    val isAsset: Boolean,
    val path: String,
    val caption: String
)

data class BackupAttachment(
    val name: String,
    val mime: String,
    val size: Long,
    val path: String
)

data class BackupContact(
    val key: Long,
    val contact: ContactPerson
)

data class BackupEntry(
    val entry: LogEntry,
    val photos: List<BackupPhoto>,
    val tables: List<LogTable> = emptyList(),
    val attachments: List<BackupAttachment> = emptyList(),
    val contactKey: Long = 0L
)

data class BackupFile(
    val version: Int,
    val exportedAt: String,
    val entries: List<BackupEntry>,
    val contacts: List<BackupContact> = emptyList()
)

/**
 * 백업 JSON 형식(순수 Kotlin + org.json). 앱과 JVM 단위 테스트가 같은 코드를 쓴다.
 *
 * 기본 자료의 사진은 앱에 원본이 들어 있으므로 zip 에 또 넣지 않고 asset 경로만 적는다.
 * 사용자가 찍거나 고른 사진은 "file" 로 적고 zip 의 photos/ 안에 담는다.
 * 일반 파일 첨부는 "attachments" 목록으로 적고 zip 의 attachments/ 안에 담는다.
 * v1(사진·표만) 백업도 그대로 읽는다 — 없는 항목은 빈 목록으로 본다.
 * 담당자 사진은 contacts 항목의 "photo" 에 파일 이름으로 적고 zip 의 photos/ 안에 담는다(v4).
 */
object BackupFormat {

    const val APP_TAG = "TD 업무일지"
    const val VERSION = 4

    fun toJson(
        entries: List<LogEntry>,
        photos: Map<Long, List<LogPhoto>>,
        exportedAt: String,
        tables: Map<Long, List<LogTable>> = emptyMap(),
        attachments: Map<Long, List<LogAttachment>> = emptyMap(),
        contacts: List<ContactPerson> = emptyList()
    ): String {
        val root = JSONObject()
        root.put("app", APP_TAG)
        root.put("version", VERSION)
        root.put("exportedAt", exportedAt)

        val contactArr = JSONArray()
        for (contact in contacts) {
            val co = JSONObject()
            co.put("key", contact.id)
            co.put("name", contact.name)
            co.put("organization", contact.organization)
            co.put("title", contact.title)
            co.put("phone", contact.phone)
            co.put("email", contact.email)
            co.put("memo", contact.memo)
            if (contact.photoPath.isNotBlank()) co.put("photo", contact.photoPath)
            co.put("updatedAt", contact.updatedAt)
            contactArr.put(co)
        }
        root.put("contacts", contactArr)

        val arr = JSONArray()
        for (e in entries) {
            val o = JSONObject()
            o.put("title", e.title)
            o.put("category", e.category)
            o.put("date", e.date)
            o.put("symptom", e.symptom)
            o.put("cause", e.cause)
            o.put("action", e.action)
            o.put("memo", e.memo)
            o.put("keywords", e.keywords)
            o.put("page", e.page)
            o.put("isBuiltin", e.isBuiltin)
            o.put("sortOrder", e.sortOrder)
            o.put("updatedAt", e.updatedAt)
            o.put("contactKey", e.contactId)

            val pa = JSONArray()
            for (p in photos[e.id].orEmpty()) {
                val po = JSONObject()
                if (p.isAsset) po.put("asset", p.path) else po.put("file", p.path)
                po.put("caption", p.caption)
                pa.put(po)
            }
            o.put("photos", pa)

            val ta = JSONArray()
            for (t in tables[e.id].orEmpty()) {
                val to = JSONObject()
                to.put("title", t.title)
                to.put("pos", t.pos)
                to.put("header", t.hasHeader)
                val rows = JSONArray()
                for (row in t.cells) {
                    val r = JSONArray()
                    row.forEach { r.put(it) }
                    rows.put(r)
                }
                to.put("rows", rows)
                ta.put(to)
            }
            o.put("tables", ta)

            val fa = JSONArray()
            for (f in attachments[e.id].orEmpty()) {
                val fo = JSONObject()
                fo.put("name", f.name)
                fo.put("mime", f.mime)
                fo.put("size", f.size)
                fo.put("path", f.path)
                fa.put(fo)
            }
            o.put("attachments", fa)
            arr.put(o)
        }
        root.put("entries", arr)
        return root.toString()
    }

    fun parse(json: String): BackupFile {
        val root = JSONObject(json)
        val arr = root.optJSONArray("entries") ?: JSONArray()
        val entries = ArrayList<BackupEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val entry = LogEntry(
                id = 0L,
                title = o.optString("title"),
                category = Categories.normalize(o.optString("category")),
                date = o.optString("date"),
                symptom = o.optString("symptom"),
                cause = o.optString("cause"),
                action = o.optString("action"),
                memo = o.optString("memo"),
                keywords = o.optString("keywords"),
                page = o.optInt("page", 0),
                isBuiltin = o.optBoolean("isBuiltin", false),
                sortOrder = o.optInt("sortOrder", 0),
                updatedAt = o.optLong("updatedAt", 0L)
            )
            val list = ArrayList<BackupPhoto>()
            val pa = o.optJSONArray("photos") ?: JSONArray()
            for (j in 0 until pa.length()) {
                val po = pa.getJSONObject(j)
                val asset = po.optString("asset", "")
                val file = po.optString("file", "")
                when {
                    asset.isNotEmpty() -> list += BackupPhoto(true, asset, po.optString("caption"))
                    file.isNotEmpty() -> list += BackupPhoto(false, file, po.optString("caption"))
                }
            }
            entries += BackupEntry(entry, list, parseTables(o), parseAttachments(o), o.optLong("contactKey", 0L))
        }
        return BackupFile(root.optInt("version", VERSION), root.optString("exportedAt"), entries, parseContacts(root))
    }

    private fun parseContacts(root: JSONObject): List<BackupContact> {
        val out = ArrayList<BackupContact>()
        val ca = root.optJSONArray("contacts") ?: return out
        for (i in 0 until ca.length()) {
            val co = ca.optJSONObject(i) ?: continue
            val name = co.optString("name").trim()
            if (name.isBlank()) continue
            out += BackupContact(
                key = co.optLong("key", (i + 1).toLong()),
                contact = ContactPerson(
                    name = name,
                    organization = co.optString("organization"),
                    title = co.optString("title"),
                    phone = co.optString("phone"),
                    email = co.optString("email"),
                    memo = co.optString("memo"),
                    photoPath = co.optString("photo"),
                    updatedAt = co.optLong("updatedAt", 0L)
                )
            )
        }
        return out
    }

    private fun parseAttachments(o: JSONObject): List<BackupAttachment> {
        val out = ArrayList<BackupAttachment>()
        val fa = o.optJSONArray("attachments") ?: return out
        for (i in 0 until fa.length()) {
            val fo = fa.optJSONObject(i) ?: continue
            val name = fo.optString("name", "")
            val path = fo.optString("path", name)
            if (name.isBlank() && path.isBlank()) continue
            out += BackupAttachment(
                name = if (name.isBlank()) path.substringAfterLast('/') else name,
                mime = fo.optString("mime", ""),
                size = fo.optLong("size", 0L),
                path = if (path.isBlank()) name else path
            )
        }
        return out
    }

    private fun parseTables(o: JSONObject): List<LogTable> {
        val out = ArrayList<LogTable>()
        val ta = o.optJSONArray("tables") ?: return out
        for (i in 0 until ta.length()) {
            val to = ta.optJSONObject(i) ?: continue
            val rows = to.optJSONArray("rows") ?: continue
            val cells = ArrayList<List<String>>()
            for (r in 0 until rows.length()) {
                val row = rows.optJSONArray(r) ?: continue
                val line = ArrayList<String>(row.length())
                for (c in 0 until row.length()) line += row.optString(c, "")
                cells += line
            }
            out += LogTable(
                title = to.optString("title"),
                pos = to.optInt("pos", i),
                hasHeader = to.optBoolean("header", true),
                cells = cells
            )
        }
        return out
    }
}
