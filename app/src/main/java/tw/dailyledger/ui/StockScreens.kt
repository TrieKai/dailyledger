package tw.dailyledger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import tw.dailyledger.domain.Fx
import tw.dailyledger.domain.Stocks
import tw.dailyledger.domain.realizedBySell // [R3D]
import tw.dailyledger.domain.currencyInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import tw.dailyledger.AccountState
import tw.dailyledger.data.Account
import tw.dailyledger.data.AccountType
import tw.dailyledger.data.Markets
import tw.dailyledger.data.StockTrade
import tw.dailyledger.data.TradeType
import tw.dailyledger.formatMoney
import tw.dailyledger.net.Net
import tw.dailyledger.shortDate
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.roundToLong

@Composable
fun TradeEditScreen(accountId: Long, id: Long, market0: String, symbol0: String) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val account = lk.accounts[accountId]
    var loaded by remember { mutableStateOf(id == 0L) }
    var original by remember { mutableStateOf<StockTrade?>(null) }
    // [R2A] 表單用 rememberSaveable：轉螢幕、切深色模式、從券商 App 切回來（程序被回收）時輸入都還在。
    // filled = 已經把資料庫的值帶進表單，重建畫面時不要再蓋掉使用者改過的內容
    var filled by rememberSaveable { mutableStateOf(false) }
    var type by rememberSaveable { mutableIntStateOf(TradeType.BUY) }
    // [G6] 從帳戶頁新增（沒指定股票）時，預設用跟帳戶同幣別的市場（美元帳戶 → 美股）
    var market by rememberSaveable {
        mutableStateOf(
            if (id == 0L && symbol0.isBlank()) Markets.firstOrNull { it.currency == account?.currency }?.code ?: market0.ifBlank { "TW" }
            else market0.ifBlank { "TW" },
        )
    }
    var symbol by rememberSaveable { mutableStateOf(symbol0) }
    var name by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    var shares by rememberSaveable { mutableStateOf<Double?>(null) }
    var price by rememberSaveable { mutableStateOf<Double?>(null) }
    var fee by rememberSaveable { mutableStateOf<Long?>(null) }
    var tax by rememberSaveable { mutableStateOf<Long?>(null) }
    var amount by rememberSaveable { mutableStateOf<Long?>(null) }
    var ratio by rememberSaveable { mutableStateOf<Double?>(null) }
    var cashAccount by rememberSaveable { mutableStateOf(account?.settlementAccountId) }
    var dialog by rememberSaveable { mutableStateOf("") }
    var formKey by remember { mutableIntStateOf(0) }
    /** 成本／損益調整：true = 增加、false = 減少 */
    var plus by rememberSaveable { mutableStateOf(true) }
    /** [G6] 儲存／刪除進行中：擋連點（連點會存兩筆交易、多退一頁） */
    var saving by remember { mutableStateOf(false) }
    /** [R2A] 台股「查詢」進行中：停用按鈕、擋連按 */
    var querying by remember { mutableStateOf(false) }
    // [G6] 有沒有還沒存的修改：載入完成時記下一份，之後比對
    fun snapshot() = arrayListOf<Any?>(type, market, symbol.trim().uppercase(), name.trim(), day, shares, price, fee, tax, amount, ratio, cashAccount, plus)
    // [R2A] baseline 也要保存（ArrayList 與裡面的數字、字串都能放進 Bundle），重建後「放棄修改？」才判斷得對
    var baseline by rememberSaveable { mutableStateOf<ArrayList<Any?>?>(null) }
    // [R3D] 按過儲存、有欄位沒填好時，除了提示列，也在那個欄位下面直接標出來（填好就消失）
    var showErrors by rememberSaveable { mutableStateOf(false) }
    fun fieldErrors(): Map<String, String> = buildMap {
        if (symbol.isBlank()) put("symbol", "請輸入股票代號")
        when (type) {
            TradeType.BUY, TradeType.SELL -> {
                if ((shares ?: 0.0) <= 0) put("shares", "請輸入股數")
                if ((price ?: 0.0) <= 0) put("price", "請輸入成交價")
            }
            TradeType.DIVIDEND -> if ((amount ?: 0L) <= 0) put("amount", "請輸入股利金額")
            TradeType.STOCK_DIVIDEND -> if ((shares ?: 0.0) <= 0) put("shares", "請輸入配發股數")
            TradeType.SPLIT -> if ((ratio ?: 0.0) <= 0) put("ratio", "請輸入分割比例")
            TradeType.COST_ADJ, TradeType.PNL_ADJ -> if ((amount ?: 0L) <= 0) put("amount", "請輸入調整金額")
        }
    }

    LaunchedEffect(id) {
        if (id > 0) {
            repo.dao.trade(id)?.let { t ->
                original = t
                if (!filled) {
                    type = t.type
                    market = t.market
                    symbol = t.symbol
                    name = t.name
                    day = t.epochDay
                    shares = t.shares
                    price = t.price
                    fee = t.fee
                    tax = t.tax
                    amount = kotlin.math.abs(t.amount)
                    plus = t.amount >= 0
                    ratio = t.ratio
                    cashAccount = t.cashAccountId
                }
            }
            loaded = true
        } else if (symbol0.isNotBlank() && !filled) {
            name = repo.dao.allTradesOnce().lastOrNull { it.symbol == symbol0 && it.market == market0 }?.name.orEmpty()
        }
        filled = true
        if (baseline == null) baseline = snapshot()
    }
    if (!loaded || account == null) {
        // [R2A] 載入中也先畫標題列，不要閃一下沒有標題列的空白頁
        SubScreen(title = if (id == 0L) "新增交易" else "編輯交易") { }
        return
    }
    val dirty = baseline.let { it != null && it != snapshot() }
    // 儲存中按返回也要擋下來，否則存完會再退一頁
    BackHandler(enabled = saving || (dirty && dialog.isEmpty())) { if (!saving) dialog = "discard" }
    // [G6] 交易金額（成交價、手續費、交易稅、股利）都是市場幣別，例如美股是美元
    val mc = Stocks.marketCurrency(market, account.currency)
    val cashAcc = cashAccount?.let { lk.accounts[it] } ?: account
    /** 市場幣別跟帳戶幣別不同時，兩邊的金額都一定帶幣別符號 */
    val cross = mc != account.currency || mc != cashAcc.currency
    fun money(v: Long, c: String) = if (cross) moneyWithSymbol(v, c) else formatMoney(v, c)
    val curName = if (mc != lk.base || cross) "（${currencyInfo(mc).name}）" else ""
    val prefix = if (mc != lk.base || cross) currencyInfo(mc).symbol else ""

    val gross = ((shares ?: 0.0) * (price ?: 0.0) * 100).roundToLong()
    val total = when (type) {
        TradeType.BUY -> gross + (fee ?: 0L)
        TradeType.SELL -> gross - (fee ?: 0L) - (tax ?: 0L)
        TradeType.DIVIDEND -> amount ?: 0L
        TradeType.COST_ADJ, TradeType.PNL_ADJ -> (amount ?: 0L) * if (plus) 1 else -1
        else -> 0L
    }
    val errs = if (showErrors) fieldErrors() else emptyMap() // [R3D]

    SubScreen(
        title = if (id == 0L) "新增交易" else "編輯交易",
        onBack = {
            if (!saving) {
                if (dirty) dialog = "discard" else nav.popBackStack()
            }
        },
        actions = {
            if (id > 0) HeaderTextButton("刪除") { if (!saving) dialog = "delete" }
            HeaderTextButton("儲存") {
                if (saving) return@HeaderTextButton
                val err = when {
                    symbol.isBlank() -> "請輸入股票代號"
                    (type == TradeType.BUY || type == TradeType.SELL) && ((shares ?: 0.0) <= 0 || (price ?: 0.0) <= 0) -> "請輸入股數與價格"
                    type == TradeType.DIVIDEND && (amount ?: 0L) <= 0 -> "請輸入股利金額"
                    type == TradeType.STOCK_DIVIDEND && (shares ?: 0.0) <= 0 -> "請輸入配發股數"
                    type == TradeType.SPLIT && (ratio ?: 0.0) <= 0 -> "請輸入分割比例"
                    (type == TradeType.COST_ADJ || type == TradeType.PNL_ADJ) && (amount ?: 0L) <= 0 -> "請輸入調整金額"
                    else -> null
                }
                if (err != null) {
                    showErrors = true // [R3D] 欄位下面也標出來
                    UiMessages.show(err)
                    return@HeaderTextButton
                }
                val t = (original ?: StockTrade(accountId = accountId, market = market, symbol = symbol, name = name, type = type, epochDay = day)).copy(
                    market = market, symbol = symbol.trim().uppercase(), name = name.trim(), type = type, epochDay = day,
                    shares = shares ?: 0.0, price = price ?: 0.0, fee = fee ?: 0L, tax = tax ?: 0L, amount = total,
                    ratio = ratio ?: 1.0, cashAccountId = cashAccount ?: accountId,
                )
                saving = true
                scope.launch {
                    // [G6] 賣出股數不能超過當時的持股（多打一個 0、日期選錯時，不默默把整筆收入算成獲利）
                    val same = repo.dao.allTradesOnce().filter { it.accountId == accountId && it.market == t.market && it.symbol == t.symbol }
                    val before = firstOversell(same)
                    val after = firstOversell(same.filter { it.id != t.id || t.id == 0L } + t)
                    if (after != null && (before == null || after.first === t)) {
                        val (sell, held) = after
                        UiMessages.show(
                            if (sell === t) {
                                "賣出股數超過 ${shortDate(t.epochDay.toDate())} 當時的持股（${fmtShares(held)} 股）"
                            } else {
                                "這樣改之後，${shortDate(sell.epochDay.toDate())} 那筆賣出會超過當時的持股（${fmtShares(held)} 股）"
                            },
                            long = true,
                        )
                        saving = false
                        return@launch
                    }
                    repo.saveTrade(t, repo.settings.bookId.value)
                    nav.popBackStack()
                }
            }
        },
    ) { padding ->
        // [G6] 捲動位置放在 key 外面：查詢、試算後表單重建也不會跳回頂端
        val scroll = rememberScrollState()
        key(formKey) {
            Column(
                Modifier
                    .padding(padding)
                    .verticalScroll(scroll),
            ) {
                Spacer(Modifier.height(8.dp))
                FormRow("交易類型", TradeType.labels[type], onClick = { dialog = "type" })
                FormRow("市場", Markets.first { it.code == market }.label, onClick = { dialog = "market" })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // [G6] 代號用一般英數鍵盤（原本用密碼鍵盤，會跳出密碼管理員）
                    OutlinedTextField(
                        value = symbol,
                        onValueChange = { symbol = it.trim().take(12) },
                        label = { Text("股票代號") },
                        // [R3D] 沒填代號時欄位標紅並寫原因
                        isError = "symbol" in errs,
                        supportingText = if ("symbol" in errs) ({ Text(errs.getValue("symbol")) }) else null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            capitalization = KeyboardCapitalization.Characters,
                            autoCorrectEnabled = false,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                    if (market == "TW") {
                        TextButton(onClick = {
                            if (symbol.isBlank()) {
                                UiMessages.show("請先輸入股票代號")
                            } else if (!querying) {
                                querying = true
                                scope.launch {
                                    // [G6] 網路失敗跟「查不到代號」分開說
                                    runCatching { Net.twQuotes() }
                                        .onSuccess { quotes ->
                                            val q = quotes[symbol.trim()]
                                            if (q == null) {
                                                UiMessages.show("查不到這個代號")
                                            } else {
                                                name = q.first
                                                // [R2A] 說清楚帶入了什麼：成交價是自動填的收盤價，要記得核對
                                                if (price == null) {
                                                    price = q.second
                                                    UiMessages.show("已帶入「${q.first}」，成交價先填最近收盤價 ${fmtPrice(q.second)}，請核對實際成交價", long = true)
                                                } else {
                                                    UiMessages.show("已帶入名稱「${q.first}」")
                                                }
                                                formKey++
                                            }
                                        }
                                        .onFailure {
                                            // 離開頁面時查詢被取消，不要在別的畫面跳出網路錯誤
                                            if (it !is kotlin.coroutines.cancellation.CancellationException) UiMessages.show("無法取得台股報價，請檢查網路後再試")
                                        }
                                    querying = false
                                }
                            }
                        }, enabled = !querying, modifier = Modifier.padding(end = 8.dp)) {
                            // [R2A] 進行中顯示轉圈，TalkBack 唸「查詢中」
                            if (querying) {
                                CircularProgressIndicator(
                                    Modifier
                                        .size(16.dp)
                                        .semantics { contentDescription = "查詢中" },
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Text("查詢")
                            }
                        }
                    }
                }
                FormText("名稱", name, { name = it })
                FormRow("日期", shortDate(day.toDate()), onClick = { pickDate(context, day.toDate()) { day = it.toEpochDay() } })
                when (type) {
                    TradeType.BUY, TradeType.SELL -> {
                        DecimalField("股數", shares, { shares = it }, "股")
                        errs["shares"]?.let { FieldError(it) } // [R3D]
                        DecimalField("成交價$curName", price, { price = it })
                        errs["price"]?.let { FieldError(it) } // [R3D]
                        MoneyField("手續費$curName", fee, { fee = it }, prefix = prefix)
                        if (type == TradeType.SELL) MoneyField("交易稅$curName", tax, { tax = it }, prefix = prefix)
                        if (market == "TW") {
                            // [R3D] 代號 00 開頭是 ETF，證交稅用 0.1%；按鈕寫出這次實際用的費率（費率請依券商、財政部最新規定核對）
                            val etf = symbol.trim().startsWith("00")
                            val taxRate = if (etf) 0.001 else 0.003
                            TextButton(onClick = {
                                val g = gross / 100.0
                                fee = max(20.0, Math.floor(g * 0.001425)).roundToLong() * 100
                                if (type == TradeType.SELL) tax = Math.floor(g * taxRate).roundToLong() * 100
                                formKey++
                            }, modifier = Modifier.padding(horizontal = 8.dp)) {
                                Text(
                                    if (type == TradeType.SELL) {
                                        "用台股一般費率試算（手續費 0.1425%、${if (etf) "ETF 證交稅 0.1%" else "證交稅 0.3%"}）"
                                    } else {
                                        "用台股一般費率試算（手續費 0.1425%）"
                                    },
                                )
                            }
                        }
                        Text(
                            (if (type == TradeType.BUY) "總成本 " else "淨收入 ") + money(total, mc),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (cashAcc.currency != mc) 0.dp else 16.dp),
                        )
                        // [G6] 交割帳戶幣別不同（例如台幣交割買美股）：說清楚會從哪個帳戶扣多少
                        if (cashAcc.currency != mc) {
                            Text(
                                (if (type == TradeType.BUY) "從「${cashAcc.name}」扣 約 " else "存入「${cashAcc.name}」約 ") +
                                    money(Fx.convert(total, mc, cashAcc.currency, lk.rates), cashAcc.currency) + "（用目前匯率換算）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 16.dp),
                            )
                        }
                    }
                    TradeType.DIVIDEND -> {
                        MoneyField(
                            "股利金額（實際入帳" + (if (curName.isNotEmpty()) "，${currencyInfo(mc).name}" else "") + "）",
                            amount,
                            { amount = it },
                            prefix = prefix,
                        )
                        errs["amount"]?.let { FieldError(it) } // [R3D]
                        if (cashAcc.currency != mc && (amount ?: 0L) > 0) {
                            Text(
                                "存入「${cashAcc.name}」約 " + money(Fx.convert(amount ?: 0L, mc, cashAcc.currency, lk.rates), cashAcc.currency) + "（用目前匯率換算）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                    }
                    TradeType.STOCK_DIVIDEND -> {
                        DecimalField("配發股數", shares, { shares = it }, "股")
                        errs["shares"]?.let { FieldError(it) } // [R3D]
                    }
                    TradeType.COST_ADJ, TradeType.PNL_ADJ -> {
                        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf(true, false).forEach { p ->
                                RadioChoice(if (p) "增加" else "減少", plus == p) { plus = p }
                            }
                        }
                        MoneyField((if (type == TradeType.COST_ADJ) "調整的成本金額" else "調整的損益金額") + curName, amount, { amount = it }, prefix = prefix)
                        errs["amount"]?.let { FieldError(it) } // [R3D]
                        Text(
                            if (type == TradeType.COST_ADJ) {
                                "只改變持股的總成本（依股數分攤到各批），不會動到現金。例如券商退還手續費、或要把成本改成跟券商對帳單一致。"
                            } else {
                                "只改變已實現損益，不會動到持股與現金。例如補記券商另外結算的損益。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    TradeType.SPLIT -> {
                        DecimalField("比例（新股數 ÷ 舊股數）", ratio, { ratio = it })
                        errs["ratio"]?.let { FieldError(it) } // [R3D]
                        Text(
                            "例如 1 股拆成 4 股填 4；10 股合併成 1 股填 0.1",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
                if (type == TradeType.BUY || type == TradeType.SELL || type == TradeType.DIVIDEND) {
                    FormRow(
                        if (type == TradeType.DIVIDEND) "入帳帳戶" else "交割帳戶",
                        cashAccount?.takeIf { it != accountId }?.let { lk.accounts[it]?.name } ?: "${account.name}（投資帳戶本身）",
                        onClick = { dialog = "cash" },
                    )
                }
                Spacer(Modifier.height(40.dp))
            }
        }
    }

    when (dialog) {
        "type" -> SelectDialog("交易類型", TradeType.labels.indices.toList(), { TradeType.labels[it] }, { dialog = "" }, isSelected = { it == type }) {
            type = it
            dialog = ""
        }
        "market" -> SelectDialog("市場", Markets, { "${it.label}（${it.currency}）" }, { dialog = "" }, isSelected = { it.code == market }) {
            market = it.code
            dialog = ""
        }
        // [R2A] 標題跟欄位同名、勾出目前選擇；不列信用卡、借入／貸款（交割、股利入帳不會用負債帳戶），
        // 但目前已選的帳戶一定留在清單裡，舊資料也看得到是哪一個
        "cash" -> SelectDialog(
            if (type == TradeType.DIVIDEND) "入帳帳戶" else "交割帳戶",
            listOf<Account?>(null) + lk.accounts.values.filter {
                it.id != accountId && it.type != AccountType.INVEST &&
                    ((!it.archived && !AccountType.isLiability(it.type)) || it.id == cashAccount)
            },
            { it?.name ?: "${account.name}（投資帳戶本身）" },
            { dialog = "" },
            leading = { it?.emoji ?: account.emoji },
            isSelected = { (it?.id ?: accountId) == (cashAccount ?: accountId) },
        ) {
            cashAccount = it?.id ?: accountId
            dialog = ""
        }
        "delete" -> ConfirmDialog(if (name.isBlank()) "刪除這筆 $symbol 交易？" else "刪除這筆 $symbol $name 交易？", "相關的轉帳／股利紀錄也會一起刪除。", onConfirm = {
            if (!saving) {
                saving = true
                scope.launch {
                    // [R3D] 刪掉的是這檔在這個帳戶的最後一筆交易：持股頁已經空了，連持股頁一起關掉，回到帳戶詳細
                    val t0 = original
                    val last = t0 != null && repo.dao.allTradesOnce().none {
                        it.id != t0.id && it.accountId == t0.accountId && it.market == t0.market && it.symbol == t0.symbol
                    }
                    repo.deleteTrade(id)
                    val prev = nav.previousBackStackEntry
                    val fromStockPage = t0 != null && prev?.destination?.route == STOCK_ROUTE &&
                        prev.arguments?.getLong("account") == t0.accountId &&
                        prev.arguments?.getString("market") == t0.market &&
                        prev.arguments?.getString("symbol") == t0.symbol
                    if (last && fromStockPage) {
                        UiMessages.show("已刪除，這檔已經沒有交易紀錄")
                        if (!nav.popBackStack(STOCK_ROUTE, inclusive = true)) nav.popBackStack()
                    } else {
                        nav.popBackStack()
                    }
                }
            }
        }, onDismiss = { dialog = "" })
        "discard" -> ConfirmDialog(
            if (id == 0L) "放棄這筆交易？" else "放棄修改？",
            "剛才輸入的內容不會儲存。",
            confirmLabel = "放棄",
            onConfirm = { nav.popBackStack() },
            onDismiss = { dialog = "" },
        )
    }
}

@Composable
fun StockDetailScreen(accountId: Long, market: String, symbol: String) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    // [R3D] null = 還在載入：讀到之前只畫標題列，不要先閃「沒有持股資料」或錯的數字
    val statesOrNull by rememberFlow<List<AccountState>?>(null) { repo.accountStates() }
    val tradesOrNull by rememberFlow<List<StockTrade>?>(null) { repo.dao.allTrades() }
    val pricesOrNull by rememberFlow<List<tw.dailyledger.data.StockPrice>?>(null) { repo.dao.prices() }
    val states = statesOrNull
    val trades = tradesOrNull
    val prices = pricesOrNull
    if (states == null || trades == null || prices == null) {
        SubScreen(title = symbol) { }
        return
    }
    val mine = trades.filter { it.accountId == accountId && it.market == market && it.symbol == symbol }.sortedByDescending { it.epochDay }
    if (mine.isEmpty()) {
        // [R3D] 這檔已經沒有交易（最後一筆被刪掉、或改到別的代號）：自動回上一頁，不要停在只剩按鈕的空白頁。
        // 只在這一頁還在最上層時才返回（避免跟交易編輯頁的刪除流程重複退頁）
        LaunchedEffect(accountId, market, symbol) {
            val top = nav.currentBackStackEntry
            if (top?.destination?.route == STOCK_ROUTE && top.arguments?.getLong("account") == accountId &&
                top.arguments?.getString("market") == market && top.arguments?.getString("symbol") == symbol
            ) {
                UiMessages.show("這檔已經沒有交易紀錄")
                nav.popBackStack()
            }
        }
        SubScreen(title = symbol) { }
        return
    }
    // [R3D] 每筆賣出的已實現損益（市場幣別），交易紀錄逐筆顯示
    val sellPnl = remember(trades, accountId, market, symbol) { Stocks.realizedBySell(mine) }
    val st = states.firstOrNull { it.account.id == accountId }
    val hv = st?.holdings?.firstOrNull { it.holding.market == market && it.holding.symbol == symbol }
    val h = hv?.holding ?: tw.dailyledger.domain.Stocks.holdings(mine).firstOrNull()
    val cur = Markets.firstOrNull { it.code == market }?.currency ?: "TWD"
    val price = prices.firstOrNull { it.market == market && it.symbol == symbol }
    var showPrice by remember { mutableStateOf(false) }
    // [G6] 資產頁的「隱藏金額」也套用到持股詳細
    val hide = rememberHideAmounts()
    fun m(s: String) = maskMoney(hide, s)
    val acct = st?.account ?: lk.accounts[accountId]
    val acctCur = acct?.currency ?: cur

    SubScreen(
        title = "$symbol ${h?.name.orEmpty()}",
        actions = { if (hide) HeaderTextButton("顯示金額") { repo.settings.hideAmounts.value = false } },
        fab = { AddFab("新增交易") { nav.navigate(Routes.trade(accountId, market = market, symbol = symbol)) } },
    ) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Column(Modifier.padding(16.dp)) {
                    if (h != null) {
                        // [G6] 沒有現價就不算市值與未實現損益（顯示「—」），不要把成本當市值、顯示綠色 +0
                        val mv = price?.let { (h.shares * it.price * 100).roundToLong() }
                        val un = mv?.minus(h.cost)
                        val plain = MaterialTheme.colorScheme.onSurface
                        val muted = MaterialTheme.colorScheme.onSurfaceVariant
                        // [R2A] 報酬率 = 未實現損益 ÷ 剩餘持股的總成本
                        val pct = un?.takeIf { h.cost > 0 }?.let { it * 100.0 / h.cost }
                        // [R2A] 主數字：市值、未實現損益（附報酬率）放大放第一列；其他是兩欄的次要數字
                        Row {
                            StockStat("市值", mv?.let { m(formatMoney(it, cur)) } ?: "—", if (mv == null) muted else plain, Modifier.weight(1f), big = true)
                            StockStat(
                                "未實現損益",
                                un?.let { m((if (it > 0) "+" else "") + formatMoney(it, cur)) } ?: "—",
                                if (un == null || hide) muted else gainColor(un),
                                Modifier.weight(1f),
                                big = true,
                                sub = pct?.let { "報酬率 " + m("%+.2f%%".format(it)) },
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Row {
                            StockStat("持股", if (hide) MoneyMask else fmtShares(h.shares) + " 股", plain, Modifier.weight(1f))
                            StockStat("平均成本", priceLabel(h.avgCost, cur), plain, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row {
                            StockStat("現價", price?.let { priceLabel(it.price, cur) } ?: "—", if (price == null) muted else plain, Modifier.weight(1f))
                            // [G6] 剩餘持股的總成本，方便跟券商對帳單的「成本」對帳
                            StockStat("總成本", m(formatMoney(h.cost, cur)), plain, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row {
                            StockStat(
                                "已實現損益",
                                m((if (h.realized > 0) "+" else "") + formatMoney(h.realized, cur)),
                                if (hide) muted else gainColor(h.realized),
                                Modifier.weight(1f),
                            )
                            StockStat("累計股利", m(formatMoney(h.dividends, cur)), plain, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            buildList {
                                add("成本以先進先出計算")
                                if (price == null) add("還沒有現價，資產頁暫時用成本估算市值")
                                // [G6] 市場幣別跟帳戶幣別不同（例如台幣帳戶買美股）時，說清楚上面是哪個幣別
                                if (cur != acctCur) {
                                    add("以上金額都是${currencyInfo(cur).name}（$cur）")
                                    hv?.let { add("換成${currencyInfo(acctCur).name}約 ${m(moneyWithSymbol(it.marketValue, acctCur))}，計入「${acct?.name.orEmpty()}」") }
                                }
                            }.joinToString("；"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { showPrice = true }) {
                        // [R2A] 日期格式跟其他地方一致（2026/11/17，不用 2026-11-17）
                        Text(if (price == null) "設定現價" else "手動修改現價（${shortDate(java.time.Instant.ofEpochMilli(price.updatedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate())} 更新）")
                    }
                }
            }
            item { SectionTitle("交易紀錄") }
            items(mine, key = { it.id }) { t ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { nav.navigate(Routes.trade(accountId, t.id, market, symbol)) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(TradeType.labels[t.type], style = MaterialTheme.typography.bodyLarge)
                        Text(
                            shortDate(t.epochDay.toDate()) + when (t.type) {
                                TradeType.BUY, TradeType.SELL ->
                                    if (hide) " · 成交價 ${priceLabel(t.price, cur)}" else " · ${fmtShares(t.shares)} 股 @ ${priceLabel(t.price, cur)}"
                                TradeType.STOCK_DIVIDEND -> " · 配發 ${if (hide) MoneyMask else fmtShares(t.shares)} 股"
                                TradeType.SPLIT -> " · 比例 ${t.ratio}"
                                TradeType.COST_ADJ -> " · 只調整成本"
                                TradeType.PNL_ADJ -> " · 只調整已實現損益"
                                else -> ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // [R3D] 金額用現金流向的寫法（買進付出「-」、賣出和股利收入「+」），賣出另外寫這筆的已實現損益，
                    // 可以逐筆對券商對帳單
                    if (t.amount != 0L) {
                        Column(horizontalAlignment = Alignment.End) {
                            val (shown, spoken) = tradeAmountLabel(t, cur)
                            Text(
                                m(shown),
                                style = MaterialTheme.typography.titleSmall,
                                color = if (t.type == TradeType.PNL_ADJ && !hide) gainColor(t.amount) else MaterialTheme.colorScheme.onSurface,
                                modifier = if (hide) Modifier else Modifier.semantics { contentDescription = spoken },
                            )
                            if (t.type == TradeType.SELL) {
                                sellPnl[t.id]?.let { pnl ->
                                    Text(
                                        "損益 " + m((if (pnl > 0) "+" else "") + formatMoney(pnl, cur)),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (hide) MaterialTheme.colorScheme.onSurfaceVariant else gainColor(pnl),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showPrice) {
        var v by remember { mutableStateOf(price?.price) }
        // [R3D] 沒填或填 0 時不能存；有自動報價來源的市場，說清楚之後更新股價會蓋掉手動價
        val valid = (v ?: 0.0) > 0
        val autoQuote = market == "TW" || Net.avSymbol(market, symbol) != null
        AlertDialog(
            onDismissRequest = { showPrice = false },
            title = { Text("現價") },
            text = {
                Column {
                    DecimalField("每股價格（${currencyInfo(cur).name}）", v, { v = it })
                    if (autoQuote) {
                        Text(
                            "之後按「更新股價」取得報價時，會改成自動取得的價格。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = {
                    val p = v
                    if (p != null && p > 0) {
                        showPrice = false
                        // 存檔放在 repo.scope：按完馬上離開這頁也會存好
                        repo.scope.launch {
                            repo.setManualPrice(market, symbol, h?.name.orEmpty(), p)
                            UiMessages.show("已更新現價")
                        }
                    }
                }) { Text("儲存") }
            },
            dismissButton = { TextButton(onClick = { showPrice = false }) { Text("取消") } },
        )
    }
}

// ---------------- [G6] ----------------

/**
 * [G6] 持股詳細的數字格：可以換到第二行、放不下時顯示「…」，不會把尾數直接切掉看成較小的數字。
 * [R2A] big = 主數字（市值、未實現損益）；sub = 主數字下面的補充（報酬率）；標題與數字合併成一段給 TalkBack 唸
 */
@Composable
private fun StockStat(label: String, value: String, color: Color, modifier: Modifier = Modifier, big: Boolean = false, sub: String? = null) {
    Column(modifier.padding(end = 4.dp).semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = if (big) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyLarge,
            fontWeight = if (big) FontWeight.Bold else FontWeight.Normal,
            color = color,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (sub != null) Text(sub, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

/** [G6] 一定帶幣別符號的金額（市場幣別跟帳戶幣別不同時，每個金額都要看得出是哪種錢） */
fun moneyWithSymbol(v: Long, currency: String): String =
    (if (v < 0) "-" else "") + currencyInfo(currency).symbol + formatMoney(kotlin.math.abs(v))

/** [G6] 依時間順序走一遍持股，找出第一筆「賣出股數超過當時持股」的賣出；回傳（那筆交易, 當時持股） */
private fun firstOversell(trades: List<StockTrade>): Pair<StockTrade, Double>? {
    var held = 0.0
    for (t in trades.sortedWith(compareBy({ it.epochDay }, { it.createdAt }))) {
        when (t.type) {
            TradeType.BUY, TradeType.STOCK_DIVIDEND -> held += t.shares
            TradeType.SELL -> {
                if (t.shares > held + 1e-6) return t to held
                held -= t.shares
            }
            TradeType.SPLIT -> if (t.ratio > 0) held *= t.ratio
        }
    }
    return null
}


// ---------------- [R3D] ----------------

/** [R3D] 持股詳細的路由（跟 LedgerApp.kt 的 screen 宣告一致），刪完最後一筆交易時連持股頁一起關掉用 */
private const val STOCK_ROUTE = "stock/{account}/{market}/{symbol}"

/** [R3D] 欄位下面的錯誤說明（對齊輸入框的說明文字位置） */
@Composable
private fun FieldError(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(start = 32.dp, end = 16.dp, bottom = 4.dp),
    )
}

/**
 * [R3D] 交易紀錄的金額：用現金流向的寫法，跟券商對帳單的應收／應付對得起來。
 * 回傳（畫面上顯示的文字, TalkBack 唸的文字）；amount 都是市場幣別。
 */
private fun tradeAmountLabel(t: StockTrade, cur: String): Pair<String, String> {
    val abs = formatMoney(kotlin.math.abs(t.amount), cur)
    val up = t.amount > 0
    return when (t.type) {
        TradeType.BUY -> "-$abs" to "付出 $abs"
        TradeType.SELL -> "+$abs" to "收入 $abs"
        TradeType.DIVIDEND -> "+$abs" to "股利收入 $abs"
        TradeType.COST_ADJ -> "成本 ${if (up) "+" else "-"}$abs" to "成本${if (up) "增加" else "減少"} $abs"
        TradeType.PNL_ADJ -> "損益 ${if (up) "+" else "-"}$abs" to "已實現損益${if (up) "增加" else "減少"} $abs"
        else -> formatMoney(t.amount, cur).let { it to it }
    }
}
