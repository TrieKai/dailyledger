package tw.dailyledger.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.dailyledger.data.Account
import tw.dailyledger.data.AccountType
import tw.dailyledger.data.Category
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import java.time.LocalDate

/** 報表的排行樹（「未分細項」）、單筆排行、點長條列出的紀錄、點圓餅圖選取 */
class ReportTreeAndRankingTest {
    private val food = Category(id = 1, name = "餐飲", emoji = "🍜", color = 0xFFF28B50, type = EntryType.EXPENSE)
    private val lunch = Category(id = 2, name = "午餐", emoji = "🍱", color = 0xFF4FB3BF, type = EntryType.EXPENSE, parentId = 1)
    private val dinner = Category(id = 3, name = "晚餐", emoji = "🍲", color = 0xFF6C9BD2, type = EntryType.EXPENSE, parentId = 1)
    private val lk = Lookup(
        categories = listOf(food, lunch, dinner).associateBy { it.id },
        accounts = mapOf(
            1L to Account(id = 1, name = "錢包", type = AccountType.CASH),
            2L to Account(id = 2, name = "美元", type = AccountType.BANK, currency = "USD"),
        ),
        rates = mapOf("TWD" to 1.0, "USD" to 31.0),
    )

    private fun e(id: Long, amount: Long, category: Long? = null, day: Long = 0, account: Long = 1) =
        Entry(id = id, bookId = 1, type = EntryType.EXPENSE, amount = amount, accountId = account, categoryId = category, epochDay = day)

    @Test
    fun parentsOwnEntriesBecomeAGroupInAmountOrder() {
        val list = listOf(e(1, 120, 2), e(2, 300, 1), e(3, 80, 3), e(4, 100, 2))
        val groups = categoryGroups(1, list, lk)
        assertEquals(listOf(1L, 2L, 3L), groups.map { it.id })
        // 直接記在「餐飲」的帳目：名稱是「未分細項」，圖示與顏色用餐飲自己的
        val own = groups[0]
        assertEquals(OWN_ENTRIES_LABEL, own.label)
        assertEquals(food.emoji, own.emoji)
        assertEquals(food.color, own.color)
        assertEquals(300L, own.cents)
        assertEquals(Slice(2, "午餐", lunch.emoji, lunch.color, 220, 2), groups[1])
        assertEquals(Slice(3, "晚餐", dinner.emoji, dinner.color, 80, 1), groups[2])
        assertTrue(hasSubcategories(groups, 1))
    }

    @Test
    fun onlyOwnEntriesAreListedDirectly() {
        val groups = categoryGroups(1, listOf(e(1, 120, 1), e(2, 300, 1)), lk)
        assertEquals(1, groups.size)
        assertFalse(hasSubcategories(groups, 1))
        // 依帳戶、成員、標籤分組時沒有群組
        assertFalse(hasSubcategories(emptyList(), 1))
        // 只有一個子類別、沒有直接記在大類別的帳目，也列成群組
        assertTrue(hasSubcategories(categoryGroups(1, listOf(e(1, 120, 2)), lk), 1))
    }

    @Test
    fun rankingIsLargestFirstInBaseCurrencyAndStable() {
        val list = listOf(
            e(1, 100),
            e(2, 50_000),
            e(3, 30_000),
            e(4, 50_000),
            e(5, 2_000, account = 2), // US$20 = NT$620
            e(6, -70_000), // 金額取絕對值
        )
        assertEquals(listOf(6L, 5L, 2L, 4L, 3L, 1L), rankByAmount(list, lk).map { it.id })
        assertEquals(emptyList<Entry>(), rankByAmount(emptyList(), lk))
    }

    @Test
    fun pickedDayListsThatDaysEntriesLargestFirst() {
        val start = LocalDate.of(2026, 11, 1)
        val d5 = start.plusDays(4).toEpochDay()
        val list = listOf(e(1, 100, day = d5), e(2, 900, day = d5 + 1), e(3, 500, day = d5), e(4, 300, day = d5))
        assertEquals(listOf(3L, 4L, 1L), barEntries(list, 4, start, yearMode = false, startDay = 1, lk = lk).map { it.id })
        assertEquals(emptyList<Entry>(), barEntries(list, 0, start, yearMode = false, startDay = 1, lk = lk))
    }

    @Test
    fun pickedMonthListsThatMonthsEntriesInYearMode() {
        val start = LocalDate.of(2026, 1, 1)
        val march = LocalDate.of(2026, 3, 10).toEpochDay()
        val list = listOf(
            e(1, 100, day = march),
            e(2, 900, day = LocalDate.of(2026, 4, 1).toEpochDay()),
            e(3, 500, day = LocalDate.of(2026, 3, 31).toEpochDay()),
        )
        assertEquals(listOf(3L, 1L), barEntries(list, 2, start, yearMode = true, startDay = 1, lk = lk).map { it.id })
    }

    @Test
    fun tappingTheDonutSelectsTheSliceUnderTheFinger() {
        // 邊長 200、圓環寬 32：圓環在半徑 68～100，點擊多算到 58.4～109.6
        val slices = listOf(
            Slice(10, "A", "", 0, 50, 1), // 12 點到 6 點
            Slice(20, "B", "", 0, 25, 1), // 6 點到 9 點
            Slice(30, "C", "", 0, 25, 1), // 9 點到 12 點
        )
        fun tap(x: Float, y: Float, selected: Long = NO_SLICE) = donutSelection(x, y, 200f, 32f, slices, selected)
        assertEquals(10L, tap(110f, 17f)) // 12 點鐘方向右邊一點
        assertEquals(10L, tap(184f, 100f)) // 3 點
        assertEquals(20L, tap(90f, 184f)) // 6 點左邊一點
        assertEquals(30L, tap(16f, 90f)) // 9 點上面一點
        assertEquals(30L, tap(40f, 40f)) // 10 點半
        assertEquals(10L, tap(174.25f, 174.25f)) // 圓環外緣再往外一點（右下角，距離圓心 105）也算
        // 再點同一塊、或點中間的洞：回到總額
        assertEquals(NO_SLICE, tap(110f, 17f, selected = 10))
        assertEquals(NO_SLICE, tap(100f, 100f, selected = 20))
        // 點在圓環外面：選取不變
        assertNull(tap(0f, 0f, selected = 20))
        assertNull(donutSelection(110f, 17f, 200f, 32f, emptyList(), NO_SLICE))
    }

    @Test
    fun otherSlicesDimToThirtyPercent() {
        assertEquals(0x4DF28B50L, dimmedArgb(0xFFF28B50))
        assertEquals(0x26123456L, dimmedArgb(0x80123456))
    }

    @Test
    fun donutCentreShowsTheSelectedSlice() {
        val s = Slice(1, "餐飲", "🍜", 0, 35_200, 3)
        assertEquals("11月支出", donutCenterLabel("11月支出", null, 100_000))
        assertEquals("餐飲 35.2%", donutCenterLabel("11月支出", s, 100_000))
        assertEquals("餐飲", donutCenterLabel("11月支出", s, 0))
    }
}
