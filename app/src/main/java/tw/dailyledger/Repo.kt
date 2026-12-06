package tw.dailyledger

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.room.withTransaction
import tw.dailyledger.data.Account
import tw.dailyledger.data.AccountType
import tw.dailyledger.data.Budget
import tw.dailyledger.data.Category
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import tw.dailyledger.data.Installment
import tw.dailyledger.data.LedgerDatabase
import tw.dailyledger.data.Loan
import tw.dailyledger.data.LoanEvent
import tw.dailyledger.data.NotionScheduleReceipt
import tw.dailyledger.data.PriceHistory
import tw.dailyledger.data.Rate
import tw.dailyledger.data.Seed
import tw.dailyledger.data.Settings
import tw.dailyledger.data.StockPrice
import tw.dailyledger.data.StockTrade
import tw.dailyledger.data.Template
import tw.dailyledger.data.TradeType
import tw.dailyledger.domain.Amortization
import tw.dailyledger.domain.Fx
import tw.dailyledger.domain.Holding
import tw.dailyledger.domain.Holidays
import tw.dailyledger.domain.Periods
import tw.dailyledger.domain.Recurrence
import tw.dailyledger.domain.Stocks
import tw.dailyledger.net.Net
import tw.dailyledger.net.QuotaException
import tw.dailyledger.widget.requestWidgetUpdate
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.min
import kotlin.math.roundToLong

data class PriceResult(val updated: Int, val manual: Int, val note: String?) {
    fun message(): String = buildString {
        append(
            when {
                updated == 0 && manual == 0 && note == null -> "目前沒有持股"
                // [R2A] 一檔都沒更新到時不要說「已更新 0 檔」，直接說原因
                updated == 0 && note != null -> "沒有更新到股價"
                else -> "已更新 $updated 檔股價"
            },
        )
        if (manual > 0) append("，$manual 檔要手動輸入現價")
        note?.let { append("。$it") }
    }
}

fun monthInt(ym: YearMonth) = ym.year * 100 + ym.monthValue

data class HoldingValue(val holding: Holding, val price: Double?, val marketValue: Long, val currency: String)

data class AccountState(
    val account: Account,
    /** 現金部分（帳戶幣別，分） */
    val cash: Long,
    /** 投資帳戶的持股市值（帳戶幣別，分） */
    val market: Long,
    val holdings: List<HoldingValue>,
) {
    val balance: Long get() = cash + market
}

internal sealed interface NotionScheduleUpdate {
    data class Applied(val message: String) : NotionScheduleUpdate
    data class AlreadyProcessed(val message: String) : NotionScheduleUpdate
    data class Rejected(val reason: String) : NotionScheduleUpdate
}

/** 資料存取與商業邏輯的中心，整個 App 共用一個 */
private const val PENDING_KEY = "names" // [FINAL2]

class Repo(val app: Context) {
    val db = LedgerDatabase.build(app)
    val dao = db.dao()
    val settings = Settings(app)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val genMutex = Mutex()
    private val priceMutex = Mutex()
    private val historyMutex = Mutex()

    @Volatile
    private var lastHistoryAttempt = 0L

    val rates: StateFlow<Map<String, Double>> = dao.rates()
        .map { list -> list.associate { it.code to it.twdPerUnit } + ("TWD" to 1.0) }
        .stateIn(scope, SharingStarted.Eagerly, mapOf("TWD" to 1.0))

    val receiptsDir: File get() = File(app.filesDir, "receipts").apply { mkdirs() }

    /**
     * [FINAL2] 記帳頁一加照片就複製進收據資料夾；放棄這筆、存檔前移除照片、修改紀錄時拿掉照片，檔案會留著沒人用，
     * 還會佔 Google 雲端備份的 25MB。App 啟動時把沒有任何紀錄用到、而且超過 2 天的照片刪掉。
     * 記帳頁還沒存的照片（App 被系統關掉後回來，記帳頁會還原）登記在 pending 清單裡，當作有用到；
     * 只在啟動時做（這時不會有等著「復原」的刪除），2 天的緩衝再保護剛匯入的照片。
     */
    suspend fun sweepUnusedReceipts(): Int = withContext(Dispatchers.IO) {
        val used = dao.allPhotos().flatMap { it.split('|') }.filter { it.isNotBlank() }.toSet() + pendingPhotoNames()
        val cutoff = System.currentTimeMillis() - 2 * 86_400_000L
        var n = 0
        receiptsDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name !in used && f.lastModified() < cutoff && f.delete()) n++
        }
        n
    }

    // [FINAL2] 記帳頁匯入、還沒存檔的收據照片：「時間|檔名」，存在 receipts_pending.xml（不在備份規則裡）
    private val pendingPhotoPrefs by lazy { app.getSharedPreferences("receipts_pending", Context.MODE_PRIVATE) }
    private val pendingPhotoLock = Any()

    /** [FINAL2] 記帳頁匯入照片後登記：存檔或離開記帳頁前，清理時不會刪 */
    fun markPendingPhotos(names: Collection<String>) {
        if (names.isEmpty()) return
        synchronized(pendingPhotoLock) {
            val now = System.currentTimeMillis()
            val cur = pendingPhotoPrefs.getStringSet(PENDING_KEY, emptySet()).orEmpty().toMutableSet()
            names.forEach { cur += "$now|$it" }
            pendingPhotoPrefs.edit().putStringSet(PENDING_KEY, cur).apply()
        }
    }

    /** [FINAL2] 記帳頁存檔、放棄或離開時取消登記（有存進紀錄的照片之後靠紀錄本身保留） */
    fun releasePendingPhotos(names: Collection<String>) {
        if (names.isEmpty()) return
        synchronized(pendingPhotoLock) {
            val cur = pendingPhotoPrefs.getStringSet(PENDING_KEY, emptySet()).orEmpty()
            val left = cur.filterNot { it.substringAfter('|') in names }.toSet()
            if (left.size != cur.size) pendingPhotoPrefs.edit().putStringSet(PENDING_KEY, left).apply()
        }
    }

    /** [FINAL2] 目前登記中的照片檔名；超過 30 天的登記（記帳頁早就不在了）順便清掉 */
    private fun pendingPhotoNames(): Set<String> = synchronized(pendingPhotoLock) {
        val cur = pendingPhotoPrefs.getStringSet(PENDING_KEY, emptySet()).orEmpty()
        val cutoff = System.currentTimeMillis() - 30 * 86_400_000L
        val fresh = cur.filter { (it.substringBefore('|').toLongOrNull() ?: 0L) >= cutoff }.toSet()
        if (fresh.size != cur.size) pendingPhotoPrefs.edit().putStringSet(PENDING_KEY, fresh).apply()
        fresh.map { it.substringAfter('|') }.toSet()
    }

    init {
        Holidays.mode = settings.holidayMode.value
        Holidays.load(app)
        Periods.startAdjust = settings.monthStartAdjust.value
        Periods.yearStartMonth = settings.yearStartMonth.value
        scope.launch { settings.holidayMode.flow.collect { Holidays.mode = it } }
        scope.launch { settings.monthStartAdjust.flow.collect { Periods.startAdjust = it } }
        scope.launch { settings.yearStartMonth.flow.collect { Periods.yearStartMonth = it } }
    }

    fun start() {
        scope.launch {
            ensureSeeded()
            runGenerators()
        }
    }

    suspend fun ensureSeeded() {
        if (dao.bookCount() == 0) {
            settings.bookId.value = Seed.run(dao)
        }
    }

    fun toBase(cents: Long, currency: String): Long =
        Fx.convert(cents, currency, settings.baseCurrency.value, rates.value)

    // ---------------- 帳戶餘額 ----------------

    fun accountStates(): Flow<List<AccountState>> {
        val today = LocalDate.now().toEpochDay()
        val base = combine(dao.accounts(), dao.outDeltas(today), dao.inDeltas(today)) { accs, outs, ins ->
            Triple(accs, outs.associate { it.id to it.total }, ins.associate { it.id to it.total })
        }
        // [G6] 加上交割轉帳金額（legs），讓有交割帳戶的跨幣別交易在投資帳戶的現金剛好抵銷
        val market = combine(dao.allTrades(), dao.prices(), rates, dao.tradeLegs()) { t, p, r, l ->
            Triple(t, p, r) to l.associate { it.id to it.total }
        }
        return base.combine(market) { (accs, outs, ins), (m, legs) ->
            val (trades, prices, rateMap) = m
            val activeTrades = trades.filter { it.epochDay <= today }
            val holdings = Stocks.holdings(activeTrades)
            val priceMap = prices.associateBy { it.market to it.symbol }
            accs.map { a ->
                var cash = a.initialBalance + (outs[a.id] ?: 0L) + (ins[a.id] ?: 0L)
                var marketValue = 0L
                val hv = mutableListOf<HoldingValue>()
                if (a.type == AccountType.INVEST) {
                    cash += Stocks.cashAdjust(trades, a.id, today, a.currency, rateMap, legs)
                    holdings.filter { it.accountId == a.id && it.shares > 1e-9 }.forEach { h ->
                        // 持股成本與現價都是市場幣別，換成帳戶幣別才加進市值
                        val cur = Stocks.marketCurrency(h.market, a.currency)
                        val p = priceMap[h.market to h.symbol]?.price
                        val v = if (p != null) (h.shares * p * 100).roundToLong() else h.cost
                        val converted = Fx.convert(v, cur, a.currency, rateMap)
                        marketValue += converted
                        hv += HoldingValue(h, p, converted, cur)
                    }
                }
                AccountState(a, cash, marketValue, hv)
            }
        }
    }

    // ---------------- 收支紀錄 ----------------

    suspend fun saveEntry(e: Entry, tagIds: List<Long>): Long {
        val id = if (e.id == 0L) dao.insertEntry(e) else {
            dao.updateEntry(e)
            e.id
        }
        dao.setEntryTags(id, tagIds)
        e.invoiceNo?.let { dao.linkInvoice(it, id) }
        changed()
        return id
    }

    suspend fun deleteEntry(e: Entry) {
        dao.deleteEntry(e.id)
        e.invoiceNo?.let { dao.linkInvoice(it, null) }
        e.photoList.forEach { File(receiptsDir, it).delete() }
        changed()
    }

    /** 可以復原的刪除：先刪紀錄與標籤連結，收據照片等「復原」的機會過了（purgeReceipts）才刪檔 */
    suspend fun deleteEntryForUndo(e: Entry): DeletedEntry {
        val tags = dao.tagIdsOf(e.id)
        dao.deleteEntry(e.id)
        e.invoiceNo?.let { dao.linkInvoice(it, null) }
        changed()
        return DeletedEntry(e, tags)
    }

    suspend fun restoreEntry(d: DeletedEntry) {
        dao.insertEntry(d.entry)
        dao.setEntryTags(d.entry.id, d.tagIds)
        d.entry.invoiceNo?.let { dao.linkInvoice(it, d.entry.id) }
        changed()
    }

    fun purgeReceipts(e: Entry) {
        e.photoList.forEach { File(receiptsDir, it).delete() }
    }

    fun changed() {
        requestWidgetUpdate(app)
    }

    // ---------------- 帳戶 ----------------

    suspend fun saveAccount(a: Account): Long {
        // [G6] 自動繳款「從關閉變成打開」時，從今天開始算，不回補停用期間的帳單（那段時間可能已經手動繳過）
        val old = if (a.id != 0L) dao.account(a.id) else null
        val autopayOn = a.type == AccountType.CREDIT && a.autopayFromId != null
        val enabling = autopayOn && (old == null || old.type != AccountType.CREDIT || old.autopayFromId == null)
        val fixed = if (autopayOn && (enabling || a.autopayDoneUntil == 0L)) {
            a.copy(autopayDoneUntil = LocalDate.now().toEpochDay())
        } else {
            a
        }
        val id = if (fixed.id == 0L) dao.insertAccount(fixed) else {
            dao.updateAccount(fixed)
            fixed.id
        }
        changed()
        return id
    }

    /** 依清單順序寫入 sortOrder */
    suspend fun reorder(ids: List<Long>, set: suspend (Long, Int) -> Unit) {
        db.withTransaction { ids.forEachIndexed { i, id -> set(id, i) } }
        changed()
    }

    // ---------------- 分類 ----------------

    /** 刪除分類：子類別的紀錄移到大類別；刪除大類別時，底下所有紀錄變成未分類 */
    suspend fun deleteCategory(c: Category) {
        // [FINAL3] 固定收支、分期、貸款利息分類跟紀錄一樣搬；預算刪除（改成 null 會變成「總預算」）。整段和自動產生互斥
        genMutex.withLock {
            db.withTransaction {
                val moves = dao.allCategories().filter { it.parentId == c.id }.map { it.id to null } + (c.id to c.parentId)
                for ((from, to) in moves) {
                    dao.moveCategory(from, to)
                    dao.moveTemplateCategory(from, to)
                    dao.moveInstallmentCategory(from, to)
                    dao.moveLoanInterestCategory(from, to)
                    dao.deleteBudgetsOfCategory(from)
                }
                dao.deleteCategory(c.id)
            }
        }
        changed()
    }

    /** [FINAL3] 刪除成員：紀錄、固定收支、分期、貸款都改成「不指定」，再刪成員 */
    suspend fun deleteMember(id: Long) {
        genMutex.withLock {
            db.withTransaction {
                dao.clearMember(id)
                dao.clearMemberInTemplates(id)
                dao.clearMemberInInstallments(id)
                dao.clearMemberInLoans(id)
                dao.deleteMember(id)
            }
        }
        changed()
    }

    /**
     * [G7] 刪除帳本：這本帳本的紀錄、固定收支、貸款（含調整紀錄）、分期、預算一起刪除。
     * 股票交易與信用卡自動繳款產生的紀錄是帳戶層級的（交易紀錄與 autopayDoneUntil 不屬於帳本），
     * 移到 fallbackId 帳本保留，帳戶餘額才對得起來。整段和自動產生互斥，避免刪到一半又產生新紀錄。
     */
    suspend fun deleteBook(id: Long, fallbackId: Long) {
        if (id == fallbackId || fallbackId <= 0L) return
        if (settings.bookId.value == id) settings.bookId.value = fallbackId
        val photos = mutableListOf<String>()
        genMutex.withLock {
            db.withTransaction {
                dao.moveAccountLevelEntries(id, fallbackId)
                photos += dao.photosOfBook(id).flatMap { it.split('|') }.filter { it.isNotBlank() }
                dao.unlinkInvoicesOfBook(id)
                dao.deleteEntryTagsOfBook(id)
                val loans = dao.loansOfBookOnce(id)
                for (loan in loans) {
                    dao.deleteEntriesOfLoan(loan.id)
                    dao.deleteLoanEvents(loan.id)
                    dao.deleteLoan(loan.id)
                }
                dao.deleteTemplatesOfBook(id)
                dao.deleteInstallmentsOfBook(id)
                dao.deleteBudgetsOfBook(id)
                dao.deleteEntriesOfBook(id)
                dao.deleteBook(id)
                // 貸款帳戶照 deleteLoan 的規則：沒有任何東西用到才一起刪（用 accountRefs，連固定收支、其他貸款的參照也算進去）
                loans.map { it.loanAccountId }.filter { it != 0L }.distinct().forEach { acc ->
                    if (dao.accountRefs(acc) == 0) dao.deleteAccount(acc)
                }
            }
        }
        photos.forEach { File(receiptsDir, it).delete() }
        changed()
    }

    // ---------------- 分期 ----------------

    suspend fun createInstallment(inst: Installment) {
        val id = dao.insertInstallment(inst)
        insertInstallmentEntries(inst.copy(id = id), 0) // [G5] 產生各期紀錄的迴圈抽成共用函式（編輯時也會用）
        changed()
    }

    suspend fun deleteInstallment(id: Long) {
        dao.deleteEntriesOfInstallment(id)
        dao.deleteInstallment(id)
        changed()
    }

    // ---------------- 貸款 ----------------

    /**
     * [G5] backfill = false：第一期還款日在今天以前時，今天以前的期數不補記到還款帳戶，
     * 直接算成已記帳（generatedPeriods），貸款帳戶從那時的剩餘本金開始，跟還款計畫對得起來。
     */
    suspend fun createLoan(loan: Loan, backfill: Boolean = true): Long {
        val skipped = if (backfill) null else loanPeriodsBefore(loan, LocalDate.now()) // [G5]
        val start = if (skipped == null) loan else loan.copy(generatedPeriods = skipped.period) // [G5]
        if (loan.simple) {
            val id = dao.insertLoan(start.copy(loanAccountId = 0))
            runGenerators()
            return id
        }
        val accountId = dao.insertAccount(
            Account(
                name = loan.name,
                type = AccountType.BORROW,
                currency = settings.baseCurrency.value, // [FINAL6] 貸款帳戶用本位幣（跟新增貸款頁的還款帳戶清單、貸款頁的金額同一個幣別）
                initialBalance = -(skipped?.balanceAfter ?: loan.principal), // [G5]
                emoji = "🏠",
                color = 0xFF9C7BD8,
                sortOrder = 90,
            ),
        )
        val id = dao.insertLoan(start.copy(loanAccountId = accountId))
        runGenerators()
        return id
    }

    /**
     * [G5] 新增貸款調整。生效日不可早於或等於最後已記帳那一期的日期（否則已記的本金、利息不會跟著重算，
     * 還款計畫會跟貸款帳戶對不上）。回傳 false 表示沒有存。
     */
    suspend fun addLoanEvent(e: LoanEvent): Boolean {
        val ok = genMutex.withLock {
            val loan = dao.loan(e.loanId) ?: return@withLock false
            val lastPaid = loanLastRecordedDay(loan, dao.loanEventsOnce(loan.id))
            if (lastPaid != null && e.epochDay <= lastPaid.toEpochDay()) return@withLock false
            dao.insertLoanEvent(e)
            true
        }
        if (ok) runGenerators()
        return ok
    }

    suspend fun deleteLoan(loan: Loan) {
        dao.deleteEntriesOfLoan(loan.id)
        dao.deleteLoanEvents(loan.id)
        dao.deleteLoan(loan.id)
        if (loan.loanAccountId != 0L && dao.accountUsage(loan.loanAccountId) == 0) dao.deleteAccount(loan.loanAccountId)
        changed()
    }

    // ---------------- 股票 ----------------

    suspend fun saveTrade(t: StockTrade, bookId: Long) {
        val id = if (t.id == 0L) dao.insertTrade(t) else {
            dao.updateTrade(t)
            dao.deleteEntriesOfTrade(t.id)
            t.id
        }
        val invest = dao.account(t.accountId) ?: return
        val cashId = t.cashAccountId
        val cashAcc = cashId?.let { dao.account(it) }
        val label = "${t.name.ifBlank { t.symbol }} ${TradeType.labels[t.type]}"
        // [G6] 交易金額以市場幣別記（例如美股是 USD），寫成轉帳／收入時換成各帳戶自己的幣別
        val mc = Stocks.marketCurrency(t.market, invest.currency)
        when (t.type) {
            TradeType.BUY -> if (cashAcc != null && cashAcc.id != invest.id) {
                dao.insertEntry(
                    Entry(
                        bookId = bookId, type = EntryType.TRANSFER, amount = Fx.convert(t.amount, mc, cashAcc.currency, rates.value),
                        accountId = cashAcc.id, toAccountId = invest.id, toAmount = Fx.convert(t.amount, mc, invest.currency, rates.value), note = label,
                        epochDay = t.epochDay, stockTradeId = id,
                    ),
                )
            }
            TradeType.SELL -> if (cashAcc != null && cashAcc.id != invest.id) {
                dao.insertEntry(
                    Entry(
                        bookId = bookId, type = EntryType.TRANSFER, amount = Fx.convert(t.amount, mc, invest.currency, rates.value), accountId = invest.id,
                        toAccountId = cashAcc.id, toAmount = Fx.convert(t.amount, mc, cashAcc.currency, rates.value),
                        note = label, epochDay = t.epochDay, stockTradeId = id,
                    ),
                )
            }
            TradeType.DIVIDEND -> {
                val target = cashAcc ?: invest
                val cat = dao.allCategories().firstOrNull { it.type == EntryType.INCOME && it.name == "股利" }
                dao.insertEntry(
                    Entry(
                        bookId = bookId, type = EntryType.INCOME, amount = Fx.convert(t.amount, mc, target.currency, rates.value),
                        accountId = target.id, categoryId = cat?.id, note = label, epochDay = t.epochDay, stockTradeId = id,
                    ),
                )
            }
        }
        changed()
    }

    suspend fun deleteTrade(id: Long) {
        dao.deleteEntriesOfTrade(id)
        dao.deleteTrade(id)
        changed()
    }

    /** 更新現價：台股用證交所／櫃買中心；美股、加股、陸股用 Alpha Vantage（要有金鑰）；日股、港股手動 */
    suspend fun refreshStockPrices(): PriceResult = priceMutex.withLock {
        val holdings = Stocks.holdings(dao.allTradesOnce()).filter { it.shares > 1e-9 }
        val held = holdings.map { it.market to it.symbol }.distinct()
        if (held.isEmpty()) return PriceResult(0, 0, null)
        val names = holdings.associate { (it.market to it.symbol) to it.name }
        val now = System.currentTimeMillis()
        val list = mutableListOf<StockPrice>()
        val notes = mutableListOf<String>()
        val tw = held.filter { it.first == "TW" }
        if (tw.isNotEmpty()) {
            runCatching { Net.twQuotes() }
                .onSuccess { q -> tw.forEach { (m, s) -> q[s]?.let { (name, p) -> list += StockPrice(m, s, name, p, now) } } }
                // [R2A] 不顯示例外原文
                .onFailure { notes += "無法取得台股報價，請檢查網路" }
        }
        val others = held.filter { it.first != "TW" }
        val auto = others.filter { Net.avSymbol(it.first, it.second) != null }
        var manual = others.size - auto.size
        val key = settings.avKey.value.trim()
        if (auto.isNotEmpty() && key.isBlank()) {
            manual += auto.size
            notes += "海外股價要先在「匯率與股價」填 Alpha Vantage 金鑰"
        } else {
            // [R2A] 沒取得的海外股價要說出來，不要默默少算；錯誤訊息用白話，不接 Alpha Vantage 的英文原文
            var failed = 0
            var notFound = 0
            for ((i, ms) in auto.withIndex()) {
                if (i > 0) delay(1500)
                val r = runCatching { Net.avQuote(Net.avSymbol(ms.first, ms.second)!!, key) }
                val err = r.exceptionOrNull()
                if (err is QuotaException) {
                    notes += "Alpha Vantage 今天的免費額度用完了或金鑰無效，海外股價請明天再試或檢查金鑰"
                    break
                }
                when {
                    err != null -> failed++
                    r.getOrNull() == null -> notFound++
                }
                r.getOrNull()?.let { list += StockPrice(ms.first, ms.second, names[ms].orEmpty(), it, now) }
            }
            if (failed > 0) notes += "$failed 檔海外股價沒取得，請檢查網路後再試"
            if (notFound > 0) notes += "$notFound 檔海外股票查不到報價，請確認代號"
        }
        dao.upsertPrices(list)
        val month = monthInt(YearMonth.now())
        dao.upsertPriceHistory(list.map { PriceHistory(it.market, it.symbol, month, it.price, false) })
        if (list.isNotEmpty()) settings.lastPriceUpdate.value = now
        PriceResult(list.size, manual, notes.joinToString("；").ifBlank { null })
    }

    /** 補齊過去 12 個月的月底收盤價（給淨資產趨勢用）；台股每檔每月一次查詢，會慢慢在背景跑 */
    suspend fun refreshPriceHistory(force: Boolean = false): Int = historyMutex.withLock {
        val now = System.currentTimeMillis()
        if (!force && now - lastHistoryAttempt < 6 * 3600_000L) return 0
        lastHistoryAttempt = now
        val trades = dao.allTradesOnce()
        if (trades.isEmpty()) return 0
        val cur = YearMonth.now()
        val have = dao.priceHistoryOnce().filter { it.exact }.map { Triple(it.market, it.symbol, it.month) }.toSet()
        val need = LinkedHashMap<Pair<String, String>, MutableList<YearMonth>>()
        for (k in 1..12) {
            val m = cur.minusMonths(k.toLong())
            val d = m.atEndOfMonth().toEpochDay()
            Stocks.holdings(trades.filter { it.epochDay <= d }).filter { it.shares > 1e-9 }.forEach { h ->
                if (Triple(h.market, h.symbol, monthInt(m)) !in have) need.getOrPut(h.market to h.symbol) { mutableListOf() } += m
            }
        }
        val key = settings.avKey.value.trim()
        var added = 0
        var calls = 0
        loop@ for ((ms, months) in need) {
            val (market, symbol) = ms
            if (market == "TW") {
                for (m in months) {
                    if (calls++ > 0) delay(2500)
                    Net.twMonthClose(symbol, m)?.let {
                        dao.upsertPriceHistory(listOf(PriceHistory(market, symbol, monthInt(m), it, true)))
                        added++
                    }
                }
            } else {
                val av = Net.avSymbol(market, symbol) ?: continue
                if (key.isBlank()) continue
                if (calls++ > 0) delay(1500)
                val r = runCatching { Net.avMonthly(av, key) }
                if (r.exceptionOrNull() is QuotaException) break@loop
                val map = r.getOrNull() ?: continue
                val rows = months.mapNotNull { m -> map[monthInt(m)]?.let { PriceHistory(market, symbol, monthInt(m), it, true) } }
                dao.upsertPriceHistory(rows)
                added += rows.size
            }
        }
        added
    }

    suspend fun setManualPrice(market: String, symbol: String, name: String, price: Double) {
        dao.upsertPrices(listOf(StockPrice(market, symbol, name, price, System.currentTimeMillis())))
        dao.upsertPriceHistory(listOf(PriceHistory(market, symbol, monthInt(YearMonth.now()), price, false)))
    }

    // ---------------- 匯率 ----------------

    suspend fun refreshRates(): Int {
        val fetched = Net.rates()
        val manual = dao.ratesOnce().filter { it.manual }.map { it.code }.toSet()
        val now = System.currentTimeMillis()
        val list = fetched.filterKeys { it !in manual && it != "TWD" }.map { (code, v) -> Rate(code, v, false, now) }
        dao.upsertRates(list)
        settings.lastRateUpdate.value = now
        return list.size
    }

    // ---------------- 預算 ----------------

    suspend fun saveBudget(b: Budget) = dao.upsertBudget(b)

    // ---------------- 自動產生（固定收支、貸款、信用卡自動繳款） ----------------

    suspend fun runGenerators() = genMutex.withLock {
        val today = LocalDate.now()
        val horizon = Recurrence.horizon(today, settings.horizon.value)
        var touched = false

        for (t in dao.activeTemplates()) {
            var n = t.generatedCount
            var last = t.lastDay
            val start = LocalDate.ofEpochDay(t.startDay)
            val tagIds = t.tagIds.split(',').mapNotNull { it.trim().toLongOrNull() }
            var guard = 0
            while (guard++ < 2000) {
                if (t.maxCount > 0 && n >= t.maxCount) break
                val scheduled = Recurrence.occurrence(start, t.freq, n)
                if (t.endDay != null && scheduled.toEpochDay() > t.endDay) break
                val actual = Recurrence.adjust(scheduled, t.holidayAdjust)
                if (actual.isAfter(horizon)) break
                val id = dao.insertEntry(
                    Entry(
                        bookId = t.bookId, type = t.type, amount = t.amount, accountId = t.accountId,
                        toAccountId = t.toAccountId, toAmount = t.toAmount, categoryId = t.categoryId,
                        memberId = t.memberId, note = t.note.ifBlank { t.name }, epochDay = actual.toEpochDay(),
                        templateId = t.id, period = n + 1, autoKey = "tpl:${t.id}:$n",
                    ),
                )
                if (id > 0 && tagIds.isNotEmpty()) dao.setEntryTags(id, tagIds)
                n++
                last = actual.toEpochDay()
            }
            if (n != t.generatedCount) {
                dao.updateTemplate(t.copy(generatedCount = n, lastDay = last))
                touched = true
            }
        }

        for (loan in dao.activeLoans()) {
            val events = dao.loanEventsOnce(loan.id)
            val schedule = Amortization.loanSchedule(loan, events)
            var generated = loan.generatedPeriods
            for (row in schedule) {
                if (row.period <= loan.generatedPeriods || row.date.isAfter(today)) continue
                val bonusNote = if (row.bonus > 0) "（含獎金還款 ${formatMoney(row.bonus)}）" else ""
                if (loan.simple) {
                    if (row.payment > 0) {
                        dao.insertEntry(
                            Entry(
                                bookId = loan.bookId, type = EntryType.EXPENSE, amount = row.payment,
                                accountId = loan.payAccountId, categoryId = loan.interestCategoryId,
                                memberId = loan.memberId, note = "${loan.name} 第${row.period}期$bonusNote",
                                epochDay = row.date.toEpochDay(), loanId = loan.id, period = row.period,
                                autoKey = "loanS:${loan.id}:${row.period}",
                            ),
                        )
                    }
                    generated = row.period
                    continue
                }
                if (row.principal > 0) {
                    dao.insertEntry(
                        Entry(
                            bookId = loan.bookId, type = EntryType.TRANSFER, amount = row.principal,
                            accountId = loan.payAccountId, toAccountId = loan.loanAccountId, toAmount = row.principal,
                            memberId = loan.memberId, note = "${loan.name} 第${row.period}期本金$bonusNote",
                            epochDay = row.date.toEpochDay(), loanId = loan.id, period = row.period,
                            autoKey = "loanP:${loan.id}:${row.period}",
                        ),
                    )
                }
                if (row.interest > 0) {
                    dao.insertEntry(
                        Entry(
                            bookId = loan.bookId, type = EntryType.EXPENSE, amount = row.interest,
                            accountId = loan.payAccountId, categoryId = loan.interestCategoryId,
                            memberId = loan.memberId, note = "${loan.name} 第${row.period}期利息",
                            epochDay = row.date.toEpochDay(), loanId = loan.id, period = row.period,
                            autoKey = "loanI:${loan.id}:${row.period}",
                        ),
                    )
                }
                generated = row.period
            }
            for (e in events) {
                if (e.type == 1 && !e.done && e.epochDay <= today.toEpochDay()) {
                    dao.insertEntry(
                        if (loan.simple) {
                            Entry(
                                bookId = loan.bookId, type = EntryType.EXPENSE, amount = e.amount,
                                accountId = loan.payAccountId, categoryId = loan.interestCategoryId,
                                memberId = loan.memberId, note = "${loan.name} 提前還款", epochDay = e.epochDay,
                                loanId = loan.id, autoKey = "loanX:${loan.id}:${e.id}",
                            )
                        } else {
                            Entry(
                                bookId = loan.bookId, type = EntryType.TRANSFER, amount = e.amount,
                                accountId = loan.payAccountId, toAccountId = loan.loanAccountId, toAmount = e.amount,
                                memberId = loan.memberId, note = "${loan.name} 提前還款", epochDay = e.epochDay,
                                loanId = loan.id, autoKey = "loanX:${loan.id}:${e.id}",
                            )
                        },
                    )
                    dao.updateLoanEvent(e.copy(done = true))
                    touched = true
                }
            }
            val finished = schedule.isNotEmpty() && schedule.last().balanceAfter <= 0 && generated >= schedule.last().period
            if (generated != loan.generatedPeriods || finished) {
                dao.updateLoan(loan.copy(generatedPeriods = generated, active = !finished))
                touched = true
            }
        }

        for (card in dao.allAccounts()) {
            if (card.type != AccountType.CREDIT || card.autopayFromId == null || card.statementDay == 0 || card.dueDay == 0) continue
            val from = dao.account(card.autopayFromId) ?: continue
            if (card.autopayDoneUntil == 0L) {
                // [G6] 沒有起算日（例如從其他地方匯入）：從今天開始，不回補過去
                dao.updateAccount(card.copy(autopayDoneUntil = today.toEpochDay()))
                continue
            }
            var doneUntil = card.autopayDoneUntil
            var ym = YearMonth.from(LocalDate.ofEpochDay(doneUntil)).minusMonths(2)
            // [G6] 一次補到這個月為止（原本每次只看 4 個月，很久沒開 App 時要跑好幾次才補完）
            var guard = 0
            while (!ym.isAfter(YearMonth.from(today)) && guard++ < 240) {
                val statement = ym.atDay(min(card.statementDay, ym.lengthOfMonth()))
                val dueYm = if (card.dueDay > card.statementDay) ym else ym.plusMonths(1)
                val due = dueYm.atDay(min(card.dueDay, dueYm.lengthOfMonth()))
                if (due.toEpochDay() > doneUntil && !due.isAfter(today)) {
                    val owed = -(card.initialBalance + dao.accountDelta(card.id, statement.toEpochDay()))
                    if (owed > 0) {
                        dao.insertEntry(
                            Entry(
                                bookId = settings.bookId.value, type = EntryType.TRANSFER,
                                amount = Fx.convert(owed, card.currency, from.currency, rates.value),
                                accountId = from.id, toAccountId = card.id, toAmount = owed,
                                note = "${card.name} 自動繳款（${statement.monthValue}月帳單）", epochDay = due.toEpochDay(),
                                autoKey = "autopay:${card.id}:${statement.toEpochDay()}",
                            ),
                        )
                    }
                    doneUntil = due.toEpochDay()
                }
                ym = ym.plusMonths(1)
            }
            if (doneUntil != card.autopayDoneUntil) {
                dao.updateAccount(card.copy(autopayDoneUntil = doneUntil))
                touched = true
            }
        }
        if (touched) changed()
    }

    // ---------------- 其他 ----------------

    suspend fun saveTemplate(t: Template) {
        if (t.id == 0L) dao.insertTemplate(t) else dao.updateTemplate(t)
        runGenerators()
    }

    // [G4] ---------------- 固定收支：暫停／恢復、編輯 ----------------

    suspend fun importNotionSchedule(receipt: NotionScheduleReceipt, template: Template): Boolean {
        val created = genMutex.withLock { dao.insertNotionSchedule(receipt, template) }
        if (created) runGenerators()
        return created
    }

    internal suspend fun updateNotionScheduleActive(
        pageId: String,
        bookId: Long,
        name: String,
        active: Boolean,
        type: Int?,
        account: String?,
        frequency: Int?,
    ): NotionScheduleUpdate {
        val result = genMutex.withLock {
            db.withTransaction {
                dao.notionScheduleResult(pageId)?.let { return@withTransaction NotionScheduleUpdate.AlreadyProcessed(it) }
                if (dao.hasEntryWithAutoKey("notion:$pageId")) {
                    return@withTransaction NotionScheduleUpdate.Rejected("這一列已記成單筆，請新增一列操作")
                }
                val candidates = dao.templatesMatching(bookId, name, type, account, frequency)
                val template = when (candidates.size) {
                    0 -> return@withTransaction NotionScheduleUpdate.Rejected("目前帳本找不到符合的固定收支，請確認名稱與所填條件")
                    1 -> candidates.single()
                    else -> return@withTransaction NotionScheduleUpdate.Rejected("有多筆同名固定收支，請補上類型、帳戶或頻率")
                }
                val action = if (active) "恢復" else "暫停"
                val message = "已${action}固定收支「${template.name.take(100)}」"
                dao.insertNotionScheduleReceipt(NotionScheduleReceipt(pageId, message))
                if (template.active != active) {
                    dao.updateTemplate(templateWithActiveState(template, active, backfill = false, today = LocalDate.now()))
                }
                NotionScheduleUpdate.Applied(message)
            }
        }
        if (result is NotionScheduleUpdate.Applied && active) runGenerators()
        return result
    }

    /**
     * [G4] 打開或暫停固定收支。恢復時 backfill = false：暫停期間漏掉的期數跳過不記，
     * 從今天（含）以後的第一期接著產生；generatedCount 只會往前推，autoKey 不會撞號。
     */
    suspend fun setTemplateActive(id: Long, on: Boolean, backfill: Boolean) {
        genMutex.withLock {
            val cur = dao.template(id) ?: return
            dao.updateTemplate(templateWithActiveState(cur, on, backfill, LocalDate.now()))
        }
        runGenerators()
    }

    /**
     * [G4] 儲存固定收支的新增／編輯。
     * - 已產生過的範本改了頻率或開始日期：當成新的排程（新 id、從第 0 期算），已產生的紀錄保留；
     *   開始日期必須在上次產生之後，固定期數扣掉已經過的期數。
     * - updateFuture = true：把已提前產生、日期還沒到的紀錄一併改成新的金額、帳戶、分類（[FINAL] 只改還跟舊設定一樣的）。
     * - 產生進度（generatedCount、lastDay、active）一律以資料庫為準，不用畫面上的舊值蓋掉。
     * 成功回傳 null，失敗回傳要顯示的訊息。
     */
    suspend fun saveTemplateEdit(t: Template, updateFuture: Boolean): String? {
        val today = LocalDate.now().toEpochDay()
        genMutex.withLock {
            if (t.id == 0L) {
                dao.insertTemplate(t.copy(generatedCount = 0, lastDay = null))
            } else {
                val cur = dao.template(t.id) ?: return "這個固定收支已經刪除了"
                val reschedule = templateRescheduled(cur, t.freq, t.startDay)
                if (reschedule) {
                    val last = cur.lastDay
                    if (last != null && t.startDay <= last) return "開始日期要在上次產生（${shortDate(LocalDate.ofEpochDay(last))}）之後，才不會重複記帳"
                    if (t.maxCount > 0 && t.maxCount <= cur.generatedCount) return "期數要大於已經過的 ${cur.generatedCount} 期"
                }
                db.withTransaction {
                    // [FINAL] 金額跟帳戶一起改（金額以帳戶幣別計）；手動改過的紀錄不動
                    if (updateFuture) {
                        dao.updateFutureTemplateEntries(
                            cur.id, today,
                            oldType = cur.type, oldAmount = cur.amount, oldAcc = cur.accountId, oldTo = cur.toAccountId, oldCat = cur.categoryId,
                            type = t.type, amount = t.amount, acc = t.accountId, to = t.toAccountId, toAmount = t.toAmount, cat = t.categoryId,
                        )
                    }
                    if (reschedule) {
                        dao.insertTemplate(
                            t.copy(
                                id = 0, generatedCount = 0, lastDay = null, active = cur.active,
                                maxCount = if (t.maxCount > 0) t.maxCount - cur.generatedCount else 0,
                            ),
                        )
                        dao.deleteTemplate(cur.id)
                    } else {
                        dao.updateTemplate(t.copy(generatedCount = cur.generatedCount, lastDay = cur.lastDay, active = cur.active))
                    }
                }
            }
        }
        runGenerators()
        if (updateFuture) changed()
        return null
    }

    // ---------------- [G5] 分期編輯、貸款編輯與調整 ----------------

    /** [G5] 依 inst 的設定產生第 fromIndex+1 期起的紀錄（inst.id 必須已存在） */
    private suspend fun insertInstallmentEntries(inst: Installment, fromIndex: Int) {
        val amounts = Amortization.installmentAmounts(inst)
        val first = LocalDate.ofEpochDay(inst.firstDay)
        for (i in fromIndex until amounts.size) {
            dao.insertEntry(
                Entry(
                    bookId = inst.bookId,
                    type = EntryType.EXPENSE,
                    amount = amounts[i],
                    accountId = inst.accountId,
                    categoryId = inst.categoryId,
                    memberId = inst.memberId,
                    note = "${inst.name}（第${i + 1}/${amounts.size}期）",
                    epochDay = first.plusMonths(i.toLong()).toEpochDay(),
                    installmentId = inst.id,
                    period = i + 1,
                    autoKey = "inst:${inst.id}:$i",
                ),
            )
        }
    }

    /** [G5] 編輯分期時要保留的期數：日期在 today（含）以前的紀錄裡最大的期數；0 表示還沒有到期的 */
    fun installmentKeptPeriods(entries: List<Entry>, today: Long = LocalDate.now().toEpochDay()): Int =
        entries.filter { it.epochDay <= today }.maxOfOrNull { it.period } ?: 0

    /** [G5] 會改到每期金額或日期的欄位有沒有變 */
    fun installmentScheduleChanged(old: Installment, new: Installment): Boolean =
        old.total != new.total || old.periods != new.periods || old.annualRate != new.annualRate ||
            old.firstDay != new.firstDay || old.remainderFirst != new.remainderFirst

    /** [G5] 自動產生的備註「名稱（第 i/n 期）」跟著改名、改期數；使用者自己改過的備註只換開頭的名稱 */
    private fun renameInstallmentNote(note: String, period: Int, old: Installment, new: Installment): String = when {
        note == "${old.name}（第$period/${old.periods}期）" -> "${new.name}（第$period/${new.periods}期）"
        old.name.isNotEmpty() && old.name != new.name && note.startsWith(old.name) -> new.name + note.removePrefix(old.name)
        else -> note
    }

    /**
     * [G5] 編輯分期：
     * - 名稱、分類、信用卡：就地更新保留下來的期數（標籤、收據、手動改過的金額都保留）；
     *   [FINAL] 信用卡、分類只在這次有改、而且那一期還是原值時才改，在記帳頁手動改過的帳戶、分類不動。
     * - 總額、期數、利率、首期日期、零頭位置：已到期的期數（installmentKeptPeriods）保留原本的紀錄，
     *   之後的期數刪掉，依新設定從下一期起重新產生（期數不會少於已到期的期數）。
     * 回傳從第幾期起重新產生；沒有重產時為 null。
     */
    suspend fun updateInstallment(inst: Installment): Int? {
        val removedPhotos = mutableListOf<String>()
        val rebuiltFrom = db.withTransaction<Int?> {
            val old = dao.installment(inst.id) ?: return@withTransaction null
            val entries = dao.entriesOfInstallmentOnce(inst.id)
            val rebuild = installmentScheduleChanged(old, inst)
            val kept = if (rebuild) installmentKeptPeriods(entries) else Int.MAX_VALUE
            val upd = if (rebuild && inst.periods < kept) inst.copy(periods = kept) else inst
            dao.updateInstallment(upd)
            for (e in entries) {
                if (e.period > kept) {
                    e.invoiceNo?.let { dao.linkInvoice(it, null) }
                    removedPhotos += e.photoList
                    dao.deleteEntry(e.id)
                } else {
                    val note = renameInstallmentNote(e.note, e.period, old, upd)
                    // [FINAL] 只同步這次有改的信用卡／分類，而且只改還是原值的期數；在記帳頁手動改過的帳戶、分類保留
                    val acc = if (old.accountId != upd.accountId && e.accountId == old.accountId) upd.accountId else e.accountId
                    val cat = if (old.categoryId != upd.categoryId && e.categoryId == old.categoryId) upd.categoryId else e.categoryId
                    if (e.accountId != acc || e.categoryId != cat || e.note != note) {
                        dao.updateEntry(e.copy(accountId = acc, categoryId = cat, note = note))
                    }
                }
            }
            if (rebuild) insertInstallmentEntries(upd, kept)
            if (rebuild && kept < upd.periods) kept + 1 else null
        }
        removedPhotos.forEach { File(receiptsDir, it).delete() }
        changed()
        return rebuiltFrom
    }

    /** [G5] 還款計畫（不含調整）裡日期在 day 之前（不含 day）的最後一期；新增貸款選「不補記」時用 */
    fun loanPeriodsBefore(loan: Loan, day: LocalDate): tw.dailyledger.domain.ScheduleRow? =
        Amortization.loanSchedule(loan, emptyList()).lastOrNull { it.date.isBefore(day) }

    /** [G5] 最後已記帳那一期的日期；還沒記任何一期時為 null */
    fun loanLastRecordedDay(loan: Loan, events: List<LoanEvent>): LocalDate? =
        if (loan.generatedPeriods <= 0) null
        else Amortization.loanSchedule(loan, events).lastOrNull { it.period <= loan.generatedPeriods }?.date

    /** [G5] 調整能不能移除：提前還款已經記成轉帳的不行；生效日在最後已記帳那一期（含）以前的也不行 */
    fun loanEventRemovable(loan: Loan, events: List<LoanEvent>, e: LoanEvent): Boolean {
        if (e.done) return false
        val last = loanLastRecordedDay(loan, events) ?: return true
        return e.epochDay > last.toEpochDay()
    }

    /** [G5] 移除調整；已經套用到記好的期數就不移除，回傳 false */
    suspend fun removeLoanEvent(e: LoanEvent): Boolean = genMutex.withLock {
        val loan = dao.loan(e.loanId) ?: return@withLock false
        val events = dao.loanEventsOnce(loan.id)
        val cur = events.firstOrNull { it.id == e.id } ?: return@withLock true
        if (!loanEventRemovable(loan, events, cur)) return@withLock false
        dao.deleteLoanEvent(cur.id)
        true
    }

    /**
     * [G5] 編輯貸款資料：只改名稱、還款帳戶、分類（利息分類／支出分類），不影響攤還。
     * 已產生的紀錄不動，之後的期數用新設定。貸款帳戶的名稱跟舊名稱一樣時一起改名。
     */
    suspend fun updateLoanInfo(loanId: Long, name: String, payAccountId: Long, categoryId: Long?) {
        genMutex.withLock {
            val l = dao.loan(loanId) ?: return@withLock
            dao.updateLoan(l.copy(name = name, payAccountId = payAccountId, interestCategoryId = categoryId))
            if (l.loanAccountId != 0L && name != l.name) {
                dao.account(l.loanAccountId)?.takeIf { it.name == l.name }?.let { dao.updateAccount(it.copy(name = name)) }
            }
        }
        changed()
    }

    companion object {
        @Volatile
        private var instance: Repo? = null

        fun get(context: Context): Repo = instance ?: synchronized(this) {
            instance ?: Repo(context.applicationContext).also { instance = it }
        }
    }
}

internal fun templateWithActiveState(template: Template, active: Boolean, backfill: Boolean, today: LocalDate): Template {
    val generated = if (active && !template.active && !backfill) missedPeriods(template, today).nextIndex
        else template.generatedCount
    return template.copy(active = active, generatedCount = generated)
}

/** 刪除後暫存，用來復原（含原本的標籤） */
class DeletedEntry(val entry: Entry, val tagIds: List<Long>)

/** [G7] 刪除帳本前給確認框用的數量：會刪掉的紀錄、固定收支、分期、貸款、預算，以及會移到其他帳本的帳戶層級紀錄 */
data class BookDeletePlan(
    val entries: Int,
    val templates: Int,
    val installments: Int,
    val loans: Int,
    val budgets: Int,
    val moved: Int,
)

/** [G7] */
suspend fun Repo.bookDeletePlan(id: Long): BookDeletePlan = BookDeletePlan(
    entries = dao.countEntriesToDeleteOfBook(id),
    templates = dao.countTemplatesOfBook(id),
    installments = dao.countInstallmentsOfBook(id),
    loans = dao.loansOfBookOnce(id).size,
    budgets = dao.countBudgetsOfBook(id),
    moved = dao.countAccountLevelEntriesOfBook(id),
)

/** [G4] 固定收支從目前進度起、日期在某天之前的期數（暫停期間漏掉的、開始日期選在過去要補記的） */
class MissedPeriods(val count: Int, val first: LocalDate?, val last: LocalDate?, val nextIndex: Int)

/** [G4] 從 t.generatedCount 那一期起，往後數日期（遇假日調整後）早於 before 的期數；遵守固定期數與結束日期 */
fun missedPeriods(t: Template, before: LocalDate): MissedPeriods {
    val start = LocalDate.ofEpochDay(t.startDay)
    var n = t.generatedCount
    var first: LocalDate? = null
    var last: LocalDate? = null
    var guard = 0
    while (guard++ < 20000) {
        if (t.maxCount > 0 && n >= t.maxCount) break
        val scheduled = Recurrence.occurrence(start, t.freq, n)
        if (t.endDay != null && scheduled.toEpochDay() > t.endDay) break
        val actual = Recurrence.adjust(scheduled, t.holidayAdjust)
        if (!actual.isBefore(before)) break
        if (first == null) first = actual
        last = actual
        n++
    }
    return MissedPeriods(n - t.generatedCount, first, last, n)
}

/** [G4] 已產生過的固定收支改了頻率或開始日期（期數的日期整個變了，要當成新的排程） */
fun templateRescheduled(cur: Template, freq: Int, startDay: Long): Boolean =
    cur.generatedCount > 0 && (freq != cur.freq || startDay != cur.startDay)

// [FINAL] ---------------- 跨幣別股票交易：舊版沒換匯的交割轉帳／股利 ----------------

/** [FINAL] 入帳金額沒有換匯的跨幣別股票交易（資產頁提示用；不會自動改資料） */
fun Repo.unconvertedTrades(): Flow<List<StockTrade>> =
    combine(dao.allTrades(), dao.accounts(), dao.tradeLegs(), dao.tradeIncomes()) { trades, accs, legs, incomes ->
        tw.dailyledger.domain.unconvertedStockTrades(
            trades,
            accs.associate { it.id to it.currency },
            legs.associate { it.id to it.total },
            incomes.associate { it.id to it.total },
        )
    }

/** [FINAL] 重新換算的結果：done 筆已換算；missingRate 筆因為缺匯率跳過 */
data class ReconvertResult(val done: Int, val missingRate: Int)

/**
 * [FINAL] 使用者按下「重新換算」後才執行：用目前匯率重新產生這些交易的交割轉帳／股利（saveTrade），
 * 紀錄留在原本的帳本（不用目前帳本，免得移到別的帳本）。缺匯率的跳過，換了也一樣沒換匯。
 */
suspend fun Repo.reconvertTrades(list: List<StockTrade>): ReconvertResult {
    var done = 0
    var missing = 0
    val r = rates.value
    fun hasRate(c: String) = c == "TWD" || c in r
    for (item in list) {
        val t = dao.trade(item.id) ?: continue
        val invest = dao.account(t.accountId) ?: continue
        val target = t.cashAccountId?.let { dao.account(it) } ?: invest
        val mc = Stocks.marketCurrency(t.market, invest.currency)
        if (!hasRate(mc) || !hasRate(invest.currency) || !hasRate(target.currency)) {
            missing++
            continue
        }
        saveTrade(t, dao.tradeEntryBookId(t.id) ?: settings.bookId.value)
        done++
    }
    return ReconvertResult(done, missing)
}
