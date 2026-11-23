package tw.dailyledger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.saveable.rememberSaveable
import tw.dailyledger.dayLabel
import tw.dailyledger.domain.Fx
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Clear
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
// [R3D]
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import tw.dailyledger.domain.Holding
import tw.dailyledger.domain.Stocks
import tw.dailyledger.Repo
import tw.dailyledger.AccountState
import tw.dailyledger.data.Account
import tw.dailyledger.data.AccountType
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import tw.dailyledger.data.StockTrade
import tw.dailyledger.reconvertTrades
import tw.dailyledger.unconvertedTrades
import tw.dailyledger.domain.Currencies
import tw.dailyledger.domain.currencyInfo
import tw.dailyledger.formatMoney
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.min

@Composable
fun AccountsScreen() {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    // null = 還在載入（不要閃一下「還沒有帳戶」）
    val statesOrNull by rememberFlow<List<AccountState>?>(null) { repo.accountStates() }
    val states = statesOrNull.orEmpty()
    val hide by repo.settings.hideAmounts.flow.collectAsStateWithLifecycle()
    var showArchived by remember { mutableStateOf(false) }
    var ordering by remember { mutableStateOf(false) }
    // [R3C] 資產／負債／缺匯率改用 AssetSummary.kt 的共用算法（報表›資產也用同一個，兩頁數字一定一樣）
    val summary = assetSummary(states, lk)
    val counted = summary.counted
    val assets = summary.assets
    val debts = summary.debts
    // [R2A] 載入中頁首先顯示「—」，不要先閃淨資產 0 再跳成實際數字
    fun money(v: Long, cur: String = lk.base) = if (hide) "＊＊＊＊" else if (statesOrNull == null) "—" else formatMoney(v, cur)
    // [R2A] 淨資產是用哪一天的股價／匯率算的；有持股時可以直接在這裡更新股價
    val lastPrice by repo.settings.lastPriceUpdate.flow.collectAsStateWithLifecycle()
    val lastRate by repo.settings.lastRateUpdate.flow.collectAsStateWithLifecycle()
    val refreshing by StockRefresh.running.collectAsStateWithLifecycle()
    val hasHoldings = counted.any { it.holdings.isNotEmpty() }
    val usesRates = counted.any { st -> st.account.currency != lk.base || st.holdings.any { it.currency != st.account.currency } }
    // [R3C] 股價從沒更新過也算過期；匯率超過 3 天（或從沒更新過）沒更新也提示
    val nowMs = System.currentTimeMillis()
    val priceStale = hasHoldings && (lastPrice <= 0 || nowMs - lastPrice > 24 * 3600_000L)
    val rateStale = usesRates && (lastRate <= 0 || nowMs - lastRate > 3 * 24 * 3600_000L)
    val visible = states.filter { showArchived || !it.account.archived }
    val groups = visible.groupBy { it.account.type }.toSortedMap()
    val archivedCount = states.count { it.account.archived }
    // [G6] 缺匯率時 Fx.convert 會暫用 1:1，在頁首下面提醒（[R3C] 算法移到 assetSummary）
    val missingRates = summary.missingRates
    // [FINAL] 舊版存的跨幣別股票交易：交割轉帳／股利沒有換匯。不自動改，提示使用者按下後才重新換算
    val unconverted by rememberFlow(emptyList<StockTrade>()) { repo.unconvertedTrades() }
    var confirmReconvert by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "header") {
            HeaderBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("淨資產", color = onHeaderVariantColor(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    HeaderTextButton(if (hide) "顯示金額" else "隱藏金額") { repo.settings.hideAmounts.value = !hide }
                    // [R3C] 排序是動作：從導覽膠囊列移到頁首；新增改用圖示按鈕，TalkBack 唸「新增帳戶」、長按顯示文字。
                    // 兩個都用 48dp 圖示按鈕，大字級時頁首也放得下
                    HeaderIcon(SwapVertIcon, "帳戶排序") { ordering = true }
                    HeaderIcon(Icons.Filled.Add, "新增帳戶") { nav.navigate(Routes.accountEdit()) }
                }
                Text(money(summary.net), color = onHeaderColor(), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.padding(bottom = 8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("資產", color = onHeaderVariantColor(), style = MaterialTheme.typography.labelMedium)
                        Text(money(assets), color = onHeaderColor(), style = MaterialTheme.typography.titleMedium)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("負債", color = onHeaderVariantColor(), style = MaterialTheme.typography.labelMedium)
                        Text(money(abs(debts)), color = onHeaderColor(), style = MaterialTheme.typography.titleMedium)
                    }
                }
                // [R2A] 股價／匯率的資料時間；超過一天加警示圖示，有持股時旁邊可以直接更新股價
                // [R3C] 從沒更新過也寫出來；匯率超過 3 天沒更新也加警示，旁邊的「更新匯率」到匯率與股價頁（進去會自動更新）
                val timeNote = buildList {
                    if (hasHoldings) add(if (lastPrice > 0) "股價 ${updateTimeLabel(lastPrice, withTime = true)} 更新" else "股價還沒更新過")
                    if (usesRates) add(if (lastRate > 0) "匯率 ${updateTimeLabel(lastRate, withTime = false)} 更新" else "匯率還沒更新過")
                }.joinToString("・")
                if (statesOrNull != null && (hasHoldings || timeNote.isNotEmpty())) {
                    Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (priceStale || rateStale) {
                            // 「還沒更新過」旁邊的文字已經寫了，圖示只唸過期的部分，不重複
                            val staleNote = listOfNotNull(
                                if (priceStale && lastPrice > 0) "股價超過一天沒更新" else null,
                                if (rateStale && lastRate > 0) "匯率超過三天沒更新" else null,
                            ).joinToString("、").ifEmpty { null }
                            Icon(Icons.Filled.Warning, contentDescription = staleNote, tint = onHeaderColor(), modifier = Modifier.padding(end = 6.dp).size(16.dp))
                        }
                        Text(timeNote, color = onHeaderVariantColor(), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                        if (rateStale) {
                            TextButton(onClick = { nav.navigate("settings/currency") }) {
                                Text("更新匯率", color = onHeaderColor(), fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (hasHoldings) {
                            TextButton(onClick = { StockRefresh.start(repo) }, enabled = !refreshing) {
                                if (refreshing) {
                                    CircularProgressIndicator(Modifier.size(16.dp), color = onHeaderColor(), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(if (refreshing) "更新中…" else "更新股價", color = onHeaderColor(), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
        if (missingRates.isNotEmpty()) {
            // [R3C] 提示列抽成 MissingRatesNotice（AssetSummary.kt），報表›資產用同一個
            item(key = "missingRates") { MissingRatesNotice(missingRates) { nav.navigate("settings/currency") } }
        }
        // [FINAL] 跨幣別股票交易用的是舊算法：交割金額沒換匯
        if (unconverted.isNotEmpty()) {
            item(key = "unconvertedTrades") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = "重新換算") { confirmReconvert = true }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "有 ${unconverted.size} 筆跨幣別股票交易用的是舊算法，交割金額沒換匯，投資帳戶現金和交割帳戶餘額會對不上。點這裡用目前匯率重新換算。",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        item(key = "links") {
            LazyRow(
                // [R2A] minTouch 讓膠囊外框變 48dp，上下內距相應縮小，列高與原本相同
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // [R2A] 觸控區補到 48dp（外觀不變）
                item { Pill("信用卡分期", icon = CreditCardIcon, minTouch = true) { nav.navigate("installments") } }
                item { Pill("貸款", icon = Icons.Filled.Home, minTouch = true) { nav.navigate("loans") } }
                item { Pill("匯率與股價", icon = TrendingUpIcon, minTouch = true) { nav.navigate("settings/currency") } }
                // [R3C] 「排序」移到頁首（HeaderIcon），這一列只放導覽
            }
        }
        if (statesOrNull != null) {
            if (states.isEmpty()) {
                item(key = "empty") { EmptyHint("還沒有帳戶", "現金、銀行、信用卡都可以記", "新增帳戶") { nav.navigate(Routes.accountEdit()) } }
            } else if (visible.isEmpty()) {
                item(key = "empty") { EmptyHint("帳戶都已停用", "打開最下面的「顯示停用帳戶」就能看到") }
            }
        }
        groups.forEach { (type, list) ->
            item(key = "g$type") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        // [R2A] 類型分組是介面框架，不用 emoji 當圖示；TalkBack 當成標題（連小計一起唸）
                        .semantics(mergeDescendants = true) { heading() }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(AccountType.labels[type], style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    Text(
                        // 跟頁首淨資產同一個條件：停用、不計入資產的帳戶不加進小計
                        money(list.filter { !it.account.archived && !it.account.excludeFromTotal }.sumOf { lk.toBase(it.balance, it.account.currency) }),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            items(list, key = { it.account.id }) { st -> AccountRow(st, hide) { nav.navigate(Routes.account(st.account.id)) } }
        }
        if (archivedCount > 0) {
            item(key = "showArchived") {
                SwitchRow(ArchiveIcon, "顯示停用帳戶", "共 $archivedCount 個停用帳戶", showArchived) { showArchived = it }
            }
        }
    }
    if (ordering) {
        val accs = states.map { it.account }.filter { !it.archived }.sortedWith(compareBy({ it.type }, { it.sortOrder }, { it.id }))
        ReorderDialog(
            "帳戶排序",
            accs.map { ReorderItem(it.id, it.name, it.emoji, it.color, group = AccountType.labels[it.type]) },
            hint = "帳戶依類型分組，可以在同一組裡上下拖曳；記帳時選帳戶也是這個順序。",
            onDismiss = { ordering = false },
        ) { ids -> repo.scope.launch { repo.reorder(ids, repo.dao::setAccountOrder) } }
    }
    // [FINAL] 使用者確認後才改資料：用目前匯率重新產生交割轉帳／股利
    if (confirmReconvert) {
        val list = unconverted
        ConfirmDialog(
            title = "重新換算 ${list.size} 筆股票交易？",
            text = "這幾筆交易的成交價是市場幣別（例如美股是美元），但交割轉帳或股利是用舊算法記的，沒有換成帳戶的幣別。\n" +
                "重新換算會用目前的匯率重新產生這幾筆的交割轉帳和股利，交割帳戶的餘額會跟著改變。換算後請對照銀行對帳單，有差額再到明細調整。\n" +
                "如果有交易當初是用帳戶的幣別輸入成交價，請先到那筆股票交易把成交價改成市場幣別，再回來換算。",
            confirmLabel = "重新換算",
            destructive = false,
            onConfirm = {
                repo.scope.launch {
                    val r = repo.reconvertTrades(list)
                    UiMessages.show(
                        when {
                            r.missingRate > 0 && r.done > 0 -> "已重新換算 ${r.done} 筆；${r.missingRate} 筆缺匯率，請先更新匯率"
                            r.missingRate > 0 -> "缺匯率，沒辦法換算，請先更新匯率"
                            else -> "已重新換算 ${r.done} 筆股票交易"
                        },
                    )
                }
            },
            onDismiss = { confirmReconvert = false },
        )
    }
}

@Composable
private fun AccountRow(st: AccountState, hide: Boolean, onClick: () -> Unit) {
    val a = st.account
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Badge(a.emoji, a.color)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.name + if (a.archived) "（停用）" else "", style = MaterialTheme.typography.bodyLarge)
            val sub = buildList {
                if (a.currency != tw.dailyledger.MoneyFormat.baseCurrency) add(currencyInfo(a.currency).name)
                if (a.type == AccountType.CREDIT && a.dueDay > 0) add("每月 ${a.dueDay} 日繳款")
                if (a.type == AccountType.INVEST && st.holdings.isNotEmpty()) add("持股 ${st.holdings.size} 檔")
                if (a.excludeFromTotal) add("不計入資產")
            }.joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            if (hide) "＊＊＊＊" else formatMoney(st.balance, a.currency),
            style = MaterialTheme.typography.titleMedium,
            color = if (st.balance < 0) expenseColor() else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun AccountEditScreen(id: Long) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(id == 0L) }
    // [G6] 表單用 rememberSaveable（旋轉螢幕不會丟掉輸入）；filled = 已經把資料庫的值帶進表單，重建畫面時不要再蓋掉
    var filled by rememberSaveable { mutableStateOf(id == 0L) }
    var name by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableIntStateOf(AccountType.CASH) }
    var currency by rememberSaveable { mutableStateOf(repo.settings.baseCurrency.value) }
    var emoji by rememberSaveable { mutableStateOf("💵") }
    var color by rememberSaveable { mutableLongStateOf(SwatchColors[5]) }
    var initial by rememberSaveable { mutableStateOf<Long?>(null) }
    var exclude by rememberSaveable { mutableStateOf(false) }
    var archived by rememberSaveable { mutableStateOf(false) }
    var statementDay by rememberSaveable { mutableStateOf<Int?>(null) }
    var dueDay by rememberSaveable { mutableStateOf<Int?>(null) }
    var autopayFrom by rememberSaveable { mutableStateOf<Long?>(null) }
    var settlement by rememberSaveable { mutableStateOf<Long?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var original by remember { mutableStateOf<Account?>(null) }
    var dialog by rememberSaveable { mutableStateOf("") }
    /** 這個帳戶被多少紀錄／設定用到（改幣別、刪除前要知道） */
    var refs by remember { mutableIntStateOf(0) }
    var pendingCurrency by rememberSaveable { mutableStateOf("") }
    /** 儲存／刪除進行中：擋連點（連點會存兩次、多退一頁） */
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        if (id > 0) {
            repo.dao.account(id)?.let { a ->
                original = a
                if (!filled) {
                    name = a.name
                    type = a.type
                    currency = a.currency
                    emoji = a.emoji
                    color = a.color
                    initial = if (AccountType.isLiability(a.type)) -a.initialBalance else a.initialBalance
                    exclude = a.excludeFromTotal
                    archived = a.archived
                    statementDay = a.statementDay.takeIf { it > 0 }
                    dueDay = a.dueDay.takeIf { it > 0 }
                    autopayFrom = a.autopayFromId
                    settlement = a.settlementAccountId
                    note = a.note
                    filled = true
                }
            }
            refs = repo.dao.accountRefs(id)
            loaded = true
        }
    }
    if (!loaded) {
        // [R2A] 載入中也先畫標題列，不要閃一下沒有標題列的空白頁
        SubScreen(title = "編輯帳戶") { }
        return
    }
    val others = lk.accounts.values.filter { it.id != id && !it.archived }.sortedBy { it.sortOrder }

    // 有沒有還沒存的修改（按返回時要不要先確認）
    val form = listOf<Any?>(name.trim(), type, currency, emoji, color, initial ?: 0L, exclude, archived, statementDay, dueDay, autopayFrom, settlement, note)
    val baseline = original?.let { a ->
        listOf<Any?>(
            a.name, a.type, a.currency, a.emoji, a.color, if (AccountType.isLiability(a.type)) -a.initialBalance else a.initialBalance,
            a.excludeFromTotal, a.archived, a.statementDay.takeIf { it > 0 }, a.dueDay.takeIf { it > 0 }, a.autopayFromId, a.settlementAccountId, a.note,
        )
    } ?: listOf<Any?>("", AccountType.CASH, repo.settings.baseCurrency.value, "💵", SwatchColors[5], 0L, false, false, null, null, null, null, "")
    val dirty = form != baseline
    // 儲存中按返回也要擋下來，否則存完會再退一頁
    BackHandler(enabled = saving || (dirty && dialog.isEmpty())) { if (!saving) dialog = "discard" }

    fun save(archive: Boolean = false) {
        if (saving) return
        if (type == AccountType.CREDIT && (statementDay?.let { it !in 1..31 } == true || dueDay?.let { it !in 1..31 } == true)) {
            UiMessages.show("結帳日、繳款日請填 1～31")
            return
        }
        if (archive) archived = true
        val init = initial ?: 0L
        val a = (original ?: Account(name = name, type = type)).copy(
            name = name.trim().ifBlank { AccountType.labels[type] }, type = type, currency = currency, emoji = emoji.ifBlank { AccountType.emojis[type] },
            color = color, initialBalance = if (AccountType.isLiability(type)) -init else init,
            excludeFromTotal = exclude, archived = archived,
            statementDay = statementDay ?: 0, dueDay = dueDay ?: 0,
            autopayFromId = if (type == AccountType.CREDIT) autopayFrom else null,
            settlementAccountId = if (type == AccountType.INVEST) settlement else null,
            note = note, sortOrder = original?.sortOrder ?: (lk.accounts.size + 1),
        )
        saving = true
        scope.launch {
            repo.saveAccount(a)
            repo.runGenerators()
            if (archive) UiMessages.show("已改為停用")
            nav.popBackStack()
        }
    }

    SubScreen(
        title = if (id == 0L) "新增帳戶" else "編輯帳戶",
        onBack = {
            if (!saving) {
                if (dirty) dialog = "discard" else nav.popBackStack()
            }
        },
        actions = {
            if (id > 0) {
                HeaderTextButton("刪除") {
                    if (!saving) {
                        scope.launch {
                            refs = repo.dao.accountRefs(id)
                            dialog = if (refs > 0) "inuse" else "delete"
                        }
                    }
                }
            }
            HeaderTextButton("儲存") { save() }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(8.dp))
            FormText("帳戶名稱", name, { name = it })
            FormRow("類型", AccountType.labels[type], emoji = AccountType.emojis[type], onClick = { dialog = "type" })
            FormRow("幣別", "${currencyInfo(currency).name}（$currency）", onClick = { dialog = "currency" })
            MoneyField(if (AccountType.isLiability(type)) "目前欠款（初始）" else "初始餘額", initial, { initial = it })
            FormRow("圖示", "點這裡從圖示庫挑選", emoji = emoji, onClick = { dialog = "emoji" })
            // [R3D] 顏色列加標題，跟其他欄位一樣看得出是在選什麼
            Text("顏色", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
            ColorPickerRow(color) { color = it }
            if (type == AccountType.CREDIT) {
                SectionTitle("信用卡")
                // 不在輸入時偷偷改值（畫面顯示 45 卻存成 31），儲存時再檢查 1～31
                // [R3D] 填了 1～31 以外的數字，欄位立刻標錯（儲存時仍會再檢查一次）
                DayOfMonthField("結帳日（每月幾號）", statementDay) { statementDay = it }
                DayOfMonthField("繳款日（每月幾號）", dueDay) { dueDay = it }
                FormRow(
                    "自動繳款扣款帳戶",
                    autopayFrom?.let { lk.accounts[it]?.name } ?: "不自動繳款",
                    onClick = { dialog = "autopay" },
                )
                Text(
                    "設定後，每到繳款日會自動記一筆「扣款帳戶 → 信用卡」的轉帳，金額為該期帳單。從打開這天之後的繳款日開始記，不會補記以前的帳單。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (type == AccountType.INVEST) {
                SectionTitle("投資")
                FormRow("交割銀行帳戶", settlement?.let { lk.accounts[it]?.name } ?: "無（現金留在投資帳戶）", onClick = { dialog = "settlement" })
            }
            SectionTitle("其他")
            SwitchRow(VisibilityOffIcon /* [R3D] 原本是 X 圖示，看起來像「清除」 */, "不計入資產", "淨資產與報表不計算這個帳戶", exclude) { exclude = it }
            SwitchRow(ArchiveIcon, "停用帳戶", "停用後不會出現在記帳的帳戶選單", archived) { archived = it }
            FormText("備註", note, { note = it }, maxLen = 80)
            Spacer(Modifier.height(32.dp))
        }
    }

    when (dialog) {
        "emoji" -> EmojiPickerDialog(emoji, onDismiss = { dialog = "" }) {
            emoji = it
            dialog = ""
        }
        "type" -> SelectDialog("帳戶類型", AccountType.labels.indices.toList(), { AccountType.labels[it] }, { dialog = "" }, leading = { AccountType.emojis[it] }, isSelected = { it == type }) {
            if (emoji == AccountType.emojis[type] || emoji.isBlank()) emoji = AccountType.emojis[it]
            type = it
            dialog = ""
        }
        "currency" -> SelectDialog("幣別", Currencies, { "${it.name}（${it.code}）" }, { dialog = "" }, isSelected = { it.code == currency }) {
            dialog = ""
            val o = original
            // [G6] 已有紀錄的帳戶改幣別：金額不會換算，先說清楚
            if (o != null && refs > 0 && it.code != o.currency && it.code != currency) {
                pendingCurrency = it.code
                dialog = "currencyConfirm"
            } else {
                currency = it.code
            }
        }
        "currencyConfirm" -> {
            val c = currencyInfo(pendingCurrency)
            ConfirmDialog(
                "改成${c.name}？",
                "這個帳戶已經有紀錄。改幣別不會換算金額：初始餘額和每筆紀錄的數字都不變，只是改用${c.name}（${c.code}）顯示。只有當初選錯幣別才需要改。",
                confirmLabel = "改幣別",
                onConfirm = { currency = pendingCurrency },
                onDismiss = { dialog = "" },
            )
        }
        "autopay" -> SelectDialog("扣款帳戶", listOf<Account?>(null) + others, { it?.name ?: "不自動繳款" }, { dialog = "" }, leading = { it?.emoji }, isSelected = { it?.id == autopayFrom } /* [FINAL2] */) {
            autopayFrom = it?.id
            dialog = ""
        }
        "settlement" -> SelectDialog("交割銀行帳戶", listOf<Account?>(null) + others.filter { it.type == AccountType.BANK }, { it?.name ?: "無" }, { dialog = "" }, leading = { it?.emoji }, isSelected = { it?.id == settlement } /* [FINAL2] */) {
            settlement = it?.id
            dialog = ""
        }
        // [G6] 先檢查有沒有被用到（收支、股票交易、固定收支、分期、貸款、自動繳款／交割設定），再決定問「刪除」或「改為停用」
        "delete" -> ConfirmDialog(
            if (name.isBlank()) "刪除這個帳戶？" else "刪除帳戶「${name.trim()}」？",
            "這個帳戶沒有任何紀錄，刪除後無法復原。",
            onConfirm = {
                if (!saving) {
                    saving = true
                    scope.launch {
                        if (repo.dao.accountRefs(id) > 0) {
                            saving = false
                            dialog = "inuse"
                        } else {
                            val deletedName = (original?.name ?: name).trim()
                            repo.dao.deleteAccount(id)
                            repo.changed()
                            // [R2A] 帳戶詳細頁也一起關掉，回到進來的地方（通常是資產分頁），不要停在空白頁
                            UiMessages.show(if (deletedName.isBlank()) "已刪除帳戶" else "已刪除帳戶「$deletedName」")
                            if (!nav.popBackStack("account/{id}", inclusive = true)) nav.popBackStack()
                        }
                    }
                }
            },
            onDismiss = { dialog = "" },
        )
        "inuse" -> ConfirmDialog(
            "這個帳戶還在使用中",
            "有收支紀錄、股票交易，或固定收支、分期、貸款、其他帳戶的自動繳款／交割設定用到這個帳戶，所以不能刪除。可以改為停用：舊紀錄都會保留，記帳時不會再出現這個帳戶。",
            confirmLabel = "改為停用",
            onConfirm = { save(archive = true) },
            onDismiss = { dialog = "" },
            destructive = false,
        )
        "discard" -> ConfirmDialog(
            if (id == 0L) "放棄新增帳戶？" else "放棄修改？",
            "剛才輸入的內容不會儲存。",
            confirmLabel = "放棄",
            onConfirm = { nav.popBackStack() },
            onDismiss = { dialog = "" },
        )
    }
}

@Composable
fun AccountDetailScreen(id: Long) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    // [R2A] null = 還在載入；載入後找不到帳戶（已刪除）就自動返回，不要停在沒有標題列的空白頁
    val states by rememberFlow<List<AccountState>?>(null) { repo.accountStates() }
    // [R3D] 收支紀錄按月份看（跟銀行對帳單一樣一個月一個月核對），一次只載入一個月，紀錄多也不會卡
    val thisMonth = remember { YearMonth.now() }
    var monthKey by rememberSaveable { mutableIntStateOf(thisMonth.year * 12 + thisMonth.monthValue - 1) }
    val month = YearMonth.of(monthKey / 12, monthKey % 12 + 1)
    val monthEnd = month.atEndOfMonth().toEpochDay()
    // 資料跟月份配對：換月份後、新的月份讀到之前，不要先畫上個月的紀錄或餘額
    val monthData by rememberFlow<Pair<Int, List<Entry>>?>(null, id, monthKey) {
        val k = monthKey
        repo.dao.entriesOfAccountBetween(id, month.atDay(1).toEpochDay(), monthEnd).map { k to it }
    }
    val monthNet by rememberFlow<Pair<Int, Long>?>(null, id, monthKey) {
        val k = monthKey
        repo.dao.accountNetUpTo(id, monthEnd).map { k to it }
    }
    val entries = monthData?.takeIf { it.first == monthKey }?.second
    val netToMonthEnd = monthNet?.takeIf { it.first == monthKey }?.second
    val refreshing by StockRefresh.running.collectAsStateWithLifecycle()
    val loadedStates = states
    val st = loadedStates?.firstOrNull { it.account.id == id }
    if (st == null) {
        if (loadedStates != null) {
            LaunchedEffect(id) {
                // 只在這一頁還在最上層時才返回（避免跟編輯頁的刪除流程重複退頁）
                val top = nav.currentBackStackEntry
                if (top?.destination?.route == "account/{id}" && top.arguments?.getLong("id") == id) {
                    UiMessages.show("這個帳戶已經刪除")
                    nav.popBackStack()
                }
            }
        }
        SubScreen(title = "") { }
        return
    }
    val a = st.account
    val isInvest = a.type == AccountType.INVEST
    // [R3D] 非投資帳戶要等月底餘額也讀到才畫這個月的紀錄，日標題的餘額不會晚一拍才出現
    val shown = entries?.takeIf { isInvest || netToMonthEnd != null }
    val byDay = remember(shown) { shown.orEmpty().groupBy { it.epochDay } }
    // [G6] 資產頁的「隱藏金額」也套用到帳戶詳細
    val hide = rememberHideAmounts()
    fun m(s: String) = maskMoney(hide, s)
    // [R3D] 月底餘額 = 初始餘額 + 月底以前所有紀錄；每天結束時的餘額由月底往回推
    // （投資帳戶的現金還受股票交易影響，不顯示）
    val monthEndBalance = netToMonthEnd?.let { a.initialBalance + it }?.takeIf { !isInvest }
    val dayEnd = remember(shown, monthEndBalance) {
        if (shown == null || monthEndBalance == null) emptyMap() else monthDayEndBalances(shown, id, monthEndBalance)
    }
    // [R3D] 信用卡帳單只讀最近幾期會用到的紀錄（最早那期的前一個月～下下期繳款日）
    val billWindow = remember { YearMonth.now().minusMonths(7).atDay(1).toEpochDay() to YearMonth.now().plusMonths(3).atEndOfMonth().toEpochDay() }
    val hasBills = a.type == AccountType.CREDIT && a.statementDay > 0
    val billEntries by rememberFlow<List<Entry>?>(null, id, hasBills) {
        if (hasBills) repo.dao.entriesOfAccountBetween(id, billWindow.first, billWindow.second) else flowOf(emptyList())
    }
    // [R3D] 已出清的持股（股數 0）：交易和已實現損益還要查得到、改得到；預設收合
    val trades by rememberFlow<List<StockTrade>?>(null, isInvest) { if (isInvest) repo.dao.allTrades() else flowOf(emptyList()) }
    val closed = remember(trades, id) {
        val today = LocalDate.now().toEpochDay()
        Stocks.holdings(trades.orEmpty().filter { it.accountId == id && it.epochDay <= today })
            .filter { it.shares <= 1e-9 }
            .sortedBy { it.symbol }
    }
    var showClosed by rememberSaveable { mutableStateOf(false) }

    SubScreen(
        title = a.name,
        actions = {
            if (hide) HeaderTextButton("顯示金額") { repo.settings.hideAmounts.value = false }
            HeaderIcon(Icons.Filled.Edit, "編輯") { nav.navigate(Routes.accountEdit(id)) }
        },
        fab = {
            if (a.type == AccountType.INVEST) {
                AddFab("新增交易") { nav.navigate(Routes.trade(id)) }
            } else {
                AddFab("記一筆") { nav.navigate(Routes.entry(account = id)) }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        // [R3D] 停用、不計入資產的帳戶在詳細頁也看得出來
                        "${AccountType.labels[a.type]} · ${currencyInfo(a.currency).name}" +
                            (if (a.archived) "・已停用" else "") + (if (a.excludeFromTotal) "・不計入資產" else ""),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        m(formatMoney(st.balance, a.currency)),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (st.balance < 0 && !hide) expenseColor() else MaterialTheme.colorScheme.onSurface,
                    )
                    if (a.type == AccountType.INVEST) {
                        Text(
                            "現金 ${m(formatMoney(st.cash, a.currency))} ・ 市值 ${m(formatMoney(st.market, a.currency))}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (a.currency != lk.base) {
                        Text(
                            "約 ${m(formatMoney(lk.toBase(st.balance, a.currency)))} ${lk.base}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (hasBills) {
                // [R3D] 帳單列可以展開看該期明細、直接「繳這期」
                billEntries?.let { be -> item(key = "bills") { CreditBills(a, be, hide) } }
            }
            if (a.type == AccountType.INVEST) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("持股", Modifier.weight(1f))
                        // [R2A] 進行中停用按鈕、顯示「更新中…」，避免連按重跑（海外股每檔都會用掉 Alpha Vantage 額度）
                        TextButton(onClick = { StockRefresh.start(repo) }, enabled = !refreshing, modifier = Modifier.padding(end = 8.dp)) {
                            if (refreshing) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (refreshing) "更新中…" else "更新股價")
                        }
                    }
                }
                if (st.holdings.isEmpty()) item { EmptyHint("還沒有持股", "按右下角 + 新增買進紀錄") }
                items(st.holdings, key = { "h-${it.holding.market}-${it.holding.symbol}" }) { hv ->
                    val h = hv.holding
                    // 持股成本是市場幣別，換成帳戶幣別再跟市值比；沒有現價時市值是用成本估的，不算損益
                    val pl = hv.price?.let { hv.marketValue - Fx.convert(h.cost, hv.currency, a.currency, lk.rates) }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { nav.navigate(Routes.stock(id, h.market, h.symbol)) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${h.symbol} ${h.name}", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                buildList {
                                    if (!hide) add("${fmtShares(h.shares)} 股")
                                    add("均價 ${priceLabel(h.avgCost, hv.currency)}")
                                    add(hv.price?.let { "現價 ${priceLabel(it, hv.currency)}" } ?: "未設定現價")
                                }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(m(formatMoney(hv.marketValue, a.currency)), style = MaterialTheme.typography.titleSmall)
                            if (pl == null) {
                                Text("以成本計", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                Text(
                                    m((if (pl > 0) "+" else "") + formatMoney(pl, a.currency)),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (hide) MaterialTheme.colorScheme.onSurfaceVariant else gainColor(pl),
                                )
                            }
                        }
                    }
                }
                // [R3D] 已出清（股數 0）的持股：預設收合，點開列出代號、名稱、已實現損益；點一檔看交易紀錄並可修改
                if (closed.isNotEmpty()) {
                    item(key = "closedHeader") {
                        ExpandHeader("已出清（${closed.size}）", showClosed) { showClosed = !showClosed }
                    }
                    if (showClosed) {
                        items(closed, key = { "c-${it.market}-${it.symbol}" }) { h ->
                            ClosedHoldingRow(h, a.currency, hide) { nav.navigate(Routes.stock(id, h.market, h.symbol)) }
                        }
                    }
                }
            }
            // [R3D] 收支紀錄：一次看一個月，可以切換或直接跳到某個月；有月初／月底餘額，方便跟對帳單核對
            item(key = "entriesTitle") { SectionTitle("收支紀錄") }
            item(key = "monthBar") {
                AccountMonthBar(month, thisMonth) { monthKey = it.year * 12 + it.monthValue - 1 }
            }
            if (shown != null && monthEndBalance != null) {
                item(key = "monthSummary") { AccountMonthSummary(shown, id, a.currency, monthEndBalance, monthEnd, hide) }
            }
            if (shown != null && shown.isEmpty()) {
                item(key = "emptyMonth") { EmptyHint("${month.monthValue} 月沒有紀錄", "按上面的箭頭或月份換到其他月") }
            }
            byDay.forEach { (day, list) ->
                // [G6] 日標題用帳戶幣別：當日淨流量（含轉入轉出）＋當日結束餘額
                item(key = "d$day") { DayHeader(day.toDate(), list, accountId = id, endBalance = dayEnd[day], hide = hide) }
                // [R2A] 轉入列也走 EntryRow（跟隨「金額樣式」，星號、收據、標籤一起顯示）
                items(list, key = { it.id }) { e ->
                    EntryRow(e, onClick = { nav.navigate(Routes.entry(id = e.id)) }, accountView = id, hide = hide)
                }
            }
        }
    }
}

/** 信用卡帳單：每期 = 上次結帳日隔天 ~ 本次結帳日 */
@Composable
private fun CreditBills(a: Account, entries: List<Entry>, hide: Boolean) {
    val today = LocalDate.now()
    val bills = remember(entries, a) {
        // [G6] k = -1 是下個月結帳的那一期：今天已過本月結帳日時，它就是「正在累積、還沒結帳」的本期
        (-1..5).map { k ->
            val ym = YearMonth.from(today).minusMonths(k.toLong())
            val prevYm = ym.minusMonths(1)
            val s = ym.atDay(min(a.statementDay, ym.lengthOfMonth()))
            val prevS = prevYm.atDay(min(a.statementDay, prevYm.lengthOfMonth()))
            val dueYm = if (a.dueDay > a.statementDay) ym else ym.plusMonths(1)
            val due = if (a.dueDay > 0) dueYm.atDay(min(a.dueDay, dueYm.lengthOfMonth())) else null
            val inPeriod = entries.filter { it.epochDay > prevS.toEpochDay() && it.epochDay <= s.toEpochDay() }
            val charges = inPeriod.sumOf {
                when {
                    it.accountId == a.id && it.type == EntryType.EXPENSE -> it.amount
                    it.accountId == a.id && it.type == EntryType.INCOME -> -it.amount
                    it.accountId == a.id && it.type == EntryType.TRANSFER -> it.amount
                    else -> 0L
                }
            }
            val paidList = entries.filter {
                it.type == EntryType.TRANSFER && it.toAccountId == a.id &&
                    it.epochDay > s.toEpochDay() && (due == null || it.epochDay <= due.toEpochDay())
            }
            // [R3D] 一起記下這期的消費明細（展開帳單列時列出）與算進「已繳」的繳款
            BillRow(prevS.plusDays(1), s, due, charges, paidList.sumOf { it.toAmount }, inPeriod.filter { it.accountId == a.id }, paidList)
        }.filter { it.start <= today }.take(6)
    }
    val nav = LocalNav.current
    val lk = LocalLookup.current
    // [R3D] 展開中的帳單（用結帳日的 epochDay 記）；轉螢幕後還在
    var openCsv by rememberSaveable(a.id) { mutableStateOf("") }
    val open = openCsv.split(',').filter { it.isNotBlank() }.toSet()
    Column {
        SectionTitle("帳單（結帳日 ${a.statementDay} 號${if (a.dueDay > 0) "・繳款日 ${a.dueDay} 號" else ""}）")
        bills.forEach { b ->
            val k = b.end.toEpochDay().toString()
            val expanded = k in open
            val unpaid = b.charges - b.paid
            // [R3D] 有設定自動繳款、這期的繳款日還沒自動記過：到繳款日會自動記扣款，不提供手動繳，免得記兩次
            val autoPays = a.autopayFromId != null && b.due != null && b.due.toEpochDay() > a.autopayDoneUntil
            val canPay = !b.end.isAfter(today) && unpaid > 0 && !autoPays
            Row(
                Modifier
                    .fillMaxWidth()
                    // [R3D] 點帳單列展開／收合這期的明細；TalkBack 唸出展開狀態
                    .clickable(onClickLabel = if (expanded) "收合這期明細" else "展開這期明細") {
                        openCsv = (if (expanded) open - k else open + k).joinToString(",")
                    }
                    .semantics { stateDescription = if (expanded) "已展開" else "已收合" }
                    .heightIn(min = 48.dp)
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("${b.start.monthValue}/${b.start.dayOfMonth} – ${b.end.monthValue}/${b.end.dayOfMonth}", style = MaterialTheme.typography.bodyLarge)
                    // [R2A] 沒設繳款日時不要以「・」開頭；還沒繳清時列出未繳金額，方便對帳
                    val status = buildList {
                        b.due?.let { add("繳款期限 ${it.monthValue}/${it.dayOfMonth}") }
                        when {
                            b.end.isAfter(today) -> add("本期未結帳")
                            b.paid >= b.charges && b.charges > 0 -> add("已繳清")
                            b.charges > 0 -> {
                                if (b.paid > 0) add("已繳 ${maskMoney(hide, formatMoney(b.paid, a.currency))}")
                                add("未繳 ${maskMoney(hide, formatMoney(unpaid, a.currency))}")
                                if (autoPays) add("繳款日自動扣款")
                            }
                        }
                    }.joinToString("・")
                    if (status.isNotEmpty()) {
                        Text(
                            status,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(maskMoney(hide, formatMoney(b.charges, a.currency)), style = MaterialTheme.typography.titleMedium)
                    // [R3D] 繳這期：開記帳頁的轉帳，從自動扣款帳戶（沒設定或已停用就空白）轉到這張卡，金額是這期未繳
                    if (canPay) {
                        TextButton(onClick = {
                            val from = a.autopayFromId?.takeIf { lk.accounts[it]?.archived == false } ?: 0L
                            nav.navigate(Routes.entry(type = EntryType.TRANSFER, account = from, toAccount = a.id, amount = unpaid))
                        }) { Text("繳這期") }
                    }
                }
                Icon(
                    if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            if (expanded) {
                // [R3D] 這期的消費明細（跟上面帳單金額同一批紀錄），點了可以修改
                if (b.items.isEmpty()) {
                    Text(
                        "這期沒有消費紀錄",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                b.items.forEach { e -> EntryRow(e, onClick = { nav.navigate(Routes.entry(id = e.id)) }, showDate = true, accountView = a.id, hide = hide) }
                if (b.payments.isNotEmpty()) {
                    Text(
                        "這期的繳款",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    )
                    b.payments.forEach { e -> EntryRow(e, onClick = { nav.navigate(Routes.entry(id = e.id)) }, showDate = true, accountView = a.id, hide = hide) }
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

private data class BillRow(
    val start: LocalDate,
    val end: LocalDate,
    val due: LocalDate?,
    val charges: Long,
    val paid: Long,
    /** [R3D] 這期刷在這張卡上的紀錄（帳單金額就是這些加總） */
    val items: List<Entry> = emptyList(),
    /** [R3D] 算進「已繳」的繳款（結帳日隔天～繳款期限轉進這張卡） */
    val payments: List<Entry> = emptyList(),
)

fun fmtShares(v: Double): String = if (v == Math.floor(v)) "%,d".format(v.toLong()) else "%,.4f".format(v).trimEnd('0').trimEnd('.')
fun fmtPrice(v: Double): String = "%,.4f".format(v).trimEnd('0').trimEnd('.')

@Suppress("unused")
private val unusedSp = 1.sp

// ---------------- [G6] 隱藏金額、帳戶逐日餘額 ----------------

/** [G6] 資產頁的「隱藏金額」開關（帳戶詳細、信用卡帳單、持股詳細也跟著遮） */
@Composable
fun rememberHideAmounts(): Boolean = LocalRepo.current.settings.hideAmounts.flow.collectAsStateWithLifecycle().value

/** [G6] 隱藏金額時用的遮罩文字（跟資產頁一樣） */
const val MoneyMask = "＊＊＊＊"

/** [G6] */
fun maskMoney(hide: Boolean, s: String): String = if (hide) MoneyMask else s

/** [G6] 每股價格；不是本位幣時前面加幣別符號，避免把美元股價看成台幣 */
fun priceLabel(v: Double, currency: String): String =
    if (currency == tw.dailyledger.MoneyFormat.baseCurrency) fmtPrice(v) else currencyInfo(currency).symbol + fmtPrice(v)

/** [G6] 某帳戶在這些紀錄裡的淨流量（帳戶幣別）：收入 +、支出 -、轉出 -、轉入 +（跟資料庫算餘額的方式一致） */
fun accountDayNet(list: List<Entry>, accountId: Long): Long = list.sumOf { e ->
    var v = 0L
    if (e.accountId == accountId) v += if (e.type == EntryType.INCOME) e.amount else -e.amount
    if (e.type == EntryType.TRANSFER && e.toAccountId == accountId) v += e.toAmount
    v
}

/**
 * [G6] 每個有紀錄的日子結束時的餘額（帳戶幣別）。
 * cashToday = 今天結束時的餘額；今天以前往回扣、今天以後（預先產生的紀錄）往後加。
 */
fun accountDayEndBalances(entries: List<Entry>, accountId: Long, cashToday: Long, today: Long): Map<Long, Long> {
    val net = entries.groupBy { it.epochDay }.mapValues { (_, l) -> accountDayNet(l, accountId) }
    val out = HashMap<Long, Long>()
    var bal = cashToday
    for (d in net.keys.filter { it <= today }.sortedDescending()) {
        out[d] = bal
        bal -= net.getValue(d)
    }
    var future = cashToday
    for (d in net.keys.filter { it > today }.sorted()) {
        future += net.getValue(d)
        out[d] = future
    }
    return out
}

/** [G6] 帳戶明細的日標題：當日淨流量＋當日結束餘額，都用帳戶幣別 */
@Composable
internal fun AccountDayHeader(day: LocalDate, entries: List<Entry>, accountId: Long, endBalance: Long?, hide: Boolean) {
    val lk = LocalLookup.current
    val cur = lk.accounts[accountId]?.currency ?: lk.base
    val net = accountDayNet(entries, accountId)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val holiday = tw.dailyledger.domain.Holidays.name(day)
        Text(
            dayLabel(day) + (holiday?.let { " · $it" } ?: ""),
            style = MaterialTheme.typography.labelLarge,
            color = if (holiday != null && tw.dailyledger.domain.Holidays.isOff(day)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (net != 0L) {
            Text(
                maskMoney(hide, (if (net > 0) "+" else "") + formatMoney(net, cur)),
                style = MaterialTheme.typography.labelMedium,
                color = if (net > 0 && !hide) incomeColor() else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (endBalance != null) {
            Text(
                "餘額 " + maskMoney(hide, formatMoney(endBalance, cur)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}

// ---------------- [R2A] 更新股價、資料時間 ----------------

/**
 * [R2A] 「更新股價」：全 App 同一時間只跑一次（資產頁、帳戶詳細共用進行中狀態），
 * 在 repo.scope 執行，離開頁面也會跑完並用提示列回報；失敗訊息用白話，不顯示例外原文。
 */
object StockRefresh {
    private val state = MutableStateFlow(false)
    val running: StateFlow<Boolean> = state.asStateFlow()

    fun start(repo: Repo) {
        if (!state.compareAndSet(false, true)) return
        repo.scope.launch {
            val r = try {
                runCatching { repo.refreshStockPrices() }
            } finally {
                state.value = false
            }
            UiMessages.show(r.fold({ it.message() }, { "無法更新股價，請稍後再試" }), long = true)
            // 月底收盤價（淨資產趨勢用）在背景慢慢補，不算在「更新中」
            if (r.isSuccess) runCatching { repo.refreshPriceHistory() }
        }
    }
}

/** [R2A] 資料更新時間：今年只寫月/日，跨年加年份；withTime 時加上時:分 */
fun updateTimeLabel(millis: Long, withTime: Boolean): String {
    val t = java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault())
    val date = if (t.year == LocalDate.now().year) "${t.monthValue}/${t.dayOfMonth}" else "${t.year}/${t.monthValue}/${t.dayOfMonth}"
    return if (withTime) date + " %02d:%02d".format(t.hour, t.minute) else date
}

// ---------------- [R3D] 帳戶詳細：月份明細、已出清持股、帳戶編輯欄位 ----------------

/** [R3D] 帳戶明細的月份切換：左右箭頭換月、點月份跳到某個月（MonthPickerDialog）、不在本月時可以回到本月 */
@Composable
private fun AccountMonthBar(month: YearMonth, current: YearMonth, onChange: (YearMonth) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { onChange(month.minusMonths(1)) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上個月")
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClickLabel = "選擇月份") { picking = true }
                .heightIn(min = 48.dp)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("${month.year} 年 ${month.monthValue} 月", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        IconButton(onClick = { onChange(month.plusMonths(1)) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下個月")
        }
        Spacer(Modifier.weight(1f))
        if (month != current) TextButton(onClick = { onChange(current) }) { Text("回到本月") }
    }
    if (picking) {
        MonthPickerDialog(
            selected = month,
            current = current,
            backLabel = "回到本月",
            onDismiss = { picking = false },
            onPick = {
                picking = false
                onChange(it)
            },
        )
    }
}

/**
 * [R3D] 這個月的月初／月底餘額與存入、支出合計（帳戶幣別），對照銀行對帳單的期初、期末餘額。
 * 月底還沒到時寫「預計月底餘額」（含已經先記好的未來日期紀錄）。
 */
@Composable
private fun AccountMonthSummary(entries: List<Entry>, accountId: Long, currency: String, endBalance: Long, monthEnd: Long, hide: Boolean) {
    val net = accountDayNet(entries, accountId)
    val inflow = entries.sumOf { e ->
        (if (e.accountId == accountId && e.type == EntryType.INCOME) e.amount else 0L) +
            (if (e.type == EntryType.TRANSFER && e.toAccountId == accountId) e.toAmount else 0L)
    }
    val outflow = entries.sumOf { e -> if (e.accountId == accountId && e.type != EntryType.INCOME) e.amount else 0L }
    val notEnded = monthEnd > LocalDate.now().toEpochDay()
    fun money(v: Long) = maskMoney(hide, formatMoney(v, currency))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row {
            SummaryCell("月初餘額", money(endBalance - net), Modifier.weight(1f))
            SummaryCell(if (notEnded) "預計月底餘額" else "月底餘額", money(endBalance), Modifier.weight(1f))
        }
        Text(
            "存入 ${money(inflow)} ・ 支出 ${money(outflow)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** [R3D] 標題＋數字一格（TalkBack 合成一段唸） */
@Composable
private fun SummaryCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

/** [R3D] 這個月每個有紀錄的日子結束時的餘額：由月底餘額往回扣（entries 只含這個月的紀錄） */
fun monthDayEndBalances(entries: List<Entry>, accountId: Long, monthEndBalance: Long): Map<Long, Long> {
    val net = entries.groupBy { it.epochDay }.mapValues { (_, l) -> accountDayNet(l, accountId) }
    val out = HashMap<Long, Long>()
    var bal = monthEndBalance
    for (d in net.keys.sortedDescending()) {
        out[d] = bal
        bal -= net.getValue(d)
    }
    return out
}

/** [R3D] 可以展開／收合的分段標題（已出清持股）：整列 48dp 可點，TalkBack 唸出展開狀態 */
@Composable
private fun ExpandHeader(title: String, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = if (expanded) "收合" else "展開", onClick = onToggle)
            .semantics { stateDescription = if (expanded) "已展開" else "已收合" }
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        Icon(
            if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

/** [R3D] 已出清的一檔：代號、名稱、已實現損益（市場幣別，跟持股詳細一樣）；點了看交易紀錄 */
@Composable
private fun ClosedHoldingRow(h: Holding, accountCurrency: String, hide: Boolean, onClick: () -> Unit) {
    val cur = Stocks.marketCurrency(h.market, accountCurrency)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "看交易紀錄", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("${h.symbol} ${h.name}", style = MaterialTheme.typography.bodyLarge)
            Text(
                if (h.dividends != 0L) "已出清 · 累計股利 ${maskMoney(hide, formatMoney(h.dividends, cur))}" else "已出清",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("已實現損益", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                maskMoney(hide, (if (h.realized > 0) "+" else "") + formatMoney(h.realized, cur)),
                style = MaterialTheme.typography.titleSmall,
                color = if (hide) MaterialTheme.colorScheme.onSurfaceVariant else gainColor(h.realized),
            )
        }
    }
}

/** [R3D] 每月幾號（1～31）的輸入欄：填了範圍外的數字立刻標紅框並寫「請填 1～31」，不用等按儲存才知道 */
@Composable
private fun DayOfMonthField(label: String, value: Int?, onChange: (Int?) -> Unit) {
    var text by remember { mutableStateOf(value?.toString() ?: "") }
    val bad = value != null && value !in 1..31
    OutlinedTextField(
        value = text,
        onValueChange = { v ->
            val f = v.filter { it.isDigit() }.take(2)
            text = f
            onChange(f.toIntOrNull())
        },
        label = { Text(label) },
        isError = bad,
        supportingText = if (bad) ({ Text("請填 1～31") }) else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}
