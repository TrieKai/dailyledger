package tw.dailyledger.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface LedgerDao {
    // ---------- 帳本、成員 ----------
    @Query("SELECT * FROM books ORDER BY sortOrder, id")
    fun books(): Flow<List<Book>>

    @Query("SELECT COUNT(*) FROM books")
    suspend fun bookCount(): Int

    @Insert
    suspend fun insertBook(book: Book): Long

    @Update
    suspend fun updateBook(book: Book)

    @Query("DELETE FROM books WHERE id = :id")
    suspend fun deleteBook(id: Long)

    @Query("SELECT * FROM members ORDER BY sortOrder, id")
    fun members(): Flow<List<Member>>

    @Insert
    suspend fun insertMember(m: Member): Long

    @Update
    suspend fun updateMember(m: Member)

    @Query("DELETE FROM members WHERE id = :id")
    suspend fun deleteMember(id: Long)

    @Query("UPDATE entries SET memberId = NULL WHERE memberId = :id")
    suspend fun clearMember(id: Long)

    // [FINAL3] 刪除成員時，固定收支、分期、貸款也一起改成「不指定」（不然之後自動產生的紀錄會帶著不存在的成員）
    @Query("UPDATE templates SET memberId = NULL WHERE memberId = :id")
    suspend fun clearMemberInTemplates(id: Long)

    @Query("UPDATE installments SET memberId = NULL WHERE memberId = :id")
    suspend fun clearMemberInInstallments(id: Long)

    @Query("UPDATE loans SET memberId = NULL WHERE memberId = :id")
    suspend fun clearMemberInLoans(id: Long)

    // ---------- 帳戶 ----------
    @Query("SELECT * FROM accounts ORDER BY archived, sortOrder, id")
    fun accounts(): Flow<List<Account>>

    @Query("SELECT * FROM accounts")
    suspend fun allAccounts(): List<Account>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun account(id: Long): Account?

    @Insert
    suspend fun insertAccount(a: Account): Long

    @Update
    suspend fun updateAccount(a: Account)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun deleteAccount(id: Long)

    @Query("SELECT COUNT(*) FROM entries WHERE accountId = :id OR toAccountId = :id")
    suspend fun accountUsage(id: Long): Int

    @Query(
        "SELECT accountId AS id, SUM(CASE WHEN type = 1 THEN amount ELSE -amount END) AS total " +
            "FROM entries WHERE epochDay <= :day GROUP BY accountId",
    )
    fun outDeltas(day: Long): Flow<List<IdSum>>

    @Query(
        "SELECT toAccountId AS id, SUM(toAmount) AS total FROM entries " +
            "WHERE type = 2 AND toAccountId IS NOT NULL AND epochDay <= :day GROUP BY toAccountId",
    )
    fun inDeltas(day: Long): Flow<List<IdSum>>

    @Query(
        "SELECT accountId AS id, SUM(CASE WHEN type = 1 THEN amount ELSE -amount END) AS total " +
            "FROM entries WHERE epochDay <= :day GROUP BY accountId",
    )
    suspend fun outDeltasOnce(day: Long): List<IdSum>

    @Query(
        "SELECT toAccountId AS id, SUM(toAmount) AS total FROM entries " +
            "WHERE type = 2 AND toAccountId IS NOT NULL AND epochDay <= :day GROUP BY toAccountId",
    )
    suspend fun inDeltasOnce(day: Long): List<IdSum>

    @Query(
        "SELECT COALESCE((SELECT SUM(CASE WHEN type = 1 THEN amount ELSE -amount END) FROM entries " +
            "WHERE accountId = :id AND epochDay <= :day), 0) + " +
            "COALESCE((SELECT SUM(toAmount) FROM entries WHERE type = 2 AND toAccountId = :id AND epochDay <= :day), 0)",
    )
    suspend fun accountDelta(id: Long, day: Long): Long

    // ---------- 分類、標籤 ----------
    @Query("SELECT * FROM categories ORDER BY type, sortOrder, id")
    fun categories(): Flow<List<Category>>

    @Query("SELECT * FROM categories")
    suspend fun allCategories(): List<Category>

    @Insert
    suspend fun insertCategory(c: Category): Long

    @Update
    suspend fun updateCategory(c: Category)

    @Query("DELETE FROM categories WHERE id = :id OR parentId = :id")
    suspend fun deleteCategory(id: Long)

    @Query("SELECT * FROM tags ORDER BY sortOrder, id")
    fun tags(): Flow<List<Tag>>

    @Insert
    suspend fun insertTag(t: Tag): Long

    @Update
    suspend fun updateTag(t: Tag)

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun deleteTagRow(id: Long)

    @Query("DELETE FROM entry_tags WHERE tagId = :id")
    suspend fun deleteTagLinks(id: Long)

    @Query("SELECT * FROM entry_tags")
    fun entryTags(): Flow<List<EntryTag>>

    @Query("SELECT tagId FROM entry_tags WHERE entryId = :entryId")
    suspend fun tagIdsOf(entryId: Long): List<Long>

    @Query("DELETE FROM entry_tags WHERE entryId = :entryId")
    suspend fun clearEntryTags(entryId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntryTags(links: List<EntryTag>)

    @Transaction
    suspend fun setEntryTags(entryId: Long, tagIds: List<Long>) {
        clearEntryTags(entryId)
        if (tagIds.isNotEmpty()) insertEntryTags(tagIds.map { EntryTag(entryId, it) })
    }

    // ---------- 收支紀錄 ----------
    @Query("SELECT * FROM entries WHERE bookId = :bookId AND epochDay BETWEEN :start AND :end ORDER BY epochDay DESC, createdAt DESC")
    fun entriesBetween(bookId: Long, start: Long, end: Long): Flow<List<Entry>>

    @Query("SELECT * FROM entries WHERE bookId = :bookId ORDER BY epochDay DESC, createdAt DESC")
    fun entriesOfBook(bookId: Long): Flow<List<Entry>>

    @Query("SELECT * FROM entries WHERE accountId = :id OR toAccountId = :id ORDER BY epochDay DESC, createdAt DESC")
    fun entriesOfAccount(id: Long): Flow<List<Entry>>

    @Query("SELECT * FROM entries WHERE bookId = :bookId AND starred = 1 ORDER BY epochDay DESC, createdAt DESC")
    fun starred(bookId: Long): Flow<List<Entry>>

    @Query("SELECT * FROM entries WHERE bookId = :bookId ORDER BY createdAt DESC LIMIT :limit")
    fun recent(bookId: Long, limit: Int): Flow<List<Entry>>

    @Query("SELECT * FROM entries WHERE installmentId = :id ORDER BY epochDay")
    fun entriesOfInstallment(id: Long): Flow<List<Entry>>

    @Query("SELECT * FROM entries WHERE photos != '' ORDER BY epochDay DESC")
    fun entriesWithPhotos(): Flow<List<Entry>>

    @Query("SELECT * FROM entries ORDER BY epochDay, createdAt")
    suspend fun allEntries(): List<Entry>

    @Query("SELECT * FROM entries WHERE id = :id")
    suspend fun entry(id: Long): Entry?

    @Query("SELECT EXISTS(SELECT 1 FROM entries WHERE autoKey = :autoKey)")
    suspend fun hasEntryWithAutoKey(autoKey: String): Boolean

    @Query("SELECT COUNT(*) FROM entries")
    fun entryCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntry(e: Entry): Long

    @Update
    suspend fun updateEntry(e: Entry)

    @Query("DELETE FROM entries WHERE id = :id")
    suspend fun deleteEntryRow(id: Long)

    @Transaction
    suspend fun deleteEntry(id: Long) {
        clearEntryTags(id)
        deleteEntryRow(id)
    }

    @Query("DELETE FROM entries WHERE installmentId = :id")
    suspend fun deleteEntriesOfInstallment(id: Long)

    @Query("DELETE FROM entries WHERE loanId = :id")
    suspend fun deleteEntriesOfLoan(id: Long)

    @Query("DELETE FROM entries WHERE stockTradeId = :id")
    suspend fun deleteEntriesOfTrade(id: Long)

    @Query("DELETE FROM entries WHERE bookId = :bookId")
    suspend fun deleteEntriesOfBook(bookId: Long)

    @Query(
        "SELECT note FROM entries WHERE categoryId = :categoryId AND note != '' " +
            "GROUP BY note ORDER BY MAX(createdAt) DESC LIMIT 6",
    )
    suspend fun noteSuggestions(categoryId: Long): List<String>

    @Query("UPDATE entries SET categoryId = :to WHERE categoryId = :from")
    suspend fun moveCategory(from: Long, to: Long?)

    // [FINAL3] 刪除分類時，固定收支、分期、貸款利息分類跟紀錄一樣改到上層（或未分類）；這個分類的預算刪除
    @Query("UPDATE templates SET categoryId = :to WHERE categoryId = :from")
    suspend fun moveTemplateCategory(from: Long, to: Long?)

    @Query("UPDATE installments SET categoryId = :to WHERE categoryId = :from")
    suspend fun moveInstallmentCategory(from: Long, to: Long?)

    @Query("UPDATE loans SET interestCategoryId = :to WHERE interestCategoryId = :from")
    suspend fun moveLoanInterestCategory(from: Long, to: Long?)

    @Query("DELETE FROM budgets WHERE categoryId = :id")
    suspend fun deleteBudgetsOfCategory(id: Long)

    @Query("SELECT (SELECT COUNT(*) FROM templates WHERE categoryId IN (:ids)) + (SELECT COUNT(*) FROM installments WHERE categoryId IN (:ids)) + (SELECT COUNT(*) FROM loans WHERE interestCategoryId IN (:ids))")
    suspend fun countPlansOfCategories(ids: List<Long>): Int

    @Query("SELECT COUNT(*) FROM budgets WHERE categoryId IN (:ids)")
    suspend fun countBudgetsOfCategories(ids: List<Long>): Int

    // ---------- 固定收支 ----------
    @Query("SELECT * FROM templates WHERE bookId = :bookId ORDER BY active DESC, id")
    fun templates(bookId: Long): Flow<List<Template>>

    @Query("SELECT * FROM templates WHERE active = 1")
    suspend fun activeTemplates(): List<Template>

    @Query("SELECT * FROM templates WHERE id = :id")
    suspend fun template(id: Long): Template?

    @Query(
        "SELECT t.* FROM templates t LEFT JOIN accounts a ON a.id = t.accountId " +
            "WHERE t.bookId = :bookId AND t.name = :name COLLATE NOCASE " +
            "AND (:type IS NULL OR t.type = :type) AND (:account IS NULL OR a.name = :account COLLATE NOCASE) " +
            "AND (:frequency IS NULL OR t.freq = :frequency) LIMIT 2",
    )
    suspend fun templatesMatching(bookId: Long, name: String, type: Int?, account: String?, frequency: Int?): List<Template>

    @Insert
    suspend fun insertTemplate(t: Template): Long

    @Update
    suspend fun updateTemplate(t: Template)

    @Query("DELETE FROM templates WHERE id = :id")
    suspend fun deleteTemplate(id: Long)

    @Query("SELECT result FROM notion_schedule_receipts WHERE pageId = :pageId")
    suspend fun notionScheduleResult(pageId: String): String?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNotionScheduleReceipt(receipt: NotionScheduleReceipt): Long

    @Transaction
    suspend fun insertNotionSchedule(receipt: NotionScheduleReceipt, template: Template): Boolean {
        if (hasEntryWithAutoKey("notion:${receipt.pageId}")) return false
        if (insertNotionScheduleReceipt(receipt) == -1L) return false
        insertTemplate(template)
        return true
    }

    // ---------- 預算 ----------
    @Query("SELECT * FROM budgets WHERE bookId = :bookId")
    fun budgets(bookId: Long): Flow<List<Budget>>

    @Upsert
    suspend fun upsertBudget(b: Budget)

    @Query("DELETE FROM budgets WHERE id = :id")
    suspend fun deleteBudget(id: Long)

    // ---------- 分期、貸款 ----------
    @Query("SELECT * FROM installments WHERE bookId = :bookId ORDER BY firstDay DESC")
    fun installments(bookId: Long): Flow<List<Installment>>

    @Query("SELECT * FROM installments WHERE id = :id")
    suspend fun installment(id: Long): Installment?

    @Insert
    suspend fun insertInstallment(i: Installment): Long

    @Query("DELETE FROM installments WHERE id = :id")
    suspend fun deleteInstallment(id: Long)

    @Query("SELECT * FROM loans WHERE bookId = :bookId ORDER BY active DESC, firstDay DESC")
    fun loans(bookId: Long): Flow<List<Loan>>

    @Query("SELECT * FROM loans WHERE active = 1")
    suspend fun activeLoans(): List<Loan>

    @Query("SELECT * FROM loans WHERE id = :id")
    fun loanFlow(id: Long): Flow<Loan?>

    @Query("SELECT * FROM loans WHERE id = :id")
    suspend fun loan(id: Long): Loan?

    @Insert
    suspend fun insertLoan(l: Loan): Long

    @Update
    suspend fun updateLoan(l: Loan)

    @Query("DELETE FROM loans WHERE id = :id")
    suspend fun deleteLoan(id: Long)

    @Query("SELECT * FROM loan_events WHERE loanId = :loanId ORDER BY epochDay")
    fun loanEvents(loanId: Long): Flow<List<LoanEvent>>

    @Query("SELECT * FROM loan_events WHERE loanId = :loanId ORDER BY epochDay")
    suspend fun loanEventsOnce(loanId: Long): List<LoanEvent>

    @Insert
    suspend fun insertLoanEvent(e: LoanEvent): Long

    @Update
    suspend fun updateLoanEvent(e: LoanEvent)

    @Query("DELETE FROM loan_events WHERE id = :id")
    suspend fun deleteLoanEvent(id: Long)

    @Query("DELETE FROM loan_events WHERE loanId = :loanId")
    suspend fun deleteLoanEvents(loanId: Long)

    // ---------- 股票 ----------
    @Query("SELECT * FROM stock_trades ORDER BY epochDay, createdAt")
    fun allTrades(): Flow<List<StockTrade>>

    @Query("SELECT * FROM stock_trades ORDER BY epochDay, createdAt")
    suspend fun allTradesOnce(): List<StockTrade>

    @Query("SELECT * FROM stock_trades WHERE id = :id")
    suspend fun trade(id: Long): StockTrade?

    @Insert
    suspend fun insertTrade(t: StockTrade): Long

    @Update
    suspend fun updateTrade(t: StockTrade)

    @Query("DELETE FROM stock_trades WHERE id = :id")
    suspend fun deleteTrade(id: Long)

    @Query("SELECT * FROM stock_prices")
    fun prices(): Flow<List<StockPrice>>

    @Upsert
    suspend fun upsertPrices(list: List<StockPrice>)

    @Query("SELECT * FROM price_history")
    fun priceHistory(): Flow<List<PriceHistory>>

    @Query("SELECT * FROM price_history")
    suspend fun priceHistoryOnce(): List<PriceHistory>

    @Upsert
    suspend fun upsertPriceHistory(list: List<PriceHistory>)

    // ---------- 排序 ----------
    @Query("UPDATE accounts SET sortOrder = :order WHERE id = :id")
    suspend fun setAccountOrder(id: Long, order: Int)

    @Query("UPDATE categories SET sortOrder = :order WHERE id = :id")
    suspend fun setCategoryOrder(id: Long, order: Int)

    @Query("UPDATE tags SET sortOrder = :order WHERE id = :id")
    suspend fun setTagOrder(id: Long, order: Int)

    @Query("UPDATE books SET sortOrder = :order WHERE id = :id")
    suspend fun setBookOrder(id: Long, order: Int)

    @Query("UPDATE members SET sortOrder = :order WHERE id = :id")
    suspend fun setMemberOrder(id: Long, order: Int)

    // ---------- 匯率 ----------
    @Query("SELECT * FROM rates ORDER BY code")
    fun rates(): Flow<List<Rate>>

    @Query("SELECT * FROM rates")
    suspend fun ratesOnce(): List<Rate>

    @Upsert
    suspend fun upsertRates(list: List<Rate>)

    // ---------- 電子發票 ----------
    @Query("SELECT * FROM invoices ORDER BY epochDay DESC, createdAt DESC")
    fun invoices(): Flow<List<Invoice>>

    @Query("SELECT * FROM invoices WHERE number = :number")
    suspend fun invoice(number: String): Invoice?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertInvoice(i: Invoice): Long

    @Query("UPDATE invoices SET entryId = :entryId WHERE number = :number")
    suspend fun linkInvoice(number: String, entryId: Long?)

    @Delete
    suspend fun deleteInvoice(i: Invoice)

    // ---------- [G7] 刪除帳本 ----------
    // 「帳戶層級」的紀錄：股票交易產生的轉帳／股利（stockTradeId）、信用卡自動繳款（autoKey = autopay:…）。
    // 刪帳本時這些紀錄移到保留的帳本，不刪，否則交易紀錄與 autopayDoneUntil 還在，帳戶餘額會對不起來。

    // [G7]
    @Query("SELECT COUNT(*) FROM entries WHERE bookId = :bookId AND stockTradeId IS NULL AND (autoKey IS NULL OR autoKey NOT LIKE 'autopay%')")
    suspend fun countEntriesToDeleteOfBook(bookId: Long): Int

    // [G7]
    @Query("SELECT COUNT(*) FROM entries WHERE bookId = :bookId AND (stockTradeId IS NOT NULL OR autoKey LIKE 'autopay%')")
    suspend fun countAccountLevelEntriesOfBook(bookId: Long): Int

    // [G7]
    @Query("UPDATE entries SET bookId = :to WHERE bookId = :from AND (stockTradeId IS NOT NULL OR autoKey LIKE 'autopay%')")
    suspend fun moveAccountLevelEntries(from: Long, to: Long)

    // [G7]
    @Query("SELECT COUNT(*) FROM templates WHERE bookId = :bookId")
    suspend fun countTemplatesOfBook(bookId: Long): Int

    // [G7]
    @Query("SELECT COUNT(*) FROM installments WHERE bookId = :bookId")
    suspend fun countInstallmentsOfBook(bookId: Long): Int

    // [G7]
    @Query("SELECT COUNT(*) FROM budgets WHERE bookId = :bookId")
    suspend fun countBudgetsOfBook(bookId: Long): Int

    // [G7]
    @Query("SELECT * FROM loans WHERE bookId = :bookId")
    suspend fun loansOfBookOnce(bookId: Long): List<Loan>

    // [G7]
    @Query("DELETE FROM templates WHERE bookId = :bookId")
    suspend fun deleteTemplatesOfBook(bookId: Long)

    // [G7]
    @Query("DELETE FROM installments WHERE bookId = :bookId")
    suspend fun deleteInstallmentsOfBook(bookId: Long)

    // [G7]
    @Query("DELETE FROM budgets WHERE bookId = :bookId")
    suspend fun deleteBudgetsOfBook(bookId: Long)

    // [G7]
    @Query("SELECT photos FROM entries WHERE bookId = :bookId AND photos != ''")
    suspend fun photosOfBook(bookId: Long): List<String>

    // [FINAL2] 所有紀錄用到的收據照片（清掉沒人用的照片檔）
    @Query("SELECT photos FROM entries WHERE photos != ''")
    suspend fun allPhotos(): List<String>

    // [G7]
    @Query("UPDATE invoices SET entryId = NULL WHERE entryId IN (SELECT id FROM entries WHERE bookId = :bookId)")
    suspend fun unlinkInvoicesOfBook(bookId: Long)

    // [G7]
    @Query("DELETE FROM entry_tags WHERE entryId IN (SELECT id FROM entries WHERE bookId = :bookId)")
    suspend fun deleteEntryTagsOfBook(bookId: Long)

    // ---------- [G7] 電子發票 ----------
    /** 以紀錄為準找這張發票記過的帳（發票從清單刪掉後再掃，也擋得住重複記帳） */
    @Query("SELECT id FROM entries WHERE invoiceNo = :number ORDER BY id LIMIT 1")
    suspend fun entryIdByInvoice(number: String): Long?

    // [G6] 帳戶被多少東西用到：收支、股票交易、固定收支、分期、貸款、其他帳戶的自動繳款／交割設定（>0 就不能刪除）
    @Query(
        "SELECT (SELECT COUNT(*) FROM entries WHERE accountId = :id OR toAccountId = :id) + " +
            "(SELECT COUNT(*) FROM stock_trades WHERE accountId = :id OR cashAccountId = :id) + " +
            "(SELECT COUNT(*) FROM templates WHERE accountId = :id OR toAccountId = :id) + " +
            "(SELECT COUNT(*) FROM installments WHERE accountId = :id) + " +
            "(SELECT COUNT(*) FROM loans WHERE payAccountId = :id OR loanAccountId = :id) + " +
            "(SELECT COUNT(*) FROM accounts WHERE id != :id AND (autopayFromId = :id OR settlementAccountId = :id))",
    )
    suspend fun accountRefs(id: Long): Int

    // [G6] 股票交易的交割轉帳在「投資帳戶那一側」的金額（交易 id → 金額），給 Stocks.cashAdjust 抵銷用
    @Query(
        "SELECT e.stockTradeId AS id, SUM(CASE WHEN e.toAccountId = t.accountId THEN e.toAmount ELSE e.amount END) AS total " +
            "FROM entries e JOIN stock_trades t ON t.id = e.stockTradeId " +
            "WHERE e.type = 2 AND (e.toAccountId = t.accountId OR e.accountId = t.accountId) GROUP BY e.stockTradeId",
    )
    fun tradeLegs(): Flow<List<IdSum>>

    // [G6]
    @Query(
        "SELECT e.stockTradeId AS id, SUM(CASE WHEN e.toAccountId = t.accountId THEN e.toAmount ELSE e.amount END) AS total " +
            "FROM entries e JOIN stock_trades t ON t.id = e.stockTradeId " +
            "WHERE e.type = 2 AND (e.toAccountId = t.accountId OR e.accountId = t.accountId) GROUP BY e.stockTradeId",
    )
    suspend fun tradeLegsOnce(): List<IdSum>

    // [G4] ---------- 固定收支：已產生的紀錄 ----------
    /** [G4] 每個固定收支實際產生了幾筆紀錄（id = templateId，total = 筆數） */
    @Query("SELECT templateId AS id, COUNT(*) AS total FROM entries WHERE templateId IS NOT NULL GROUP BY templateId")
    fun templateEntryCounts(): Flow<List<IdSum>>

    /** [G4] 已提前產生、日期在 today 之後的紀錄筆數 */
    @Query("SELECT COUNT(*) FROM entries WHERE templateId = :id AND epochDay > :today")
    suspend fun futureTemplateEntryCount(id: Long, today: Long): Int

    /**
     * [G4] 把已提前產生、日期在 today 之後的紀錄改成新設定。
     * [FINAL] 金額以帳戶幣別計，所以金額、帳戶、轉入帳戶一起改；只改還跟舊設定一樣（類型、金額、帳戶、轉入帳戶）的紀錄，
     * 手動改過的不動。分類只改還是舊分類的（換了類型時一律改）。
     */
    @Query(
        "UPDATE entries SET type = :type, amount = :amount, accountId = :acc, toAccountId = :to, toAmount = :toAmount, " +
            "categoryId = CASE WHEN :type != :oldType OR categoryId IS :oldCat THEN :cat ELSE categoryId END " +
            "WHERE templateId = :id AND epochDay > :today AND type = :oldType AND amount = :oldAmount " +
            "AND accountId = :oldAcc AND toAccountId IS :oldTo",
    )
    suspend fun updateFutureTemplateEntries(
        id: Long, today: Long,
        oldType: Int, oldAmount: Long, oldAcc: Long, oldTo: Long?, oldCat: Long?,
        type: Int, amount: Long, acc: Long, to: Long?, toAmount: Long, cat: Long?,
    ): Int

    // [G5] ---------- 分期：編輯與已繳期數 ----------
    /** [G5] 編輯分期 */
    @Update
    suspend fun updateInstallment(i: Installment)

    /** [G5] 分期詳細頁用：編輯後回來會自動更新 */
    @Query("SELECT * FROM installments WHERE id = :id")
    fun installmentFlow(id: Long): Flow<Installment?>

    /** [G5] */
    @Query("SELECT * FROM entries WHERE installmentId = :id ORDER BY epochDay")
    suspend fun entriesOfInstallmentOnce(id: Long): List<Entry>

    /** [G5] 每個分期已繳（紀錄日期 ≤ day）的期數（id = installmentId，total = 筆數）；跟分期詳細頁用同一個規則 */
    @Query("SELECT installmentId AS id, COUNT(*) AS total FROM entries WHERE installmentId IS NOT NULL AND epochDay <= :day GROUP BY installmentId")
    fun installmentPaidCounts(day: Long): Flow<List<IdSum>>

    // [FINAL] 已提前產生、日期在 today 之後、而且還跟舊設定一樣（類型、金額、帳戶、轉入帳戶）的紀錄筆數；
    // 跟 updateFutureTemplateEntries 用同一個條件，「一併更新」只會改到這些
    @Query(
        "SELECT COUNT(*) FROM entries WHERE templateId = :id AND epochDay > :today AND type = :oldType " +
            "AND amount = :oldAmount AND accountId = :oldAcc AND toAccountId IS :oldTo",
    )
    suspend fun futureTemplateEntryCountFollowing(id: Long, today: Long, oldType: Int, oldAmount: Long, oldAcc: Long, oldTo: Long?): Int

    // [FINAL] 股票交易產生的股利收入金額（交易 id → 金額），找出沒有換匯的舊紀錄用
    @Query("SELECT stockTradeId AS id, SUM(amount) AS total FROM entries WHERE stockTradeId IS NOT NULL AND type = 1 GROUP BY stockTradeId")
    fun tradeIncomes(): Flow<List<IdSum>>

    // [FINAL] 股票交易產生的紀錄目前在哪個帳本（重新換算時留在原本的帳本）
    @Query("SELECT bookId FROM entries WHERE stockTradeId = :id ORDER BY id LIMIT 1")
    suspend fun tradeEntryBookId(id: Long): Long?

    // [R2D] 刪除分類的確認框：這些分類（大類別連同子類別）在所有帳本裡的紀錄筆數
    @Query("SELECT COUNT(*) FROM entries WHERE categoryId IN (:ids)")
    suspend fun countEntriesOfCategories(ids: List<Long>): Int

    // [FINAL] 「最近新增」預設清單：不含自動產生的紀錄（固定收支 tpl:、分期 inst:、貸款 loan…、自動繳款 autopay:；
    // Notion 匯入的 notion: 算使用者自己記的）。在 SQL 先過濾，一次補產生幾百筆自動紀錄時，自己記的帳不會被擠出前 N 筆
    @Query("SELECT * FROM entries WHERE bookId = :bookId AND (autoKey IS NULL OR autoKey LIKE 'notion:%') ORDER BY createdAt DESC LIMIT :limit")
    fun recentManual(bookId: Long, limit: Int): Flow<List<Entry>>

    // [FINAL] 這本帳本裡自動產生的紀錄筆數（條件跟 recentManual 相反），「最近新增」顯示目前隱藏幾筆
    @Query("SELECT COUNT(*) FROM entries WHERE bookId = :bookId AND autoKey IS NOT NULL AND autoKey NOT LIKE 'notion:%'")
    fun generatedCount(bookId: Long): Flow<Int>

    // [R3F] 刪除成員的確認框：用到這位成員的紀錄筆數（所有帳本）
    @Query("SELECT COUNT(*) FROM entries WHERE memberId = :id")
    suspend fun countEntriesOfMember(id: Long): Int

    // [R3F] 用到這位成員的固定收支、分期、貸款數
    @Query("SELECT (SELECT COUNT(*) FROM templates WHERE memberId = :id) + (SELECT COUNT(*) FROM installments WHERE memberId = :id) + (SELECT COUNT(*) FROM loans WHERE memberId = :id)")
    suspend fun countPlansOfMember(id: Long): Int

    // [R3F] 固定收支產生的紀錄總筆數（改「提前產生」前後相減，得到這次新增幾筆）
    @Query("SELECT COUNT(*) FROM entries WHERE templateId IS NOT NULL")
    suspend fun countTemplateEntries(): Int

    // [R3F] 每個分期還沒繳（紀錄日期 > day）的金額合計（id = installmentId）；跟分期詳細頁的「未繳」同一個規則
    @Query("SELECT installmentId AS id, SUM(amount) AS total FROM entries WHERE installmentId IS NOT NULL AND epochDay > :day GROUP BY installmentId")
    fun installmentUnpaidSums(day: Long): Flow<List<IdSum>>

    // [R3F] 貸款有自動記帳紀錄的期數（還款計畫表的列點了可以開那一期的紀錄）
    @Query("SELECT DISTINCT period FROM entries WHERE loanId = :loanId AND period > 0")
    fun loanRecordedPeriods(loanId: Long): Flow<List<Int>>

    // [R3F] 貸款某一期自動記的紀錄（本金轉帳、利息支出，或簡易支出的月付）
    @Query("SELECT * FROM entries WHERE loanId = :loanId AND period = :period ORDER BY type DESC, id")
    suspend fun entriesOfLoanPeriod(loanId: Long, period: Int): List<Entry>

    // [R3E] 收據照片頁：只列目前帳本的紀錄（跟星號、最近新增、搜尋同一個範圍）
    @Query("SELECT * FROM entries WHERE bookId = :bookId AND photos != '' ORDER BY epochDay DESC, createdAt DESC")
    fun entriesWithPhotosOfBook(bookId: Long): Flow<List<Entry>>

    // [R3D] 帳戶明細一次只載入一段期間（帳戶詳細的某個月、信用卡最近幾期帳單），紀錄很多時不用整個帳戶全部讀進來
    @Query("SELECT * FROM entries WHERE (accountId = :id OR toAccountId = :id) AND epochDay BETWEEN :start AND :end ORDER BY epochDay DESC, createdAt DESC")
    fun entriesOfAccountBetween(id: Long, start: Long, end: Long): Flow<List<Entry>>

    // [R3D] accountDelta 的 Flow 版（同一段 SQL）：帳戶到 day（含）為止所有紀錄的淨流量（帳戶幣別），
    // 加上初始餘額就是那天結束時的餘額（帳戶詳細的月底餘額、逐日餘額用；紀錄有變動會自動更新）
    @Query(
        "SELECT COALESCE((SELECT SUM(CASE WHEN type = 1 THEN amount ELSE -amount END) FROM entries " +
            "WHERE accountId = :id AND epochDay <= :day), 0) + " +
            "COALESCE((SELECT SUM(toAmount) FROM entries WHERE type = 2 AND toAccountId = :id AND epochDay <= :day), 0)",
    )
    fun accountNetUpTo(id: Long, day: Long): Flow<Long>
}
