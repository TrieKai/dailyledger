package tw.dailyledger.notion

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import tw.dailyledger.AppEvents
import tw.dailyledger.MainActivity
import tw.dailyledger.R
import tw.dailyledger.Repo
import tw.dailyledger.data.Account
import tw.dailyledger.data.Category
import tw.dailyledger.data.Entry
import tw.dailyledger.domain.Backup
import tw.dailyledger.domain.LedgerMatcher
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 以 Notion 為準：把收件匣上的修改與刪除讀回 app（ChatGPT 寫入的資料是唯一的來源）。
 *
 * 匯入只讀「已匯入」沒勾的列。已匯入帳目的修改由這裡讀回。
 * 這裡在每次匯入成功後執行（背景定時同步、開 App 時的同步、Notion 頁面的按鈕都經過 NotionSync.sync）：
 * - 讀取上次之後修改過的收件匣頁面；首次同步、換算規則更新後、距上次完整讀取超過 6 小時時讀全部。
 * - 每個已匯入的頁面用匯入的同一套規則（[InboxMapping]）重新換算；類型、金額、日期、分類、帳戶、備註
 *   任何一項不同，就更新 autoKey 是 `notion:<頁面 ID>` 的那筆。標籤、照片、星號、建立時間不動。
 * - 完整讀取、而且整個收件匣都讀完時，app 裡有、收件匣沒有的頁面逐頁向 Notion 確認：已刪除、在垃圾桶，
 *   或已移出收件匣，才刪掉那筆帳；一次最多刪 max(20, 一成)。
 * 在 app 裡直接記、沒有 `notion:` 的帳不會被動到。
 *
 * 預設會寫入 app。外部檔案資料夾有 `notion-mirror-dryrun` 檔時只試跑（緊急煞車）；每次有發現都把結果寫到同一個
 * 資料夾的 `notion-mirror-report.txt`。這兩個檔案在不可偵錯的版本也能用 adb 讀寫。
 */
object NotionMirror {
    private const val TAG = "NotionMirror"
    private const val PREFS = "notion_mirror"
    private const val APPLIED_MAPPING_VERSION = "applied_mapping_version"
    private const val DRYRUN_FILE = "notion-mirror-dryrun"
    private const val REPORT_FILE = "notion-mirror-report.txt"
    private const val CHANNEL = "notion_import" // 和匯入共用「ChatGPT 記帳匯入」通知頻道
    private const val NOTIFICATION_ID = 0x4e4d31

    /** 至少這麼久讀一次全部；刪除也要到那時才會發現 */
    private const val FULL_EVERY_MS = 6 * 3600_000L

    internal fun fullReadDue(appliedMappingVersion: Int, lastFull: Long, now: Long): Boolean =
        appliedMappingVersion != InboxMapping.VERSION || now - lastFull > FULL_EVERY_MS

    /** Notion 每個整合平均每秒約 3 次請求 */
    private const val PACE_MS = 350L
    private const val REPORT_ROWS = 400

    /** 一次要改這麼多筆以上時，先用 app 的備份功能備份（和「立即備份」相同） */
    private const val BACKUP_FIRST = 50
    private const val API = "https://api.notion.com/v1/"
    private val JSON = "application/json; charset=utf-8".toMediaType()

    private val running = Mutex()
    private var lastCall = 0L

    /** 自己的連線：查詢一次 100 頁的回應很大，讀取逾時放寬到 60 秒；每個請求都記下狀態碼、大小、耗時 */
    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    /** NotionSync.sync 匯入成功後呼叫；已經在跑就略過。失敗只寫進報告，不影響同步結果 */
    suspend fun run(app: Context) {
        if (!running.tryLock()) {
            Log.i(TAG, "already running")
            return
        }
        val t0 = System.currentTimeMillis()
        try {
            withContext(Dispatchers.IO) { mirror(app) }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "mirror failed", t)
            writeReport(app, header(applyEnabled(app)) + "\n讀回 Notion 修改失敗：$t\n")
        } finally {
            running.unlock()
            Log.i(TAG, "done in ${System.currentTimeMillis() - t0} ms")
        }
    }

    private class Change(val cur: Entry, val want: Entry, val diff: String)

    private suspend fun mirror(app: Context) {
        val notion = app.getSharedPreferences("notion", Context.MODE_PRIVATE)
        val token = notion.getString("token", "").orEmpty()
        val ds = notion.getString("data_source", "").orEmpty()
        if (token.isEmpty() || ds.isEmpty()) {
            Log.i(TAG, "no Notion connection")
            return
        }
        var apply = applyEnabled(app)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val since = prefs.getString("since", null)
        val full = !apply || since == null || fullReadDue(
            appliedMappingVersion = prefs.getInt(APPLIED_MAPPING_VERSION, 0),
            lastFull = prefs.getLong("last_full", 0),
            now = now,
        )

        val repo = Repo.get(app)
        val dao = repo.dao
        val cats = dao.allCategories()
        val accs = dao.allAccounts()
        val byPage = HashMap<String, Entry>()
        for (e in dao.allEntries()) {
            val k = e.autoKey
            if (k != null && k.startsWith("notion:")) byPage[norm(k.substring(7))] = e
        }
        Log.i(TAG, "${if (apply) "apply" else "dry run"}, ${if (full) "full" else "since $since"}; entries from Notion ${byPage.size}, categories ${cats.size}, accounts ${accs.size}")
        val matcher = LedgerMatcher(cats, accs)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()

        val updates = mutableListOf<Change>()
        val problems = mutableListOf<String>()
        val seen = HashSet<String>()
        var newest = since
        var pages = 0
        var requests = 0
        var scanError: Throwable? = null
        var cursor: String? = null
        try {
            do {
                val body = JSONObject().put("page_size", 100)
                if (!full) {
                    body.put("filter", JSONObject().put("timestamp", "last_edited_time").put("last_edited_time", JSONObject().put("on_or_after", since)))
                    body.put("sorts", JSONArray().put(JSONObject().put("timestamp", "last_edited_time").put("direction", "ascending")))
                }
                cursor?.let { body.put("start_cursor", it) }
                val res = http(token, "POST", "data_sources/$ds/query", body, "query ${++requests}")
                val results = res.optJSONArray("results") ?: JSONArray()
                for (i in 0 until results.length()) {
                    val page = results.optJSONObject(i) ?: continue
                    if (page.optString("object", "page") != "page") continue
                    pages++
                    val id = norm(page.optString("id"))
                    seen += id
                    val edited = page.optString("last_edited_time", "")
                    if (edited.isNotEmpty() && (newest == null || edited > newest)) newest = edited
                    if (page.optBoolean("in_trash") || page.optBoolean("archived")) continue
                    val cur = byPage[id] ?: continue // 還沒匯入：交給匯入
                    val row = NotionRows.parse(page, zone)
                    if (!row.isSingleEntry) continue
                    when (val m = InboxMapping.of(row, matcher, cur.accountId, today)) {
                        // 帳戶沒寫時沿用這筆帳原本的帳戶（匯入時則是用上次的帳戶）
                        InboxMapping.NoAmount -> problems += "${describe(cur, cats)}：Notion 上沒有可用的金額"
                        InboxMapping.NoAccount -> problems += "${describe(cur, cats)}：App 裡沒有可用的帳戶"
                        is InboxMapping.Fields -> {
                            val want = cur.copy(
                                type = m.type, amount = m.amount, accountId = m.account.id,
                                categoryId = m.category?.id, note = m.note, epochDay = m.day.toEpochDay(),
                            )
                            diff(cur, want, cats, accs)?.let { updates += Change(cur, want, it) }
                        }
                    }
                }
                cursor = if (res.optBoolean("has_more")) res.optString("next_cursor", "").ifEmpty { null } else null
            } while (cursor != null)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            scanError = t
            Log.w(TAG, "scan stopped after $pages pages: $t")
        }

        val gone = mutableListOf<Entry>()
        var deletionNote: String? = null
        if (full && scanError != null) {
            deletionNote = "收件匣沒有讀完，這次不檢查刪除"
        } else if (full) {
            val missing = byPage.filterKeys { it !in seen }
            val limit = maxOf(20, byPage.size / 10)
            if (missing.isNotEmpty() && pages == 0) {
                deletionNote = "Notion 沒有回傳任何頁面，這次不刪除（${missing.size} 筆待確認）"
            } else if (missing.size > limit) {
                deletionNote = "${missing.size} 筆在 Notion 找不到，超過一次最多刪除的 $limit 筆，這次不刪除"
            } else {
                var unsure = 0
                for ((id, e) in missing) {
                    try {
                        if (goneReason(token, id, ds) != null) gone += e
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        unsure++
                        Log.w(TAG, "could not check a missing page: $t")
                    }
                }
                if (unsure > 0) deletionNote = "$unsure 筆無法向 Notion 確認，這次先不刪"
            }
        }

        var backupNote: String? = null
        if (apply && updates.size + gone.size >= BACKUP_FIRST) {
            try {
                val made = Backup.autoBackupNow(repo)
                backupNote = "套用前已用 app 的備份功能自動備份"
                Log.i(TAG, "backup made before applying ($made)")
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "backup before applying failed; nothing applied", t)
                backupNote = "套用前的自動備份失敗，這次沒有修改 app：$t"
                apply = false
            }
        }
        if (apply && updates.isNotEmpty()) {
            // 同一次交易：全部成功或完全不改，畫面也只重新整理一次
            repo.db.withTransaction { for (c in updates) dao.updateEntry(c.want) }
        }
        if (apply) {
            for (e in gone) repo.deleteEntry(e)
            if (updates.isNotEmpty() || gone.isNotEmpty()) repo.changed()
        }

        // 收件匣讀完且已套用才記錄進度。規則更新後，完整套用舊資料才記錄版本。
        if (apply && scanError == null) {
            prefs.edit().apply {
                if (newest != null) putString("since", newest)
                if (full) {
                    putLong("last_full", now)
                    putInt(APPLIED_MAPPING_VERSION, InboxMapping.VERSION)
                }
            }.apply()
        }

        Log.i(TAG, "pages $pages in $requests requests, updates ${updates.size}, deletions ${gone.size}, problems ${problems.size}" + if (deletionNote != null) ", deletions held" else "")
        if (full || scanError != null || updates.isNotEmpty() || gone.isNotEmpty() || problems.isNotEmpty()) {
            writeReport(app, report(apply, full, pages, since, updates, gone, problems, deletionNote, cats, scanError) + (backupNote?.let { "\n$it\n" } ?: ""))
        }
        if (updates.isNotEmpty() || gone.isNotEmpty()) notifyChanges(app, apply, updates.size, gone.size)
    }

    /** 人看得懂的差異；完全相同時是 null */
    private fun diff(a: Entry, b: Entry, cats: List<Category>, accs: List<Account>): String? {
        val parts = mutableListOf<String>()
        if (a.type != b.type) parts += "類型 ${typeName(a.type)}→${typeName(b.type)}"
        if (a.amount != b.amount) parts += "金額 ${money(a.amount)}→${money(b.amount)}"
        if (a.epochDay != b.epochDay) parts += "日期 ${day(a.epochDay)}→${day(b.epochDay)}"
        if (a.categoryId != b.categoryId) parts += "分類 ${catName(a.categoryId, cats)}→${catName(b.categoryId, cats)}"
        if (a.accountId != b.accountId) parts += "帳戶 ${accName(a.accountId, accs)}→${accName(b.accountId, accs)}"
        if (a.note != b.note) parts += "備註「${clip(a.note)}」→「${clip(b.note)}」"
        return parts.takeIf { it.isNotEmpty() }?.joinToString("；")
    }

    /** 頁面為什麼不在收件匣了；還在時是 null */
    private suspend fun goneReason(token: String, id: String, ds: String): String? {
        val page = try {
            http(token, "GET", "pages/$id", null, "check page")
        } catch (e: HttpError) {
            if (e.code == 404) return "Notion 上已刪除"
            throw e
        }
        if (page.optBoolean("in_trash") || page.optBoolean("archived")) return "在 Notion 垃圾桶"
        val pds = page.optJSONObject("parent")?.optString("data_source_id", "").orEmpty()
        if (pds.isNotEmpty() && norm(pds) != norm(ds)) return "已移出收件匣"
        return null
    }

    /** Notion 回應的錯誤；[message] 只含 Notion 的錯誤代碼（例如 object_not_found），不含頁面內容 */
    private class HttpError(val code: Int, error: String) : Exception("HTTP $code" + if (error.isEmpty()) "" else " $error")

    /**
     * 送一個 Notion 請求，間隔約每秒 3 次。網路錯誤重試 4 次（1、2、4、8 秒）、429 重試 5 次、5xx 重試 3 次；
     * 每次都在 logcat 記下狀態碼、大小和耗時，不記內容。
     */
    private suspend fun http(token: String, method: String, path: String, body: JSONObject?, what: String): JSONObject {
        var attempt = 0
        while (true) {
            val wait = lastCall + PACE_MS - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            lastCall = System.currentTimeMillis()
            val t0 = lastCall
            val req = Request.Builder()
                .url(API + path)
                .header("Authorization", "Bearer $token")
                .header("Notion-Version", NotionApi.VERSION)
                .method(method, body?.toString()?.toRequestBody(JSON))
                .build()
            val (code, text) = try {
                client.newCall(req).execute().use { it.code to it.body?.string().orEmpty() }
            } catch (e: IOException) {
                Log.w(TAG, "$what: $e after ${System.currentTimeMillis() - t0} ms (attempt ${attempt + 1})")
                if (attempt >= 4) throw e
                delay(1000L shl attempt)
                attempt++
                continue
            }
            Log.i(TAG, "$what: $code, ${text.length} chars, ${System.currentTimeMillis() - t0} ms")
            if (code == 429 && attempt < 5) {
                delay(2000L shl attempt)
                attempt++
                continue
            }
            if (code >= 500 && attempt < 3) {
                delay(1000L shl attempt)
                attempt++
                continue
            }
            if (code !in 200..299) throw HttpError(code, runCatching { JSONObject(text).optString("code", "") }.getOrDefault(""))
            return JSONObject(text)
        }
    }

    // ---- 報告與通知 ----

    /** 沒有試跑檔就寫入 app */
    private fun applyEnabled(app: Context): Boolean {
        val dir = app.getExternalFilesDir(null) ?: return true
        return !File(dir, DRYRUN_FILE).exists()
    }

    private fun header(apply: Boolean): String =
        "Notion 讀回修改　" + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()) +
            "\n模式：" + (if (apply) "已套用到 app" else "試跑（只列出，不修改 app）") + "\n"

    private fun report(
        apply: Boolean, full: Boolean, pages: Int, since: String?, updates: List<Change>, gone: List<Entry>,
        problems: List<String>, deletionNote: String?, cats: List<Category>, scanError: Throwable?,
    ): String = buildString {
        append(header(apply))
        append("範圍：").append(if (full) "收件匣全部 $pages 頁" else "$since 之後修改的 $pages 頁").append('\n')
        if (scanError != null) append("收件匣只讀到第 $pages 頁就中斷：$scanError\n")
        append("\n更新 ${updates.size} 筆")
        val tally = listOf("類型", "金額", "日期", "分類", "帳戶", "備註").mapNotNull { f ->
            val k = updates.count { it.diff.startsWith(f) || it.diff.contains("；$f") }
            if (k > 0) "$f $k" else null
        }
        if (tally.isNotEmpty()) append("（${tally.joinToString("、")}）")
        append('\n')
        for ((n, c) in updates.withIndex()) {
            if (n >= REPORT_ROWS) {
                append("  …其餘 ${updates.size - REPORT_ROWS} 筆\n")
                break
            }
            append("  ${describe(c.cur, cats)}：${c.diff}\n")
        }
        append("\n刪除 ${gone.size} 筆\n")
        for (e in gone) append("  ${describe(e, cats)}\n")
        if (deletionNote != null) append("  $deletionNote\n")
        append("\n無法同步 ${problems.size} 筆（app 保留原本內容）\n")
        for (s in problems) append("  $s\n")
    }

    private fun writeReport(app: Context, text: String) {
        runCatching {
            val dir = app.getExternalFilesDir(null) ?: return
            File(dir, REPORT_FILE).writeText(text)
        }.onFailure { Log.w(TAG, "report not written", it) }
    }

    private fun notifyChanges(app: Context, apply: Boolean, updated: Int, deleted: Int) {
        runCatching {
            val nm = app.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "ChatGPT 記帳匯入", NotificationManager.IMPORTANCE_DEFAULT))
            if (!NotificationManagerCompat.from(app).areNotificationsEnabled()) return
            val what = listOfNotNull(
                if (updated > 0) "更新 $updated 筆" else null,
                if (deleted > 0) "刪除 $deleted 筆" else null,
            ).joinToString("、")
            val open = Intent(app, MainActivity::class.java)
                .putExtra(AppEvents.EXTRA, "main")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val n = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(if (apply) "已從 Notion 同步修改" else "Notion 修改待套用（試跑）")
                .setContentText(if (apply) what else "會${what}，還沒有改到 app")
                .setContentIntent(PendingIntent.getActivity(app, NOTIFICATION_ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIFICATION_ID, n)
        }.onFailure { Log.w(TAG, "notification failed", it) }
    }

    // ---- 小工具 ----

    private val DAY = DateTimeFormatter.ofPattern("yyyy/MM/dd")

    private fun norm(id: String): String = id.replace("-", "").lowercase(Locale.ROOT)

    private fun describe(e: Entry, cats: List<Category>) =
        "#${e.id} ${day(e.epochDay)} ${catName(e.categoryId, cats)} ${if (e.type == 1) "+" else "-"}${money(e.amount)}"

    private fun day(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).format(DAY)

    private fun money(cents: Long): String =
        if (cents % 100 == 0L) String.format(Locale.US, "%,d", cents / 100) else String.format(Locale.US, "%,.2f", cents / 100.0)

    private fun typeName(type: Int) = when (type) {
        1 -> "收入"
        0 -> "支出"
        else -> type.toString()
    }

    private fun catName(id: Long?, cats: List<Category>): String =
        if (id == null) "未分類" else cats.firstOrNull { it.id == id }?.name ?: "分類$id"

    private fun accName(id: Long, accs: List<Account>): String = accs.firstOrNull { it.id == id }?.name ?: "帳戶$id"

    private fun clip(s: String) = if (s.length <= 40) s else s.take(40) + "…"
}
