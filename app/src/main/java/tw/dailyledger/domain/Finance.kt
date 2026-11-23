package tw.dailyledger.domain

import tw.dailyledger.data.Freq
import tw.dailyledger.data.Installment
import tw.dailyledger.data.Loan
import tw.dailyledger.data.LoanEvent
import tw.dailyledger.data.StockTrade
import tw.dailyledger.data.TradeType
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/** 自訂「每月起始日」「年度起始月」後的期間 */
object Periods {
    /** 每月起始日遇假日：0 不調整、1 提前、2 順延（由設定同步） */
    @Volatile
    var startAdjust = 0

    /** 年度從幾月開始（由設定同步） */
    @Volatile
    var yearStartMonth = 1

    private fun startOf(ym: YearMonth, startDay: Int): LocalDate =
        Recurrence.adjust(ym.atDay(min(startDay, ym.lengthOfMonth())), startAdjust)

    /**
     * 每一期用「大部分天數落在的月份」命名：
     * 起始日 2～15 號，從當月起算（5 號起算 → 11/5～12/4 是 11 月）；
     * 起始日 16 號以後，算到當月為止（25 號起算 → 10/25～11/24 是 11 月）。
     */
    private fun startMonth(ym: YearMonth, startDay: Int): YearMonth = if (startDay >= 16) ym.minusMonths(1) else ym

    fun monthRange(ym: YearMonth, startDay: Int): Pair<LocalDate, LocalDate> {
        if (startDay <= 1) return ym.atDay(1) to ym.atEndOfMonth()
        val s = startMonth(ym, startDay)
        return startOf(s, startDay) to startOf(s.plusMonths(1), startDay).minusDays(1)
    }

    /** 期間的日期範圍文字，例如「10/23 – 11/24」 */
    fun rangeLabel(ym: YearMonth, startDay: Int): String {
        val (s, e) = monthRange(ym, startDay)
        return "${s.monthValue}/${s.dayOfMonth} – ${e.monthValue}/${e.dayOfMonth}"
    }

    fun periodOf(day: LocalDate, startDay: Int): YearMonth {
        val ym = YearMonth.from(day)
        if (startDay <= 1) return ym
        for (c in listOf(ym, ym.minusMonths(1), ym.plusMonths(1))) {
            val (s, e) = monthRange(c, startDay)
            if (!day.isBefore(s) && !day.isAfter(e)) return c
        }
        return ym
    }

    /** 這天屬於哪個年度（以年度開始那年命名） */
    fun yearOf(day: LocalDate): Int = if (day.monthValue >= yearStartMonth) day.year else day.year - 1

    fun yearRange(year: Int): Pair<LocalDate, LocalDate> {
        val start = LocalDate.of(year, yearStartMonth.coerceIn(1, 12), 1)
        return start to start.plusYears(1).minusDays(1)
    }

    fun yearLabel(year: Int): String = if (yearStartMonth <= 1) "${year}年" else "${year}年度（${yearStartMonth}月起）"

    /**
     * [G1] 考慮每月起始日的年度範圍：年度 = 從「年度起始月」那一期起連續 12 期，
     * 所以 12 期月報加起來會等於年報。startDay ≤ 1 時和 yearRange(year) 完全相同。
     */
    fun yearRange(year: Int, startDay: Int): Pair<LocalDate, LocalDate> {
        if (startDay <= 1) return yearRange(year)
        val first = YearMonth.of(year, yearStartMonth.coerceIn(1, 12))
        return monthRange(first, startDay).first to monthRange(first.plusMonths(11), startDay).second
    }
}

/** 固定收支的日期計算 */
object Recurrence {
    fun occurrence(start: LocalDate, freq: Int, n: Int): LocalDate = when (freq) {
        Freq.DAILY -> start.plusDays(n.toLong())
        Freq.WEEKDAY -> {
            var d = start
            while (isWeekend(d)) d = d.plusDays(1)
            var left = n
            while (left > 0) {
                d = d.plusDays(1)
                if (!isWeekend(d)) left--
            }
            d
        }
        Freq.WEEKLY -> start.plusWeeks(n.toLong())
        Freq.BIWEEKLY -> start.plusWeeks(2L * n)
        Freq.MONTHLY -> start.plusMonths(n.toLong())
        Freq.BIMONTHLY -> start.plusMonths(2L * n)
        Freq.QUARTERLY -> start.plusMonths(3L * n)
        Freq.FOUR_MONTHS -> start.plusMonths(4L * n)
        Freq.HALF_YEAR -> start.plusMonths(6L * n)
        else -> start.plusYears(n.toLong())
    }

    /** 不用上班的日子（週末＋國定假日，補班日算上班） */
    fun isWeekend(d: LocalDate) = Holidays.isOff(d)

    /** 0 不調整、1 遇假日提前到前一個上班日、2 遇假日順延到下一個上班日 */
    fun adjust(d: LocalDate, mode: Int): LocalDate {
        if (mode == 0 || !isWeekend(d)) return d
        var x = d
        var guard = 0
        while (isWeekend(x) && guard++ < 30) x = if (mode == 1) x.minusDays(1) else x.plusDays(1)
        return x
    }

    fun horizon(today: LocalDate, mode: Int): LocalDate = when (mode) {
        1 -> YearMonth.from(today).atEndOfMonth()
        2 -> YearMonth.from(today).plusMonths(1).atEndOfMonth()
        3 -> LocalDate.of(today.year, 12, 31)
        4 -> LocalDate.of(today.year + 1, 12, 31)
        else -> today
    }

    val horizonLabels = listOf("不提前（到今天）", "到月底", "到下月底", "到年底", "到明年底")
}

data class ScheduleRow(
    val period: Int,
    val date: LocalDate,
    val principal: Long,
    val interest: Long,
    val balanceAfter: Long,
    val rate: Double,
    /** 其中獎金還款的金額（本金＋利息） */
    val bonus: Long = 0,
) {
    val payment: Long get() = principal + interest
}

/** 貸款與分期的攤還計算（金額單位：分，計算結果取整數元） */
object Amortization {
    private fun toUnit(cents: Double, rounding: Int): Long {
        val units = cents / 100.0
        val r = if (rounding == 1) floor(units) else Math.round(units).toDouble()
        return (r * 100).toLong()
    }

    fun loanSchedule(loan: Loan, events: List<LoanEvent>): List<ScheduleRow> {
        val rows = mutableListOf<ScheduleRow>()
        val bonusMonths = setOf(loan.bonusMonth1, loan.bonusMonth2).filter { it in 1..12 }.toSet()
        val bonusOn = loan.bonusPrincipal in 1 until loan.principal && bonusMonths.isNotEmpty()
        var balance = (loan.principal - if (bonusOn) loan.bonusPrincipal else 0L).toDouble()
        var bonusBal = if (bonusOn) loan.bonusPrincipal.toDouble() else 0.0
        var totalPeriods = max(loan.months, 1)
        var lastPayment = 0.0
        var lastPrincipal = 0.0
        var lastBonus = 0
        val rateEvents = events.filter { it.type == 0 }.sortedBy { it.epochDay }
        val prepays = events.filter { it.type == 1 }.sortedBy { it.epochDay }
        val terms = events.filter { it.type == 2 && it.periods > 0 }.sortedBy { it.epochDay }
        val first = LocalDate.ofEpochDay(loan.firstDay)
        fun dateOf(i: Int) = first.plusMonths((i - 1).toLong())
        var prevDate = first.minusMonths(1)
        var i = 1
        while ((balance > 0.5 || bonusBal > 0.5) && i <= totalPeriods && i <= 1200) {
            val date = dateOf(i)
            fun inThisPeriod(day: Long) = LocalDate.ofEpochDay(day).let { it.isAfter(prevDate) && !it.isAfter(date) }
            for (t in terms) if (inThisPeriod(t.epochDay)) totalPeriods = i - 1 + t.periods
            for (p in prepays) {
                if (!inThisPeriod(p.epochDay)) continue
                balance = max(0.0, balance - p.amount)
                if (p.mode == 0 && balance > 0.5) {
                    // 縮短期限：維持原本月付
                    val r0 = rateAt(loan, rateEvents, date) / 100 / 12
                    val n = when {
                        loan.method == 0 && r0 > 0 && lastPayment > balance * r0 ->
                            ceil(-ln(1 - balance * r0 / lastPayment) / ln(1 + r0)).toInt()
                        loan.method == 0 && r0 == 0.0 && lastPayment > 0 -> ceil(balance / lastPayment).toInt()
                        loan.method == 1 && lastPrincipal > 0 -> ceil(balance / lastPrincipal).toInt()
                        else -> totalPeriods - i + 1
                    }
                    totalPeriods = i - 1 + max(n, 1)
                }
            }
            if (balance <= 0.5 && bonusBal <= 0.5) break
            val annual = rateAt(loan, rateEvents, date)
            val r = annual / 100 / 12
            val remaining = totalPeriods - i + 1
            var interest = 0.0
            var principal = 0.0
            if (balance > 0.5) {
                interest = toUnit(balance * r, loan.rounding).toDouble()
                principal = when {
                    i <= loan.graceMonths -> 0.0
                    remaining <= 1 -> balance
                    loan.method == 1 -> toUnit(balance / remaining, loan.rounding).toDouble()
                    r == 0.0 -> toUnit(balance / remaining, loan.rounding).toDouble()
                    else -> {
                        val pay = balance * r / (1 - (1 + r).pow(-remaining))
                        lastPayment = pay
                        toUnit(pay, loan.rounding) - interest
                    }
                }.coerceIn(0.0, balance)
                if (loan.method == 1 || r == 0.0) {
                    lastPrincipal = principal
                    lastPayment = principal + interest
                }
            }
            // 獎金還款：在獎金月份（或最後一期）另外攤還
            var bP = 0.0
            var bI = 0.0
            val isBonusMonth = date.monthValue in bonusMonths && i > loan.graceMonths
            if (bonusBal > 0.5 && (isBonusMonth || remaining <= 1)) {
                val gap = i - lastBonus
                bI = toUnit(bonusBal * r * gap, loan.rounding).toDouble()
                val left = (i..totalPeriods).count { dateOf(it).monthValue in bonusMonths }
                val typicalGap = if (bonusMonths.size >= 2) 6 else 12
                val rt = r * typicalGap
                bP = when {
                    remaining <= 1 || left <= 1 -> bonusBal
                    rt == 0.0 -> toUnit(bonusBal / left, loan.rounding).toDouble()
                    else -> toUnit(bonusBal * rt / (1 - (1 + rt).pow(-left)), loan.rounding) - toUnit(bonusBal * rt, loan.rounding).toDouble()
                }.coerceIn(0.0, bonusBal)
                bonusBal -= bP
                lastBonus = i
            }
            balance -= principal
            if (principal + interest + bP + bI > 0.5 || balance > 0.5) {
                rows += ScheduleRow(
                    i, date, (principal + bP).toLong(), (interest + bI).toLong(),
                    (balance + bonusBal).roundToLong(), annual, (bP + bI).toLong(),
                )
            }
            prevDate = date
            i++
        }
        return rows
    }

    private fun rateAt(loan: Loan, rateEvents: List<LoanEvent>, date: LocalDate): Double {
        var rate = loan.annualRate
        for (e in rateEvents) if (!LocalDate.ofEpochDay(e.epochDay).isAfter(date)) rate = e.rate
        return rate
    }

    /** 分期每期金額 */
    fun installmentAmounts(inst: Installment): List<Long> {
        val n = max(inst.periods, 1)
        val r = inst.annualRate / 100 / 12
        if (r == 0.0) {
            val base = (inst.total / 100 / n) * 100
            val remainder = inst.total - base * n
            return List(n) { i ->
                when {
                    inst.remainderFirst && i == 0 -> base + remainder
                    !inst.remainderFirst && i == n - 1 -> base + remainder
                    else -> base
                }
            }
        }
        val pay = toUnit(inst.total * r / (1 - (1 + r).pow(-n)), 0)
        return List(n) { pay }
    }
}

data class Holding(
    val accountId: Long,
    val market: String,
    val symbol: String,
    val name: String,
    val shares: Double,
    /** 剩餘持股的成本（分） */
    val cost: Long,
    val realized: Long,
    val dividends: Long,
) {
    val avgCost: Double get() = if (shares > 1e-9) cost / 100.0 / shares else 0.0
}

/** 股票持股：先進先出（FIFO）計算成本與已實現損益 */
object Stocks {
    private class Lot(var shares: Double, var cost: Double)

    /** [R3D] sellPnl 有給時，順便記下每筆賣出的已實現損益（交易 id → 分，市場幣別），跟 realized 用同一套先進先出 */
    fun holdings(trades: List<StockTrade>, sellPnl: MutableMap<Long, Long>? = null): List<Holding> {
        return trades.groupBy { Triple(it.accountId, it.market, it.symbol) }.map { (key, list) ->
            val lots = ArrayDeque<Lot>()
            var realized = 0.0
            var dividends = 0L
            var name = ""
            for (t in list.sortedWith(compareBy({ it.epochDay }, { it.createdAt }))) {
                if (t.name.isNotBlank()) name = t.name
                when (t.type) {
                    TradeType.BUY -> lots.addLast(Lot(t.shares, t.amount.toDouble()))
                    TradeType.SELL -> {
                        var left = t.shares
                        var consumed = 0.0
                        while (left > 1e-9 && lots.isNotEmpty()) {
                            val lot = lots.first()
                            val take = min(lot.shares, left)
                            val part = if (lot.shares > 0) lot.cost * take / lot.shares else 0.0
                            lot.shares -= take
                            lot.cost -= part
                            consumed += part
                            left -= take
                            if (lot.shares <= 1e-9) lots.removeFirst()
                        }
                        realized += t.amount - consumed
                        sellPnl?.put(t.id, (t.amount - consumed).roundToLong()) // [R3D]
                    }
                    TradeType.DIVIDEND -> dividends += t.amount
                    TradeType.STOCK_DIVIDEND -> lots.addLast(Lot(t.shares, 0.0))
                    TradeType.SPLIT -> if (t.ratio > 0) lots.forEach { it.shares *= t.ratio }
                    TradeType.COST_ADJ -> {
                        val total = lots.sumOf { it.shares }
                        if (total > 1e-9) lots.forEach { it.cost += t.amount * it.shares / total }
                    }
                    TradeType.PNL_ADJ -> realized += t.amount
                }
            }
            Holding(
                accountId = key.first,
                market = key.second,
                symbol = key.third,
                name = name,
                shares = lots.sumOf { it.shares },
                cost = lots.sumOf { it.cost }.roundToLong(),
                realized = realized.roundToLong(),
                dividends = dividends,
            )
        }
    }

    /**
     * [G6] 投資帳戶的現金調整（帳戶幣別）：買進扣款、賣出入帳。
     * 交易金額（amount、fee、tax）一律以「市場幣別」記；市場幣別跟帳戶幣別不同時要換算。
     * legs：有交割帳戶的交易，存檔時已寫一筆轉帳把錢轉進／轉出投資帳戶（交易 id → 投資帳戶這一側的金額）；
     * 這裡直接用那筆金額抵銷，投資帳戶的現金才會剛好歸零，不會因為之後匯率變動而漂移。
     * 沒有轉帳（現金留在投資帳戶本身）時，才用目前匯率換算。
     */
    fun cashAdjust(
        trades: List<StockTrade>,
        accountId: Long,
        today: Long,
        accountCurrency: String,
        rates: Map<String, Double>,
        legs: Map<Long, Long> = emptyMap(),
    ): Long =
        trades.filter { it.accountId == accountId && it.epochDay <= today }.sumOf { t ->
            val v: Long = when (t.type) {
                // [FINAL] 沒換匯的舊交割轉帳（stockLegNotConverted）不拿來抵銷，改用匯率換算，淨資產才不會灌水
                TradeType.BUY, TradeType.SELL -> legs[t.id]?.takeIf { !stockLegNotConverted(t, accountCurrency, it) }
                    ?: Fx.convert(t.amount, marketCurrency(t.market, accountCurrency), accountCurrency, rates)
                else -> 0L
            }
            if (t.type == TradeType.BUY) -v else v
        }

    /** [G6] 市場的交易幣別（例如美股 USD）；找不到市場時用 fallback */
    fun marketCurrency(market: String, fallback: String): String =
        tw.dailyledger.data.Markets.firstOrNull { it.code == market }?.currency ?: fallback
}

/** 匯率換算：rates 為「1 單位外幣 = 多少新台幣」 */
object Fx {
    fun convert(cents: Long, from: String, to: String, rates: Map<String, Double>): Long {
        if (from == to || cents == 0L) return cents
        val f = if (from == "TWD") 1.0 else rates[from] ?: return cents
        val t = if (to == "TWD") 1.0 else rates[to] ?: return cents
        return (cents * f / t).roundToLong()
    }
}

data class CurrencyInfo(val code: String, val name: String, val symbol: String)

val Currencies = listOf(
    CurrencyInfo("TWD", "新台幣", "NT$"),
    CurrencyInfo("USD", "美元", "US$"),
    CurrencyInfo("JPY", "日圓", "¥"),
    CurrencyInfo("EUR", "歐元", "€"),
    CurrencyInfo("CNY", "人民幣", "CN¥"),
    CurrencyInfo("HKD", "港幣", "HK$"),
    CurrencyInfo("KRW", "韓元", "₩"),
    CurrencyInfo("GBP", "英鎊", "£"),
    CurrencyInfo("AUD", "澳幣", "A$"),
    CurrencyInfo("CAD", "加幣", "C$"),
    CurrencyInfo("SGD", "新加坡幣", "S$"),
    CurrencyInfo("CHF", "瑞士法郎", "CHF"),
    CurrencyInfo("NZD", "紐西蘭幣", "NZ$"),
    CurrencyInfo("THB", "泰銖", "฿"),
    CurrencyInfo("VND", "越南盾", "₫"),
    CurrencyInfo("MYR", "馬來幣", "RM"),
    CurrencyInfo("PHP", "菲律賓披索", "₱"),
    CurrencyInfo("IDR", "印尼盾", "Rp"),
    CurrencyInfo("SEK", "瑞典克朗", "kr"),
    CurrencyInfo("ZAR", "南非幣", "R"),
)

fun currencyInfo(code: String) = Currencies.firstOrNull { it.code == code } ?: CurrencyInfo(code, code, code)

// [FINAL] ---------- 跨幣別股票交易：入帳金額沒有換匯的舊紀錄 ----------

/**
 * [FINAL] 交割轉帳在投資帳戶那一側的金額 leg 有沒有換匯：市場幣別跟投資帳戶幣別不同，金額卻剛好等於交易金額，就是沒換。
 * 舊版 App 把交易金額直接當帳戶幣別寫進轉帳（存檔當下缺匯率時也會這樣）。
 */
fun stockLegNotConverted(t: StockTrade, investCurrency: String, leg: Long): Boolean =
    t.amount != 0L && leg == t.amount && Stocks.marketCurrency(t.market, investCurrency) != investCurrency

/**
 * [FINAL] 入帳金額沒有換匯的跨幣別交易：買進／賣出的交割轉帳（投資帳戶那一側），以及股利（入帳帳戶幣別跟市場不同，金額卻等於交易金額）。
 * currencyOf：帳戶 id → 幣別；legs：交易 id → 投資帳戶那一側的轉帳金額；incomes：交易 id → 股利入帳金額。
 * 沒有交割帳戶的買進／賣出不用處理：Stocks.cashAdjust 每次都用匯率換算。
 */
fun unconvertedStockTrades(
    trades: List<StockTrade>,
    currencyOf: Map<Long, String>,
    legs: Map<Long, Long>,
    incomes: Map<Long, Long>,
): List<StockTrade> = trades.filter { t ->
    val investCur = currencyOf[t.accountId] ?: return@filter false
    when (t.type) {
        TradeType.BUY, TradeType.SELL -> legs[t.id]?.let { stockLegNotConverted(t, investCur, it) } ?: false
        TradeType.DIVIDEND -> {
            val targetCur = t.cashAccountId?.let { currencyOf[it] } ?: investCur
            t.amount != 0L && incomes[t.id] == t.amount && Stocks.marketCurrency(t.market, investCur) != targetCur
        }
        else -> false
    }
}

// [R3D] ---------- 每筆賣出的已實現損益 ----------

/**
 * [R3D] 每筆賣出的已實現損益（交易 id → 分，市場幣別）＝ 賣出淨收入 − 先進先出扣掉的成本。
 * 跟 Stocks.holdings 的 realized 是同一套計算，持股詳細的交易紀錄逐筆顯示，方便對券商對帳單。
 * 先進先出依日期走，後面的交易不影響前面那筆賣出的損益，所以日期在今天以後的賣出也一起算。
 */
fun Stocks.realizedBySell(trades: List<StockTrade>): Map<Long, Long> =
    HashMap<Long, Long>().also { holdings(trades, it) }
