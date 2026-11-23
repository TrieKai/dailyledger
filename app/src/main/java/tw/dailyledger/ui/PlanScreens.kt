package tw.dailyledger.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
// [G4] 固定收支、預算用到的
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import tw.dailyledger.MissedPeriods
import tw.dailyledger.data.IdSum
import tw.dailyledger.missedPeriods
import tw.dailyledger.templateRescheduled
// [G5] 分期、貸款用到的（BackHandler、semantics、contentDescription、IdSum 已在上面）
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextAlign
// [R2C] 防連按、欄位錯誤、進階設定、調整預覽用到的
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.stateDescription
import tw.dailyledger.domain.Fx
import tw.dailyledger.domain.ScheduleRow
import tw.dailyledger.domain.currencyInfo
// [R3F] 還款計畫的列可以點開該期紀錄（讀螢幕軟體的點擊動作）
import androidx.compose.ui.semantics.onClick
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import tw.dailyledger.data.Account
import tw.dailyledger.data.AccountType
import tw.dailyledger.data.Budget
import tw.dailyledger.data.Category
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import tw.dailyledger.data.Freq
import tw.dailyledger.data.Installment
import tw.dailyledger.data.Loan
import tw.dailyledger.data.LoanEvent
import tw.dailyledger.data.Member
import tw.dailyledger.data.Tag
import tw.dailyledger.data.Template
import tw.dailyledger.domain.Amortization
import tw.dailyledger.domain.Periods
import tw.dailyledger.domain.Recurrence
import tw.dailyledger.formatMoney
import tw.dailyledger.shortDate
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/** 依「大類別 → 子類別」排好的分類清單 */
private fun orderedCategories(all: List<Category>, type: Int): List<Category> {
    val tops = all.filter { it.type == type && it.parentId == null && !it.archived }
    return tops.flatMap { t -> listOf(t) + all.filter { it.parentId == t.id && !it.archived } }
}

@Composable
private fun CategorySelect(type: Int, onDismiss: () -> Unit, selectedId: Long? = null /* [R2C] 勾選目前的分類 */, onSelect: (Category) -> Unit) {
    val repo = LocalRepo.current
    val all by rememberFlow(emptyList<Category>()) { repo.dao.categories() }
    SelectDialog(
        "分類",
        orderedCategories(all, type),
        { if (it.parentId != null) "　└ ${it.name}" else it.name },
        onDismiss,
        leading = { it.emoji },
        isSelected = { it.id == selectedId }, // [R2C]
        onSelect = onSelect,
    )
}

// ======================= 固定收支 =======================

@Composable
fun TemplatesScreen() {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val scope = rememberCoroutineScope()
    val bookId by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    val horizon by repo.settings.horizon.flow.collectAsStateWithLifecycle()
    // [R3F] null＝資料庫還沒回傳：這時不畫「還沒有固定收支」，進頁面不會先閃一下空白提示
    val templatesOrNull by rememberFlow<List<Template>?>(null, bookId) { repo.dao.templates(bookId) }
    val templates = templatesOrNull.orEmpty()
    var showHorizon by remember { mutableStateOf(false) }
    // [G4] 實際產生的筆數（generatedCount 含暫停時跳過的期數，不能直接當筆數）
    val countRows by rememberFlow(emptyList<IdSum>()) { repo.dao.templateEntryCounts() }
    val counts = remember(countRows) { countRows.associate { it.id to it.total } }
    // [G4] 恢復時暫停期間有漏掉的期數，問要不要補記
    var resuming by remember { mutableStateOf<Pair<Template, MissedPeriods>?>(null) }
    // [R2C] 排序：進行中 → 暫停 → 已結束（同一組裡維持原本的順序）
    // [R3F] 只在進入頁面、新增或刪除時重排；按暫停／恢復時這一列留在原位，不會瞬間跳到別的群組
    val idSet = remember(templates) { templates.map { it.id }.toSet() }
    val order = remember(idSet) {
        templates.sortedBy { t -> if (!t.active) 1 else if (nextOccurrence(t) == null) 2 else 0 }.map { it.id }
    }
    val sortedTemplates = remember(templates, order) {
        val byId = templates.associateBy { it.id }
        order.mapNotNull { byId[it] }
    }
    val todayEpoch = LocalDate.now().toEpochDay()
    SubScreen(title = "固定收支", fab = { AddFab { nav.navigate(Routes.templateEdit()) } }) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            item { FormRow("提前產生", Recurrence.horizonLabels[horizon], onClick = { showHorizon = true }) }
            item {
                Text(
                    "固定收支會在日期到了（或提前產生範圍內）自動記成一筆紀錄，例如房租、薪水、訂閱費。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            if (templatesOrNull?.isEmpty() == true) item { EmptyHint("還沒有固定收支", "按右下角 + 新增") } // [R3F]
            items(sortedTemplates, key = { it.id }) { t ->
                val next = nextOccurrence(t)
                // [R2C] 已經全部產生完（期數到了或過了結束日期）：開關沒有作用，改成標籤
                val ended = t.active && next == null
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { nav.navigate(Routes.templateEdit(t.id)) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val c = t.categoryId?.let { lk.categories[it] }
                    Badge(if (t.type == EntryType.TRANSFER) "🔁" else c?.emoji ?: "❔", c?.color ?: 0xFF6C9BD2)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            // [G4] 暫停中顯示「已暫停」，不是「已結束」
                            Freq.labels[t.freq] + "・已產生 ${counts[t.id] ?: 0} 筆" + when {
                                !t.active -> "・已暫停"
                                next != null -> "・下次 ${shortDate(next)}"
                                else -> "" // [R2C] 右邊的標籤會寫「已結束」
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        // [R2C] 金額跟明細一樣依收入／支出／轉帳上色、加正負號
                        val cur = lk.currencyOf(t.accountId)
                        AmountText(
                            when (t.type) {
                                EntryType.INCOME -> "+" + formatMoney(t.amount, cur)
                                EntryType.EXPENSE -> "-" + formatMoney(t.amount, cur)
                                else -> formatMoney(t.amount, cur)
                            },
                            when (t.type) {
                                EntryType.INCOME -> incomeColor()
                                EntryType.EXPENSE -> expenseColor()
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            colored = t.type != EntryType.TRANSFER,
                        )
                        if (ended) {
                            // [R2C] 提前產生範圍內已經全部產生、最後一筆日期還沒到時寫「已全部產生」
                            Text(
                                if ((t.lastDay ?: 0L) > todayEpoch) "已全部產生" else "已結束",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        } else Switch(
                            checked = t.active,
                            onCheckedChange = { on ->
                                // [G4] 從暫停打開時，暫停期間漏掉的期數先問要不要補記
                                val missed = if (on) missedPeriods(t, LocalDate.now()) else null
                                if (missed != null && missed.count > 0) {
                                    resuming = t to missed
                                } else {
                                    // [R3F] 一定要做完（會接著自動產生紀錄）：放在 repo.scope；暫停後提示列可以復原
                                    repo.scope.launch {
                                        repo.setTemplateActive(t.id, on, backfill = false)
                                        if (!on) {
                                            UiMessages.showWithAction("已暫停「${t.name}」", "復原", onAction = {
                                                repo.scope.launch { repo.setTemplateActive(t.id, true, backfill = false) }
                                            }, onDismiss = {})
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.semantics { contentDescription = "自動記帳：${t.name}" },
                        )
                    }
                }
            }
        }
    }
    if (showHorizon) {
        SelectDialog("提前產生", Recurrence.horizonLabels.indices.toList(), { Recurrence.horizonLabels[it] }, { showHorizon = false }, isSelected = { it == horizon }, footer = { HorizonNote() }) {
            repo.settings.horizon.value = it
            showHorizon = false
            // [R3F] 改完告訴使用者這次提前產生了幾筆；自動產生要做完，放在 repo.scope
            val mode = it
            repo.scope.launch {
                val before = repo.dao.countTemplateEntries()
                repo.runGenerators()
                val added = repo.dao.countTemplateEntries() - before
                val until = Recurrence.horizon(LocalDate.now(), mode)
                UiMessages.show(if (added > 0) "已提前產生 $added 筆（到 ${shortDate(until)}）" else "沒有需要提前產生的紀錄")
            }
        }
    }
    // [G4] 暫停後打開：漏掉的期數要不要補記（點對話框外面＝取消，維持暫停）
    resuming?.let { (t, m) ->
        val range = listOfNotNull(m.first, m.last).distinct().joinToString("～") { shortDate(it) }
        AlertDialog(
            onDismissRequest = { resuming = null },
            title = { Text("暫停期間有 ${m.count} 期沒有記") },
            text = {
                Text("「${t.name}」在 $range 有 ${m.count} 期沒有自動記帳。\n補記：照原本的日期各記一筆，會算進帳戶餘額。\n不補記：跳過這幾期，從今天起的下一期開始記。")
            },
            confirmButton = {
                TextButton(onClick = {
                    resuming = null
                    scope.launch { repo.setTemplateActive(t.id, true, backfill = true) }
                }) { Text("補記") }
            },
            dismissButton = {
                TextButton(onClick = {
                    resuming = null
                    scope.launch { repo.setTemplateActive(t.id, true, backfill = false) }
                }) { Text("不補記") }
            },
        )
    }
}

private fun nextOccurrence(t: Template): LocalDate? {
    if (!t.active || (t.maxCount > 0 && t.generatedCount >= t.maxCount)) return null
    val d = Recurrence.adjust(Recurrence.occurrence(t.startDay.toDate(), t.freq, t.generatedCount), t.holidayAdjust)
    if (t.endDay != null && d.toEpochDay() > t.endDay) return null
    return d
}

@Composable
fun TemplateEditScreen(id: Long) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val members by rememberFlow(emptyList<Member>()) { repo.dao.members() }
    val allTags by rememberFlow(emptyList<Tag>()) { repo.dao.tags() }
    // [G4] 欄位用 rememberSaveable：旋轉、切換深色模式、改字級後還在
    // loaded（存活過重建）：欄位已經填過，之後重新讀資料庫只更新 original，不蓋掉還沒存的修改
    var loaded by rememberSaveable { mutableStateOf(id == 0L) }
    var fetched by remember { mutableStateOf(id == 0L) }
    var original by remember { mutableStateOf<Template?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableIntStateOf(EntryType.EXPENSE) }
    var amount by rememberSaveable { mutableStateOf<Long?>(null) }
    var accountId by rememberSaveable { mutableLongStateOf(lk.accounts.values.firstOrNull { !it.archived }?.id ?: 0L) }
    var toAccountId by rememberSaveable { mutableStateOf<Long?>(null) }
    var categoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var memberId by rememberSaveable { mutableStateOf<Long?>(null) }
    var tagCsv by rememberSaveable { mutableStateOf("") }
    val tagIds = tagCsv.split(',').mapNotNull { it.trim().toLongOrNull() }
    var note by rememberSaveable { mutableStateOf("") }
    var freq by rememberSaveable { mutableIntStateOf(Freq.MONTHLY) }
    var start by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    var endMode by rememberSaveable { mutableIntStateOf(0) }
    var endDay by rememberSaveable { mutableLongStateOf(LocalDate.now().plusYears(1).toEpochDay()) }
    var maxCount by rememberSaveable { mutableStateOf<Int?>(12) }
    var holiday by rememberSaveable { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf("") }
    // [G4] 儲存中（避免連按存兩次）；改了金額、又有提前產生的未到期紀錄時，等使用者決定要不要一併更新
    var saving by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<Template, Int>?>(null) }
    var pendingSkipped by remember { mutableIntStateOf(0) } // [FINAL] 未到期紀錄裡手動改過、一併更新也不會動的筆數
    // [G4] 有沒有還沒存的修改（按返回時要不要先確認）
    fun formKey() = listOf(name, type, amount, accountId, toAccountId, categoryId, memberId, tagCsv, note, freq, start, endMode, endDay, maxCount, holiday).joinToString("|")
    var initialKey by rememberSaveable { mutableStateOf(if (id == 0L) formKey() else "") }

    LaunchedEffect(id) {
        if (id > 0) {
            val t = repo.dao.template(id)
            original = t
            if (!loaded && t != null) {
                name = t.name
                type = t.type
                amount = t.amount
                accountId = t.accountId
                toAccountId = t.toAccountId
                categoryId = t.categoryId
                memberId = t.memberId
                tagCsv = t.tagIds.split(',').mapNotNull { it.trim().toLongOrNull() }.joinToString(",")
                note = t.note
                freq = t.freq
                start = t.startDay
                endMode = when {
                    t.endDay != null -> 1
                    t.maxCount > 0 -> 2
                    else -> 0
                }
                t.endDay?.let { endDay = it }
                maxCount = t.maxCount.takeIf { it > 0 } ?: 12
                holiday = t.holidayAdjust
                initialKey = formKey()
            }
            loaded = true
            fetched = true
        }
    }
    if (!fetched) return
    val accounts = lk.accounts.values.filter { !it.archived }.sortedBy { it.sortOrder }
    val dirty = formKey() != initialKey
    BackHandler(enabled = dirty && dialog.isEmpty() && pending == null) { dialog = "discard" }

    // [G4] 已產生過的範本改了頻率或開始日期 → 當成新的排程；開始日期要在上次產生之後
    val orig = original
    val reschedule = orig != null && templateRescheduled(orig, freq, start)
    val passed = orig?.generatedCount ?: 0
    val lastDay = orig?.lastDay
    val tooEarlyMsg = if (reschedule && lastDay != null && start <= lastDay) "開始日期要在上次產生（${shortDate(lastDay.toDate())}）之後，才不會重複記帳" else null
    // [G4] 儲存後會補記幾筆今天以前的紀錄（新增、重新排程、還沒產生過的範本，開始日期在過去時）
    val backfill = remember(orig, reschedule, freq, start, endMode, endDay, maxCount, holiday, tooEarlyMsg) {
        val fresh = orig == null || reschedule || orig.generatedCount == 0
        val count = if (endMode == 2) (maxCount ?: 0) - (if (reschedule) passed else 0) else 0
        if (!fresh || orig?.active == false || tooEarlyMsg != null || (endMode == 2 && count < 1)) {
            null
        } else {
            val draft = Template(
                bookId = 0, name = "", type = EntryType.EXPENSE, amount = 0, accountId = 0, freq = freq, startDay = start,
                endDay = if (endMode == 1) endDay else null, maxCount = count, holidayAdjust = holiday,
            )
            missedPeriods(draft, LocalDate.now()).takeIf { it.count > 0 }
        }
    }

    // [G4] 存檔：錯誤訊息由 Repo 再檢查一次（以資料庫最新的產生進度為準）
    // [R2C] 存好就退一頁，saving 維持 true（退出動畫期間不能再按）；只有失敗才放開
    suspend fun save(t: Template, updateFuture: Boolean) {
        val e = repo.saveTemplateEdit(t, updateFuture)
        if (e != null) {
            saving = false
            UiMessages.show(e)
        } else {
            nav.popBackStack()
        }
    }
    // [R2C] 按過「儲存」後，欄位下方就地顯示錯誤；按儲存時先收起鍵盤
    var showErrors by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val curCode = lk.currencyOf(accountId)

    SubScreen(
        title = if (id == 0L) "新增固定收支" else "編輯固定收支",
        onBack = { if (dirty) dialog = "discard" else nav.popBackStack() },
        actions = {
            if (id > 0) HeaderTextButton("刪除") { dialog = "delete" }
            SaveHeaderButton(saving) {
                if (saving) return@SaveHeaderButton
                focus.clearFocus()
                val err = when {
                    (amount ?: 0L) <= 0 -> "請輸入金額"
                    lk.accounts[accountId] == null -> "請選擇帳戶"
                    type == EntryType.TRANSFER && (toAccountId == null || toAccountId == accountId) -> "請選擇不同的轉入帳戶"
                    type != EntryType.TRANSFER && categoryId == null -> "請選擇分類"
                    // [G4] 結束條件
                    endMode == 2 && (maxCount ?: 0) < 1 -> "請輸入期數"
                    endMode == 1 && endDay < start -> "結束日期不能早於開始日期"
                    tooEarlyMsg != null -> tooEarlyMsg
                    reschedule && endMode == 2 && (maxCount ?: 0) <= passed -> "期數要大於已經過的 $passed 期"
                    else -> null
                }
                if (err != null) {
                    showErrors = true
                    UiMessages.show(err)
                    return@SaveHeaderButton
                }
                val amt = amount ?: 0L
                val toAmt = if (type == EntryType.TRANSFER) lk.toBase(amt, lk.currencyOf(accountId)).let {
                    tw.dailyledger.domain.Fx.convert(amt, lk.currencyOf(accountId), lk.currencyOf(toAccountId), lk.rates)
                } else 0L
                val t = (original ?: Template(bookId = repo.settings.bookId.value, name = name, type = type, amount = amt, accountId = accountId, startDay = start)).copy(
                    name = name.trim().ifBlank { if (type == EntryType.TRANSFER) "固定轉帳" else lk.categoryLabel(categoryId) }, type = type, amount = amt, accountId = accountId,
                    toAccountId = if (type == EntryType.TRANSFER) toAccountId else null, toAmount = toAmt,
                    categoryId = if (type == EntryType.TRANSFER) null else categoryId, memberId = memberId,
                    note = note.trim(), tagIds = tagIds.joinToString(","), freq = freq, startDay = start,
                    endDay = if (endMode == 1) endDay else null, maxCount = if (endMode == 2) (maxCount ?: 0) else 0,
                    holidayAdjust = holiday,
                )
                // [G4] 改了金額、又有提前產生的未到期紀錄：先問要不要一併更新
                // [FINAL] 改了帳戶、轉入帳戶、類型、分類也要問（金額以帳戶幣別計，帳戶跟金額要一起改）
                saving = true
                scope.launch {
                    val o = original
                    val today = LocalDate.now().toEpochDay()
                    val changed = o != null && (
                        o.amount != t.amount || o.type != t.type || o.accountId != t.accountId ||
                            o.toAccountId != t.toAccountId || o.categoryId != t.categoryId
                        )
                    val future = if (o != null && changed) repo.dao.futureTemplateEntryCount(o.id, today) else 0
                    val following = if (o != null && future > 0) {
                        repo.dao.futureTemplateEntryCountFollowing(o.id, today, o.type, o.amount, o.accountId, o.toAccountId)
                    } else {
                        0
                    }
                    if (following > 0) {
                        saving = false
                        pendingSkipped = future - following
                        pending = t to following
                    } else {
                        save(t, updateFuture = false)
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            Box(Modifier.padding(16.dp)) {
                SegmentToggle(listOf("支出", "收入", "轉帳"), type, onSelect = { type = it; categoryId = null }, onHeader = false)
            }
            FormText("名稱（例如：房租、薪水）", name, { name = it })
            // [R2C] 帳戶不是本位幣時，金額欄前面標幣別
            MoneyField("金額", amount, { amount = it }, prefix = if (curCode != lk.base) currencyInfo(curCode).symbol else "")
            if (showErrors && (amount ?: 0L) <= 0) FieldError("請輸入金額") // [R2C]
            FormRow(if (type == EntryType.TRANSFER) "轉出帳戶" else "帳戶", lk.accounts[accountId]?.name ?: "選擇", onClick = { dialog = "account" })
            if (type == EntryType.TRANSFER) {
                FormRow("轉入帳戶", toAccountId?.let { lk.accounts[it]?.name } ?: "選擇", onClick = { dialog = "to" })
                if (showErrors && (toAccountId == null || toAccountId == accountId)) FieldError("請選擇不同的轉入帳戶") // [R2C]
                // [R2C] 跨幣別轉帳：轉入金額存檔時依今天匯率換算，之後每期都用這個金額
                val toCode = lk.currencyOf(toAccountId)
                val amt = amount ?: 0L
                if (toAccountId != null && toAccountId != accountId && toCode != curCode && amt > 0) {
                    val hasRate = (curCode == "TWD" || lk.rates.containsKey(curCode)) && (toCode == "TWD" || lk.rates.containsKey(toCode))
                    TemplateHint(
                        if (hasRate) {
                            "每期轉入 ${formatMoney(Fx.convert(amt, curCode, toCode, lk.rates), toCode)}（依今天匯率換算，之後每期都用這個金額）"
                        } else {
                            "還沒有 $curCode／$toCode 的匯率，轉入金額會跟轉出金額一樣（不換算）。"
                        },
                        if (hasRate) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                FormRow("分類", if (categoryId == null) "選擇" else lk.categoryLabel(categoryId), onClick = { dialog = "category" })
                if (showErrors && categoryId == null) FieldError("請選擇分類") // [R2C]
                FormRow("標籤", tagIds.mapNotNull { id -> allTags.firstOrNull { it.id == id }?.name }.joinToString(" ") { tagLabel(it) }.ifBlank { "無" } /* [FINAL2] */, onClick = { dialog = "tags" })
            }
            if (members.size > 1) FormRow("成員", members.firstOrNull { it.id == memberId }?.name ?: "不指定", onClick = { dialog = "member" })
            FormText("備註", note, { note = it }, maxLen = 80)
            SectionTitle("週期")
            FormRow("頻率", Freq.labels[freq], onClick = { dialog = "freq" })
            FormRow("開始日期", shortDate(start.toDate()), onClick = { pickDate(context, start.toDate()) { start = it.toEpochDay() } })
            // [G4] 開始日期的提示：重新排程、日期太早、儲存後會補記幾筆
            when {
                tooEarlyMsg != null -> TemplateHint(tooEarlyMsg, MaterialTheme.colorScheme.error)
                reschedule -> TemplateHint("改了頻率或開始日期：已經產生的紀錄會保留，從新的開始日期重新排程。")
            }
            backfill?.let { m ->
                val range = listOfNotNull(m.first, m.last).distinct().joinToString("～") { shortDate(it) }
                TemplateHint("儲存後會補記 ${m.count} 筆今天以前的紀錄（$range），會算進帳戶餘額。", MaterialTheme.colorScheme.primary)
            }
            FormRow("結束", listOf("不結束", "到某一天", "固定期數")[endMode], onClick = { dialog = "end" })
            if (endMode == 1) FormRow("結束日期", shortDate(endDay.toDate()), onClick = { pickDate(context, endDay.toDate()) { endDay = it.toEpochDay() } })
            if (showErrors && endMode == 1 && endDay < start) FieldError("結束日期不能早於開始日期") // [R2C]
            if (endMode == 2) IntField("期數", maxCount, { maxCount = it }, "期")
            if (showErrors && endMode == 2) { // [R2C]
                FieldError(
                    when {
                        (maxCount ?: 0) < 1 -> "請輸入期數"
                        reschedule && (maxCount ?: 0) <= passed -> "期數要大於已經過的 $passed 期"
                        else -> null
                    },
                )
            }
            if (endMode == 2 && passed > 0) TemplateHint("期數包含已經過的 $passed 期。") // [G4]
            FormRow("遇假日", listOf("不調整", "提前到前一個上班日", "順延到下一個上班日")[holiday], onClick = { dialog = "holiday" })
            Text(
                if (repo.settings.holidayMode.value == 0) "※ 依台灣國定假日判斷（含補假、補班），可在「一般設定」改成只看週六日。" else "※ 目前只看週六日（可在「一般設定」改用台灣國定假日）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(40.dp))
        }
    }

    when (dialog) {
        // [R2C] 轉出、轉入分開標題，勾選目前的帳戶
        "account", "to" -> SelectDialog(
            when {
                dialog == "to" -> "轉入帳戶"
                type == EntryType.TRANSFER -> "轉出帳戶"
                else -> "帳戶"
            },
            accounts, { it.name }, { dialog = "" }, leading = { it.emoji },
            isSelected = { it.id == (if (dialog == "to") toAccountId else accountId) },
        ) {
            if (dialog == "to") toAccountId = it.id else accountId = it.id
            dialog = ""
        }
        "category" -> CategorySelect(type, { dialog = "" }, selectedId = categoryId) {
            categoryId = it.id
            dialog = ""
        }
        "member" -> SelectDialog("成員", listOf<Member?>(null) + members, { it?.name ?: "不指定" }, { dialog = "" }, isSelected = { it?.id == memberId } /* [FINAL2] */) {
            memberId = it?.id
            dialog = ""
        }
        "tags" -> TagPickerDialog(allTags, tagIds, onToggle = { id -> tagCsv = (if (id in tagIds) tagIds - id else tagIds + id).joinToString(",") }, onCreate = { n ->
            scope.launch {
                val id = repo.dao.insertTag(Tag(name = n, color = SwatchColors[allTags.size % SwatchColors.size], sortOrder = allTags.size))
                tagCsv = (tagCsv.split(',').mapNotNull { it.trim().toLongOrNull() } + id).joinToString(",")
            }
        }, onDismiss = { dialog = "" })
        "freq" -> SelectDialog("頻率", Freq.labels.indices.toList(), { Freq.labels[it] }, { dialog = "" }, isSelected = { it == freq }) {
            freq = it
            dialog = ""
        }
        "end" -> SelectDialog("結束", listOf(0, 1, 2), { listOf("不結束", "到某一天", "固定期數")[it] }, { dialog = "" }, isSelected = { it == endMode }) {
            endMode = it
            dialog = ""
        }
        "holiday" -> SelectDialog("遇假日", listOf(0, 1, 2), { listOf("不調整", "提前到前一個上班日", "順延到下一個上班日")[it] }, { dialog = "" }, isSelected = { it == holiday }) {
            holiday = it
            dialog = ""
        }
        "delete" -> ConfirmDialog(
            if (name.isBlank()) "刪除這個固定收支？" else "刪除固定收支「${name.trim()}」？",
            // [G4] 提前產生的未到期紀錄也會留著
            "已經產生的紀錄會保留，之後不再自動產生。" +
                if (repo.settings.horizon.value > 0) "提前產生、日期還沒到的紀錄也會保留，到了日期會算進帳戶餘額；不需要的話請到明細刪除。" else "",
            onConfirm = {
                scope.launch {
                    repo.dao.deleteTemplate(id)
                    nav.popBackStack()
                }
            },
            onDismiss = { dialog = "" },
        )
        // [G4] 按返回時有還沒存的修改
        "discard" -> ConfirmDialog(
            title = if (id == 0L) "放棄新增的固定收支？" else "放棄修改？",
            text = "剛才輸入的內容不會儲存。",
            confirmLabel = "放棄",
            onConfirm = { nav.popBackStack() },
            onDismiss = { dialog = "" },
        )
    }
    // [G4] 改了金額：已提前產生、日期還沒到的紀錄要不要一起改（點對話框外面＝先不存）
    pending?.let { (t, n) ->
        val cur = lk.currencyOf(t.accountId)
        // [FINAL] 一併更新會改的內容：金額一定列出（用新帳戶的幣別），有改的帳戶、轉入帳戶、類型、分類也列出
        val o = original
        val target = buildList {
            if (o != null && o.type != t.type) add(EntryType.label(t.type))
            add(formatMoney(t.amount, cur))
            val accName = lk.accounts[t.accountId]?.name.orEmpty()
            if (o == null || o.accountId != t.accountId) add(if (t.type == EntryType.TRANSFER) "從「$accName」轉出" else "記在「$accName」")
            if (t.type == EntryType.TRANSFER && (o == null || o.toAccountId != t.toAccountId)) {
                add("轉入「${t.toAccountId?.let { lk.accounts[it]?.name }.orEmpty()}」")
            }
            if (t.type != EntryType.TRANSFER && (o == null || o.type != t.type || o.categoryId != t.categoryId)) add("分類「${lk.categoryLabel(t.categoryId)}」")
        }.joinToString("、")
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("要一併更新 $n 筆還沒到期的紀錄嗎？") },
            text = {
                Text(
                    "這個固定收支已經提前產生了 $n 筆日期還沒到的紀錄。\n一併更新：這幾筆也改成 $target。\n不更新：這幾筆維持原本的設定，之後產生的才用新設定。" +
                        if (pendingSkipped > 0) "\n另外 $pendingSkipped 筆你手動改過金額或帳戶，不會動。" else "",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    saving = true
                    scope.launch { save(t, updateFuture = true) }
                }) { Text("一併更新") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pending = null
                    saving = true
                    scope.launch { save(t, updateFuture = false) }
                }) { Text("不更新") }
            },
        )
    }
}

// ======================= 信用卡分期 =======================

@Composable
fun InstallmentsScreen() {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val bookId by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    val list by rememberFlow(emptyList<Installment>(), bookId) { repo.dao.installments(bookId) }
    val today = LocalDate.now()
    // [G5] 已繳期數跟詳細頁用同一個規則：數這個分期日期在今天（含）以前的紀錄
    val paidCounts by rememberFlow(emptyList<IdSum>(), today) { repo.dao.installmentPaidCounts(today.toEpochDay()) }
    val paidMap = paidCounts.associate { it.id to it.total.toInt() }
    // [R3F] 未繳金額（日期在今天以後的紀錄合計），跟詳細頁的「未繳」同一個規則；null＝還在讀
    val unpaidRows by rememberFlow<List<IdSum>?>(null, today) { repo.dao.installmentUnpaidSums(today.toEpochDay()) }
    val unpaidMap = unpaidRows?.associate { it.id to it.total }
    // [R2C] 還沒繳清的排前面，已繳清的排到後面（同一組維持原本的順序）
    val sorted = remember(list, paidCounts) { list.sortedBy { (paidMap[it.id] ?: 0) >= it.periods } }
    SubScreen(title = "信用卡分期", fab = { AddFab { nav.navigate(Routes.installmentEdit()) } }) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            if (list.isEmpty()) item { EmptyHint("沒有分期付款", "新增後會把每一期自動記到信用卡帳戶") }
            items(sorted, key = { it.id }) { inst ->
                val paid = (paidMap[inst.id] ?: 0).coerceAtMost(inst.periods)
                val done = paid >= inst.periods // [R2C] 已繳清：名稱加註、整列淡化（跟貸款的「已還清」一致）
                val fg = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                // [R3F] 右邊突顯對帳要看的數字：每期金額、剩幾期、還沒繳的金額；總額移到副標
                val cur = lk.currencyOf(inst.accountId)
                val typical = remember(inst) { installmentTypical(inst) }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { nav.navigate(Routes.installment(inst.id)) }
                        .padding(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(inst.name + if (done) "（已繳清）" else "", style = MaterialTheme.typography.bodyLarge, color = fg)
                            Text(
                                "${lk.accounts[inst.accountId]?.name ?: ""}・總額 ${formatMoney(inst.total, cur)}" +
                                    if (inst.annualRate > 0) "・年利率 ${rateLabel(inst.annualRate)}%" else "・零利率",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text("每期 ${formatMoney(typical, cur)}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = fg)
                            Text(
                                when {
                                    done -> "已繳 $paid/${inst.periods} 期"
                                    unpaidMap == null -> "剩 ${inst.periods - paid} 期"
                                    else -> "剩 ${inst.periods - paid} 期・未繳 ${formatMoney(unpaidMap[inst.id] ?: 0L, cur)}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = fg,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    ProgressBar(paid.toFloat() / inst.periods.coerceAtLeast(1), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.surfaceVariant)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

/** [G5] 新增（id = 0）或編輯分期 */
@Composable
fun InstallmentEditScreen(id: Long = 0L) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cards = lk.accounts.values.filter { !it.archived }.sortedBy { if (it.type == AccountType.CREDIT) 0 else 1 }
    // [G5] 欄位用 rememberSaveable：旋轉螢幕、切換深色模式、改字級之後還在
    var loaded by rememberSaveable { mutableStateOf(id == 0L) }
    var name by rememberSaveable { mutableStateOf("") }
    // [R3F] 預設只取信用卡帳戶；沒有信用卡帳戶就留空（顯示「選擇」），不會默默把每一期記到現金或銀行帳戶
    var accountId by rememberSaveable { mutableStateOf(cards.firstOrNull { it.type == AccountType.CREDIT }?.id) }
    var categoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var total by rememberSaveable { mutableStateOf<Long?>(null) }
    var periods by rememberSaveable { mutableStateOf<Int?>(12) }
    var rate by rememberSaveable { mutableStateOf<Double?>(0.0) }
    var first by rememberSaveable { mutableLongStateOf(LocalDate.now().plusMonths(1).toEpochDay()) }
    var remainderFirst by rememberSaveable { mutableStateOf(true) }
    var dialog by remember { mutableStateOf("") }
    // [G5] 編輯：每次都重新讀原始資料，但只有第一次（!loaded）才填進欄位，旋轉後不會蓋掉還沒存的修改
    var original by remember { mutableStateOf<Installment?>(null) }
    val entries by rememberFlow(emptyList<Entry>(), id) {
        if (id > 0) repo.dao.entriesOfInstallment(id) else kotlinx.coroutines.flow.flowOf(emptyList<Entry>())
    }
    LaunchedEffect(id) {
        if (id == 0L) return@LaunchedEffect
        val i = repo.dao.installment(id)
        if (i == null) {
            nav.popBackStack()
            return@LaunchedEffect
        }
        original = i
        if (!loaded) {
            name = i.name
            accountId = i.accountId
            categoryId = i.categoryId
            total = i.total
            periods = i.periods
            rate = i.annualRate
            first = i.firstDay
            remainderFirst = i.remainderFirst
            loaded = true
        }
    }
    // 資料載入前不畫表單：金額、期數欄位的文字只在第一次顯示時取值
    if (!loaded) return

    // [G5] 有沒有還沒存的修改（按返回時先確認）
    val sig = listOf(name, accountId, categoryId, total, periods, rate, first, remainderFirst).joinToString("|")
    val initialSig = rememberSaveable { sig }
    val dirty = sig != initialSig
    BackHandler(enabled = dirty && dialog.isEmpty()) { dialog = "discard" }

    val cur = lk.currencyOf(accountId)
    // [R3F] 編輯時只能換成同幣別的卡（已到期的期數是用原本卡片的幣別記的）
    val originalCur = original?.let { o -> lk.accounts[o.accountId]?.currency }
    val currencyMismatch = originalCur != null && accountId?.let { a -> lk.accounts[a]?.let { it.currency != originalCur } } == true
    val cardOptions = if (originalCur != null) cards.filter { it.currency == originalCur } else cards
    val draft = if ((total ?: 0L) > 0 && (periods ?: 0) in 1..120) {
        (original ?: Installment(bookId = 0, name = "", accountId = 0, total = 0, periods = 1, firstDay = first)).copy(
            total = total!!, periods = periods!!, annualRate = rate ?: 0.0, firstDay = first, remainderFirst = remainderFirst,
        )
    } else {
        null
    }
    val preview = draft?.let { Amortization.installmentAmounts(it) }.orEmpty()
    // [G5] 編輯：已到期的期數保留；總額、期數、利率、日期有改才重產之後的期數
    val kept = if (id > 0) repo.installmentKeptPeriods(entries) else 0
    val rebuild = original?.let { o -> draft != null && repo.installmentScheduleChanged(o, draft) } ?: false
    // [R2C] 重新產生時會蓋掉幾期手動改過的紀錄（含收據）
    val overwrite = remember(original, entries, kept, lk) { original?.let { installmentOverwrite(it, entries, kept, lk) } }
    val lost = if (rebuild) overwrite?.edited ?: 0 else 0
    // [R2C] 防連按：存檔中停用「儲存」，只存一次、只退一頁
    var saving by remember { mutableStateOf(false) }
    var showErrors by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun doSave() {
        if (saving) return
        val o = original
        val fields = (o ?: Installment(bookId = repo.settings.bookId.value, name = "", accountId = 0, total = 0, periods = 1, firstDay = first)).copy(
            name = name.trim().ifBlank { "分期付款" }, accountId = accountId!!, categoryId = categoryId,
            total = total!!, periods = periods!!, annualRate = rate!!, firstDay = first, remainderFirst = remainderFirst,
        )
        saving = true
        scope.launch {
            if (o == null) {
                repo.createInstallment(fields)
                // [R3F] 新增也提示：一次自動產生的紀錄記到哪張卡、第 1 期是哪天
                UiMessages.show("已新增分期，${fields.periods} 期已記到「${lk.accounts[fields.accountId]?.name.orEmpty()}」，第 1 期 ${shortDate(fields.firstDay.toDate())}")
            } else {
                val from = repo.updateInstallment(fields)
                UiMessages.show(
                    when (from) {
                        null -> "已更新分期"
                        1 -> "已更新分期，各期紀錄已依新設定重新產生"
                        else -> "已更新分期，第 ${from} 期起依新設定重新產生"
                    },
                )
            }
            nav.popBackStack()
        }
    }

    SubScreen(
        title = if (id == 0L) "新增分期" else "編輯分期",
        onBack = { if (dirty) dialog = "discard" else nav.popBackStack() },
        actions = {
            SaveHeaderButton(saving) {
                if (saving) return@SaveHeaderButton
                focus.clearFocus()
                val err = when {
                    accountId?.let { lk.accounts[it] } == null -> "請選擇信用卡"
                    (total ?: 0L) <= 0 -> "請輸入總金額"
                    (periods ?: 0) !in 1..120 -> "期數需介於 1～120"
                    rate == null -> "請輸入年利率（零利率填 0）"
                    categoryId == null -> "請選擇分類"
                    id > 0 && original == null -> "資料還在載入，請稍候再存"
                    // 已到期的期數金額是用原本卡片的幣別記的，換成不同幣別的卡不會換算
                    original?.let { o -> lk.accounts[o.accountId]?.currency } != null &&
                        accountId?.let { lk.accounts[it]?.currency } != original?.let { o -> lk.accounts[o.accountId]?.currency } ->
                        "不能改成不同幣別的信用卡（已記的金額不會換算）；請刪除這筆分期後重新建立"
                    rebuild && (periods ?: 0) < kept -> "已經到期 ${kept} 期，期數不能少於 ${kept} 期"
                    else -> null
                }
                if (err != null) {
                    showErrors = true
                    UiMessages.show(err)
                    return@SaveHeaderButton
                }
                // [R2C] 會蓋掉手動改過的期數：先確認
                if (lost > 0) dialog = "overwrite" else doSave()
            }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(8.dp))
            FormText("名稱（例如：iPhone 分期）", name, { name = it })
            FormRow("信用卡", accountId?.let { lk.accounts[it]?.name } ?: "選擇", onClick = { dialog = "account" })
            if (showErrors && accountId?.let { lk.accounts[it] } == null) FieldError("請選擇信用卡") // [R2C]
            // [R3F] 換成不同幣別的卡：就地說明，不用等按儲存
            if (currencyMismatch) FieldError("不能改成不同幣別的信用卡（已記的金額不會換算）")
            FormRow("分類", if (categoryId == null) "選擇" else lk.categoryLabel(categoryId), onClick = { dialog = "category" })
            if (showErrors && categoryId == null) FieldError("請選擇分類") // [R2C]
            MoneyField("總金額", total, { total = it }, prefix = if (cur != lk.base) currencyInfo(cur).symbol else "") // [R2C] 外幣卡標幣別
            if (showErrors && (total ?: 0L) <= 0) FieldError("請輸入總金額") // [R2C]
            IntField("期數", periods, { periods = it }, "期")
            if (showErrors) { // [R2C]
                FieldError(
                    when {
                        (periods ?: 0) !in 1..120 -> "期數需介於 1～120"
                        rebuild && (periods ?: 0) < kept -> "已經到期 $kept 期，期數不能少於 $kept 期"
                        else -> null
                    },
                )
            }
            DecimalField("年利率", rate, { rate = it }, "%")
            if (showErrors && rate == null) FieldError("請輸入年利率（零利率填 0）") // [R2C]
            FormRow("第一期日期", shortDate(first.toDate()), onClick = { pickDate(context, first.toDate()) { first = it.toEpochDay() } })
            // [G5] 有利率時每期金額都一樣，用不到零頭設定
            if ((rate ?: 0.0) == 0.0) SwitchRow(null, "無法整除的金額併入首期", "關閉則併入最後一期", remainderFirst) { remainderFirst = it }
            if (preview.isNotEmpty()) {
                SectionTitle("試算")
                Text(installmentPreviewText(preview, total ?: 0L, remainderFirst, cur), modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (id > 0 && original != null) {
                // [G5] 說明儲存後各期紀錄會怎麼變，金額要能跟對帳單對得起來
                val keptSum = entries.filter { it.period <= kept }.sumOf { it.amount }
                val newSum = preview.drop(kept).sum()
                val keptLabel = if (kept == 1) "第 1 期" else "第 1～${kept} 期"
                // [R2C] 寫出實際會被覆蓋的期數；有會被覆蓋的手動修改時用錯誤色
                val lostNote = if (lost > 0) "其中 $lost 期手動改過（金額、日期、標籤、收據等），會被覆蓋" else "不會蓋掉任何手動修改"
                Text(
                    when {
                        // [FINAL] 信用卡、分類只套用到還沒手動改過的期數
                        !rebuild -> "改名稱會套用到所有期數；改了信用卡或分類，會套用到還沒手動改過的期數。標籤、收據、手動改過的金額都保留。"
                        kept == 0 -> "改了總金額、期數、利率或日期：儲存後所有期數會依新設定重新產生；$lostNote。"
                        else -> "已到期的${keptLabel}保留原本的紀錄（共 ${formatMoney(keptSum, cur)}）；第 ${kept + 1} 期起依新設定重新產生" +
                            "（共 ${formatMoney(newSum, cur)}），$lostNote。合計 ${formatMoney(keptSum + newSum, cur)}。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (lost > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            Spacer(Modifier.height(40.dp))
        }
    }
    when (dialog) {
        "account" -> SelectDialog(
            "信用卡", cardOptions, { it.name + if (it.type != AccountType.CREDIT) "（${AccountType.labels[it.type]}）" else "" }, { dialog = "" },
            leading = { it.emoji }, isSelected = { it.id == accountId },
            // [R3F] 編輯時寫明為什麼只列同幣別的卡；還沒有信用卡帳戶時提供新增入口
            footer = {
                Column {
                    if (originalCur != null && cardOptions.size < cards.size) {
                        TemplateHint("只列出${currencyInfo(originalCur).name}的帳戶：已記的期數金額不會換算。")
                    }
                    if (cards.none { it.type == AccountType.CREDIT }) {
                        TemplateHint("還沒有信用卡帳戶。分期每一期會記在這個帳戶，建議先新增信用卡帳戶。")
                        TextButton(onClick = {
                            dialog = ""
                            nav.navigate(Routes.accountEdit())
                        }) { Text("新增帳戶") }
                    }
                }
            },
        ) {
            accountId = it.id
            dialog = ""
        }
        "category" -> CategorySelect(EntryType.EXPENSE, { dialog = "" }, selectedId = categoryId) {
            categoryId = it.id
            dialog = ""
        }
        "discard" -> ConfirmDialog(
            title = if (id == 0L) "放棄這筆分期？" else "放棄修改？",
            text = "剛才輸入的內容不會儲存。",
            confirmLabel = "放棄",
            onConfirm = { nav.popBackStack() },
            onDismiss = { dialog = "" },
        )
        // [R2C] 改總額、期數、利率、日期會蓋掉手動改過的期數：存檔前寫明會覆蓋幾期（含收據）
        "overwrite" -> {
            val ow = overwrite
            val range = if (ow == null || ow.from == ow.to) "第 ${ow?.from ?: kept + 1} 期" else "第 ${ow.from}～${ow.to} 期"
            ConfirmDialog(
                title = "要覆蓋手動改過的 $lost 期嗎？",
                text = "儲存後原本的${range}會刪除，依新設定重新產生。其中 $lost 期你手動改過（金額、日期、標籤、發票等）" +
                    (if ((ow?.receipts ?: 0) > 0) "，${ow?.receipts} 期有收據照片" else "") +
                    "；這些修改" + (if ((ow?.receipts ?: 0) > 0) "和收據" else "") + "會一起刪除，不能復原。",
                confirmLabel = "覆蓋並儲存",
                onConfirm = { doSave() },
                onDismiss = { dialog = "" },
            )
        }
    }
}

/** [G5] 分期試算：一般每期金額；首期或末期不一樣時另外標出 */
private fun installmentPreviewText(preview: List<Long>, total: Long, remainderFirst: Boolean, cur: String): String {
    val typical = if (remainderFirst) preview.last() else preview.first()
    val sum = preview.sum()
    return "每期 ${formatMoney(typical, cur)}" +
        (if (preview.first() != typical) "（首期 ${formatMoney(preview.first(), cur)}）" else "") +
        (if (preview.last() != typical) "（末期 ${formatMoney(preview.last(), cur)}）" else "") +
        "・總繳 ${formatMoney(sum, cur)}" +
        (if (sum != total) "・利息 ${formatMoney(sum - total, cur)}" else "")
}

/** [G5] 年利率顯示：整數不帶小數點（2 而不是 2.0） */
private fun rateLabel(r: Double): String = if (r == Math.floor(r) && !r.isInfinite()) r.toLong().toString() else r.toString()

@Composable
fun InstallmentDetailScreen(id: Long) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val scope = rememberCoroutineScope()
    // [R3F] null＝還在讀：讀到之前不畫，抬頭的已繳、未繳不會先閃一下 0
    val entriesOrNull by rememberFlow<List<Entry>?>(null, id) { repo.dao.entriesOfInstallment(id) }
    // [G5] 用 Flow 讀：編輯完回到這頁會自動更新
    val inst by rememberFlow<Installment?>(null, id) { repo.dao.installmentFlow(id) }
    var confirm by remember { mutableStateOf(false) }
    val i = inst ?: return
    val entries = entriesOrNull ?: return
    val today = LocalDate.now().toEpochDay()
    // [G5] 抬頭摘要：卡名、每期金額、剩餘期數；金額帶卡片幣別
    val cur = lk.currencyOf(i.accountId)
    val amounts = remember(i) { Amortization.installmentAmounts(i) }
    val typical = remember(i) { installmentTypical(i) } // [R3F] 跟列表同一個算法
    val paidCount = entries.count { it.epochDay <= today } // 跟列表（installmentPaidCounts）同一個規則
    val unpaid = entries.filter { it.epochDay > today }.sumOf { it.amount }
    SubScreen(
        title = i.name,
        actions = {
            HeaderTextButton("編輯") { nav.navigate(Routes.installmentEdit(id)) }
            HeaderTextButton("刪除") { confirm = true }
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            item {
                // [R3F] 抬頭比照貸款詳細頁：每期金額、已繳、未繳做成主要數字；卡名、總額、利率放在下面一行
                Column(Modifier.padding(16.dp)) {
                    val left = (i.periods - paidCount).coerceAtLeast(0)
                    Row {
                        StatBox("每期金額", formatMoney(typical, cur), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                        StatBox("已繳", "$paidCount/${i.periods} 期", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                        StatBox(if (left > 0) "未繳（剩 $left 期）" else "未繳", formatMoney(unpaid, cur), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "${lk.accounts[i.accountId]?.name ?: "未指定信用卡"}・總金額 ${formatMoney(i.total, cur)}" +
                            (if (i.annualRate > 0) "・年利率 ${rateLabel(i.annualRate)}%" else "・零利率") +
                            (if (amounts.isNotEmpty() && amounts.first() != typical) "・首期 ${formatMoney(amounts.first(), cur)}" else "") +
                            (if (amounts.isNotEmpty() && amounts.last() != typical) "・末期 ${formatMoney(amounts.last(), cur)}" else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // [R2C] 表頭；勾號一律保留位置讓金額對齊；下一期反白（比照貸款還款計畫）
            if (entries.isNotEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            val hs = MaterialTheme.typography.labelMedium
                            val hc = MaterialTheme.colorScheme.onSurfaceVariant
                            Text("期", style = hs, color = hc, modifier = Modifier.weight(0.8f))
                            Text("日期", style = hs, color = hc, modifier = Modifier.weight(1.2f))
                            Text("金額", style = hs, color = hc, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(20.dp))
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
            val nextId = entries.firstOrNull { it.epochDay > today }?.id
            items(entries, key = { it.id }) { e ->
                val paid = e.epochDay <= today
                val isNext = e.id == nextId
                val fg = if (isNext) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (isNext) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable { nav.navigate(Routes.entry(id = e.id)) }
                        .then(if (isNext) Modifier.semantics { stateDescription = "下一期" } else Modifier)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("第 ${e.period} 期", color = fg, modifier = Modifier.weight(0.8f))
                    Text(
                        shortDate(e.epochDay.toDate()),
                        color = if (isNext) fg else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1.2f),
                    )
                    Text(
                        formatMoney(e.amount, lk.currencyOf(e.accountId)),
                        color = fg,
                        fontWeight = if (paid) FontWeight.Normal else FontWeight.SemiBold,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                    )
                    Box(Modifier.width(20.dp), contentAlignment = Alignment.CenterEnd) {
                        if (paid) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = "已繳",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
    if (confirm) {
        ConfirmDialog(if (i.name.isBlank()) "刪除這筆分期？" else "刪除分期「${i.name}」？", "所有期數的紀錄（包含已繳）都會一起刪除。", onConfirm = {
            scope.launch {
                repo.deleteInstallment(id)
                nav.popBackStack()
            }
        }, onDismiss = { confirm = false })
    }
}

// ======================= 貸款 =======================

@Composable
fun LoansScreen() {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val bookId by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    val loans by rememberFlow(emptyList<Loan>(), bookId) { repo.dao.loans(bookId) }
    SubScreen(title = "貸款", fab = { AddFab { nav.navigate(Routes.loanEdit()) } }) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            if (loans.isEmpty()) item { EmptyHint("沒有貸款", "新增房貸、車貸、信貸，每期自動記錄本金與利息") }
            items(loans, key = { it.id }) { loan ->
                var schedule by remember(loan) { mutableStateOf(emptyList<tw.dailyledger.domain.ScheduleRow>()) }
                var rateNow by remember(loan) { mutableStateOf(loan.annualRate) } // [G5] 套用利率調整後的目前利率
                LaunchedEffect(loan) {
                    val events = repo.dao.loanEventsOnce(loan.id)
                    schedule = Amortization.loanSchedule(loan, events)
                    rateNow = loanRateOn(loan, events)
                }
                val paid = loan.generatedPeriods
                val remaining = schedule.lastOrNull { it.period <= paid }?.balanceAfter ?: loan.principal
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { nav.navigate(Routes.loan(loan.id)) }
                        .padding(16.dp),
                ) {
                    Row {
                        Text(loan.name + if (!loan.active) "（已還清）" else "", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text("剩 ${formatMoney(remaining)}", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        "本金 ${formatMoney(loan.principal)}・年利率 ${rateLabel(rateNow)}%・已還 $paid/${schedule.size} 期",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    ProgressBar(1f - remaining.toFloat() / loan.principal.coerceAtLeast(1), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.surfaceVariant)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

/** 新增貸款；[G5] id > 0 時是「編輯貸款」，只能改不影響攤還的欄位（LoanInfoEditScreen） */
@Composable
fun LoanEditScreen(id: Long = 0L) {
    if (id > 0) {
        LoanInfoEditScreen(id)
        return
    }
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val categories by rememberFlow(emptyList<Category>()) { repo.dao.categories() }
    // [R3F] 還款帳戶只列本位幣帳戶：貸款帳戶以本位幣建立（Repo.createLoan），每期轉帳不會換算
    // [FINAL6] 預設帳戶從本位幣帳戶挑；「簡易記帳」沒有貸款帳戶，選單不限幣別（見下面的 "account" 對話框）
    val accounts = loanPayAccounts(lk, lk.base)
    // [G5] 欄位用 rememberSaveable：旋轉螢幕、切換深色模式、改字級之後還在
    var name by rememberSaveable { mutableStateOf("") }
    var principal by rememberSaveable { mutableStateOf<Long?>(null) }
    var rate by rememberSaveable { mutableStateOf<Double?>(null) }
    var months by rememberSaveable { mutableStateOf<Int?>(240) } // [G5] 年限（年）改成還款期數（月）
    var first by rememberSaveable { mutableLongStateOf(LocalDate.now().plusMonths(1).toEpochDay()) }
    var method by rememberSaveable { mutableIntStateOf(0) }
    var grace by rememberSaveable { mutableStateOf<Int?>(0) }
    var payAccount by rememberSaveable { mutableStateOf(accounts.firstOrNull { it.type == AccountType.BANK }?.id ?: accounts.firstOrNull()?.id) }
    var interestCat by rememberSaveable { mutableStateOf<Long?>(null) }
    var rounding by rememberSaveable { mutableIntStateOf(0) }
    var bonusPrincipal by rememberSaveable { mutableStateOf<Long?>(null) }
    var bonusM1 by rememberSaveable { mutableStateOf<Int?>(null) }
    var bonusM2 by rememberSaveable { mutableStateOf<Int?>(null) }
    var simple by rememberSaveable { mutableStateOf(false) }
    // [G5] 第一期還款日在今天以前時，過去的期數要不要補記到還款帳戶（預設不補記）
    var backfill by rememberSaveable { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }
    LaunchedEffect(categories) {
        if (interestCat == null) interestCat = categories.firstOrNull { it.type == EntryType.EXPENSE && it.name == "貸款利息" }?.id
    }
    // [G5] 有沒有還沒存的輸入（利息分類會在分類載入後自動帶入預設值，所以不算）
    val sig = listOf(name, principal, rate, months, first, method, grace, payAccount, rounding, bonusPrincipal, bonusM1, bonusM2, simple, backfill).joinToString("|")
    val initialSig = rememberSaveable { sig }
    val dirty = sig != initialSig
    BackHandler(enabled = dirty && dialog.isEmpty()) { dialog = "discard" }
    val draft = if ((principal ?: 0L) > 0 && rate != null && (months ?: 0) in 1..600) {
        Loan(
            bookId = 0, name = "", principal = principal!!, annualRate = rate!!, months = months!!, firstDay = first, method = method,
            graceMonths = grace ?: 0, payAccountId = 0, loanAccountId = 0, rounding = rounding,
            bonusPrincipal = bonusPrincipal ?: 0L, bonusMonth1 = (bonusM1 ?: 0).takeIf { it in 1..12 } ?: 0,
            bonusMonth2 = (bonusM2 ?: 0).takeIf { it in 1..12 } ?: 0, simple = simple,
            createdAt = 0L, // [G5] 固定值，試算才不會每次重畫都重算
        )
    } else {
        null
    }
    val preview = remember(draft) { draft?.let { Amortization.loanSchedule(it, emptyList()) }.orEmpty() }
    // [G5] 第一期還款日在今天以前：今天以前已經過的最後一期（跟 Repo.createLoan 不補記時用同一個規則）
    val today = LocalDate.now()
    val firstInPast = first < today.toEpochDay()
    val pastRow = remember(draft, today) { draft?.let { repo.loanPeriodsBefore(it, today) } }
    // [R2C] 防連按（createLoan 會跑 runGenerators，時間窗比較大）；按過儲存才在欄位下方顯示錯誤
    var saving by remember { mutableStateOf(false) }
    var showErrors by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    // [R2C] 寬限期、記帳方式、金額取整、獎金還款收在「進階設定」；有改過的值時預設展開
    var advanced by rememberSaveable { mutableStateOf((grace ?: 0) > 0 || simple || rounding != 0 || (bonusPrincipal ?: 0L) > 0) }
    // [R2C] 各欄位的錯誤（跟存檔的檢查同一套規則）
    val principalErr = if ((principal ?: 0L) <= 0) "請輸入貸款本金" else null
    val rateErr = if (rate == null) "請輸入年利率（無息請填 0）" else null
    val monthsErr = if ((months ?: 0) !in 1..600) "還款期數需介於 1～600" else null
    val graceErr = if (draft != null && (grace ?: 0) >= draft.months) "寬限期要比還款期數短" else null
    // [FINAL6] 先用「簡易記帳」選了外幣帳戶、再改回一般貸款時，貸款帳戶是本位幣，每期轉帳不會換算：要換成本位幣帳戶才能存
    val payCurErr = payAccount?.let { lk.accounts[it] }?.takeIf { !simple && it.currency != lk.base }?.let {
        "還款帳戶要是${currencyInfo(lk.base).name}帳戶：貸款以${currencyInfo(lk.base).name}計，「${it.name}」的金額不會換算"
    }
    val payErr = if (payAccount?.let { lk.accounts[it] } == null) "請選擇還款帳戶" else payCurErr
    val bonusOn = (bonusPrincipal ?: 0L) > 0
    val bonusPrincipalErr = if (draft != null && bonusOn && (bonusPrincipal ?: 0L) >= draft.principal) "獎金還款的本金要小於貸款本金" else null
    val bonusMonthErr = when {
        !bonusOn -> null
        listOfNotNull(bonusM1, bonusM2).any { it !in 1..12 } -> "獎金月份要填 1～12" // [R2C] 填錯不再默默忽略
        bonusM1 == null && bonusM2 == null -> "請輸入獎金月份（1～12）"
        else -> null
    }

    SubScreen(
        title = "新增貸款",
        onBack = { if (dirty) dialog = "discard" else nav.popBackStack() },
        actions = {
            SaveHeaderButton(saving) {
                if (saving) return@SaveHeaderButton
                focus.clearFocus()
                val err = principalErr ?: rateErr ?: monthsErr ?: (if (draft == null) "請輸入本金、年利率與還款期數" else null)
                    ?: graceErr ?: payErr ?: bonusPrincipalErr ?: bonusMonthErr
                if (err != null || draft == null) {
                    showErrors = true
                    if (graceErr != null || bonusPrincipalErr != null || bonusMonthErr != null) advanced = true
                    UiMessages.show(err ?: "請輸入本金、年利率與還款期數")
                    return@SaveHeaderButton
                }
                val loan = draft.copy(
                    bookId = repo.settings.bookId.value, name = name.trim().ifBlank { "貸款" }, payAccountId = payAccount!!, interestCategoryId = interestCat,
                    createdAt = System.currentTimeMillis(),
                )
                val fill = backfill
                saving = true
                scope.launch {
                    repo.createLoan(loan, backfill = fill)
                    nav.popBackStack()
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(8.dp))
            FormText("名稱（例如：房貸）", name, { name = it })
            MoneyField("貸款本金", principal, { principal = it })
            if (showErrors) FieldError(principalErr) // [R2C]
            DecimalField("年利率", rate, { rate = it }, "%")
            if (showErrors) FieldError(rateErr) // [R2C]
            IntField("還款期數", months, { months = it }, "期")
            if (showErrors) FieldError(monthsErr) // [R2C]
            FormRow("還款方式", listOf("本息平均攤還", "本金平均攤還")[method], onClick = { dialog = "method" })
            FormRow("第一期還款日", shortDate(first.toDate()), onClick = { pickDate(context, first.toDate()) { first = it.toEpochDay() } })
            Text(
                "已經在還的貸款：本金填目前的剩餘本金、期數填剩下的期數、第一期還款日填下一次還款日，每期金額就能跟銀行對帳單對得起來。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            // [R3F] 必填的還款帳戶、利息分類移到試算之前：「補記到還款帳戶」的說明不會提到還沒選的帳戶
            FormRow("還款帳戶", payAccount?.let { lk.accounts[it]?.name } ?: "選擇", onClick = { dialog = "account" })
            if (showErrors || payCurErr != null) FieldError(payErr) // [R2C]；[FINAL6] 幣別不符馬上提示
            FormRow(if (simple) "支出分類" else "利息分類", if (interestCat == null) "選擇" else lk.categoryLabel(interestCat), onClick = { dialog = "category" })
            // [R2C] 試算移到基本欄位下面，填完本金、利率、期數馬上看得到
            if (preview.isNotEmpty()) {
                SectionTitle("試算")
                val normal = preview.filter { it.bonus == 0L }
                val firstPay = normal.firstOrNull { it.principal > 0 } ?: normal.firstOrNull() ?: preview.first()
                val lastPay = normal.lastOrNull() ?: preview.last()
                // [R2C] 本金平均攤還每期遞減：寫出首期與末期
                val payText = if (method == 1 && lastPay.payment != firstPay.payment) {
                    (if ((grace ?: 0) > 0) "寬限期後首期約 " else "首期約 ") +
                        "${formatMoney(firstPay.payment)}，之後每期遞減，末期約 ${formatMoney(lastPay.payment)}"
                } else {
                    "每月約 ${formatMoney(firstPay.payment)}"
                }
                Text(
                    "$payText・共 ${preview.size} 期・總利息 ${formatMoney(preview.sumOf { it.interest })}",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                val bonusRows = preview.filter { it.bonus > 0 }
                if (bonusRows.isNotEmpty()) {
                    // 第一次獎金月的利息天數可能較短，用第二次當作一般金額
                    val first = bonusRows.first()
                    val typical = bonusRows.getOrNull(1) ?: first
                    val firstNote = if (bonusRows.size > 1 && first.bonus != typical.bonus) {
                        "，第一次 ${first.date.year}/${first.date.monthValue} 約 ${formatMoney(first.bonus)}"
                    } else {
                        "，${first.date.year}/${first.date.monthValue} 起"
                    }
                    Text(
                        "獎金月份另付約 ${formatMoney(typical.bonus)}（共 ${bonusRows.size} 次$firstNote）",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                if ((grace ?: 0) > 0) {
                    Text("寬限期每月只繳利息約 ${formatMoney(preview.first().interest)}", modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
                Text(
                    if (simple) {
                        "每期在還款日把整筆月付（本金＋利息）記成一筆支出，不另外建立貸款帳戶，資產頁不會顯示這筆負債。"
                    } else {
                        "會自動建立一個「借入／貸款」帳戶追蹤剩餘本金；每期在還款日自動記「本金轉帳」與「利息支出」。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            if (firstInPast) {
                // [G5] 第一期在過去：讓使用者選要不要把過去的期數補記到還款帳戶
                SectionTitle("過去的期數")
                Text(
                    pastRow?.let { "第一期還款日在今天以前，到今天已經過了 ${it.period} 期（到 ${shortDate(it.date)}）。" } ?: "第一期還款日在今天以前。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Column(Modifier.padding(horizontal = 4.dp)) {
                    RadioChoice("不補記，從下一期開始記", !backfill) { backfill = false }
                    RadioChoice("補記到還款帳戶", backfill) { backfill = true }
                }
                pastRow?.let { r ->
                    val allPast = r.period >= (preview.lastOrNull()?.period ?: 0)
                    val payName = payAccount?.let { lk.accounts[it]?.name } ?: "還款帳戶"
                    Text(
                        when {
                            backfill -> "會在「${payName}」補記過去 ${r.period} 期" + (if (simple) "的月付" else "的本金與利息") +
                                "，共 ${formatMoney(preview.filter { it.period <= r.period }.sumOf { it.payment })}，帳戶餘額會跟著改變。"
                            allPast -> "所有期數都已經過了，不會記帳。"
                            simple -> "過去的 ${r.period} 期不會記帳，第 ${r.period + 1} 期起自動記帳。"
                            else -> "過去的 ${r.period} 期不會記帳；貸款帳戶從剩餘本金 ${formatMoney(r.balanceAfter)} 開始，第 ${r.period + 1} 期起自動記帳。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
            // [R2C] 不常用的設定收進「進階設定」；收合時列出目前的值
            val advancedSummary = listOf(
                if ((grace ?: 0) > 0) "寬限期 $grace 個月" else "無寬限期",
                if (simple) "簡易支出" else "本金轉帳＋利息支出",
                listOf("四捨五入", "無條件捨去")[rounding],
                if (bonusOn) "獎金還款 ${formatMoney(bonusPrincipal ?: 0L)}" else "無獎金還款",
            ).joinToString("・")
            ExpandRow("進階設定", advancedSummary, advanced) { advanced = !advanced }
            if (advanced) {
                IntField("寬限期（只繳利息）", grace, { grace = it }, "個月")
                if (showErrors) FieldError(graceErr)
                FormRow("記帳方式", if (simple) "簡易支出" else "本金轉帳＋利息支出", onClick = { dialog = "mode" })
                FormRow("金額取整", listOf("四捨五入", "無條件捨去")[rounding], onClick = { dialog = "rounding" })
                SectionTitle("獎金還款（選填）")
                MoneyField("用獎金還的本金", bonusPrincipal, { bonusPrincipal = it })
                if (showErrors) FieldError(bonusPrincipalErr)
                Row {
                    Box(Modifier.weight(1f)) { IntField("獎金月份", bonusM1, { bonusM1 = it }, "月") }
                    Box(Modifier.weight(1f)) { IntField("第二個月份", bonusM2, { bonusM2 = it }, "月") }
                }
                if (showErrors) FieldError(bonusMonthErr)
                Text(
                    "本金裡有一部分改用年中、年終獎金還（例如 6 月、12 月），那部分只在獎金月份另外攤還，平常月付會變少。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            Spacer(Modifier.height(40.dp))
        }
    }
    when (dialog) {
        "method" -> SelectDialog("還款方式", listOf(0, 1), { listOf("本息平均攤還（每期金額固定）", "本金平均攤還（每期本金固定）")[it] }, { dialog = "" }, isSelected = { it == method }) {
            method = it
            dialog = ""
        }
        "account" -> SelectDialog(
            // [FINAL6] 一般貸款只列本位幣帳戶（貸款帳戶的幣別）；簡易記帳不限幣別
            "還款帳戶", loanPayAccounts(lk, if (simple) null else lk.base), { it.name }, { dialog = "" }, leading = { it.emoji }, isSelected = { it.id == payAccount }, // [R2C] 勾選目前的值
            footer = { LoanPayAccountNote(lk, if (simple) null else lk.base) }, // [R3F]
        ) {
            payAccount = it.id
            dialog = ""
        }
        "category" -> CategorySelect(EntryType.EXPENSE, { dialog = "" }, selectedId = interestCat) {
            interestCat = it.id
            dialog = ""
        }
        "rounding" -> SelectDialog("金額取整", listOf(0, 1), { listOf("四捨五入", "無條件捨去")[it] }, { dialog = "" }, isSelected = { it == rounding }) {
            rounding = it
            dialog = ""
        }
        "mode" -> SelectDialog(
            "記帳方式",
            listOf(false, true),
            { if (it) "簡易支出（每期整筆記成一筆支出）" else "本金轉帳＋利息支出（追蹤剩餘負債）" },
            { dialog = "" },
            isSelected = { it == simple },
        ) {
            simple = it
            if (it && interestCat == categories.firstOrNull { c -> c.type == EntryType.EXPENSE && c.name == "貸款利息" }?.id) {
                interestCat = categories.firstOrNull { c -> c.type == EntryType.EXPENSE && c.name == "居家" }?.id ?: interestCat
            }
            dialog = ""
        }
        // [G5] 有輸入還沒存就返回時先確認
        "discard" -> ConfirmDialog(
            title = "放棄這筆貸款？",
            text = "剛才輸入的內容不會儲存。",
            confirmLabel = "放棄",
            onConfirm = { nav.popBackStack() },
            onDismiss = { dialog = "" },
        )
    }
}

/**
 * [G5] 編輯貸款資料：只開放不影響攤還的欄位（名稱、還款帳戶、利息分類／支出分類）。
 * 已經產生的紀錄不動，之後自動記的期數用新設定。本金、利率、期數要用詳細頁的調整功能。
 */
@Composable
private fun LoanInfoEditScreen(id: Long) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val scope = rememberCoroutineScope()
    var loaded by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var payAccount by rememberSaveable { mutableStateOf<Long?>(null) }
    var category by rememberSaveable { mutableStateOf<Long?>(null) }
    var original by remember { mutableStateOf<Loan?>(null) }
    var dialog by remember { mutableStateOf("") }
    LaunchedEffect(id) {
        val l = repo.dao.loan(id)
        if (l == null) {
            nav.popBackStack()
            return@LaunchedEffect
        }
        original = l
        if (!loaded) {
            name = l.name
            payAccount = l.payAccountId
            category = l.interestCategoryId
            loaded = true
        }
    }
    if (!loaded) return
    val sig = "$name|$payAccount|$category"
    val initialSig = rememberSaveable { sig }
    val dirty = sig != initialSig
    BackHandler(enabled = dirty && dialog.isEmpty()) { dialog = "discard" }
    val simple = original?.simple == true
    // [FINAL6] 這筆貸款的幣別：一般貸款看貸款帳戶（以前建立的都是新台幣，不一定是目前的本位幣）；
    // 簡易記帳沒有貸款帳戶，看原本還款帳戶的幣別（已記的每期金額就是這個幣別）。找不到帳戶時不限幣別
    val loanCur = original?.let { o -> lk.accounts[if (o.simple) o.payAccountId else o.loanAccountId]?.currency }
    val accounts = loanPayAccounts(lk, loanCur) // [R3F]
    var saving by remember { mutableStateOf(false) } // [R2C] 防連按：只存一次、只退一頁
    val focus = LocalFocusManager.current

    SubScreen(
        title = "編輯貸款",
        onBack = { if (dirty) dialog = "discard" else nav.popBackStack() },
        actions = {
            SaveHeaderButton(saving) {
                if (saving) return@SaveHeaderButton
                focus.clearFocus()
                val o = original
                val err = when {
                    o == null -> "資料還在載入，請稍候再存"
                    payAccount?.let { lk.accounts[it] } == null -> "請選擇還款帳戶"
                    else -> null
                }
                if (err != null || o == null) {
                    UiMessages.show(err ?: "資料還在載入，請稍候再存")
                    return@SaveHeaderButton
                }
                val newName = name.trim().ifBlank { o.name }
                val pay = payAccount!!
                val cat = category
                saving = true
                scope.launch {
                    repo.updateLoanInfo(o.id, newName, pay, cat)
                    UiMessages.show("已更新貸款資料")
                    nav.popBackStack()
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(8.dp))
            FormText("名稱（例如：房貸）", name, { name = it })
            FormRow("還款帳戶", payAccount?.let { lk.accounts[it]?.name } ?: "選擇", onClick = { dialog = "account" })
            // [R3F] 舊資料已經選了不同幣別的帳戶：保留，但提醒每期金額不會換算
            // [FINAL6] 跟貸款實際的幣別比（不是目前的本位幣）
            payAccount?.let { lk.accounts[it] }?.takeIf { loanCur != null && it.currency != loanCur }?.let { a ->
                FieldError(
                    "「${a.name}」是${currencyInfo(a.currency).name}帳戶：每期金額不會換算，會直接從這個帳戶扣同樣的數字。" +
                        "建議改成${currencyInfo(loanCur!!).name}帳戶。",
                )
            }
            FormRow(if (simple) "支出分類" else "利息分類", if (category == null) "選擇" else lk.categoryLabel(category), onClick = { dialog = "category" })
            Text(
                "修改只會套用到之後自動記的期數，已經記好的紀錄不會改。" +
                    (if (!simple) "貸款帳戶的名稱跟貸款一樣時，會一起改名。" else "") +
                    "\n本金、利率、期數這些會影響還款計畫的設定不能在這裡改：利率或期數有變動，請用貸款頁的「利率調整」「期數調整」；多還的本金用「提前還款」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            Spacer(Modifier.height(40.dp))
        }
    }
    when (dialog) {
        "account" -> SelectDialog(
            "還款帳戶", accounts, { it.name }, { dialog = "" }, leading = { it.emoji }, isSelected = { it.id == payAccount },
            footer = { LoanPayAccountNote(lk, loanCur) }, // [R3F][FINAL6]
        ) {
            payAccount = it.id
            dialog = ""
        }
        "category" -> CategorySelect(EntryType.EXPENSE, { dialog = "" }, selectedId = category) { // [R2C]
            category = it.id
            dialog = ""
        }
        "discard" -> ConfirmDialog(
            title = "放棄修改？",
            text = "剛才輸入的內容不會儲存。",
            confirmLabel = "放棄",
            onConfirm = { nav.popBackStack() },
            onDismiss = { dialog = "" },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class) // [G5] 還款計畫表頭用 stickyHeader
@Composable
fun LoanDetailScreen(id: Long) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loan by rememberFlow<Loan?>(null, id) { repo.dao.loanFlow(id) }
    val events by rememberFlow(emptyList<LoanEvent>(), id) { repo.dao.loanEvents(id) }
    var dialog by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<LoanEvent?>(null) } // [R2C] 要移除的調整（先確認）
    val listState = rememberLazyListState() // [G5] 「跳到本期」用
    val lk = LocalLookup.current // [R3F]
    // [R3F] 有自動記帳紀錄的期數：還款計畫的這些列可以點開該期的紀錄；一期有本金＋利息兩筆時先選要開哪一筆
    val recordedPeriods by rememberFlow(emptyList<Int>(), id) { repo.dao.loanRecordedPeriods(id) }
    val recordedSet = remember(recordedPeriods) { recordedPeriods.toSet() }
    var periodEntries by remember { mutableStateOf<Pair<Int, List<Entry>>?>(null) }
    fun openPeriod(period: Int) {
        scope.launch {
            val list = repo.dao.entriesOfLoanPeriod(id, period)
            when (list.size) {
                0 -> UiMessages.show("找不到第 $period 期的紀錄")
                1 -> nav.navigate(Routes.entry(id = list[0].id))
                else -> periodEntries = period to list
            }
        }
    }
    val l = loan ?: return
    val schedule = remember(l, events) { Amortization.loanSchedule(l, events) }
    val today = LocalDate.now()
    val nextRow = schedule.firstOrNull { it.period > l.generatedPeriods && !it.date.isBefore(today) }
    val remaining = schedule.lastOrNull { !it.date.isAfter(today) }?.balanceAfter ?: l.principal
    // 調整預設從「已記帳那一期的隔天」生效，才不會改到已經記好的那一期
    // [G5] 規則跟 Repo.loanLastRecordedDay 一樣
    val lastPaidRow = if (l.generatedPeriods > 0) schedule.lastOrNull { it.period <= l.generatedPeriods } else null
    val lastPaidDay = lastPaidRow?.date
    val defaultEventDay = maxOf(today, lastPaidDay?.plusDays(1) ?: today).toEpochDay()
    val rateNow = loanRateOn(l, events) // [G5] 套用利率調整後的目前年利率
    // [G5] 調整的生效日檢查：不可早於或等於最後已記帳那一期（已記的本金、利息不會重算，貸款帳戶會對不上）；
    // 提前還款、期數調整要落在第一期之前一個月以後（還款計畫才會套用）；也不能晚於最後一期
    val firstWindow = l.firstDay.toDate().minusMonths(1)
    val lastRow = schedule.lastOrNull()
    fun dayError(day: Long, label: String, needsPeriod: Boolean): String? = when {
        lastPaidRow != null && day <= lastPaidRow.date.toEpochDay() ->
            "${label}要在已記帳的第 ${lastPaidRow.period} 期（${shortDate(lastPaidRow.date)}）之後"
        needsPeriod && day <= firstWindow.toEpochDay() -> "${label}要在 ${shortDate(firstWindow.plusDays(1))} 以後"
        lastRow != null && day > lastRow.date.toEpochDay() -> "${label}不能晚於最後一期（${shortDate(lastRow.date)}）"
        else -> null
    }
    val eventRejected = "沒有儲存：生效日要在已記帳的期數之後"

    SubScreen(
        title = l.name,
        actions = {
            HeaderTextButton("編輯") { nav.navigate(Routes.loanEdit(id)) } // [G5]
            HeaderTextButton("刪除") { dialog = "delete" }
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding), state = listState, contentPadding = PaddingValues(bottom = 40.dp)) {
            item {
                Column(Modifier.padding(16.dp)) {
                    Row {
                        StatBox("剩餘本金", formatMoney(remaining), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                        StatBox("下期應繳", nextRow?.let { formatMoney(it.payment) } ?: "—", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                        StatBox("預計還清", schedule.lastOrNull()?.date?.let { "${it.year}/${it.monthValue}" } ?: "—", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "本金 ${formatMoney(l.principal)}・目前年利率 ${rateLabel(rateNow)}%・${listOf("本息平均攤還", "本金平均攤還")[l.method]}・總利息約 ${formatMoney(schedule.sumOf { it.interest })}" +
                            (if (l.bonusPrincipal > 0) "\n獎金還款本金 ${formatMoney(l.bonusPrincipal)}（每年 ${listOf(l.bonusMonth1, l.bonusMonth2).filter { it > 0 }.joinToString("、")} 月）" else "") +
                            (if (l.simple) "\n記帳方式：簡易支出" else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = { dialog = "rate" }) { Text("利率調整") }
                        TextButton(onClick = { dialog = "prepay" }) { Text("提前還款") }
                        TextButton(onClick = { dialog = "term" }) { Text("期數調整") }
                        if (!l.simple && l.loanAccountId != 0L) TextButton(onClick = { nav.navigate(Routes.account(l.loanAccountId)) }) { Text("貸款帳戶") }
                    }
                }
            }
            if (events.isNotEmpty()) {
                item { SectionTitle("調整紀錄") }
                items(events, key = { "e${it.id}" }) { e ->
                    // [G5] 已記帳、或已套用到記好的期數的調整不能移除（移除後已記的期數不會重算，貸款帳戶會對不上）
                    val lockedReason = when {
                        e.done -> "已經記帳，不能移除"
                        lastPaidRow != null && e.epochDay <= lastPaidRow.date.toEpochDay() -> "已套用到記好的期數，不能移除"
                        else -> null
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(shortDate(e.epochDay.toDate()) + "  " + loanEventLabel(e)) // [R2C] 文字抽成共用
                            if (lockedReason != null) {
                                Text(lockedReason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        // [R2C] 移除前先確認，移除後提示列可以復原
                        TextButton(
                            onClick = { removing = e },
                            enabled = lockedReason == null,
                        ) { Text("移除") }
                    }
                }
            }
            // [G5] 還款計畫：加月付欄、金額靠右、表頭固定在上方、已還的期數打勾、可以跳到本期
            if (schedule.isNotEmpty()) {
                val scheduleStart = 1 + (if (events.isNotEmpty()) 1 + events.size else 0) + 3 // 摘要、調整紀錄、標題、圖例、表頭
                val nextIndex = nextRow?.let { schedule.indexOf(it) } ?: -1
                item {
                    Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("還款計畫", Modifier.weight(1f))
                        if (nextIndex >= 0) {
                            TextButton(onClick = { scope.launch { listState.animateScrollToItem((scheduleStart + nextIndex - 2).coerceAtLeast(0)) } }) {
                                Text("跳到本期")
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Text(" 已還", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (l.bonusPrincipal > 0) {
                            Spacer(Modifier.width(16.dp))
                            Icon(Icons.Filled.Star, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp))
                            Text(" 含獎金還款", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                stickyHeader(key = "scheduleHeader") {
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            LoanScheduleColumns.forEachIndexed { i, (h, w) ->
                                Text(
                                    h,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = if (i >= 2) TextAlign.End else TextAlign.Start,
                                    modifier = Modifier.weight(w),
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                items(schedule, key = { "r${it.period}" }) { r ->
                    val done = r.period <= l.generatedPeriods
                    val isNext = r == nextRow
                    val style = MaterialTheme.typography.bodySmall
                    val color = when {
                        isNext -> MaterialTheme.colorScheme.onPrimaryContainer
                        done -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    // TalkBack 一次唸完整列（含欄名），不會只唸一串數字
                    val desc = "第 ${r.period} 期，${shortDate(r.date)}，月付 ${formatMoney(r.payment)}，本金 ${formatMoney(r.principal)}，" +
                        "利息 ${formatMoney(r.interest)}，餘額 ${formatMoney(r.balanceAfter)}" +
                        (if (r.bonus > 0) "，含獎金還款 ${formatMoney(r.bonus)}" else "") +
                        (if (done) "，已還" else if (isNext) "，下一期" else "")
                    val canOpen = r.period in recordedSet // [R3F]
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (isNext) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background)
                            .then(if (canOpen) Modifier.clickable(onClickLabel = "開啟這一期的紀錄") { openPeriod(r.period) } else Modifier) // [R3F]
                            .clearAndSetSemantics {
                                contentDescription = desc
                                if (canOpen) onClick(label = "開啟這一期的紀錄") { openPeriod(r.period); true } // [R3F]
                            }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(Modifier.weight(LoanScheduleColumns[0].second), verticalAlignment = Alignment.CenterVertically) {
                            Text("${r.period}", style = style, color = color)
                            if (done) {
                                Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 2.dp).size(14.dp))
                            }
                        }
                        Text(
                            "${r.date.year % 100}/${r.date.monthValue}/${r.date.dayOfMonth}",
                            style = style,
                            color = color,
                            modifier = Modifier.weight(LoanScheduleColumns[1].second),
                        )
                        Row(Modifier.weight(LoanScheduleColumns[2].second), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            if (r.bonus > 0) {
                                Icon(Icons.Filled.Star, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(end = 2.dp).size(14.dp))
                            }
                            Text(formatMoney(r.payment), style = style, color = color, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
                        }
                        Column(Modifier.weight(LoanScheduleColumns[3].second), horizontalAlignment = Alignment.End) {
                            Text(formatMoney(r.principal), style = style, color = color, textAlign = TextAlign.End)
                            Text(
                                formatMoney(r.interest),
                                style = style,
                                color = if (isNext) color else MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.End,
                            )
                        }
                        Text(
                            formatMoney(r.balanceAfter),
                            style = style,
                            color = color,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(LoanScheduleColumns[4].second),
                        )
                    }
                }
            }
        }
    }

    when (dialog) {
        // [G5] 三個調整對話框：輸入不對時不關閉，錯誤直接顯示在對話框裡（Snackbar 會被對話框蓋住）
        "rate" -> {
            var day by remember { mutableLongStateOf(defaultEventDay) }
            // [G5] 預設帶生效日當時的利率（不是原始利率），沒改就按儲存不會把利率改回去
            var rate by remember { mutableStateOf<Double?>(loanRateOn(l, events, defaultEventDay.toDate())) }
            var err by remember { mutableStateOf<String?>(null) }
            var busy by remember { mutableStateOf(false) } // [R2C]
            // [R2C] 輸入合規則時，儲存前先預覽新月付、還清日
            val rateDraft = rate.let { r ->
                if (r == null || dayError(day, "生效日", needsPeriod = false) != null || r == loanRateOn(l, events, day.toDate())) null
                else LoanEvent(loanId = id, type = 0, epochDay = day, rate = r)
            }
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text("利率調整") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        FormRow("生效日", shortDate(day.toDate()), onClick = {
                            pickDate(context, day.toDate()) {
                                day = it.toEpochDay()
                                err = null
                            }
                        })
                        DecimalField("新年利率", rate, {
                            rate = it
                            err = null
                        }, "%")
                        Text(
                            // [R3F] 三種調整的結果差異講清楚：利率調整不會產生紀錄
                            "生效日當時的年利率是 ${rateLabel(loanRateOn(l, events, day.toDate()))}%。只會改之後各期的利息與月付，不會另外記一筆。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        LoanEventPreview(l, events, rateDraft, showInterest = false) // [R2C]
                        DialogError(err)
                    }
                },
                confirmButton = {
                    TextButton(enabled = !busy, onClick = {
                        if (busy) return@TextButton // [R2C] 防連按：只加一筆
                        val d = day
                        val r = rate
                        val e = dayError(d, "生效日", needsPeriod = false) ?: when {
                            r == null -> "請輸入新年利率（無息填 0）"
                            r == loanRateOn(l, events, d.toDate()) -> "跟生效日當時的利率一樣，不用調整"
                            else -> null
                        }
                        if (e != null || r == null) {
                            err = e
                            return@TextButton
                        }
                        busy = true
                        scope.launch { if (!repo.addLoanEvent(LoanEvent(loanId = id, type = 0, epochDay = d, rate = r))) UiMessages.show(eventRejected) }
                        dialog = ""
                    }) { Text("儲存") }
                },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text("取消") } },
            )
        }
        "prepay" -> {
            var day by remember { mutableLongStateOf(defaultEventDay) }
            var amount by remember { mutableStateOf<Long?>(null) }
            var mode by remember { mutableIntStateOf(0) }
            var err by remember { mutableStateOf<String?>(null) }
            var busy by remember { mutableStateOf(false) } // [R2C]
            // [R2C] 輸入合規則時預覽新月付、還清日、少付的利息
            val prepayAmt = amount ?: 0L
            val prepayDraft = remember(l, events, day, prepayAmt, mode) {
                val ev = LoanEvent(loanId = id, type = 1, epochDay = day, amount = prepayAmt, mode = mode)
                if (prepayAmt <= 0 || dayError(day, "還款日", needsPeriod = true) != null || prepayOverflow(l, events, ev) > 0) null else ev
            }
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text("提前還款") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        FormRow("還款日", shortDate(day.toDate()), onClick = {
                            pickDate(context, day.toDate()) {
                                day = it.toEpochDay()
                                err = null
                            }
                        })
                        MoneyField("金額", amount, {
                            amount = it
                            err = null
                        })
                        Row(Modifier.padding(horizontal = 8.dp)) {
                            listOf("縮短期限", "降低月付").forEachIndexed { i, s ->
                                RadioChoice(s, mode == i) { mode = i }
                            }
                        }
                        // [R2C] 兩種方式的差別
                        Text(
                            when {
                                mode == 1 -> "降低月付：還清日不變，之後每期少繳。"
                                l.method == 1 -> "縮短期限：每期本金不變，提早還清。"
                                else -> "縮短期限：月付不變，提早還清。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        // [R3F] 寫明會自動記一筆（金額與日期），避免使用者又在明細手動記一次，重複扣款
                        Text(
                            prepayRecordNote(l, lk.accounts[l.payAccountId]?.name ?: "還款帳戶", day.toDate(), prepayAmt),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                        LoanEventPreview(l, events, prepayDraft, showInterest = true) // [R2C]
                        DialogError(err)
                    }
                },
                confirmButton = {
                    TextButton(enabled = !busy, onClick = {
                        if (busy) return@TextButton // [R2C] 防連按：只加一筆
                        val d = day
                        val a = amount ?: 0L
                        val ev = LoanEvent(loanId = id, type = 1, epochDay = d, amount = a, mode = mode)
                        // 金額不能超過還款日當時的剩餘本金，否則多轉的錢會讓貸款帳戶變成正數
                        val e = dayError(d, "還款日", needsPeriod = true) ?: if (a <= 0) {
                            "請輸入金額"
                        } else {
                            prepayOverflow(l, events, ev).takeIf { it > 0 }?.let { over ->
                                "金額超過還款日當時的剩餘本金 ${formatMoney(a - over)}" + if (l.bonusPrincipal > 0) "（不含獎金還款的本金）" else ""
                            }
                        }
                        if (e != null) {
                            err = e
                            return@TextButton
                        }
                        busy = true
                        // [R3F] 確認後的提示也寫明記了（或會記）哪一筆
                        val payName = lk.accounts[l.payAccountId]?.name ?: "還款帳戶"
                        val simple = l.simple
                        repo.scope.launch {
                            if (!repo.addLoanEvent(ev)) {
                                UiMessages.show(eventRejected)
                            } else {
                                val what = if (simple) "記一筆提前還款 ${formatMoney(a)}（支出）" else "轉 ${formatMoney(a)} 到貸款帳戶（提前還款）"
                                UiMessages.show(
                                    if (d <= LocalDate.now().toEpochDay()) "已從「$payName」$what" else "已加入提前還款：${shortDate(d.toDate())} 會自動從「$payName」$what",
                                    long = true,
                                )
                            }
                        }
                        dialog = ""
                    }) { Text("儲存") }
                },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text("取消") } },
            )
        }
        "term" -> {
            var day by remember { mutableLongStateOf(defaultEventDay) }
            val leftNow = schedule.count { !it.date.isBefore(day.toDate()) }
            var periods by remember { mutableStateOf<Int?>(null) }
            var err by remember { mutableStateOf<String?>(null) }
            var busy by remember { mutableStateOf(false) } // [R2C]
            // [R2C] 輸入合規則時預覽新月付、還清日
            val termDraft = periods.let { n ->
                if (n == null || n !in 1..600 || dayError(day, "生效日", needsPeriod = true) != null) null
                else LoanEvent(loanId = id, type = 2, epochDay = day, periods = n)
            }
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text("期數調整") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        FormRow("生效日", shortDate(day.toDate()), onClick = {
                            pickDate(context, day.toDate()) {
                                day = it.toEpochDay()
                                err = null
                            }
                        })
                        IntField("從生效日起剩下", periods, {
                            periods = it
                            err = null
                        }, "期")
                        Text(
                            "目前生效日之後還有 $leftNow 期。延長或縮短期數後，每期金額會重新計算；不會另外記一筆。", // [R3F]
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        LoanEventPreview(l, events, termDraft, showInterest = false) // [R2C]
                        DialogError(err)
                    }
                },
                confirmButton = {
                    TextButton(enabled = !busy, onClick = {
                        if (busy) return@TextButton // [R2C] 防連按：只加一筆
                        val d = day
                        val n = periods
                        val e = dayError(d, "生效日", needsPeriod = true) ?: if (n == null || n !in 1..600) "請輸入 1～600 期" else null
                        if (e != null || n == null) {
                            err = e
                            return@TextButton
                        }
                        busy = true
                        scope.launch { if (!repo.addLoanEvent(LoanEvent(loanId = id, type = 2, epochDay = d, periods = n))) UiMessages.show(eventRejected) }
                        dialog = ""
                    }) { Text("儲存") }
                },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text("取消") } },
            )
        }
        "delete" -> ConfirmDialog("刪除貸款「${l.name}」？", "已自動產生的還款紀錄、調整紀錄都會一起刪除。", onConfirm = {
            scope.launch {
                repo.deleteLoan(l)
                nav.popBackStack()
            }
        }, onDismiss = { dialog = "" })
    }
    // [R2C] 移除調整：先確認；移除後提示列提供「復原」（用原本的內容再加回去）
    removing?.let { e ->
        val label = "${shortDate(e.epochDay.toDate())} 的${loanEventLabel(e)}"
        ConfirmDialog(
            title = "移除這筆調整？",
            text = "$label。移除後還款計畫會照沒有這筆調整重新計算，之後自動記的期數也會跟著改。",
            confirmLabel = "移除",
            onConfirm = {
                scope.launch {
                    if (repo.removeLoanEvent(e)) {
                        UiMessages.showWithAction("已移除 $label", "復原", onAction = {
                            repo.scope.launch {
                                if (!repo.addLoanEvent(e.copy(id = 0))) UiMessages.show("沒有復原：生效日已經在記好的期數以前")
                            }
                        }, onDismiss = {})
                    } else {
                        UiMessages.show("這筆調整已套用到記好的期數，不能移除")
                    }
                }
            },
            onDismiss = { removing = null },
        )
    }
    // [R3F] 一期有兩筆紀錄（本金轉帳、利息支出）：選要開哪一筆
    periodEntries?.let { (period, list) ->
        SelectDialog(
            "第 $period 期的紀錄",
            list,
            { e ->
                val kind = when {
                    e.type == EntryType.TRANSFER -> "本金轉帳"
                    l.simple -> "月付"
                    else -> "利息"
                }
                "$kind ${formatMoney(e.amount, lk.currencyOf(e.accountId))}・${shortDate(e.epochDay.toDate())}"
            },
            { periodEntries = null },
        ) { e ->
            periodEntries = null
            nav.navigate(Routes.entry(id = e.id))
        }
    }
}

/** [G5] 還款計畫表的欄位（名稱 to 寬度比例）；本金、利息合成一欄兩行，360dp 寬也放得下 */
private val LoanScheduleColumns = listOf("期" to 0.7f, "日期" to 1.1f, "月付" to 1f, "本金／利息" to 1.05f, "餘額" to 1.2f)

/** [G5] 某一天適用的年利率：套用那天（含）以前生效的利率調整，規則跟 Amortization 的還款計畫一樣 */
private fun loanRateOn(loan: Loan, events: List<LoanEvent>, day: LocalDate = LocalDate.now()): Double =
    events.filter { it.type == 0 && !LocalDate.ofEpochDay(it.epochDay).isAfter(day) }.sortedBy { it.epochDay }.lastOrNull()?.rate ?: loan.annualRate

/**
 * [G5] 提前還款超過當時剩餘本金的部分（分）；0 表示沒有超過。
 * 用還款計畫試算：還款計畫只會把剩餘本金扣到 0，多出來的金額會讓「各期本金＋提前還款」比貸款本金多。
 */
private fun prepayOverflow(loan: Loan, events: List<LoanEvent>, extra: LoanEvent): Long {
    fun over(list: List<LoanEvent>) =
        Amortization.loanSchedule(loan, list).sumOf { it.principal } + list.filter { it.type == 1 }.sumOf { it.amount } - loan.principal
    return (over(events + extra) - over(events)).coerceAtLeast(0)
}

/** [G5] 對話框裡的錯誤訊息（Snackbar 會被對話框蓋住，所以直接顯示在對話框裡；TalkBack 會唸出來） */
@Composable
private fun DialogError(err: String?) {
    if (err == null) return
    Text(
        err,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

// ======================= 預算 =======================

@Composable
fun BudgetsScreen() {
    val repo = LocalRepo.current
    val lk = LocalLookup.current
    val scope = rememberCoroutineScope()
    val bookId by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    val startDay by repo.settings.monthStartDay.flow.collectAsStateWithLifecycle()
    // [R3F] null＝還在讀：讀到之前不畫預算卡，不會先閃「還沒設定預算」
    val budgetsOrNull by rememberFlow<List<Budget>?>(null, bookId) { repo.dao.budgets(bookId) }
    val budgets = budgetsOrNull.orEmpty()
    var period by rememberSaveable { mutableIntStateOf(0) }
    // [G4] 可以前後切換期間：offset = 跟本期差幾期（月或年）。now 是真正的今天；
    // today 是「要顯示的那一期」裡的某一天，下一行用它算期間範圍
    var offset by rememberSaveable { mutableIntStateOf(0) }
    val now = LocalDate.now()
    val today = budgetAnchor(now, startDay, if (period == 0) offset else offset * 12)
    val (start, end) = if (period == 0) Periods.monthRange(Periods.periodOf(today, startDay), startDay) else Periods.yearRange(Periods.yearOf(Periods.periodOf(today, startDay).atDay(1)), startDay) // [G1] 年度跟報表一樣對齊每月起始日
    // [R3F] 換期間時新的 Flow 從 null 開始：新資料到之前先沿用上一期的結果，「已花」和進度條不會先歸零再跳回
    val entriesNow by rememberFlow<List<Entry>?>(null, bookId, start, end) { repo.dao.entriesBetween(bookId, start.toEpochDay(), end.toEpochDay()) }
    var entriesLast by remember { mutableStateOf<List<Entry>?>(null) }
    LaunchedEffect(entriesNow) { entriesNow?.let { entriesLast = it } }
    val entriesOrNull = entriesNow ?: entriesLast
    val loading = budgetsOrNull == null || entriesOrNull == null
    val entries = entriesOrNull.orEmpty()
    val expenses = entries.filter { it.type == EntryType.EXPENSE }
    val mine = budgets.filter { it.period == period }
    val total = mine.firstOrNull { it.categoryId == null }
    // [G4] 期間已結束：daysLeft = 0（不顯示剩幾天、每天還能花）；還沒開始：daysPassed = 0（不顯示實際每天）
    val ended = end.isBefore(now)
    val upcoming = start.isAfter(now)
    val totalDays = ChronoUnit.DAYS.between(start, end).toInt() + 1
    val daysLeft = when {
        ended -> 0
        upcoming -> totalDays
        else -> ChronoUnit.DAYS.between(now, end).toInt() + 1
    }
    val daysPassed = when {
        ended -> totalDays
        upcoming -> 0
        else -> ChronoUnit.DAYS.between(start, now).toInt() + 1
    }
    // [G4] 「實際每天」只算今天（含）以前的支出；分期、提前產生的固定收支會先寫入未來日期
    val nowEpoch = now.toEpochDay()
    val currentYm = Periods.periodOf(now, startDay)
    val shownYm = Periods.periodOf(today, startDay)
    var editing by remember { mutableStateOf<Pair<Budget?, Long?>?>(null) }
    var picking by remember { mutableStateOf(false) }
    // [R2C] 還沒設定預算的大類別；都設過了就不開空白選單
    val usedCats = mine.mapNotNull { it.categoryId }.toSet()
    val catOptions = lk.categories.values.filter { it.type == EntryType.EXPENSE && it.parentId == null && !it.archived && it.id !in usedCats }.sortedBy { it.sortOrder }
    // [R2C] 預算每期共用同一個金額：用「每月／每年」說清楚（兩個字也讓每段寬過 48dp）
    val every = if (period == 0) "每月" else "每年"
    val everyPeriod = if (period == 0) "每個月" else "每年"
    val shownLabel = if (period == 0) "${shownYm.year}/${shownYm.monthValue}" else Periods.yearLabel(Periods.yearOf(shownYm.atDay(1)))

    SubScreen(
        title = "預算",
        actions = { SegmentToggle(listOf("每月", "每年"), period, onSelect = { period = it; offset = 0 }); Spacer(Modifier.width(8.dp)) },
        fab = {
            AddFab("新增類別預算") {
                if (catOptions.isEmpty()) UiMessages.show("所有支出類別都已設定預算") else picking = true // [R2C]
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier
                .padding(padding)
                // [R3F] 左右滑換期間（跟明細、日曆、報表一樣），箭頭仍保留
                .swipeMonths({ offset-- }, { offset++ }),
            contentPadding = PaddingValues(bottom = 96.dp),
        ) {
            // [G4] 期間切換：放在標題列色帶裡，月份用 MonthSwitcher（可點標題選月份、回到本期）
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(headerColor())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                ) {
                    if (period == 0) {
                        MonthSwitcher(
                            month = shownYm,
                            onPrev = { offset-- },
                            onNext = { offset++ },
                            startDay = startDay,
                            current = currentYm,
                            backLabel = "回到本期",
                            onJump = { offset = ChronoUnit.MONTHS.between(currentYm, it).toInt() },
                        )
                    } else {
                        BudgetYearSwitcher(
                            label = Periods.yearLabel(Periods.yearOf(shownYm.atDay(1))),
                            isCurrent = offset == 0,
                            onPrev = { offset-- },
                            onNext = { offset++ },
                            onBack = { offset = 0 },
                        )
                    }
                }
            }
            item {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "${shortDate(start)} – ${shortDate(end)}" + when {
                            ended -> "・已結束"
                            upcoming -> "・還沒開始"
                            else -> "・剩 $daysLeft 天"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // [R2C] 說明預算怎麼算：每期共用同一個金額；看其他期間時顯示的是目前的設定
                    Text(
                        "${everyPeriod}都用同一組預算金額" + (if (offset != 0) "，這裡顯示的是目前的設定" else "") +
                            "；類別預算包含子類別的支出。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            if (loading) return@LazyColumn // [R3F] 第一次讀到資料之前不畫預算卡
            item {
                BudgetCard(
                    title = "${every}總預算", // [R2C] 跟切換、對話框一樣用「每月／每年」
                    emoji = "",
                    color = 0xFF3FA796,
                    tint = MaterialTheme.colorScheme.primary, // [R3F] 總預算卡跟主題色，不跟分類的顏色撞
                    budget = total?.amount,
                    spent = expenses.sumOf { lk.toBase(it) },
                    daysLeft = daysLeft,
                    daysPassed = daysPassed,
                    spentToDate = expenses.filter { it.epochDay <= nowEpoch }.sumOf { lk.toBase(it) },
                    icon = DataUsageIcon, // [G4] 介面框架用 Material 圖示，不用 emoji
                ) { editing = total to null }
            }
            item { SectionTitle("各類別預算") }
            val catBudgets = mine.filter { it.categoryId != null }
            if (catBudgets.isEmpty()) item { Text("按右下角 + 為某個類別設定預算", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(catBudgets, key = { it.id }) { b ->
                val c = lk.categories[b.categoryId]
                val ofCat = expenses.filter { lk.top(it.categoryId)?.id == b.categoryId || it.categoryId == b.categoryId }
                BudgetCard(
                    title = c?.name ?: "已刪除的分類",
                    emoji = c?.emoji ?: "❔",
                    color = c?.color ?: 0xFF9E9E9E,
                    budget = b.amount,
                    spent = ofCat.sumOf { lk.toBase(it) },
                    daysLeft = daysLeft,
                    daysPassed = daysPassed,
                    spentToDate = ofCat.filter { it.epochDay <= nowEpoch }.sumOf { lk.toBase(it) }, // [G4]
                ) { editing = b to b.categoryId }
            }
        }
    }

    if (picking) {
        SelectDialog("選擇類別", catOptions, { it.name }, { picking = false }, leading = { it.emoji }) { // [R2C] 選項在上面算好
            picking = false
            editing = null to it.id
        }
    }
    // [G4] 刪除預算（含金額存成 0）後，提示列提供「復原」：原本那筆連 id 一起寫回
    fun deletedWithUndo(old: Budget) {
        val label = if (old.categoryId == null) {
            if (old.period == 0) "每月總預算" else "每年總預算" // [R2C]
        } else {
            "「${lk.categories[old.categoryId]?.name ?: "已刪除的分類"}」預算"
        }
        UiMessages.showWithAction("已刪除$label", "復原", onAction = {
            repo.scope.launch {
                repo.saveBudget(old)
                repo.changed()
            }
        }, onDismiss = {})
    }
    editing?.let { (b, catId) ->
        var amount by remember(b, catId) { mutableStateOf(b?.amount) }
        var busy by remember(b, catId) { mutableStateOf(false) } // [R2C] 防連按：新增的預算只存一筆
        AlertDialog(
            onDismissRequest = { editing = null },
            // [R2C] 標題寫明「每月／每年」；看過去或未來期間時，明說會套用到所有期間
            title = { Text(if (catId == null) "${every}總預算" else "$every「${lk.categories[catId]?.name}」預算") },
            text = {
                Column {
                    MoneyField("金額", amount, { amount = it })
                    Text(
                        if (offset != 0) {
                            "你正在看 $shownLabel。預算${everyPeriod}共用同一個金額，這裡的修改（或刪除）會套用到" +
                                (if (period == 0) "所有月份（包含本月）" else "所有年度（包含本年度）") + "，不是只改 $shownLabel。"
                        } else {
                            "${everyPeriod}都套用這個金額；改了之後，過去和未來期間的比較也會跟著改。"
                        },
                        style = if (offset != 0) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                        color = if (offset != 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            },
            confirmButton = {
                // [R3F] 新增預算時金額空白或 0：停用「儲存」（不會關掉對話框卻什麼都沒存）
                TextButton(enabled = !busy && (b != null || (amount ?: 0L) > 0), onClick = {
                    if (busy) return@TextButton // [R2C]
                    busy = true
                    val a = amount ?: 0L
                    scope.launch {
                        if (a <= 0) {
                            b?.let {
                                repo.dao.deleteBudget(it.id)
                                deletedWithUndo(it) // [G4]
                            }
                        } else {
                            repo.saveBudget((b ?: Budget(bookId = bookId, period = period, categoryId = catId, amount = a)).copy(amount = a))
                        }
                        repo.changed()
                    }
                    editing = null
                }) { Text("儲存") }
            },
            dismissButton = {
                Row {
                    if (b != null) {
                        TextButton(onClick = {
                            scope.launch {
                                repo.dao.deleteBudget(b.id)
                                repo.changed()
                                deletedWithUndo(b) // [G4]
                            }
                            editing = null
                        }) { Text("刪除", color = MaterialTheme.colorScheme.error) }
                    }
                    TextButton(onClick = { editing = null }) { Text("取消") }
                }
            },
        )
    }
}

@Composable
private fun BudgetCard(
    title: String,
    emoji: String,
    color: Long,
    budget: Long?,
    spent: Long,
    daysLeft: Int,
    daysPassed: Int,
    // [G4] 今天（含）以前的支出，用來算「實際每天」；icon 有給時用 Material 圖示取代 emoji
    spentToDate: Long = spent,
    icon: ImageVector? = null,
    tint: Color? = null, // [R3F] 有給時取代 color（總預算卡用主題色）
    onClick: () -> Unit,
) {
    val accent = tint ?: Color(color) // [R3F]
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "設定預算", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) BudgetIconBadge(icon, accent) else Badge(emoji, color, 36.dp)
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            // [R2C] 沒設定預算時也顯示已花多少，下面提示可以點
            Text(if (budget == null) "已花 ${formatMoney(spent)}" else "${formatMoney(spent)} / ${formatMoney(budget)}", style = MaterialTheme.typography.titleSmall)
        }
        // [FINAL] 已排定、日期還沒到的支出（分期、提前產生的固定收支）有算進「已花」：有沒有設定預算都另外標示，跟對帳單對得起來
        val scheduled = spent - spentToDate
        if (budget == null) {
            if (scheduled > 0) {
                Text(
                    "其中 ${formatMoney(scheduled)} 是日期還沒到的支出",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 46.dp, top = 2.dp),
                )
            }
            Text(
                "還沒設定預算，點一下設定",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 46.dp, top = 2.dp),
            )
        }
        if (budget != null && budget > 0) {
            val left = budget - spent
            val over = left < 0
            Spacer(Modifier.height(8.dp))
            ProgressBar(spent.toFloat() / budget, if (over) expenseColor() else accent, MaterialTheme.colorScheme.surfaceVariant, height = 8.dp) // [R3F]
            Spacer(Modifier.height(6.dp))
            Row {
                Text(
                    // [G4] 期間已結束（daysLeft = 0）不顯示「每天還能花」
                    if (over) "超支 ${formatMoney(-left)}" else "剩餘 ${formatMoney(left)}" + (if (daysLeft > 0) "・每天還能花 ${formatMoney(left / daysLeft)}" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (over) expenseColor() else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                // [G4] 只用今天以前的支出算；期間還沒開始（daysPassed = 0）不顯示
                if (daysPassed > 0) {
                    Text(
                        "實際每天 ${formatMoney(spentToDate / daysPassed)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // [G4] 已排定、日期還沒到的支出（分期、提前產生的固定收支）有算進已花，另外標示
            if (scheduled > 0) {
                Text(
                    "其中 ${formatMoney(scheduled)} 是日期還沒到的支出",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Suppress("unused")
private val keepImports = listOf(Locale.US, 1.sp, Account::class)

// ======================= [G4] 固定收支、預算的小元件 =======================

/** [G4] 「提前產生」選單下方的說明（固定收支頁與一般設定共用） */
@Composable
fun HorizonNote() {
    Text(
        "套用到所有固定收支。提前產生的紀錄會先出現在明細、預算和報表，日期到了才算進帳戶餘額。改短不會刪掉已經產生的紀錄，不需要的話請到明細刪除。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp),
    )
}

/** [G4] 固定收支表單裡欄位下方的小字提示 */
@Composable
private fun TemplateHint(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

/** [G4] 預算畫面要顯示的那一期裡的某一天：本期就用今天；其他期用「跟本期差 months 個月」那一期的中間那天 */
private fun budgetAnchor(now: LocalDate, startDay: Int, months: Int): LocalDate {
    if (months == 0) return now
    val (s, e) = Periods.monthRange(Periods.periodOf(now, startDay).plusMonths(months.toLong()), startDay)
    return s.plusDays(ChronoUnit.DAYS.between(s, e) / 2)
}

/** [G4] 預算的年度切換（樣式跟 MonthSwitcher 一樣，放在標題列色帶裡） */
@Composable
private fun BudgetYearSwitcher(label: String, isCurrent: Boolean, onPrev: () -> Unit, onNext: () -> Unit, onBack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .offset(x = (-12).dp),
    ) {
        IconButton(onClick = onPrev) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上一年", tint = onHeaderColor())
        }
        Text(
            label,
            color = onHeaderColor(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .semantics { heading() },
        )
        IconButton(onClick = onNext) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下一年", tint = onHeaderColor())
        }
        Spacer(Modifier.weight(1f))
        if (!isCurrent) {
            TextButton(onClick = onBack) { Text("回到今年", color = onHeaderColor(), fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** [G4] 總預算卡的圓形圖示：跟分類的色圓一樣的底色，裡面放 Material 圖示（介面框架不用 emoji） */
@Composable
private fun BudgetIconBadge(icon: ImageVector, c: Color /* [R3F] 改收 Color，總預算卡傳主題色 */) {
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(c.copy(alpha = if (LocalPalette.current.dark) 0.30f else 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(20.dp))
    }
}

// ======================= [R2C] 規劃頁共用的小元件 =======================

/**
 * [R2C] 標題列的「儲存」：儲存中停用（變淡、讀螢幕唸「已停用」），連按也只存一次、只退一頁。
 * 存檔成功後不要把 saving 設回 false，畫面退出的動畫期間才不會又被按到。
 */
@Composable
private fun SaveHeaderButton(saving: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = !saving) {
        Text("儲存", color = onHeaderColor().copy(alpha = if (saving) 0.5f else 1f), fontWeight = FontWeight.SemiBold)
    }
}

/** [R2C] 欄位下方的錯誤：按過「儲存」才出現，改對了就消失（提示列會另外唸，這裡不設 liveRegion，免得唸兩次） */
@Composable
private fun FieldError(text: String?) {
    if (text == null) return
    Text(
        text,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(start = 32.dp, end = 16.dp, bottom = 4.dp),
    )
}

/** [R2C] 可以展開的區塊標題（新增貸款的「進階設定」）；讀螢幕唸「已展開／已收合」 */
@Composable
private fun ExpandRow(title: String, summary: String, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = if (expanded) "收合" else "展開", onClick = onToggle)
            .semantics { stateDescription = if (expanded) "已展開" else "已收合" }
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            if (!expanded && summary.isNotEmpty()) {
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(
            if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

/** [R2C] 調整紀錄的內容（不含日期），列表、移除確認、復原提示共用 */
private fun loanEventLabel(e: LoanEvent): String = when (e.type) {
    0 -> "利率改為 ${rateLabel(e.rate)}%"
    2 -> "剩餘期數改為 ${e.periods} 期"
    else -> "提前還款 ${formatMoney(e.amount)}（${if (e.mode == 0) "縮短期限" else "降低月付"}）"
}

/** [R2C] 還清的年月（例如 2045/11） */
private fun loanPayoffLabel(s: List<ScheduleRow>): String = s.lastOrNull()?.date?.let { "${it.year}/${it.monthValue}" } ?: "—"

/**
 * [R2C] 調整對話框的預覽：加上這筆調整後，生效日之後第一期的月付、還清日；提前還款另外顯示少付的利息。
 * draft = null（輸入還不完整或不合規則）時不顯示。
 */
@Composable
private fun LoanEventPreview(loan: Loan, events: List<LoanEvent>, draft: LoanEvent?, showInterest: Boolean) {
    if (draft == null) return
    val before = remember(loan, events) { Amortization.loanSchedule(loan, events) }
    val after = remember(loan, events, draft) { Amortization.loanSchedule(loan, events + draft) }
    val day = draft.epochDay.toDate()
    // 生效日之後的第一期（獎金月份的月付比較大，跳過）
    fun payOf(s: List<ScheduleRow>): Long? =
        (s.firstOrNull { !it.date.isBefore(day) && it.bonus == 0L } ?: s.firstOrNull { !it.date.isBefore(day) })?.payment
    val p0 = payOf(before)
    val p1 = payOf(after)
    val lines = buildList {
        add(
            when {
                p1 == null -> "這筆調整後就還清了"
                p0 == p1 -> "月付 ${formatMoney(p1)}（不變）"
                else -> "月付 ${p0?.let { formatMoney(it) } ?: "—"} → ${formatMoney(p1)}"
            },
        )
        val end0 = loanPayoffLabel(before)
        val end1 = loanPayoffLabel(after)
        add(if (end0 == end1) "還清 $end1（不變）" else "還清 $end0 → $end1")
        if (showInterest) {
            val saved = before.sumOf { it.interest } - after.sumOf { it.interest }
            if (saved > 0) add("利息少付約 ${formatMoney(saved)}")
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Text("儲存後", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

/** [R2C] 編輯分期時會重新產生的期數裡，手動改過的筆數（含有收據的筆數）；from..to 是會重新產生的期數 */
private class InstallmentOverwrite(val from: Int, val to: Int, val edited: Int, val receipts: Int)

/**
 * [R2C] 跟原本的設定比：金額、日期、信用卡、分類不一樣，或有標籤、星號、發票、收據，就算手動改過。
 * （備註不比：舊版產生的備註格式可能不同，比了會把沒改過的期數也算進去）
 * kept 以後（不含）的期數會被刪掉重產（跟 Repo.updateInstallment 同一個規則）。
 */
private fun installmentOverwrite(o: Installment, entries: List<Entry>, kept: Int, lk: Lookup): InstallmentOverwrite? {
    val redo = entries.filter { it.period > kept }
    if (redo.isEmpty()) return null
    val amounts = Amortization.installmentAmounts(o)
    val first = o.firstDay.toDate()
    val edited = redo.count { e ->
        e.amount != amounts.getOrNull(e.period - 1) ||
            e.epochDay != first.plusMonths((e.period - 1).toLong()).toEpochDay() ||
            e.accountId != o.accountId || e.categoryId != o.categoryId ||
            e.photos.isNotBlank() || e.invoiceNo != null || e.starred || lk.tagsOf(e.id).isNotEmpty()
    }
    return InstallmentOverwrite(redo.minOf { it.period }, redo.maxOf { it.period }, edited, redo.count { it.photos.isNotBlank() })
}

// ======================= [R3F] 分期、貸款的小工具 =======================

/** [R3F] 分期的一般每期金額（零頭併入首期時取末期，併入末期時取首期），列表與詳細頁共用 */
private fun installmentTypical(i: Installment): Long {
    val a = Amortization.installmentAmounts(i)
    if (a.isEmpty()) return 0L
    return if (i.remainderFirst) a.last() else a.first()
}

/**
 * [R3F] 貸款可選的還款帳戶：沒停用、不是負債。
 * [FINAL6] cur 不是 null 時只列這個幣別（貸款的幣別：每期轉帳、支出都不會換算）；null 表示不限幣別
 */
private fun loanPayAccounts(lk: Lookup, cur: String?): List<Account> =
    lk.accounts.values.filter { !it.archived && !AccountType.isLiability(it.type) && (cur == null || it.currency == cur) }.sortedBy { it.sortOrder }

/** [R3F] 還款帳戶選單下方的說明：為什麼其他幣別的帳戶不在清單裡；[FINAL6] 說的是貸款實際的幣別 */
@Composable
private fun LoanPayAccountNote(lk: Lookup, cur: String?) {
    if (cur == null) return
    val curName = currencyInfo(cur).name
    if (lk.accounts.values.none { !it.archived && !AccountType.isLiability(it.type) && it.currency != cur }) return
    TemplateHint("只列出${curName}帳戶：這筆貸款以${curName}計，其他幣別帳戶的金額不會換算。")
}

/** [R3F] 提前還款對話框：儲存後會自動記哪一筆（從哪個帳戶、金額、日期） */
private fun prepayRecordNote(loan: Loan, payName: String, day: LocalDate, amount: Long): String {
    val amt = if (amount > 0) formatMoney(amount) else "這筆金額"
    val what = if (loan.simple) "記一筆 $amt 的提前還款（支出）" else "轉 $amt 到貸款帳戶（提前還款的轉帳）"
    val time = if (day.isAfter(LocalDate.now())) "到 ${shortDate(day)} 會自動" else "儲存後會馬上以 ${shortDate(day)} 的日期"
    return "${time}從「$payName」$what，不用在明細另外記。"
}
