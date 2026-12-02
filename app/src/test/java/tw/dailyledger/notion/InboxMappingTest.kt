package tw.dailyledger.notion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import tw.dailyledger.data.Account
import tw.dailyledger.data.AccountType
import tw.dailyledger.data.Category
import tw.dailyledger.data.EntryType
import tw.dailyledger.domain.LedgerMatcher
import java.time.LocalDate

/** 匯入和讀回修改共用的換算規則 */
class InboxMappingTest {
    private val food = Category(id = 1, name = "餐飲", emoji = "", color = 0, type = EntryType.EXPENSE)
    private val lunch = Category(id = 2, name = "午餐", emoji = "", color = 0, type = EntryType.EXPENSE, parentId = 1)
    private val other = Category(id = 3, name = "其他", emoji = "", color = 0, type = EntryType.EXPENSE)
    private val wallet = Account(id = 10, name = "錢包", type = AccountType.CASH, sortOrder = 0)
    private val card = Account(id = 11, name = "玉山卡", type = AccountType.CREDIT, sortOrder = 1)
    private val matcher = LedgerMatcher(listOf(food, lunch, other), listOf(wallet, card))
    private val created = LocalDate.of(2026, 11, 20)
    private val today = LocalDate.of(2026, 11, 23)

    private fun row(
        title: String,
        amount: Double? = null,
        account: String? = null,
        date: LocalDate? = null,
        note: String? = null,
        createdDate: LocalDate? = created,
    ) = InboxRow(
        pageId = "p", title = title, amount = amount, type = null, category = null,
        account = account, date = date, note = note, createdDate = createdDate,
    )

    private fun fields(r: InboxRow, defaultAccount: Long = wallet.id) =
        InboxMapping.of(r, matcher, defaultAccount, today) as InboxMapping.Fields

    @Test
    fun amountFromColumnOrTitleInCents() {
        assertEquals(12050L, fields(row("午餐", amount = 120.5)).amount)
        assertEquals(12000L, fields(row("午餐 120")).amount)
    }

    @Test
    fun quantityInTitleStaysInTheNote() {
        val f = fields(row("金針菇（2包）", amount = 30.0))
        assertEquals(3000L, f.amount)
        assertEquals("金針菇（2包）", f.note)
    }

    @Test
    fun structuredAmountPreservesTheTitleVerbatim() {
        val titles = listOf("50嵐", "7-11", "iPhone 16", "維他命 B12，2瓶", "買 100 元禮券")
        for (title in titles) {
            val f = fields(row(title, amount = 45.0))
            assertEquals(4500L, f.amount)
            assertEquals(title, f.note)
        }
    }

    @Test
    fun quantityInTitleIsNotUsedAsAnAmount() {
        val f = fields(row("咖啡 (12杯) 10"))
        assertEquals(1000L, f.amount)
        assertEquals("咖啡 (12杯)", f.note)
        assertSame(InboxMapping.NoAmount, InboxMapping.of(row("金針菇（2包）"), matcher, wallet.id, today))
        assertEquals(3000L, fields(row("金針菇（2包）（30元）")).amount)
    }

    @Test
    fun categoryFromTitle() {
        val f = fields(row("午餐 120"))
        assertEquals(EntryType.EXPENSE, f.type)
        assertEquals(lunch, f.category)
    }

    @Test
    fun accountFallsBackToTheGivenDefault() {
        // 匯入時傳上次用的帳戶、讀回修改時傳這筆原本的帳戶：這一列沒寫帳戶就用傳進來的那個
        assertEquals(card.id, fields(row("午餐", amount = 100.0), defaultAccount = card.id).account.id)
        assertEquals(wallet.id, fields(row("午餐", amount = 100.0), defaultAccount = wallet.id).account.id)
    }

    @Test
    fun explicitAccountAndNoteWin() {
        val f = fields(row("午餐", amount = 80.0, account = "玉山卡", note = "和同事"))
        assertEquals(card.id, f.account.id)
        assertEquals("和同事", f.note)
    }

    @Test
    fun dateFromColumnThenTitleThenCreatedThenToday() {
        assertEquals(LocalDate.of(2026, 11, 18), fields(row("昨天午餐 80", date = LocalDate.of(2026, 11, 18))).day)
        assertEquals(created.minusDays(1), fields(row("昨天午餐 80")).day)
        assertEquals(created, fields(row("午餐 80")).day)
        assertEquals(today, fields(row("午餐 80", createdDate = null)).day)
    }

    @Test
    fun noteIsCutTo100Characters() {
        assertEquals(InboxMapping.NOTE_MAX, fields(row("午餐", amount = 1.0, note = "字".repeat(150))).note.length)
    }

    @Test
    fun rejectsMissingOrUnreasonableAmounts() {
        assertSame(InboxMapping.NoAmount, InboxMapping.of(row("午餐"), matcher, wallet.id, today))
        assertSame(InboxMapping.NoAmount, InboxMapping.of(row("午餐", amount = 0.0), matcher, wallet.id, today))
        assertSame(InboxMapping.NoAmount, InboxMapping.of(row("午餐", amount = 2e10), matcher, wallet.id, today))
    }

    @Test
    fun noAccountWhenTheLedgerHasNone() {
        val noAccounts = LedgerMatcher(listOf(food, lunch), emptyList())
        assertSame(InboxMapping.NoAccount, InboxMapping.of(row("午餐", amount = 1.0), noAccounts, 0, today))
    }
}
