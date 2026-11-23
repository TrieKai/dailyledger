package tw.dailyledger.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.dailyledger.data.StockTrade
import tw.dailyledger.data.TradeType

/** [FINAL] 舊版存的跨幣別股票交易：交割轉帳／股利沒有換匯 */
class StockFxLegacyTest {
    private val rates = mapOf("TWD" to 1.0, "USD" to 32.0)
    private val currencyOf = mapOf(1L to "TWD", 2L to "TWD", 3L to "USD")

    private fun trade(id: Long, type: Int, market: String = "US", amount: Long = 200_000, account: Long = 1, cash: Long? = 2) =
        StockTrade(id = id, accountId = account, market = market, symbol = "AAPL", name = "", type = type, epochDay = 1, shares = 10.0, price = 200.0, amount = amount, cashAccountId = cash)

    @Test
    fun legacyBuyLegIsIgnoredSoNetWorthIsNotInflated() {
        val buy = trade(1, TradeType.BUY)
        // 舊版：轉進台幣投資帳戶的金額直接等於美元金額（200000 分）
        val legacy = mapOf(1L to 200_000L)
        assertTrue(stockLegNotConverted(buy, "TWD", 200_000))
        // 不拿舊轉帳抵銷，改用匯率換算：US$2,000 = NT$64,000
        assertEquals(-6_400_000L, Stocks.cashAdjust(listOf(buy), 1, 10, "TWD", rates, legacy))
        // 新版的轉帳（已換匯）照常抵銷
        val converted = mapOf(1L to 6_350_000L)
        assertFalse(stockLegNotConverted(buy, "TWD", 6_350_000))
        assertEquals(-6_350_000L, Stocks.cashAdjust(listOf(buy), 1, 10, "TWD", rates, converted))
    }

    @Test
    fun sameCurrencyTradesAreNeverFlagged() {
        val tw = trade(1, TradeType.BUY, market = "TW")
        assertFalse(stockLegNotConverted(tw, "TWD", 200_000))
        // 美元帳戶買美股：轉帳金額等於交易金額是對的
        val us = trade(2, TradeType.BUY, account = 3)
        assertFalse(stockLegNotConverted(us, "USD", 200_000))
        assertEquals(-200_000L, Stocks.cashAdjust(listOf(us), 3, 10, "USD", rates, mapOf(2L to 200_000L)))
    }

    @Test
    fun findsUnconvertedSettlementsAndDividends() {
        val trades = listOf(
            trade(1, TradeType.BUY), // 舊版：沒換匯
            trade(2, TradeType.SELL), // 新版：已換匯
            trade(3, TradeType.BUY, cash = null), // 沒有交割帳戶：cashAdjust 會換算，不用處理
            trade(4, TradeType.DIVIDEND, amount = 5_000), // 舊版股利：直接記成台幣 50 元
            trade(5, TradeType.DIVIDEND, amount = 5_000, cash = 3), // 股利入美元帳戶：金額相同是對的
            trade(6, TradeType.BUY, market = "TW"), // 同幣別
        )
        val legs = mapOf(1L to 200_000L, 2L to 6_400_000L, 6L to 200_000L)
        val incomes = mapOf(4L to 5_000L, 5L to 5_000L)
        assertEquals(listOf(1L, 4L), unconvertedStockTrades(trades, currencyOf, legs, incomes).map { it.id })
    }
}
