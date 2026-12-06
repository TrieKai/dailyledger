package tw.dailyledger.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        Book::class, Member::class, Account::class, Category::class, Tag::class, Entry::class, EntryTag::class,
        Template::class, Budget::class, Installment::class, Loan::class, LoanEvent::class,
        StockTrade::class, StockPrice::class, Rate::class, Invoice::class, PriceHistory::class,
        NotionScheduleReceipt::class,
    ],
    version = 4,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 2, to = 3)],
)
abstract class LedgerDatabase : RoomDatabase() {
    abstract fun dao(): LedgerDao

    companion object {
        const val NAME = "ledger.db"

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `notion_schedule_receipts` (" +
                        "`pageId` TEXT NOT NULL PRIMARY KEY, `result` TEXT NOT NULL)",
                )
            }
        }

        fun build(context: Context): LedgerDatabase =
            Room.databaseBuilder(context.applicationContext, LedgerDatabase::class.java, NAME)
                // v1 只有測試資料（已確認為空），直接重建；之後的版本要寫 Migration
                .addMigrations(MIGRATION_3_4)
                .fallbackToDestructiveMigrationFrom(1)
                .build()
    }
}

/** 第一次啟動時建立預設帳本、帳戶、分類 */
object Seed {
    private val palette = listOf(
        0xFFF28B50, 0xFF4FB3BF, 0xFFE57399, 0xFF5B8DEF, 0xFFF2B33D,
        0xFF7CB65A, 0xFF9C7BD8, 0xFF3FA796, 0xFFEB6A5B, 0xFF6C9BD2,
    )

    private data class Node(val name: String, val emoji: String, val children: List<Pair<String, String>> = emptyList())

    private val expense = listOf(
        Node("餐飲", "🍜", listOf("早餐" to "🥪", "午餐" to "🍱", "晚餐" to "🍲", "飲料" to "🧋", "零食" to "🍪", "聚餐" to "🍻")),
        Node("交通", "🚌", listOf("大眾運輸" to "🚇", "計程車" to "🚕", "加油" to "⛽", "停車" to "🅿️", "高鐵火車" to "🚄")),
        Node("購物", "🛍️", listOf("日用品" to "🧻", "服飾" to "👕", "3C" to "📱", "家電" to "🔌")),
        Node("居家", "🏠", listOf("房租" to "🔑", "水電瓦斯" to "💡", "電信網路" to "📶", "管理費" to "🏢")),
        Node("娛樂", "🎬", listOf("電影" to "🎞️", "遊戲" to "🎮", "運動" to "⚽", "訂閱服務" to "📺")),
        Node("醫療保健", "💊", listOf("看診" to "🩺", "藥品" to "💊", "保健食品" to "🥗")),
        Node("學習", "📚", listOf("書籍" to "📖", "課程" to "🎓")),
        Node("美容美髮", "💇"),
        Node("旅遊", "✈️"),
        Node("人情", "🎁", listOf("紅包" to "🧧", "禮物" to "🎁")),
        Node("寵物", "🐾"),
        Node("保險", "🛡️"),
        Node("汽機車", "🛵", listOf("保養" to "🔧", "稅費" to "🧾")),
        Node("貸款利息", "🏦"),
        Node("其他", "🧾"),
    )

    private val income = listOf(
        Node("薪資", "💼"),
        Node("獎金", "🧧"),
        Node("投資收益", "📈", listOf("股利" to "💹", "利息" to "🏦")),
        Node("兼職", "💪"),
        Node("禮金", "🎁"),
        Node("退款", "↩️"),
        Node("其他", "💰"),
    )

    suspend fun run(dao: LedgerDao): Long {
        val bookId = dao.insertBook(Book(name = "我的帳本", emoji = "📒"))
        dao.insertMember(Member(name = "我"))
        dao.insertAccount(Account(name = "現金", type = AccountType.CASH, emoji = "💵", color = 0xFF7CB65A, sortOrder = 0))
        dao.insertAccount(Account(name = "銀行帳戶", type = AccountType.BANK, emoji = "🏦", color = 0xFF5B8DEF, sortOrder = 1))
        dao.insertAccount(Account(name = "信用卡", type = AccountType.CREDIT, emoji = "💳", color = 0xFFEB6A5B, sortOrder = 2))
        insertTree(dao, expense, EntryType.EXPENSE, 0)
        insertTree(dao, income, EntryType.INCOME, 5)
        return bookId
    }

    private suspend fun insertTree(dao: LedgerDao, nodes: List<Node>, type: Int, colorOffset: Int) {
        nodes.forEachIndexed { i, node ->
            val color = palette[(i + colorOffset) % palette.size]
            val parentId = dao.insertCategory(Category(name = node.name, emoji = node.emoji, color = color, type = type, sortOrder = i))
            node.children.forEachIndexed { j, (name, emoji) ->
                dao.insertCategory(Category(name = name, emoji = emoji, color = color, type = type, parentId = parentId, sortOrder = j))
            }
        }
    }
}
