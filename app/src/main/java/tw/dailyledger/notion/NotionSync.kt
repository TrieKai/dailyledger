package tw.dailyledger.notion

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import tw.dailyledger.AppEvents
import tw.dailyledger.MainActivity
import tw.dailyledger.NotionScheduleUpdate
import tw.dailyledger.R
import tw.dailyledger.Repo
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import tw.dailyledger.data.Freq
import tw.dailyledger.data.NotionScheduleReceipt
import tw.dailyledger.data.Tag
import tw.dailyledger.domain.LedgerMatcher
import tw.dailyledger.formatMoney
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** code：Notion 回應的 HTTP 狀態碼（例如 401 金鑰無效）；連線失敗等其他情況是 0 */
class NotionException(message: String, val code: Int = 0) : Exception(message)

/** Notion API（2025-09-03 版：資料庫底下是「資料來源」） */
class NotionApi(private val token: String) {
    private val json = "application/json; charset=utf-8".toMediaType()

    suspend fun call(method: String, path: String, body: JSONObject? = null): JSONObject = withContext(Dispatchers.IO) {
        var attempt = 0
        while (true) {
            val req = Request.Builder()
                .url("https://api.notion.com/v1/$path")
                .header("Authorization", "Bearer $token")
                .header("Notion-Version", VERSION)
                .method(method, body?.toString()?.toRequestBody(json) ?: if (method == "GET") null else "{}".toRequestBody(json))
                .build()
            val resp = try {
                client.newCall(req).execute()
            } catch (e: IOException) {
                throw NotionException("連不上 Notion，請確認網路")
            }
            resp.use { r ->
                val text = r.body?.string().orEmpty()
                if (r.isSuccessful) return@withContext if (text.isBlank()) JSONObject() else JSONObject(text)
                if ((r.code == 429 || r.code >= 500) && attempt < 3) {
                    attempt++
                    val wait = r.header("Retry-After")?.toLongOrNull()?.times(1000) ?: (1000L shl attempt)
                    delay(wait.coerceAtMost(10_000))
                    return@use
                }
                // [R3E] 一律用白話中文說明加下一步；不附 Notion 回傳的英文原文，錯誤碼放在括號裡
                throw NotionException(
                    when (r.code) {
                        401 -> "Notion 金鑰無效，請重新貼上"
                        403 -> "這個整合沒有讀取或寫入內容的權限"
                        404 -> "找不到資料庫：請確認已把頁面分享給這個整合"
                        400 -> "Notion 拒絕這個要求（錯誤碼 400），請確認資料庫已分享給整合，欄位也沒有被改名或改類型"
                        409 -> "Notion 正在處理同一筆資料（錯誤碼 409），請稍後再試"
                        429 -> "Notion 暫時限制查詢次數（錯誤碼 429），請稍後再試"
                        in 500..599 -> "Notion 暫時無法使用（錯誤碼 ${r.code}），請稍後再試"
                        else -> "Notion 拒絕這個要求（錯誤碼 ${r.code}），請稍後再試"
                    },
                    r.code,
                )
            }
        }
        @Suppress("UNREACHABLE_CODE")
        JSONObject()
    }

    companion object {
        const val VERSION = "2025-09-03"
        private val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(RetryOnIoInterceptor())
            .build()
    }
}

/** 可以連結的對象：已有的資料庫（資料來源），或要在底下建立收件匣的頁面 */
data class NotionTarget(val id: String, val title: String, val isDataSource: Boolean, val ready: Boolean)

/**
 * ChatGPT（或你自己）寫進 Notion「記帳收件匣」的資料列，定期匯入日常帳本。
 * 金鑰只存在這支手機的 notion.xml（不在 Google 備份範圍內）。
 */
object NotionSync {
    private const val PREFS = "notion"
    private const val WORK = "notion-import"
    private const val CHANNEL = "notion_import"
    private const val TAG_NAME = "ChatGPT"
    private const val SCHEDULE_COLUMNS_SOURCE = "schedule_columns_source"
    private const val SCHEDULE_COLUMNS_VERSION = "schedule_columns_version"
    private const val REQUIRED_SCHEDULE_COLUMNS_VERSION = 2

    data class State(
        val hasToken: Boolean = false,
        val linked: Boolean = false,
        val title: String = "",
        val databaseId: String = "",
        /** 上次「成功」同步的時間；失敗的那次不會更新 */
        val lastSync: Long = 0,
        val message: String = "",
        val syncing: Boolean = false,
        /** 上一次同步失敗（message 是失敗原因） */
        val failed: Boolean = false,
        /** 上一次同步失敗是因為金鑰無效（401），要重新貼上金鑰 */
        val authFailed: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val mutex = Mutex()
    @Volatile
    private var lastAttempt = 0L

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun token(c: Context) = prefs(c).getString("token", "").orEmpty()
    private fun dataSourceId(c: Context) = prefs(c).getString("data_source", "").orEmpty()

    fun init(context: Context) {
        val p = prefs(context)
        _state.value = State(
            hasToken = token(context).isNotEmpty(),
            linked = token(context).isNotEmpty() && dataSourceId(context).isNotEmpty(),
            title = p.getString("title", "").orEmpty(),
            databaseId = p.getString("database", "").orEmpty(),
            lastSync = p.getLong("last_sync", 0),
            message = p.getString("message", "").orEmpty(),
            failed = p.getBoolean("failed", false),
            authFailed = p.getBoolean("auth_failed", false),
        )
        if (_state.value.linked) schedule(context)
    }

    fun databaseUrl(): String? = _state.value.databaseId.takeIf { it.isNotEmpty() }?.let { "https://www.notion.so/${it.replace("-", "")}" }

    /** 驗證金鑰並儲存 */
    suspend fun setToken(context: Context, raw: String): String {
        val t = raw.trim()
        if (t.length < 20 || t.any { it.isWhitespace() }) throw NotionException("金鑰格式不對：應該是 ntn_ 或 secret_ 開頭的一長串文字")
        val me = NotionApi(t).call("GET", "users/me")
        prefs(context).edit().putString("token", t).remove("data_source").remove("database").remove("title").apply()
        _state.update { it.copy(hasToken = true, linked = false, title = "", databaseId = "") }
        return me.optJSONObject("bot")?.optString("workspace_name").orEmpty()
    }

    /** 列出分享給這個 integration 的資料庫與頁面 */
    suspend fun targets(context: Context): List<NotionTarget> {
        val api = NotionApi(token(context))
        val out = mutableListOf<NotionTarget>()
        val ds = api.call("POST", "search", JSONObject().put("filter", JSONObject().put("property", "object").put("value", "data_source")).put("page_size", 50))
        ds.optJSONArray("results")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val props = o.optJSONObject("properties") ?: JSONObject()
                val ready = props.has(InboxSchema.DONE)
                out += NotionTarget(o.optString("id"), NotionRows.titleOf(o).ifBlank { "（未命名資料庫）" }, true, ready)
            }
        }
        val pages = api.call("POST", "search", JSONObject().put("filter", JSONObject().put("property", "object").put("value", "page")).put("page_size", 50))
        pages.optJSONArray("results")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                // 只列一般頁面，不列資料庫裡的資料列
                val parentType = o.optJSONObject("parent")?.optString("type").orEmpty()
                if (parentType != "workspace" && parentType != "page_id" && parentType != "block_id") continue
                if (o.optBoolean("archived") || o.optBoolean("in_trash")) continue
                out += NotionTarget(o.optString("id"), NotionRows.titleOf(o).ifBlank { "（未命名頁面）" }, false, false)
            }
        }
        return out.sortedWith(compareBy({ !it.ready }, { !it.isDataSource }))
    }

    /** 在頁面底下建立「記帳收件匣」 */
    suspend fun createInbox(context: Context, pageId: String) {
        val api = NotionApi(token(context))
        val body = JSONObject()
            .put("parent", JSONObject().put("type", "page_id").put("page_id", pageId))
            .put("title", JSONArray().put(JSONObject().put("type", "text").put("text", JSONObject().put("content", InboxSchema.DB_TITLE))))
            .put("description", JSONArray().put(JSONObject().put("type", "text").put("text", JSONObject().put("content", InboxSchema.DESCRIPTION))))
            .put("is_inline", true)
            .put("initial_data_source", JSONObject().put("properties", InboxSchema.allColumns()))
        val db = api.call("POST", "databases", body)
        val dbId = db.optString("id")
        val sources = db.optJSONArray("data_sources") ?: api.call("GET", "databases/$dbId").optJSONArray("data_sources")
        val dsId = sources?.optJSONObject(0)?.optString("id").orEmpty()
        if (dsId.isEmpty()) throw NotionException("資料庫建好了，但還讀不到它。請按「重新整理」，在「或使用已有的資料庫」選「${InboxSchema.DB_TITLE}」")
        link(context, dsId, dbId, InboxSchema.DB_TITLE)
    }

    /** 使用已有的資料庫：缺少的欄位會補上（不會刪改原有欄位） */
    suspend fun useDataSource(context: Context, dataSourceId: String) {
        val api = NotionApi(token(context))
        val ds = api.call("GET", "data_sources/$dataSourceId")
        val props = ds.optJSONObject("properties") ?: JSONObject()
        val missing = JSONObject()
        val cols = InboxSchema.columns()
        for (k in cols.keys()) {
            if (k != InboxSchema.OPERATION && k != InboxSchema.FREQUENCY && !props.has(k)) missing.put(k, cols.get(k))
        }
        if (missing.length() > 0) api.call("PATCH", "data_sources/$dataSourceId", JSONObject().put("properties", missing))
        val dbId = ds.optJSONObject("parent")?.optString("database_id").orEmpty()
        link(context, dataSourceId, dbId, NotionRows.titleOf(ds).ifBlank { "Notion 資料庫" })
    }

    private fun link(context: Context, dsId: String, dbId: String, title: String) {
        prefs(context).edit().putString("data_source", dsId).putString("database", dbId).putString("title", title)
            .remove(SCHEDULE_COLUMNS_SOURCE).remove("failed").remove("auth_failed").apply()
        _state.update { it.copy(linked = true, title = title, databaseId = dbId, message = "已連結，等待第一次同步", failed = false, authFailed = false) }
        schedule(context)
    }

    fun unlink(context: Context) {
        prefs(context).edit().clear().apply()
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        _state.value = State()
    }

    private fun schedule(context: Context) {
        val req = PeriodicWorkRequestBuilder<NotionWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** App 回到前景時：距離上次超過一分鐘才同步 */
    fun syncIfDue(context: Context) {
        if (!_state.value.linked) return
        val now = System.currentTimeMillis()
        if (now - lastAttempt < 60_000) return
        lastAttempt = now
        val app = context.applicationContext
        Repo.get(app).scope.launch { runCatching { sync(app, background = false) } }
    }

    /**
     * 匯入還沒勾「已匯入」的資料列；回傳新處理的列數。
     * 匯入成功後接著把收件匣上的修改與刪除讀回 app（NotionMirror，以 Notion 為準），讀回完成才返回。
     */
    suspend fun sync(context: Context, background: Boolean): Int {
        val result = mutex.withLock { importInbox(context, background) } ?: return 0
        if (result.succeeded) NotionMirror.run(context.applicationContext)
        return result.imported
    }

    private class ImportResult(val imported: Int, val succeeded: Boolean)

    private suspend fun prepareScheduleColumns(context: Context, api: NotionApi, dsId: String): String? {
        val prefs = prefs(context)
        if (prefs.getString(SCHEDULE_COLUMNS_SOURCE, "") == dsId &&
            prefs.getInt(SCHEDULE_COLUMNS_VERSION, 0) == REQUIRED_SCHEDULE_COLUMNS_VERSION
        ) return null
        val path = "data_sources/$dsId"
        val props = api.call("GET", path).getJSONObject("properties")
        val updates = try {
            InboxSchema.scheduleColumnUpdates(props)
        } catch (e: IllegalArgumentException) {
            return e.message
        }
        if (updates.length() > 0) {
            try {
                api.call("PATCH", path, JSONObject().put("properties", updates))
            } catch (e: NotionException) {
                if (e.code != 403 && e.code != 400) throw e
                return "無法更新固定收支欄位，請確認 Notion 整合有更新資料庫的權限"
            }
        }
        prefs.edit().putString(SCHEDULE_COLUMNS_SOURCE, dsId)
            .putInt(SCHEDULE_COLUMNS_VERSION, REQUIRED_SCHEDULE_COLUMNS_VERSION).apply()
        return null
    }

    /** 匯入；沒有連結時是 null。失敗原因記在狀態與設定裡 */
    private suspend fun importInbox(context: Context, background: Boolean): ImportResult? {
        val token = token(context)
        val dsId = dataSourceId(context)
        if (token.isEmpty() || dsId.isEmpty()) return null
        lastAttempt = System.currentTimeMillis()
        _state.update { it.copy(syncing = true) }
        // 一次匯入上百筆要好幾分鐘：同步期間維持前景服務，關掉螢幕也不會被系統中斷
        SyncKeepAliveService.start(context)
        val api = NotionApi(token)
        val repo = Repo.get(context)
        val zone = ZoneId.systemDefault()
        val imported = mutableListOf<String>()
        val schedules = mutableListOf<String>()
        val scheduleUpdates = mutableListOf<String>()
        var skipped = 0
        var failed = false
        var authFailed = false
        val message = try {
            repo.ensureSeeded()
            val scheduleSetupMessage = prepareScheduleColumns(context, api, dsId)
            val rows = mutableListOf<InboxRow>()
            var cursor: String? = null
            var pages = 0
            do {
                val body = JSONObject()
                    .put("filter", JSONObject().put("property", InboxSchema.DONE).put("checkbox", JSONObject().put("equals", false)))
                    .put("sorts", JSONArray().put(JSONObject().put("timestamp", "created_time").put("direction", "ascending")))
                    .put("page_size", 50)
                cursor?.let { body.put("start_cursor", it) }
                val res = api.call("POST", "data_sources/$dsId/query", body)
                val arr = res.optJSONArray("results") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    if (o.optString("object") == "page") rows += NotionRows.parse(o, zone)
                }
                cursor = if (res.optBoolean("has_more")) res.optString("next_cursor").ifEmpty { null } else null
                pages++
            } while (cursor != null && pages < 4)

            if (rows.isNotEmpty()) {
                val dao = repo.dao
                val matcher = LedgerMatcher(dao.allCategories(), dao.allAccounts())
                val categories = dao.allCategories().associateBy { it.id }
                val bookId = repo.settings.bookId.value.takeIf { it > 0 } ?: dao.books().first().first().id
                val tagId = dao.tags().first().firstOrNull { it.name == TAG_NAME }?.id
                    ?: dao.insertTag(Tag(name = TAG_NAME, color = 0xFF10A37F))
                val today = LocalDate.now()
                for (row in rows) {
                    val result = dao.notionScheduleResult(row.pageId) ?: when {
                        !row.isSingleEntry -> when (val schedule = NotionSchedule.from(row, matcher, today, bookId, tagId)) {
                            is NotionSchedule.Invalid -> {
                                skipped++
                                "無法處理固定收支：${schedule.message}。修正後取消勾選「已匯入」即可重試"
                            }
                            is NotionSchedule.SetActive -> {
                                when (val update = repo.updateNotionScheduleActive(
                                    pageId = row.pageId, bookId = bookId, name = schedule.name, active = schedule.active,
                                    type = schedule.type, account = schedule.account, frequency = schedule.frequency,
                                )) {
                                    is NotionScheduleUpdate.Applied -> {
                                        scheduleUpdates += update.message
                                        update.message
                                    }
                                    is NotionScheduleUpdate.AlreadyProcessed -> update.message
                                    is NotionScheduleUpdate.Rejected -> {
                                        skipped++
                                        "無法處理固定收支：${update.reason}。修正後取消勾選「已匯入」即可重試"
                                    }
                                }
                            }
                            is NotionSchedule.Valid -> {
                                val template = schedule.template
                                val start = LocalDate.ofEpochDay(template.startDay)
                                val createdResult = "已建立固定收支：${template.name}・${Freq.labels[template.freq]}・首次記帳日 $start"
                                if (repo.importNotionSchedule(NotionScheduleReceipt(row.pageId, createdResult), template)) {
                                    schedules += template.name
                                    createdResult
                                } else {
                                    dao.notionScheduleResult(row.pageId) ?: run {
                                        skipped++
                                        "沒有建立固定收支：這一列已記成單筆。請新增一列固定收支設定"
                                    }
                                }
                            }
                        }
                        else -> when (val m = InboxMapping.of(row, matcher, repo.settings.lastAccount.value, today)) {
                            InboxMapping.NoAmount -> {
                                skipped++
                                "沒有匯入：找不到金額。填好「金額」後，取消勾選「已匯入」就會重試"
                            }
                            InboxMapping.NoAccount -> {
                                skipped++
                                "沒有匯入：App 裡沒有可用的帳戶"
                            }
                            is InboxMapping.Fields -> {
                                val entry = Entry(
                                    bookId = bookId, type = m.type, amount = m.amount, accountId = m.account.id,
                                    categoryId = m.category?.id, note = m.note, epochDay = m.day.toEpochDay(),
                                    autoKey = "notion:${row.pageId}",
                                )
                                val id = dao.insertEntry(entry)
                                val catLabel = m.category?.let { c -> c.parentId?.let { p -> "${categories[p]?.name}/${c.name}" } ?: c.name } ?: "未分類"
                                if (id > 0) {
                                    dao.setEntryTags(id, listOf(tagId))
                                    imported += "${row.title.ifBlank { catLabel }} ${formatMoney(entry.amount)}"
                                    "已匯入：${m.day.monthValue}/${m.day.dayOfMonth} ${EntryType.label(m.type)} $catLabel・${m.account.name}・${formatMoney(entry.amount)}"
                                } else {
                                    "之前已匯入過（不重複記帳）"
                                }
                            }
                        }
                    }
                    // 寫回 Notion：勾選已匯入、寫上結果
                    api.call(
                        "PATCH", "pages/${row.pageId}",
                        JSONObject().put(
                            "properties",
                            JSONObject()
                                .put(InboxSchema.DONE, JSONObject().put("checkbox", true))
                                .put(InboxSchema.RESULT, JSONObject().put("rich_text", JSONArray().put(JSONObject().put("type", "text").put("text", JSONObject().put("content", result))))),
                        ),
                    )
                    // Notion 平均每秒 3 次請求；每筆的寫回本身就要 200～300ms，再等 150ms 就不會超過
                    delay(150)
                }
                if (imported.isNotEmpty()) repo.changed()
            }
            listOfNotNull(
                "匯入 ${imported.size} 筆".takeIf { imported.isNotEmpty() },
                "建立 ${schedules.size} 個固定收支".takeIf { schedules.isNotEmpty() },
                "處理 ${scheduleUpdates.size} 筆固定收支操作".takeIf { scheduleUpdates.isNotEmpty() },
                "${skipped} 列無法匯入（原因寫在 Notion 的「匯入結果」）".takeIf { skipped > 0 },
                scheduleSetupMessage,
            ).joinToString("，").ifEmpty { "沒有新的紀錄" }
        } catch (e: CancellationException) {
            // [R3E] 被取消（離開頁面、背景工作被系統停掉）不是同步失敗：不寫進狀態和設定，只收掉「同步中」
            _state.update { it.copy(syncing = false) }
            throw e
        } catch (e: NotionException) {
            failed = true
            authFailed = e.code == 401
            // 同步中 code 0 只會是連線失敗（可重試的請求已自動重試 5 次）；已匯入的列都勾了「已匯入」，下次只會匯入剩下的
            if (e.code == 0) "Notion 連線中斷（已自動重試 5 次），下次同步會從中斷處接著匯入" else e.message.orEmpty()
        } catch (e: Exception) {
            failed = true
            // [R2B] 更多頁會顯示這段原因：不是中文的例外訊息不直接秀出來
            // [R3E] 改用共用的白話原因（連線、資料看不懂、其他）
            "同步失敗：" + reason(e)
        }
        val now = System.currentTimeMillis()
        // 「上次同步」只記成功的那次；失敗與原因另外記，畫面才分得出來
        val edit = prefs(context).edit().putString("message", message).putBoolean("failed", failed).putBoolean("auth_failed", authFailed)
        if (!failed) edit.putLong("last_sync", now)
        edit.apply()
        val wasAuthFailed = _state.value.authFailed // [R2B]
        _state.update { it.copy(syncing = false, lastSync = if (failed) it.lastSync else now, message = message, failed = failed, authFailed = authFailed) }
        val synced = imported + schedules + scheduleUpdates
        if (background && synced.isNotEmpty()) {
            val title = if (schedules.isEmpty() && scheduleUpdates.isEmpty()) "從 Notion 匯入 ${imported.size} 筆" else "Notion 記帳同步完成"
            notify(context, title, synced)
        }
        // [R2B] 背景同步發現金鑰失效：只在第一次失效時通知一次，不會每 15 分鐘都跳
        if (background && authFailed && !wasAuthFailed) notifyAuthFailed(context)
        return ImportResult(synced.size, succeeded = !failed)
    }

    private fun notify(context: Context, title: String, items: List<String>) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "ChatGPT 記帳匯入", NotificationManager.IMPORTANCE_DEFAULT))
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val open = Intent(context, MainActivity::class.java)
            .putExtra(AppEvents.EXTRA, "main")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(context, 3, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(items.take(3).joinToString("、") + if (items.size > 3) "…" else "")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(101, n)
    }

    /** [R2B] 背景同步遇到金鑰失效（401）時的通知；點一下開 App 的 ChatGPT 記帳設定 */
    private fun notifyAuthFailed(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "ChatGPT 記帳匯入", NotificationManager.IMPORTANCE_DEFAULT))
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val open = Intent(context, MainActivity::class.java)
            .putExtra(AppEvents.EXTRA, "notion")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(context, 4, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Notion 金鑰失效")
            .setContentText("ChatGPT 記帳已停止匯入，請到 App 重新貼上金鑰")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(102, n) }
    }

    /**
     * [R2B] 金鑰失效時換一把新金鑰：先確認新金鑰能讀到目前連結的資料庫，才換掉；
     * 保留已連結的收件匣與同步紀錄，不用重新選收件匣。
     */
    suspend fun replaceToken(context: Context, raw: String): String {
        val t = raw.trim()
        if (t.length < 20 || t.any { it.isWhitespace() }) throw NotionException("金鑰格式不對：應該是 ntn_ 或 secret_ 開頭的一長串文字")
        val api = NotionApi(t)
        val me = api.call("GET", "users/me")
        val dsId = dataSourceId(context)
        if (dsId.isNotEmpty()) {
            try {
                api.call("GET", "data_sources/$dsId")
            } catch (e: NotionException) {
                if (e.code == 404 || e.code == 403) {
                    throw NotionException("這把金鑰讀不到「${_state.value.title}」：請在 Notion 把放收件匣的頁面連結（Connections）到這個整合", e.code)
                }
                throw e
            }
        }
        prefs(context).edit().putString("token", t).remove("failed").remove("auth_failed")
            .putString("message", "已更新金鑰").apply()
        _state.update { it.copy(hasToken = true, failed = false, authFailed = false, message = "已更新金鑰") }
        if (_state.value.linked) schedule(context)
        return me.optJSONObject("bot")?.optString("workspace_name").orEmpty()
    }

    /**
     * [R3E] 設定步驟、同步失敗時給使用者看的白話原因：不露出英文例外原文。
     * NotionException 的訊息本來就是中文；其他例外依種類給固定的說法。
     */
    fun reason(e: Throwable): String {
        if (e is NotionException) return e.message.orEmpty().ifBlank { "Notion 回應錯誤，請稍後再試" }
        if (generateSequence(e) { it.cause }.take(8).any { it is IOException }) return "連不上 Notion，請確認網路"
        if (e is org.json.JSONException) return "Notion 回應的資料看不懂，請稍後再試"
        val m = e.message.orEmpty()
        if (m.any { it in '一'..'鿿' }) return m
        return "發生未預期的錯誤，請稍後再試"
    }
}

class NotionWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        NotionSync.sync(applicationContext, background = true)
        return Result.success()
    }
}
