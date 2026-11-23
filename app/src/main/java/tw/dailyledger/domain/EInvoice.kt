package tw.dailyledger.domain

import android.util.Base64
import java.nio.charset.Charset
import java.time.LocalDate

data class ParsedInvoice(
    val number: String,
    val date: LocalDate,
    val totalCents: Long,
    val sellerId: String,
    val items: List<String>,
)

/**
 * 台灣電子發票證明聯 QR Code 解析（財政部規格）：
 * 左側 QR：發票字軌(10) 發票日期民國年(7) 隨機碼(4) 銷售額16進位(8) 總計額16進位(8)
 *          買方統編(8) 賣方統編(8) 加密驗證(24) 之後以 : 分隔 營業人自行使用區、本張品項數、總品項數、編碼、品項…
 * 右側 QR：以 ** 開頭，接續品項（名稱:數量:單價）
 */
object EInvoice {
    private val numberRegex = Regex("^[A-Z]{2}\\d{8}")

    fun isLeft(text: String) = text.length >= 77 && numberRegex.containsMatchIn(text)
    fun isRight(text: String) = text.startsWith("**")

    fun parse(left: String, right: String?): ParsedInvoice? = runCatching {
        val number = left.substring(0, 10)
        val roc = left.substring(10, 17)
        val date = LocalDate.of(roc.substring(0, 3).toInt() + 1911, roc.substring(3, 5).toInt(), roc.substring(5, 7).toInt())
        val total = left.substring(29, 37).toLong(16)
        val seller = left.substring(45, 53)
        val tail = left.substring(77).trimStart(':')
        val fields = tail.split(':')
        // fields: [自行使用區, 本張品項數, 總品項數, 編碼, 名稱, 數量, 單價, ...]
        val encoding = fields.getOrNull(3)?.trim()
        val raw = fields.drop(4) + (right?.removePrefix("**")?.split(':') ?: emptyList())
        val items = raw.chunked(3).filter { it.size == 3 && it[0].isNotBlank() }.map { (name, qty, price) ->
            "${decode(name.trim(), encoding)} x ${qty.trim()} @ ${price.trim()}"
        }
        ParsedInvoice(number, date, total * 100, seller, items)
    }.getOrNull()

    /** 左側 QR 記載的「二維條碼記載完整品目筆數」（左右兩個 QR 合起來的品項數）；讀不到時回傳 null */
    fun expectedItemCount(left: String): Int? = runCatching {
        left.substring(77).trimStart(':').split(':').getOrNull(1)?.trim()?.toIntOrNull()
    }.getOrNull()

    /** 只靠左側 QR 品項還不完整（或看不出來），要再等右側 QR */
    fun needsRight(left: String): Boolean {
        val expected = expectedItemCount(left) ?: return true
        val got = parse(left, null)?.items?.size ?: return true
        return got < expected
    }

    private fun decode(s: String, encoding: String?): String = when (encoding) {
        "2" -> runCatching { String(Base64.decode(s, Base64.DEFAULT), Charsets.UTF_8) }.getOrDefault(s)
        "0" -> runCatching { String(s.toByteArray(Charsets.ISO_8859_1), Charset.forName("Big5")) }.getOrDefault(s)
        else -> s
    }

    data class CsvInvoice(val number: String, val date: LocalDate, val sellerId: String, val sellerName: String, val totalCents: Long, val items: MutableList<String>)

    /**
     * 財政部「電子發票整合服務平台」匯出的載具消費明細 CSV：
     * M|載具名稱|載具號碼|發票日期|商店統編|商店店名|發票號碼|總金額|發票狀態|
     * D|發票號碼|小計|品項名稱|
     * （格式依平台說明撰寫，尚未以真實檔案驗證）
     */
    fun parsePlatformCsv(text: String): List<CsvInvoice> {
        val map = LinkedHashMap<String, CsvInvoice>()
        for (line in text.lineSequence()) {
            val f = line.trim().trimStart('﻿').split('|')
            when (f.getOrNull(0)?.trim()) {
                "M" -> {
                    if (f.size < 8) continue
                    val date = parseDate(f[3].trim()) ?: continue
                    val number = f[6].trim()
                    val total = f[7].trim().toDoubleOrNull() ?: continue
                    map[number] = CsvInvoice(number, date, f[4].trim(), f[5].trim(), (total * 100).toLong(), mutableListOf())
                }
                "D" -> {
                    if (f.size < 4) continue
                    map[f[1].trim()]?.items?.add("${f[3].trim()} = ${f[2].trim()}")
                }
            }
        }
        return map.values.toList()
    }

    private fun parseDate(s: String): LocalDate? {
        val d = s.filter { it.isDigit() }
        return runCatching {
            when (d.length) {
                8 -> LocalDate.of(d.substring(0, 4).toInt(), d.substring(4, 6).toInt(), d.substring(6, 8).toInt())
                7 -> LocalDate.of(d.substring(0, 3).toInt() + 1911, d.substring(3, 5).toInt(), d.substring(5, 7).toInt())
                else -> null
            }
        }.getOrNull()
    }
}
