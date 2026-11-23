package tw.dailyledger.domain

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.dailyledger.data.Loan
import tw.dailyledger.data.LoanEvent
import tw.dailyledger.data.StockTrade
import tw.dailyledger.data.TradeType
import java.time.LocalDate
import java.time.YearMonth

class FinanceTest {
    private val first = LocalDate.of(2026, 1, 17).toEpochDay()

    private fun loan(
        principal: Long = 100_000_000, rate: Double = 2.1, months: Int = 240,
        bonus: Long = 0, m1: Int = 0, m2: Int = 0,
    ) = Loan(
        bookId = 1, name = "房貸", principal = principal, annualRate = rate, months = months, firstDay = first,
        payAccountId = 1, loanAccountId = 2, bonusPrincipal = bonus, bonusMonth1 = m1, bonusMonth2 = m2,
    )

    @After
    fun reset() {
        Periods.startAdjust = 0
        Periods.yearStartMonth = 1
    }

    @Test
    fun equalPaymentMatchesKnownMonthly() {
        val rows = Amortization.loanSchedule(loan(), emptyList())
        assertEquals(240, rows.size)
        assertEquals(510_600L, rows.first().payment) // 每月 5,106 元
        assertEquals(0L, rows.last().balanceAfter)
        assertEquals(100_000_000L, rows.sumOf { it.principal })
    }

    @Test
    fun bonusRepaymentRepaysAllPrincipal() {
        val l = loan(bonus = 30_000_000, m1 = 6, m2 = 12)
        val rows = Amortization.loanSchedule(l, emptyList())
        assertEquals(100_000_000L, rows.sumOf { it.principal })
        assertEquals(0L, rows.last().balanceAfter)
        val bonusRows = rows.filter { it.bonus > 0 }
        assertEquals(40, bonusRows.size) // 20 年 × 2 次
        assertTrue(bonusRows.all { it.date.monthValue == 6 || it.date.monthValue == 12 })
        val normal = rows.first { it.bonus == 0L }.payment
        assertTrue("有獎金還款時平常月付應該變少", normal < 510_600L)
        // 一般獎金月（第二次起）≈ 30 萬以半年利率 1.05% 攤 40 次的年金
        val rt = 0.021 / 12 * 6
        val annuity = 30_000_000 * rt / (1 - Math.pow(1 + rt, -40.0))
        val typical = bonusRows[1].bonus.toDouble()
        assertTrue("一般獎金月金額 $typical 應接近 $annuity", kotlin.math.abs(typical - annuity) / annuity < 0.02)
    }

    @Test
    fun termChangeShortensSchedule() {
        val events = listOf(LoanEvent(loanId = 1, type = 2, epochDay = LocalDate.of(2027, 1, 1).toEpochDay(), periods = 60))
        val rows = Amortization.loanSchedule(loan(), events)
        assertEquals(12 + 60, rows.size)
        assertEquals(0L, rows.last().balanceAfter)
        assertEquals(100_000_000L, rows.sumOf { it.principal })
    }

    @Test
    fun costAndPnlAdjustments() {
        fun t(type: Int, shares: Double = 0.0, amount: Long = 0, day: Long = 1) =
            StockTrade(accountId = 1, market = "TW", symbol = "2330", name = "台積電", type = type, epochDay = day, shares = shares, amount = amount)
        val h = Stocks.holdings(
            listOf(
                t(TradeType.BUY, 1000.0, 100_000_000, 1),
                t(TradeType.COST_ADJ, amount = -2_000_000, day = 2),
                t(TradeType.PNL_ADJ, amount = 500_000, day = 3),
            ),
        ).single()
        assertEquals(98_000_000L, h.cost)
        assertEquals(500_000L, h.realized)
        assertEquals(1000.0, h.shares, 1e-9)
    }

    @Test
    fun monthStartAdjustsForWeekend() {
        // 25 號起算時，7/25 開始的那一期叫 8 月。2026/7/25 是週六：提前 → 7/24（五）；順延 → 7/27（一）
        Periods.startAdjust = 1
        assertEquals(LocalDate.of(2026, 7, 24), Periods.monthRange(YearMonth.of(2026, 8), 25).first)
        assertEquals(YearMonth.of(2026, 8), Periods.periodOf(LocalDate.of(2026, 7, 24), 25))
        Periods.startAdjust = 2
        assertEquals(LocalDate.of(2026, 7, 27), Periods.monthRange(YearMonth.of(2026, 8), 25).first)
        assertEquals(YearMonth.of(2026, 7), Periods.periodOf(LocalDate.of(2026, 7, 26), 25))
        Periods.startAdjust = 0
    }

    @Test
    fun periodNamedByMostDays() {
        Periods.startAdjust = 1
        // 25 號起算：11/17 落在 10/23（10/25 週日提前）～11/24，叫 11 月
        assertEquals(YearMonth.of(2026, 11), Periods.periodOf(LocalDate.of(2026, 11, 17), 25))
        assertEquals(LocalDate.of(2026, 10, 23) to LocalDate.of(2026, 11, 24), Periods.monthRange(YearMonth.of(2026, 11), 25))
        assertEquals("10/23 – 11/24", Periods.rangeLabel(YearMonth.of(2026, 11), 25))
        Periods.startAdjust = 0
        // 5 號起算：11/17 落在 11/5～12/4，也叫 11 月
        assertEquals(YearMonth.of(2026, 11), Periods.periodOf(LocalDate.of(2026, 11, 17), 5))
        assertEquals(LocalDate.of(2026, 11, 5) to LocalDate.of(2026, 12, 4), Periods.monthRange(YearMonth.of(2026, 11), 5))
        // 每天都剛好屬於一期，期與期之間不重疊也不漏
        for (sd in listOf(1, 5, 15, 16, 25, 28)) {
            var d = LocalDate.of(2026, 1, 1)
            while (d.year == 2026) {
                val (s, e) = Periods.monthRange(Periods.periodOf(d, sd), sd)
                assertTrue("$sd $d", !d.isBefore(s) && !d.isAfter(e))
                d = d.plusDays(1)
            }
        }
    }

    @Test
    fun fiscalYear() {
        Periods.yearStartMonth = 4
        assertEquals(2025, Periods.yearOf(LocalDate.of(2026, 3, 31)))
        assertEquals(2026, Periods.yearOf(LocalDate.of(2026, 4, 1)))
        assertEquals(LocalDate.of(2026, 4, 1) to LocalDate.of(2027, 3, 31), Periods.yearRange(2026))
    }
}
