package tw.dailyledger.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import tw.dailyledger.domain.Currencies
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.YearMonth

/** 免費額度用完 */
class QuotaException(message: String) : Exception(message)

/** 公開資料來源（不需要金鑰） */
object Net {
    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Accept", "application/json")
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** 回傳「1 單位外幣 = 多少新台幣」；資料來源 open.er-api.com（ExchangeRate-API 公開版） */
    suspend fun rates(): Map<String, Double> = withContext(Dispatchers.IO) {
        val json = JSONObject(get("https://open.er-api.com/v6/latest/TWD"))
        if (json.optString("result") != "success") error("匯率來源回應異常")
        val r = json.getJSONObject("rates")
        Currencies.mapNotNull { c ->
            val perTwd = r.optDouble(c.code, Double.NaN)
            if (perTwd.isNaN() || perTwd <= 0) null else c.code to 1.0 / perTwd
        }.toMap()
    }

    @Volatile
    private var twCache: Pair<Long, Map<String, Pair<String, Double>>>? = null

    /** 台股上市（證交所）＋上櫃（櫃買中心）最近一個交易日收盤價：代號 -> (名稱, 價格) */
    suspend fun twQuotes(): Map<String, Pair<String, Double>> = withContext(Dispatchers.IO) {
        twCache?.let { (t, m) -> if (System.currentTimeMillis() - t < 10 * 60_000) return@withContext m }
        val result = HashMap<String, Pair<String, Double>>()
        runCatching {
            val arr = JSONArray(get("https://openapi.twse.com.tw/v1/exchangeReport/STOCK_DAY_ALL"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val p = o.optString("ClosingPrice").trim().toDoubleOrNull() ?: continue
                result[o.optString("Code").trim()] = o.optString("Name").trim() to p
            }
        }
        runCatching {
            val arr = JSONArray(get("https://www.tpex.org.tw/openapi/v1/tpex_mainboard_daily_close_quotes"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val p = o.optString("Close").trim().toDoubleOrNull() ?: continue
                val code = o.optString("SecuritiesCompanyCode").trim()
                if (code !in result) result[code] = o.optString("CompanyName").trim() to p
            }
        }
        if (result.isEmpty()) error("無法取得台股報價")
        twCache = System.currentTimeMillis() to result
        result
    }

    private fun enc(v: String) = URLEncoder.encode(v, "UTF-8")

    /** Alpha Vantage 的代號：美股原樣、加股 .TRT、陸股 .SHH／.SHZ；日股、港股沒有免費來源，回傳 null */
    fun avSymbol(market: String, symbol: String): String? = when (market) {
        "US" -> symbol
        "CA" -> if ('.' in symbol) symbol else "$symbol.TRT"
        "CN" -> if ('.' in symbol) symbol else if (symbol.startsWith("6") || symbol.startsWith("9")) "$symbol.SHH" else "$symbol.SHZ"
        else -> null
    }

    private fun avJson(function: String, symbol: String, key: String): JSONObject {
        val json = JSONObject(get("https://www.alphavantage.co/query?function=$function&symbol=${enc(symbol)}&apikey=${enc(key)}"))
        if (json.has("Information") || json.has("Note")) {
            throw QuotaException("Alpha Vantage 免費額度已用完或金鑰無效（${json.optString("Information", json.optString("Note")).take(60)}）")
        }
        return json
    }

    /** 最新價格（Alpha Vantage，需要使用者自己的免費金鑰） */
    suspend fun avQuote(symbol: String, key: String): Double? = withContext(Dispatchers.IO) {
        avJson("GLOBAL_QUOTE", symbol, key).optJSONObject("Global Quote")
            ?.optString("05. price")?.trim()?.toDoubleOrNull()?.takeIf { it > 0 }
    }

    /** 各月收盤價：yyyyMM -> 收盤價 */
    suspend fun avMonthly(symbol: String, key: String): Map<Int, Double> = withContext(Dispatchers.IO) {
        val series = avJson("TIME_SERIES_MONTHLY", symbol, key).optJSONObject("Monthly Time Series") ?: return@withContext emptyMap()
        val out = HashMap<Int, Double>()
        series.keys().forEach { d ->
            val close = series.optJSONObject(d)?.optString("4. close")?.toDoubleOrNull() ?: return@forEach
            if (d.length >= 7) d.substring(0, 4).toIntOrNull()?.let { y -> d.substring(5, 7).toIntOrNull()?.let { m -> out[y * 100 + m] = close } }
        }
        out
    }

    private fun num(v: Any?): Double? = v?.toString()?.replace(",", "")?.trim()?.toDoubleOrNull()?.takeIf { it > 0 }

    /** 台股某個月最後一個交易日的收盤價：先查證交所（上市），查不到再查櫃買中心（上櫃） */
    suspend fun twMonthClose(symbol: String, ym: YearMonth): Double? = withContext(Dispatchers.IO) {
        val twse = runCatching {
            val o = JSONObject(get("https://www.twse.com.tw/rwd/zh/afterTrading/STOCK_DAY?date=%04d%02d01&stockNo=%s&response=json".format(ym.year, ym.monthValue, enc(symbol))))
            if (o.optString("stat") != "OK") null else {
                val data = o.optJSONArray("data")
                (data?.length() ?: 0).let { n -> (n - 1 downTo 0).firstNotNullOfOrNull { num(data!!.getJSONArray(it).opt(6)) } }
            }
        }.getOrNull()
        if (twse != null) return@withContext twse
        runCatching {
            val o = JSONObject(get("https://www.tpex.org.tw/www/zh-tw/afterTrading/tradingStock?code=%s&date=%04d/%02d/01&response=json".format(enc(symbol), ym.year, ym.monthValue)))
            val data = o.optJSONArray("tables")?.optJSONObject(0)?.optJSONArray("data")
            (data?.length() ?: 0).let { n -> (n - 1 downTo 0).firstNotNullOfOrNull { num(data!!.getJSONArray(it).opt(6)) } }
        }.getOrNull()
    }
}
