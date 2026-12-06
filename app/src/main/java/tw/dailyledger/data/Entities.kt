package tw.dailyledger.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object EntryType {
    const val EXPENSE = 0
    const val INCOME = 1
    const val TRANSFER = 2
    fun label(t: Int) = when (t) {
        INCOME -> "收入"
        TRANSFER -> "轉帳"
        else -> "支出"
    }
}

object AccountType {
    const val CASH = 0
    const val BANK = 1
    const val CREDIT = 2
    const val DEBIT = 3
    const val EMONEY = 4
    const val INVEST = 5
    const val LEND = 6
    const val BORROW = 7
    const val OTHER = 8
    val labels = listOf("現金", "銀行", "信用卡", "簽帳金融卡", "電子支付", "投資", "借出", "借入／貸款", "其他")
    val emojis = listOf("💵", "🏦", "💳", "🪪", "📲", "📈", "🤝", "🧾", "📦")
    fun isLiability(type: Int) = type == CREDIT || type == BORROW
}

object Freq {
    const val DAILY = 0
    const val WEEKDAY = 1
    const val WEEKLY = 2
    const val BIWEEKLY = 3
    const val MONTHLY = 4
    const val BIMONTHLY = 5
    const val QUARTERLY = 6
    const val FOUR_MONTHS = 7
    const val HALF_YEAR = 8
    const val YEARLY = 9
    val labels = listOf("每天", "工作日", "每週", "每兩週", "每月", "每兩個月", "每季", "每四個月", "每半年", "每年")
}

object TradeType {
    const val BUY = 0
    const val SELL = 1
    const val DIVIDEND = 2
    const val STOCK_DIVIDEND = 3
    const val SPLIT = 4
    /** 成本調整：只改變持股成本（amount 可正可負），不動現金 */
    const val COST_ADJ = 5
    /** 損益調整：只改變已實現損益（amount 可正可負），不動現金 */
    const val PNL_ADJ = 6
    val labels = listOf("買進", "賣出", "現金股利", "股票股利", "分割／合併", "成本調整", "損益調整")
}

data class Market(val code: String, val label: String, val currency: String)

val Markets = listOf(
    Market("TW", "台股", "TWD"),
    Market("US", "美股", "USD"),
    Market("JP", "日股", "JPY"),
    Market("HK", "港股", "HKD"),
    Market("CN", "陸股", "CNY"),
    Market("CA", "加股", "CAD"),
)

@Entity(tableName = "books")
data class Book(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val emoji: String = "📒",
    val sortOrder: Int = 0,
)

@Entity(tableName = "members")
data class Member(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sortOrder: Int = 0,
)

@Entity(tableName = "accounts")
data class Account(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: Int,
    val currency: String = "TWD",
    /** 初始餘額（分）；負債帳戶的欠款用負數 */
    val initialBalance: Long = 0,
    val emoji: String = "💵",
    val color: Long = 0xFF4FB3BF,
    /** 不計入資產 */
    val excludeFromTotal: Boolean = false,
    /** 停用（隱藏） */
    val archived: Boolean = false,
    val sortOrder: Int = 0,
    /** 信用卡：結帳日、繳款日（1~31，0 = 未設定） */
    val statementDay: Int = 0,
    val dueDay: Int = 0,
    /** 信用卡：自動繳款的扣款帳戶 */
    val autopayFromId: Long? = null,
    /** 已處理到哪一天的自動繳款（epochDay） */
    val autopayDoneUntil: Long = 0,
    /** 投資帳戶：交割銀行帳戶 */
    val settlementAccountId: Long? = null,
    val note: String = "",
)

@Entity(tableName = "categories", indices = [Index("parentId")])
data class Category(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val emoji: String,
    /** ARGB，例如 0xFFF28B50 */
    val color: Long,
    val type: Int,
    /** null = 大類別；否則為子類別 */
    val parentId: Long? = null,
    val sortOrder: Int = 0,
    val archived: Boolean = false,
)

@Entity(tableName = "tags")
data class Tag(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val color: Long,
    val sortOrder: Int = 0,
)

@Entity(
    tableName = "entries",
    indices = [
        Index("bookId", "epochDay"), Index("accountId"), Index("toAccountId"), Index("categoryId"),
        Index("installmentId"), Index("loanId"), Index(value = ["autoKey"], unique = true),
    ],
)
data class Entry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val type: Int,
    /** 金額（分），以 accountId 帳戶的幣別計 */
    val amount: Long,
    val accountId: Long,
    /** 轉帳的轉入帳戶與轉入金額（以轉入帳戶幣別計） */
    val toAccountId: Long? = null,
    val toAmount: Long = 0,
    val categoryId: Long? = null,
    val memberId: Long? = null,
    val note: String = "",
    val epochDay: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val starred: Boolean = false,
    /** 收據照片檔名，以 | 分隔，最多 3 張 */
    val photos: String = "",
    val templateId: Long? = null,
    val installmentId: Long? = null,
    val loanId: Long? = null,
    val period: Int = 0,
    val invoiceNo: String? = null,
    val stockTradeId: Long? = null,
    /** 自動產生的紀錄用來防止重複產生的唯一鍵 */
    val autoKey: String? = null,
) {
    val photoList: List<String> get() = if (photos.isBlank()) emptyList() else photos.split('|')
}

@Entity(tableName = "entry_tags", primaryKeys = ["entryId", "tagId"], indices = [Index("tagId")])
data class EntryTag(val entryId: Long, val tagId: Long)

/** 固定收支範本 */
@Entity(tableName = "templates")
data class Template(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val name: String,
    val type: Int,
    val amount: Long,
    val accountId: Long,
    val toAccountId: Long? = null,
    val toAmount: Long = 0,
    val categoryId: Long? = null,
    val memberId: Long? = null,
    val note: String = "",
    /** 標籤 id，以逗號分隔 */
    val tagIds: String = "",
    val freq: Int = Freq.MONTHLY,
    val startDay: Long,
    val endDay: Long? = null,
    /** 0 = 不限期數 */
    val maxCount: Int = 0,
    /** 0 不調整、1 遇假日提前、2 遇假日順延 */
    val holidayAdjust: Int = 0,
    val generatedCount: Int = 0,
    val lastDay: Long? = null,
    val active: Boolean = true,
)

/** 保留已處理的 Notion 頁面 ID，即使固定收支後來從 App 刪除。 */
@Entity(tableName = "notion_schedule_receipts")
data class NotionScheduleReceipt(@PrimaryKey val pageId: String, val result: String)

@Entity(tableName = "budgets")
data class Budget(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    /** 0 月預算、1 年預算 */
    val period: Int = 0,
    /** null = 總預算 */
    val categoryId: Long? = null,
    val amount: Long,
)

/** 信用卡分期 */
@Entity(tableName = "installments")
data class Installment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val name: String,
    val accountId: Long,
    val categoryId: Long? = null,
    val memberId: Long? = null,
    val total: Long,
    val periods: Int,
    /** 年利率（%） */
    val annualRate: Double = 0.0,
    val firstDay: Long,
    /** 無法整除的金額併入首期（否則併入末期） */
    val remainderFirst: Boolean = true,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "loans")
data class Loan(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val name: String,
    val principal: Long,
    /** 年利率（%） */
    val annualRate: Double,
    val months: Int,
    /** 第一期還款日 */
    val firstDay: Long,
    /** 0 本息平均攤還、1 本金平均攤還 */
    val method: Int = 0,
    /** 寬限期（月），期間只繳利息 */
    val graceMonths: Int = 0,
    val payAccountId: Long,
    val loanAccountId: Long,
    val interestCategoryId: Long? = null,
    val memberId: Long? = null,
    /** 0 四捨五入、1 捨去（取整數元） */
    val rounding: Int = 0,
    /** 獎金還款：用獎金攤還的本金（分），在獎金月份另外還款 */
    @ColumnInfo(defaultValue = "0") val bonusPrincipal: Long = 0,
    /** 獎金月份（1~12，0 = 無） */
    @ColumnInfo(defaultValue = "0") val bonusMonth1: Int = 0,
    @ColumnInfo(defaultValue = "0") val bonusMonth2: Int = 0,
    /** 簡易支出：每期整筆記成一筆支出，不另外建立貸款帳戶追蹤負債 */
    @ColumnInfo(defaultValue = "0") val simple: Boolean = false,
    val generatedPeriods: Int = 0,
    val active: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "loan_events", indices = [Index("loanId")])
data class LoanEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val loanId: Long,
    /** 0 利率調整、1 提前還款、2 期數調整 */
    val type: Int,
    val epochDay: Long,
    val rate: Double = 0.0,
    val amount: Long = 0,
    /** 提前還款：0 縮短期限、1 降低月付 */
    val mode: Int = 0,
    val done: Boolean = false,
    /** 期數調整：從生效日起剩下幾期 */
    @ColumnInfo(defaultValue = "0") val periods: Int = 0,
)

@Entity(tableName = "stock_trades", indices = [Index("accountId")])
data class StockTrade(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val market: String,
    val symbol: String,
    val name: String,
    val type: Int,
    val epochDay: Long,
    val shares: Double = 0.0,
    val price: Double = 0.0,
    val fee: Long = 0,
    val tax: Long = 0,
    /** 現金金額（分）：買進為總成本（含手續費）、賣出為淨收入、股利為入帳金額 */
    val amount: Long = 0,
    /** 分割比例：新股數 / 舊股數 */
    val ratio: Double = 1.0,
    /** 現金進出的帳戶（交割帳戶或投資帳戶本身） */
    val cashAccountId: Long? = null,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "stock_prices", primaryKeys = ["market", "symbol"])
data class StockPrice(
    val market: String,
    val symbol: String,
    val name: String,
    val price: Double,
    val updatedAt: Long,
)

/** 歷史月收盤價，用來算過去各月的持股市值 */
@Entity(tableName = "price_history", primaryKeys = ["market", "symbol", "month"])
data class PriceHistory(
    val market: String,
    val symbol: String,
    /** yyyyMM，例如 202610 */
    val month: Int,
    val close: Double,
    /** true = 官方月底收盤價；false = App 內記下的當月最新價（之後會被月底收盤價取代） */
    val exact: Boolean = false,
)

@Entity(tableName = "rates")
data class Rate(
    @PrimaryKey val code: String,
    /** 1 單位外幣 = 多少新台幣 */
    val twdPerUnit: Double,
    val manual: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "invoices")
data class Invoice(
    @PrimaryKey val number: String,
    val epochDay: Long,
    val sellerId: String = "",
    val sellerName: String = "",
    val total: Long,
    /** 品項，每行一項：名稱 x 數量 = 小計 */
    val items: String = "",
    val entryId: Long? = null,
    /** 0 掃描、1 匯入 */
    val source: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

data class IdSum(val id: Long, val total: Long)
