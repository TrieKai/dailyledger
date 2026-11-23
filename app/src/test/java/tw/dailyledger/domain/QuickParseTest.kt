package tw.dailyledger.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tw.dailyledger.data.Account
import tw.dailyledger.data.AccountType
import tw.dailyledger.data.Category
import tw.dailyledger.data.EntryType
import java.time.LocalDate

class QuickParseTest {
    private val today = LocalDate.of(2026, 11, 17)

    private var nextId = 1L
    private fun cat(name: String, type: Int = EntryType.EXPENSE, parent: Category? = null) =
        Category(id = nextId++, name = name, emoji = "", color = 0, type = type, parentId = parent?.id)

    private val food = cat("餐飲")
    private val transport = cat("交通")
    private val cats = listOf(
        food, cat("早餐", parent = food), cat("午餐", parent = food), cat("晚餐", parent = food), cat("飲料", parent = food), cat("聚餐", parent = food),
        transport, cat("加油", parent = transport), cat("計程車", parent = transport),
        cat("其他"),
        cat("薪資", EntryType.INCOME), cat("獎金", EntryType.INCOME), cat("其他", EntryType.INCOME),
    )
    private val accounts = listOf(
        Account(id = 1, name = "現金", type = AccountType.CASH, sortOrder = 0),
        Account(id = 2, name = "銀行帳戶", type = AccountType.BANK, sortOrder = 1),
        Account(id = 3, name = "信用卡", type = AccountType.CREDIT, sortOrder = 2),
    )
    private val m = LedgerMatcher(cats, accounts)

    private data class Out(val type: Int, val amount: Double?, val date: LocalDate?, val category: String?, val account: String?, val note: String)

    private fun run(text: String, explicitCategory: String? = null, day: LocalDate = today): Out {
        val p = QuickParse.parse(text, day)
        val type = m.type(null, p.income, text)
        val c = m.category(type, explicitCategory, text)
        val a = m.account(null, text, defaultId = 2)
        return Out(type, p.amount, p.date, c?.name, a?.name, m.note(p.rest, c, a))
    }

    @Test
    fun lunchWithCash() {
        val o = run("今天午餐 120 現金")
        assertEquals(EntryType.EXPENSE, o.type)
        assertEquals(120.0, o.amount)
        assertEquals(today, o.date)
        assertEquals("午餐", o.category)
        assertEquals("現金", o.account)
        assertEquals("", o.note)
    }

    @Test
    fun yesterdayFuelByCard() {
        val o = run("昨天加油1500刷卡")
        assertEquals(1500.0, o.amount)
        assertEquals(today.minusDays(1), o.date)
        assertEquals("加油", o.category)
        assertEquals("信用卡", o.account)
    }

    @Test
    fun salaryWithDateAndCommas() {
        val o = run("11/15 薪水 52,000")
        assertEquals(EntryType.INCOME, o.type)
        assertEquals(52000.0, o.amount)
        assertEquals(LocalDate.of(2026, 11, 15), o.date)
        assertEquals("薪資", o.category)
        assertEquals("銀行帳戶", o.account) // 沒講帳戶 → 預設帳戶
    }

    @Test
    fun picksTheLargerNumberAndAlias() {
        val o = run("2杯咖啡 240")
        assertEquals(240.0, o.amount)
        assertEquals("飲料", o.category)
        assertEquals("2杯咖啡", o.note)
    }

    @Test
    fun storeNameWithDigitsStaysInNote() {
        val o = run("7-11 85")
        assertEquals(85.0, o.amount)
        assertEquals("其他", o.category)
        assertEquals("7-11", o.note)
    }

    @Test
    fun lastYearDateAndYuanMarker() {
        val o = run("12/30 聚餐 1,280元", day = LocalDate.of(2027, 1, 5))
        assertEquals(1280.0, o.amount)
        assertEquals(LocalDate.of(2026, 12, 30), o.date)
        assertEquals("聚餐", o.category)
    }

    @Test
    fun explicitCategoryPath() {
        assertEquals("午餐", run("便利商店 65", explicitCategory = "餐飲/午餐").category)
        assertEquals("計程車", run("回家 300", explicitCategory = "Uber").category)
    }

    @Test
    fun noAmount() {
        assertNull(QuickParse.parse("午餐", today).amount)
    }
}
