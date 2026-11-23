package tw.dailyledger

import tw.dailyledger.domain.currencyInfo
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

/** 金額顯示偏好（由設定同步過來） */
object MoneyFormat {
    /** 0 自動、1 不顯示小數、2 固定兩位 */
    @Volatile
    var decimalMode = 0

    @Volatile
    var baseCurrency = "TWD"
}

/** 12345 分 -> "123.45"；120000 分 -> "1,200" */
fun formatMoney(cents: Long): String {
    val a = abs(cents)
    val body = when (MoneyFormat.decimalMode) {
        1 -> String.format(Locale.US, "%,d", (a + 50) / 100)
        2 -> String.format(Locale.US, "%,d.%02d", a / 100, a % 100)
        else -> {
            val whole = String.format(Locale.US, "%,d", a / 100)
            val frac = a % 100
            if (frac == 0L) whole else whole + String.format(Locale.US, ".%02d", frac).trimEnd('0')
        }
    }
    return if (cents < 0) "-$body" else body
}

/** 非本位幣時加上幣別符號 */
fun formatMoney(cents: Long, currency: String): String =
    if (currency == MoneyFormat.baseCurrency) formatMoney(cents) else {
        val sign = if (cents < 0) "-" else ""
        sign + currencyInfo(currency).symbol + formatMoney(abs(cents))
    }

/** 日曆格子用的精簡金額：1,234 / 1.2萬 / 3億 */
fun compactMoney(cents: Long): String {
    val yuan = cents / 100.0
    return when {
        yuan >= 100_000_000 -> trimZero(String.format(Locale.US, "%.1f", yuan / 100_000_000)) + "億"
        yuan >= 10_000 -> trimZero(String.format(Locale.US, "%.1f", yuan / 10_000)) + "萬"
        else -> String.format(Locale.US, "%,d", cents / 100)
    }
}

private fun trimZero(s: String) = if (s.endsWith(".0")) s.dropLast(2) else s

private const val WEEK = "日一二三四五六"

fun weekdayLabel(d: LocalDate): String = "週" + WEEK[d.dayOfWeek.value % 7]

fun dayLabel(d: LocalDate, today: LocalDate = LocalDate.now()): String {
    val base = "${d.monthValue}月${d.dayOfMonth}日 ${weekdayLabel(d)}"
    return when (d) {
        today -> "今天 · $base"
        today.minusDays(1) -> "昨天 · $base"
        else -> if (d.year != today.year) "${d.year}年$base" else base
    }
}

fun shortDate(d: LocalDate): String = "${d.year}/${d.monthValue}/${d.dayOfMonth}"

/** 記帳鍵盤的輸入邏輯，支援簡單的加減算式，例如 120+35-10 */
object AmountInput {
    private const val MAX_LEN = 18

    fun isOp(c: Char) = c == '+' || c == '-'

    fun hasOperator(expr: String) = expr.any { isOp(it) }

    private fun currentNumber(expr: String) = expr.takeLastWhile { !isOp(it) }

    fun press(expr: String, key: Char): String {
        if (expr.length >= MAX_LEN) return expr
        val cur = currentNumber(expr)
        return when {
            key.isDigit() -> when {
                cur.contains('.') && cur.substringAfter('.').length >= 2 -> expr
                cur == "0" -> expr.dropLast(1) + key
                !cur.contains('.') && cur.length >= 10 -> expr
                else -> expr + key
            }
            key == '.' -> when {
                cur.contains('.') -> expr
                cur.isEmpty() -> expr + "0."
                else -> "$expr."
            }
            isOp(key) -> when {
                expr.isEmpty() -> expr
                isOp(expr.last()) || expr.last() == '.' -> expr.dropLast(1) + key
                else -> expr + key
            }
            else -> expr
        }
    }

    fun backspace(expr: String) = expr.dropLast(1)

    /** 計算算式，回傳以「分」為單位的結果；格式錯誤回傳 null */
    fun evaluate(expr: String): Long? {
        var total = BigDecimal.ZERO
        var sign = 1
        val num = StringBuilder()
        fun flush(): Boolean {
            if (num.isEmpty()) return true
            val n = num.toString().toBigDecimalOrNull() ?: return false
            total = if (sign > 0) total.add(n) else total.subtract(n)
            num.setLength(0)
            return true
        }
        for (c in expr.replace(",", "")) {
            if (isOp(c)) {
                if (!flush()) return null
                sign = if (c == '+') 1 else -1
            } else {
                num.append(c)
            }
        }
        if (!flush()) return null
        return try {
            total.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
        } catch (e: ArithmeticException) {
            null
        }
    }

    fun fromCents(cents: Long): String =
        BigDecimal.valueOf(cents, 2).stripTrailingZeros().toPlainString()
}
