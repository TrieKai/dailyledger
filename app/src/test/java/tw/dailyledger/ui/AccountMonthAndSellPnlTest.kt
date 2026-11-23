package tw.dailyledger.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import tw.dailyledger.data.StockTrade
import tw.dailyledger.data.TradeType
import tw.dailyledger.domain.Stocks
import tw.dailyledger.domain.realizedBySell

/** [R3D] 帳戶詳細的月份逐日餘額、持股詳細的每筆賣出損益 */
class AccountMonthAndSellPnlTest {
    private fun trade(id: Long, type: Int, day: Long, shares: Double, amount: Long) =
        StockTrade(id = id, accountId = 1, market = "TW", symbol = "2330", name = "台積電", type = type, epochDay = day, shares = shares, amount = amount)

    @Test
    fun sellPnlFollowsFifoAndAddsUpToRealized() {
        val trades = listOf(
            trade(1, TradeType.BUY, 1, 1000.0, 10_000_000),
            trade(2, TradeType.BUY, 2, 1000.0, 12_000_000),
            // 賣 1500 股：先進先出扣第一批 1000 股（10,000,000）＋第二批 500 股（6,000,000）
            trade(3, TradeType.SELL, 3, 1500.0, 18_000_000),
            // 再賣剩下的 500 股：成本 6,000,000
            trade(4, TradeType.SELL, 4, 500.0, 7_000_000),
        )
        val pnl = Stocks.realizedBySell(trades)
        assertEquals(2_000_000L, pnl[3])
        assertEquals(1_000_000L, pnl[4])
        assertEquals(2, pnl.size)
        val h = Stocks.holdings(trades).single()
        assertEquals(h.realized, pnl.values.sum())
        assertEquals(0.0, h.shares, 1e-9)
    }

    @Test
    fun monthDayEndBalancesWalkBackFromMonthEnd() {
        fun e(day: Long, type: Int, amount: Long, acc: Long = 1, to: Long? = null, toAmount: Long = 0) =
            Entry(bookId = 1, type = type, amount = amount, accountId = acc, toAccountId = to, toAmount = toAmount, epochDay = day)
        val entries = listOf(
            e(12, EntryType.EXPENSE, 300),
            e(12, EntryType.TRANSFER, 500, acc = 2, to = 1, toAmount = 500),
            e(10, EntryType.INCOME, 1000),
        )
        val bal = monthDayEndBalances(entries, accountId = 1, monthEndBalance = 5000)
        assertEquals(5000L, bal[12])
        // 12 號淨流量 = -300 + 500 = +200
        assertEquals(4800L, bal[10])
        // 月初餘額 = 月底餘額 − 這個月的淨流量
        assertEquals(3800L, 5000 - accountDayNet(entries, 1))
    }
}
