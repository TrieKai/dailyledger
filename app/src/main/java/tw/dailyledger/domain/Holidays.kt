package tw.dailyledger.domain

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * 台灣國定假日（含補假、補班）。
 * 資料：行政院人事行政總處「政府行政機關辦公日曆表」（政府資料開放平臺），
 * 透過 TaiwanCalendar 專案整理成 JSON。App 內建 2025~2027，之後的年份會自動下載。
 */
object Holidays {
    /** 0 台灣國定假日、1 只看週末 */
    @Volatile
    var mode = 0

    /** epochDay -> (是否放假, 名稱) */
    @Volatile
    private var days: Map<Long, Pair<Boolean, String>> = emptyMap()

    @Volatile
    private var loadedYears: Set<Int> = emptySet()

    private fun dir(context: Context) = File(context.filesDir, "holidays").apply { mkdirs() }

    fun isWeekend(d: LocalDate) = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY

    /** 這天是否不用上班 */
    fun isOff(d: LocalDate): Boolean {
        if (mode == 1) return isWeekend(d)
        return days[d.toEpochDay()]?.first ?: isWeekend(d)
    }

    /** 國定假日、補假、補班的名稱（一般週末為 null） */
    fun name(d: LocalDate): String? = if (mode == 1) null else days[d.toEpochDay()]?.second?.ifBlank { null }

    fun years(): Set<Int> = loadedYears

    /** 日曆格子很窄，用簡稱（日期標題仍顯示全名） */
    fun shortName(name: String): String = when {
        name.contains("光復") -> "光復節"
        name.contains("教師節") || name.contains("孔子") -> "教師節"
        name.contains("掃墓") -> "清明"
        name.contains("開國") -> "元旦"
        name.contains("和平紀念") -> "二二八"
        name.contains("行憲") -> "行憲"
        name.contains("除夕") -> "除夕"
        name.contains("補行上班") -> "補班"
        else -> name.take(3)
    }

    fun load(context: Context) {
        val map = HashMap<Long, Pair<Boolean, String>>()
        val years = HashSet<Int>()
        runCatching {
            context.assets.list("holidays")?.forEach { f ->
                context.assets.open("holidays/$f").bufferedReader().use { parse(it.readText(), map, years) }
            }
        }
        // 下載的檔案（較新）覆蓋內建
        dir(context).listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
            runCatching { parse(f.readText(), map, years) }
        }
        days = map
        loadedYears = years
    }

    private fun parse(json: String, into: MutableMap<Long, Pair<Boolean, String>>, years: MutableSet<Int>) {
        val arr = JSONArray(json)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val s = o.optString("date")
            if (s.length != 8) continue
            val d = runCatching { LocalDate.of(s.substring(0, 4).toInt(), s.substring(4, 6).toInt(), s.substring(6, 8).toInt()) }.getOrNull() ?: continue
            into[d.toEpochDay()] = o.optBoolean("isHoliday") to o.optString("description")
            years += d.year
        }
    }

    /** 下載今年與明年還沒有的年份（每年 6 月後人事行政總處會公布明年） */
    suspend fun update(context: Context): Int = withContext(Dispatchers.IO) {
        val now = LocalDate.now().year
        var added = 0
        for (y in listOf(now, now + 1)) {
            if (y in loadedYears) continue
            val text = runCatching { fetch("https://cdn.jsdelivr.net/gh/ruyut/TaiwanCalendar/data/$y.json") }.getOrNull() ?: continue
            val test = HashMap<Long, Pair<Boolean, String>>()
            if (runCatching { parse(text, test, HashSet()) }.isFailure || test.size < 300) continue
            File(dir(context), "$y.json").writeText(text)
            added++
        }
        if (added > 0) load(context)
        added
    }

    private fun fetch(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
