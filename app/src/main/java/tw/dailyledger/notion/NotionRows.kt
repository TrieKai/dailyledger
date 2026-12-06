package tw.dailyledger.notion

import org.json.JSONArray
import org.json.JSONObject
import tw.dailyledger.data.Freq
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** 「記帳收件匣」資料庫的欄位 */
object InboxSchema {
    const val DB_TITLE = "記帳收件匣"
    const val TITLE = "名稱"
    const val AMOUNT = "金額"
    const val TYPE = "類型"
    const val CATEGORY = "分類"
    const val ACCOUNT = "帳戶"
    const val DATE = "日期"
    const val NOTE = "備註"
    const val OPERATION = "操作"
    const val FREQUENCY = "頻率"
    const val SCHEDULE = "固定收支"
    const val PAUSE_SCHEDULE = "暫停固定收支"
    const val RESUME_SCHEDULE = "恢復固定收支"
    const val DONE = "已匯入"
    const val RESULT = "匯入結果"

    const val DESCRIPTION =
        "日常帳本 App 的記帳收件匣。單筆帳每筆一列，日期填實際交易日（台灣時間），「操作」和「頻率」留空。" +
            "收到「每個月 25 號收入」或「每週一付」等重複記帳指令時，現在新增一列固定收支設定。選「操作＝固定收支」，填頻率、首次記帳日、金額、收支類型和 App 帳戶全名。缺少必要資料時先問清楚。" +
            "日常帳本 App 負責每期記帳。請勿另外建立 ChatGPT 任務、Notion 自動化或單筆帳來執行這個週期。取得 Notion 新增成功與列連結後，回覆已送出待 App 同步。" +
            "暫停或恢復時選對應的「操作」，填排程全名。「已匯入」由 App 勾選並回寫結果。"

    /** 建立資料庫用的欄位定義（標題欄另外處理） */
    fun columns(): JSONObject {
        fun text() = JSONObject().put("rich_text", JSONObject())
        val schedule = scheduleColumns()
        return JSONObject()
            .put(AMOUNT, JSONObject().put("number", JSONObject().put("format", "number_with_commas")))
            .put(
                TYPE,
                JSONObject().put(
                    "select",
                    JSONObject().put(
                        "options",
                        JSONArray()
                            .put(JSONObject().put("name", "支出").put("color", "red"))
                            .put(JSONObject().put("name", "收入").put("color", "green")),
                    ),
                ),
            )
            .put(CATEGORY, text())
            .put(ACCOUNT, text())
            .put(DATE, JSONObject().put("date", JSONObject()))
            .put(NOTE, text())
            .put(OPERATION, schedule.get(OPERATION))
            .put(FREQUENCY, schedule.get(FREQUENCY))
            .put(DONE, JSONObject().put("checkbox", JSONObject()))
            .put(RESULT, text())
    }

    fun scheduleColumns(): JSONObject {
        fun select(names: List<String>): JSONObject = JSONObject().put(
            "select",
            JSONObject().put("options", JSONArray(names.map { JSONObject().put("name", it) })),
        )
        return JSONObject()
            .put(OPERATION, select(listOf(SCHEDULE, PAUSE_SCHEDULE, RESUME_SCHEDULE)))
            .put(FREQUENCY, select(Freq.labels))
    }

    /** Notion 的選項更新會取代整份清單，所以送出更新時要保留原有選項。 */
    internal fun scheduleColumnUpdates(properties: JSONObject): JSONObject {
        val desired = scheduleColumns()
        val updates = JSONObject()
        for (name in desired.keys()) {
            val column = properties.optJSONObject(name)
            if (column == null) {
                updates.put(name, desired.getJSONObject(name))
                continue
            }
            require(column.optString("type") == "select") { "固定收支的「$name」需要是 Notion 的單選欄位" }
            val existing = column.getJSONObject("select").getJSONArray("options")
            val names = (0 until existing.length()).map { existing.getJSONObject(it).getString("name") }.toSet()
            val wanted = desired.getJSONObject(name).getJSONObject("select").getJSONArray("options")
            val added = (0 until wanted.length()).map(wanted::getJSONObject).filter { it.getString("name") !in names }
            if (added.isEmpty()) continue

            val keep = (0 until existing.length()).map { i ->
                val option = existing.getJSONObject(i)
                JSONObject().put("id", option.optString("id").ifEmpty { null }).put("name", option.getString("name"))
            }
            updates.put(name, JSONObject().put("select", JSONObject().put("options", JSONArray(keep + added))))
        }
        return updates
    }

    fun allColumns(): JSONObject = columns().put(TITLE, JSONObject().put("title", JSONObject()))
}

/** 從 Notion 讀到的一列（欄位可能沒填，之後再用整句話補） */
data class InboxRow(
    val pageId: String,
    val title: String,
    val amount: Double?,
    val type: String?,
    val category: String?,
    val account: String?,
    val date: LocalDate?,
    val note: String?,
    val createdDate: LocalDate?,
    val operation: String? = null,
    val frequency: String? = null,
) {
    /** 拿來對分類、帳戶的整段文字 */
    val text: String get() = listOfNotNull(title, category, account, note).joinToString(" ")
    val isSingleEntry: Boolean get() = operation == null && frequency == null
}

object NotionRows {
    fun parse(page: JSONObject, zone: ZoneId): InboxRow {
        val props = page.optJSONObject("properties") ?: JSONObject()
        val all = props.keys().asSequence().mapNotNull { k -> props.optJSONObject(k)?.let { k to it } }.toList()
        fun byName(name: String) = props.optJSONObject(name)
        val titleProp = byName(InboxSchema.TITLE)?.takeIf { it.optString("type") == "title" }
            ?: all.firstOrNull { it.second.optString("type") == "title" }?.second
        val amountProp = byName(InboxSchema.AMOUNT)
            ?: all.firstOrNull { it.second.optString("type") == "number" }?.second
        return InboxRow(
            pageId = page.optString("id"),
            title = text(titleProp).orEmpty().trim(),
            amount = number(amountProp),
            type = text(byName(InboxSchema.TYPE))?.trim()?.ifEmpty { null },
            category = text(byName(InboxSchema.CATEGORY))?.trim()?.ifEmpty { null },
            account = text(byName(InboxSchema.ACCOUNT))?.trim()?.ifEmpty { null },
            date = date(byName(InboxSchema.DATE), zone),
            note = text(byName(InboxSchema.NOTE))?.trim()?.ifEmpty { null },
            createdDate = page.optString("created_time").takeIf { it.isNotEmpty() }
                ?.let { runCatching { Instant.parse(it).atZone(zone).toLocalDate() }.getOrNull() },
            operation = text(byName(InboxSchema.OPERATION))?.trim()?.ifEmpty { null },
            frequency = text(byName(InboxSchema.FREQUENCY))?.trim()?.ifEmpty { null },
        )
    }

    fun plain(arr: JSONArray?): String {
        if (arr == null) return ""
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            sb.append(o.optString("plain_text").ifEmpty { o.optJSONObject("text")?.optString("content").orEmpty() })
        }
        return sb.toString()
    }

    /** 任何欄位類型轉成文字 */
    fun text(p: JSONObject?): String? {
        p ?: return null
        return when (p.optString("type")) {
            "title" -> plain(p.optJSONArray("title"))
            "rich_text" -> plain(p.optJSONArray("rich_text"))
            "select" -> p.optJSONObject("select")?.optString("name")
            "status" -> p.optJSONObject("status")?.optString("name")
            "multi_select" -> p.optJSONArray("multi_select")?.let { a -> (0 until a.length()).joinToString(" ") { a.getJSONObject(it).optString("name") } }
            "number" -> if (p.isNull("number")) null else p.optDouble("number").toString()
            else -> null
        }
    }

    /** 數字欄；如果 ChatGPT 填在文字欄（例如「NT$120」）也盡量讀出來 */
    fun number(p: JSONObject?): Double? {
        p ?: return null
        if (p.optString("type") == "number") return if (p.isNull("number")) null else p.optDouble("number").takeIf { !it.isNaN() }
        val t = text(p) ?: return null
        return Regex("""\d[\d,]*(?:\.\d+)?""").find(t)?.value?.replace(",", "")?.toDoubleOrNull()
    }

    fun date(p: JSONObject?, zone: ZoneId): LocalDate? {
        val start = p?.optJSONObject("date")?.optString("start")?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            if (start.length > 10) OffsetDateTime.parse(start).atZoneSameInstant(zone).toLocalDate() else LocalDate.parse(start)
        }.getOrNull()
    }

    /** 標題（頁面、資料來源） */
    fun titleOf(obj: JSONObject): String {
        obj.optJSONArray("title")?.let { plain(it).takeIf { s -> s.isNotBlank() }?.let { s -> return s } }
        val props = obj.optJSONObject("properties") ?: return ""
        for (k in props.keys()) {
            val p = props.optJSONObject(k) ?: continue
            if (p.optString("type") == "title") return plain(p.optJSONArray("title"))
        }
        return ""
    }
}
