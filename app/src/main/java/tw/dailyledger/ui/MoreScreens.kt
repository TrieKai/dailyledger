package tw.dailyledger.ui

// [G2] imports
// [R3E] imports
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
// [R2B] imports
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import tw.dailyledger.AmountInput
import tw.dailyledger.notion.NotionSync
import tw.dailyledger.weekdayLabel
import androidx.compose.material.icons.filled.Warning
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LifecycleResumeEffect
import android.content.pm.PackageManager
import tw.dailyledger.dayLabel
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.Send // [FINAL2] 非棄用版
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Edit
import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import tw.dailyledger.Reminders
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import tw.dailyledger.data.Rate
import tw.dailyledger.domain.Backup
import tw.dailyledger.domain.Currencies
import tw.dailyledger.domain.Holidays
import tw.dailyledger.domain.Periods
import tw.dailyledger.domain.Recurrence
import tw.dailyledger.domain.Security
import tw.dailyledger.domain.currencyInfo
import tw.dailyledger.formatMoney
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.hypot

private fun Long.asDateTime(): String =
    if (this <= 0) "從未" else Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy/M/d HH:mm"))

fun Context.findActivity(): FragmentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    return null
}

// ======================= 更多（分頁） =======================

@Composable
fun MoreScreen() {
    val nav = LocalNav.current
    // [G2] 密碼鎖、記帳提醒、備份列直接顯示目前狀態
    val st = LocalRepo.current.settings
    val stContext = LocalContext.current
    val lockOn by st.lockEnabled.flow.collectAsStateWithLifecycle()
    val bioOn by st.biometric.flow.collectAsStateWithLifecycle()
    val reminderOn by st.reminderEnabled.flow.collectAsStateWithLifecycle()
    val reminderAt by st.reminderMinutes.flow.collectAsStateWithLifecycle()
    val autoOn by st.autoBackup.flow.collectAsStateWithLifecycle()
    val lastBackup by st.lastAutoBackup.flow.collectAsStateWithLifecycle()
    var notifOk by remember { mutableStateOf(Reminders.canNotify(stContext)) }
    LifecycleResumeEffect(Unit) {
        notifOk = Reminders.canNotify(stContext)
        onPauseOrDispose { }
    }
    val lockStatus = when {
        !lockOn -> "未開啟"
        bioOn && biometricAvailable(stContext) -> "已開啟・圖形鎖、指紋／臉部解鎖"
        else -> "已開啟・圖形鎖"
    }
    val reminderStatus = when {
        !reminderOn -> "未開啟"
        !notifOk -> "每天 %02d:%02d・通知已關閉，提醒不會出現".format(reminderAt / 60, reminderAt % 60)
        else -> "每天 %02d:%02d".format(reminderAt / 60, reminderAt % 60)
    }
    val backupStatus = (if (autoOn) "每天自動備份" else "自動備份未開啟") + "・上次備份：${lastBackup.asDateTime()}"
    // [R2B] 自動備份失敗或太久沒成功：用 error 色寫出原因
    val backupErrAt by st.lastAutoBackupErrorAt.flow.collectAsStateWithLifecycle()
    val backupErr by st.lastAutoBackupError.flow.collectAsStateWithLifecycle()
    val backupIssue = backupProblem(autoOn, lastBackup, backupErrAt, backupErr)
    // [R2B] ChatGPT 記帳列顯示同步狀態：上次成功同步的時間；失敗時用 error 色寫原因
    val notion by NotionSync.state.collectAsStateWithLifecycle()
    val notionFailed = notion.linked && notion.failed
    val notionStatus = when {
        !notion.hasToken -> "未設定・在 ChatGPT 說一句話，自動匯入帳本"
        !notion.linked -> "還沒選收件匣"
        notionFailed -> notion.message.let { if (it.startsWith("同步失敗")) it else "同步失敗：$it" }
        notion.syncing -> "同步中…"
        notion.lastSync > 0 -> "已連結・上次同步 ${notion.lastSync.asShortDateTime()}"
        else -> "已連結・還沒同步"
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        HeaderBox {
            Text("更多", color = onHeaderColor(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 12.dp))
        }
        SectionTitle("記帳")
        SettingRow(Icons.Filled.Search, "搜尋紀錄", "依備註、分類、帳戶、標籤、金額搜尋") { nav.navigate("search") }
        SettingRow(Icons.Filled.Star, "星號紀錄") { nav.navigate("starred") }
        SettingRow(ScheduleIcon, "最近新增") { nav.navigate("recent") }
        SettingRow(ReceiptIcon, "電子發票", "掃描 QR Code、匯入載具明細") { nav.navigate("invoices") }
        SettingRow(AttachIcon, "收據照片") { nav.navigate("receipts") }
        SectionTitle("規劃")
        SettingRow(Icons.Filled.Refresh, "固定收支", "房租、薪水、訂閱費自動記帳") { nav.navigate("templates") }
        SettingRow(DataUsageIcon, "預算", "月／年預算、各類別預算") { nav.navigate("budgets") }
        SettingRow(CreditCardIcon, "信用卡分期") { nav.navigate("installments") }
        SettingRow(Icons.Filled.Home, "貸款", "還款計畫、利率調整、提前還款") { nav.navigate("loans") }
        SectionTitle("管理")
        SettingRow(BookIcon, "帳本") { nav.navigate("books") }
        SettingRow(Icons.Filled.Person, "成員") { nav.navigate("members") }
        SettingRow(CategoryIcon, "分類") { nav.navigate("categories") }
        SettingRow(LabelIcon, "標籤") { nav.navigate("tags") }
        SectionTitle("設定")
        SettingRow(Icons.Filled.Settings, "一般設定", "每月起始日、年度、假日、備註預測") { nav.navigate("settings/general") }
        SettingRow(PaletteIcon, "外觀", "主題色、深色模式、金額顏色") { nav.navigate("settings/appearance") }
        SettingRow(TrendingUpIcon, "匯率與股價") { nav.navigate("settings/currency") }
        StatusSettingRow(Icons.AutoMirrored.Filled.Send, "ChatGPT 記帳（Notion）", notionStatus, error = notionFailed) { nav.navigate("settings/notion") } // [R2B]
        SettingRow(Icons.Filled.Lock, "密碼鎖", lockStatus) { nav.navigate("settings/lock") }
        SettingRow(Icons.Filled.Notifications, "記帳提醒", reminderStatus) { nav.navigate("settings/reminder") }
        StatusSettingRow(SaveIcon, "備份與匯出", backupIssue ?: backupStatus, error = backupIssue != null) { nav.navigate("settings/backup") } // [R2B]
        val ctx = LocalContext.current
        val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
        // [R3E] 版本資訊不是可以點的設定列：改成頁尾置中的說明文字，不放圖示
        Text(
            "日常帳本 $version\n資料存在這支手機，可用 Google 自動備份",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 24.dp),
        )
        Spacer(Modifier.height(24.dp))
    }
}

// ======================= 搜尋、星號、最近、收據 =======================

@Composable
fun SearchScreen() {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val bookId by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    // [R2B] null = 還在讀取（避免一打開就閃一下「還沒有紀錄」）
    val allOrNull by rememberFlow<List<Entry>?>(null, bookId) { repo.dao.entriesOfBook(bookId) }
    val all = allOrNull.orEmpty()
    var query by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableIntStateOf(-1) }
    var range by rememberSaveable { mutableIntStateOf(0) }
    var starredOnly by rememberSaveable { mutableStateOf(false) }
    // [G2] 金額範圍也要在開紀錄再返回後保留
    var minAmt by rememberSaveable { mutableStateOf<Long?>(null) }
    var maxAmt by rememberSaveable { mutableStateOf<Long?>(null) }
    var showAmount by rememberSaveable { mutableStateOf(false) }
    // [R3E] 進入搜尋頁時輸入框自動聚焦、打開鍵盤；只在第一次進來時做（開紀錄再返回、捲動清單都不會再彈出鍵盤）
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var autoFocused by rememberSaveable { mutableStateOf(false) }
    // [R3E] 有任何篩選條件時，找不到結果可以一鍵清除
    val anyFilter = query.isNotEmpty() || type >= 0 || range != 0 || starredOnly || minAmt != null || maxAmt != null
    fun clearFilters() {
        query = ""
        type = -1
        range = 0
        starredOnly = false
        minAmt = null
        maxAmt = null
    }
    val today = LocalDate.now()
    val from = when (range) {
        1 -> today.minusDays(30)
        2 -> today.withDayOfMonth(1)
        3 -> today.withDayOfYear(1)
        else -> null
    }?.toEpochDay()
    val q = query.trim().lowercase()
    // [R2B] 輸入的是數字（可含千分位逗號）時也比對金額：完全相同，或打到一半時開頭相同
    val qNum = q.replace(",", "").takeIf { s -> s.isNotEmpty() && s.all { it.isDigit() || it == '.' } && s.count { it == '.' } <= 1 && s.any { it.isDigit() } }
    val qAmount = qNum?.toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString()
    val results = remember(all, q, type, from, starredOnly, minAmt, maxAmt, lk) {
        all.filter { e ->
            // [R2B] 金額範圍用本位幣比較，跟上方的加總同一種幣別
            val baseAmt = if (minAmt != null || maxAmt != null) lk.toBase(e) else 0L
            (type < 0 || e.type == type) &&
                (from == null || e.epochDay >= from) &&
                (!starredOnly || e.starred) &&
                (minAmt == null || baseAmt >= minAmt!!) &&
                (maxAmt == null || baseAmt <= maxAmt!!) &&
                (
                    q.isEmpty() || listOfNotNull(
                        e.note,
                        lk.categoryLabel(e.categoryId),
                        lk.accounts[e.accountId]?.name,
                        e.toAccountId?.let { lk.accounts[it]?.name },
                        e.memberId?.let { lk.members[it]?.name },
                        e.invoiceNo,
                    ).plus(lk.tagsOf(e.id).map { "#" + it.name }).any { it.lowercase().contains(q) } ||
                        (qNum != null && amountMatches(e, qNum, qAmount))
                    )
        }
    }
    SubScreen(title = "搜尋") { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 40.dp)) {
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(40) },
                    placeholder = { Text("備註、分類、帳戶、#標籤、金額…") },
                    singleLine = true,
                    // [R2B] 清除鍵
                    trailingIcon = if (query.isNotEmpty()) {
                        { IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = "清除搜尋文字") } }
                    } else {
                        null
                    },
                    // [R3E] 鍵盤右下角是「搜尋」，按下收起鍵盤看結果
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        keyboard?.hide()
                        focusManager.clearFocus()
                    }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .focusRequester(searchFocus),
                )
                // [R3E] 輸入框組合好之後才要求聚焦（FocusRequester 要先掛上去）
                LaunchedEffect(Unit) {
                    if (!autoFocused) {
                        autoFocused = true
                        if (query.isEmpty()) {
                            try {
                                searchFocus.requestFocus()
                                keyboard?.show()
                            } catch (e: IllegalStateException) {
                                if (e is CancellationException) throw e
                                // 還沒掛上就算了，不影響搜尋
                            }
                        }
                    }
                }
            }
            item {
                // [G2] 篩選膠囊的觸控高度 48dp（minTouch），列與列之間不再另加間距
                @OptIn(ExperimentalLayoutApi::class) // [R2B] 可換行：大字級時膠囊不會被切掉
                FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // [R3E] 選取的膠囊前面加勾勾，不只靠底色區分
                    listOf(-1 to "全部", EntryType.EXPENSE to "支出", EntryType.INCOME to "收入", EntryType.TRANSFER to "轉帳").forEach { (t, s) ->
                        Pill(s, selected = type == t, icon = if (type == t) Icons.Filled.Check else null, minTouch = true) { type = t }
                    }
                }
                @OptIn(ExperimentalLayoutApi::class) // [R2B] 可換行：大字級時膠囊不會被切掉
                FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("不限時間", "近30天", "本月", "今年").forEachIndexed { i, s ->
                        Pill(s, selected = range == i, icon = if (range == i) Icons.Filled.Check else null, minTouch = true) { range = i } // [R3E]
                    }
                }
                @OptIn(ExperimentalLayoutApi::class) // [R2B] 可換行：大字級時膠囊不會被切掉
                FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("只看星號", selected = starredOnly, icon = if (starredOnly) Icons.Filled.Check else Icons.Filled.Star, minTouch = true) { starredOnly = !starredOnly } // [R3E]
                    val amountOn = minAmt != null || maxAmt != null
                    Pill(
                        if (minAmt == null && maxAmt == null) "金額範圍" else "${minAmt?.let { formatMoney(it) } ?: "0"} ~ ${maxAmt?.let { formatMoney(it) } ?: "∞"}",
                        selected = amountOn,
                        icon = if (amountOn) Icons.Filled.Check else null, // [R3E]
                        minTouch = true,
                    ) { showAmount = true }
                }
            }
            if (all.isNotEmpty()) item { // [R2B] 完全沒有紀錄時不顯示「找到 0 筆」
                // [G2] 支出、收入分開加總（換算成本位幣）；轉帳不算收支，只顯示筆數
                val sums = remember(results, lk) {
                    results.filter { it.type == EntryType.EXPENSE }.sumOf { lk.toBase(it) } to
                        results.filter { it.type == EntryType.INCOME }.sumOf { lk.toBase(it) }
                }
                val summary = buildList {
                    add("找到 ${results.size} 筆")
                    if (sums.first != 0L) add("支出 ${formatMoney(sums.first)}")
                    if (sums.second != 0L) add("收入 ${formatMoney(sums.second)}")
                }.joinToString("・")
                Text(
                    summary,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            if (results.isEmpty() && all.isNotEmpty()) {
                item { EmptyHint("找不到符合的紀錄", "換個關鍵字，或放寬類型、時間、金額條件") }
                // [R3E] 一鍵清除全部篩選（關鍵字、類型、時間、星號、金額）
                if (anyFilter) {
                    item {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            FilledTonalButton(onClick = { clearFilters() }) {
                                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("清除全部篩選")
                            }
                        }
                    }
                }
            }
            if (allOrNull != null && all.isEmpty()) {
                item { EmptyHint("這個帳本還沒有紀錄", "記帳後就能在這裡依備註、分類、金額搜尋") } // [R2B]
            }
            items(results.take(500), key = { it.id }) { e -> EntryRow(e, onClick = { nav.navigate(Routes.entry(id = e.id)) }, showDate = true) }
            if (results.size > 500) {
                item {
                    Text(
                        "只列出前 500 筆，請加條件縮小範圍",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    )
                }
            }
        }
    }
    if (showAmount) {
        var a by remember { mutableStateOf(minAmt) }
        var b by remember { mutableStateOf(maxAmt) }
        // [R2B] 最小大於最大時不能套用（套了只會變成 0 筆）
        val invalid = a != null && b != null && a!! > b!!
        val hasForeign = lk.accounts.values.any { it.currency != lk.base }
        AlertDialog(
            onDismissRequest = { showAmount = false },
            title = { Text("金額範圍") },
            text = {
                Column {
                    MoneyField("最小金額", a, { a = it })
                    MoneyField("最大金額", b, { b = it })
                    if (invalid) {
                        Text(
                            "最小金額不能大於最大金額",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    if (hasForeign) {
                        Text(
                            "以 ${lk.base} 計，外幣紀錄換算後比較",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }
            },
            // [R2B] 取消（不變更）／清除／套用
            confirmButton = {
                TextButton(enabled = !invalid, onClick = {
                    minAmt = a
                    maxAmt = b
                    showAmount = false
                }) { Text("套用") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showAmount = false }) { Text("取消") }
                    if (minAmt != null || maxAmt != null) {
                        TextButton(onClick = {
                            minAmt = null
                            maxAmt = null
                            showAmount = false
                        }) { Text("清除") }
                    }
                }
            },
        )
    }
}

@Composable
private fun EntryListScreen(title: String, entries: List<Entry>?, empty: String) {
    val nav = LocalNav.current
    SubScreen(title = title) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            // [R3E] null = 還在讀取：讀到之前不先閃出空白提示
            if (entries != null && entries.isEmpty()) item { EmptyHint(empty) }
            items(entries.orEmpty(), key = { it.id }) { e -> EntryRow(e, onClick = { nav.navigate(Routes.entry(id = e.id)) }, showDate = true) }
        }
    }
}

@Composable
fun StarredScreen() {
    val repo = LocalRepo.current
    val bookId by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    val list by rememberFlow<List<Entry>?>(null, bookId) { repo.dao.starred(bookId) } // [R3E] 初始值 null
    EntryListScreen("星號紀錄", list, "在記帳畫面按「星號」就會出現在這裡")
}

@Composable
fun RecentScreen() {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val bookId by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    // [R2B] 預設不顯示自動產生的紀錄（固定收支、分期、貸款、自動繳款），以免被洗版
    var showAuto by rememberSaveable { mutableStateOf(false) }
    // [FINAL] 在資料庫查詢時就過濾，不先讀固定筆數再挑：一次補產生幾百筆自動紀錄時，自己記的帳也不會被擠掉
    val raw by rememberFlow<List<Entry>?>(null, bookId, showAuto) {
        if (showAuto) repo.dao.recent(bookId, 100) else repo.dao.recentManual(bookId, 100)
    }
    val list = raw.orEmpty()
    // [FINAL] 隱藏的筆數另外用 COUNT 算（這本帳本裡全部自動產生的紀錄）
    val hiddenCount by rememberFlow(0, bookId) { repo.dao.generatedCount(bookId) }
    SubScreen(title = "最近新增") { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                SwitchRow(
                    null,
                    "顯示自動產生的紀錄",
                    "固定收支、分期、貸款、自動繳款產生的紀錄" + if (!showAuto && hiddenCount > 0) "（目前隱藏 $hiddenCount 筆）" else "",
                    showAuto,
                ) { showAuto = it }
            }
            if (raw != null && list.isEmpty()) {
                item { EmptyHint("還沒有紀錄", if (!showAuto && hiddenCount > 0) "要看自動產生的紀錄，請開啟上方的「顯示自動產生的紀錄」" else "") }
            }
            items(list, key = { it.id }) { e ->
                // [R2B] 排序依新增時間，每列寫出新增時間（列上的日期是記帳日期）
                Column {
                    EntryRow(e, onClick = { nav.navigate(Routes.entry(id = e.id)) }, showDate = true)
                    Text(
                        "新增於 ${e.createdAt.asShortDateTime()}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 68.dp, end = 16.dp, bottom = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun ReceiptsScreen() {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    // [R3E] 只列目前帳本（跟星號、最近新增、搜尋同一個範圍）；null = 還在讀取，讀到之前不閃出空白提示
    val bookId by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    val listOrNull by rememberFlow<List<Entry>?>(null, bookId) { repo.dao.entriesWithPhotosOfBook(bookId) }
    val list = listOrNull.orEmpty()
    val receiptsLk = LocalLookup.current // [G2]
    val photos = list.flatMap { e -> e.photoList.map { e to it } }
    SubScreen(title = "收據照片") { padding ->
        if (listOrNull == null) {
            Box(Modifier.padding(padding))
        } else if (photos.isEmpty()) {
            Box(Modifier.padding(padding)) { EmptyHint("這個帳本還沒有收據照片", "記帳時按「收據」可以拍照或選相簿") }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.padding(padding),
                contentPadding = PaddingValues(4.dp),
            ) {
                items(photos, key = { it.second }) { (e, name) ->
                    // [G2] 標籤帶日期與幣別；讀螢幕唸「日期 分類 金額 收據」
                    val day = e.epochDay.toDate()
                    val money = formatMoney(e.amount, receiptsLk.currencyOf(e.accountId))
                    val what = if (e.type == EntryType.TRANSFER) "轉帳" else receiptsLk.categoryLabel(e.categoryId)
                    Box(
                        Modifier
                            .padding(3.dp)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(10.dp))
                            // [R2B] 點縮圖開全螢幕檢視（檢視頁有「開啟紀錄」）
                            .clickable(onClickLabel = "查看收據") { nav.navigate(photoViewerRoute(entryId = e.id, start = e.photoList.indexOf(name))) }
                            .semantics { contentDescription = "${dayLabel(day)} $what $money 收據" },
                    ) {
                        AsyncImage(model = File(repo.receiptsDir, name), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        Text(
                            "${day.monthValue}/${day.dayOfMonth} $money",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .background(Color.Black.copy(alpha = 0.7f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                .clearAndSetSemantics { },
                        )
                    }
                }
            }
        }
    }
}

// ======================= 設定 =======================

@Composable
fun GeneralSettingsScreen() {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val s = repo.settings
    val startDay by s.monthStartDay.flow.collectAsStateWithLifecycle()
    val weekStart by s.weekStart.flow.collectAsStateWithLifecycle()
    val predict by s.notePredict.flow.collectAsStateWithLifecycle()
    val horizon by s.horizon.flow.collectAsStateWithLifecycle()
    val holidayMode by s.holidayMode.flow.collectAsStateWithLifecycle()
    val startAdjust by s.monthStartAdjust.flow.collectAsStateWithLifecycle()
    val yearStart by s.yearStartMonth.flow.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf("") }
    val adjustLabels = listOf("不調整", "提前到前一個上班日", "順延到下一個上班日")
    SubScreen(title = "一般設定") { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            SectionTitle("期間") // [R2B] 分組
            FormRow("每月起始日", "每月 $startDay 日", onClick = { dialog = "start" })
            if (startDay > 1) FormRow("起始日遇假日", adjustLabels[startAdjust], onClick = { dialog = "adjust" })
            // [R2B] 依目前設定即時算出本期、下期的實際日期（含遇假日調整）；命名規則移到起始日選單裡
            Text(
                remember(startDay, startAdjust, holidayMode) { periodPreview(startDay) },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            Text(
                if (startDay > 1) "遇假日提前發薪的話，「起始日遇假日」選提前。" else "例如發薪日是 25 號，可以設成 25 號，每期從 25 號算到下個月 24 號。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            )
            FormRow("年度從", "$yearStart 月開始", onClick = { dialog = "year" })
            // [R2B] 跟其他列一樣開選單，不會點一下就悄悄切換
            FormRow("一週從", if (weekStart == 1) "週一開始" else "週日開始", onClick = { dialog = "week" })
            SectionTitle("假日") // [R2B]
            FormRow("假日", if (holidayMode == 0) "台灣國定假日" else "只看週六日", onClick = { dialog = "holiday" })
            val years = Holidays.years().sorted()
            Text(
                if (holidayMode == 0) {
                    "固定收支「遇假日提前／順延」、每月起始日調整、日曆都會用到。含補假與補班日，目前有 " +
                        (if (years.isEmpty()) "（無資料）" else "${years.first()}～${years.last()} 年") +
                        " 的資料，新年度公布後會自動下載。資料來源：行政院人事行政總處。"
                } else {
                    "只把週六、週日當成假日。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            SectionTitle("記帳") // [R2B]
            FormRow("固定收支提前產生", Recurrence.horizonLabels[horizon], onClick = { dialog = "horizon" })
            // [R2B] 跟上面的列一樣不放圖示
            SwitchRow(null, "備註自動預測", "記帳時依分類列出最近用過的備註", predict) { s.notePredict.value = it }
        }
    }
    when (dialog) {
        "start" -> SelectDialog(
            "每月起始日", (1..28).toList(), { "每月 $it 日" }, { dialog = "" }, isSelected = { it == startDay },
            // [R2B] 期間的命名規則放在選單裡
            footer = {
                Text(
                    "每期用大部分天數所在的月份命名：16 號以後起算的，10/25～11/24 算 11 月；15 號以前起算的，11/5～12/4 算 11 月。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            },
        ) {
            s.monthStartDay.value = it
            dialog = ""
        }
        "week" -> SelectDialog("一週從", listOf(0, 1), { if (it == 1) "週一開始" else "週日開始" }, { dialog = "" }, isSelected = { it == weekStart }) { // [R2B]
            s.weekStart.value = it
            dialog = ""
        }
        "adjust" -> SelectDialog("起始日遇假日", adjustLabels.indices.toList(), { adjustLabels[it] }, { dialog = "" }, isSelected = { it == startAdjust }) {
            s.monthStartAdjust.value = it
            Periods.startAdjust = it
            dialog = ""
        }
        "year" -> SelectDialog("年度從幾月開始", (1..12).toList(), { "$it 月" }, { dialog = "" }, isSelected = { it == yearStart }) {
            s.yearStartMonth.value = it
            Periods.yearStartMonth = it
            dialog = ""
        }
        "holiday" -> SelectDialog("假日", listOf(0, 1), { if (it == 0) "台灣國定假日（含補假、補班）" else "只看週六日" }, { dialog = "" }, isSelected = { it == holidayMode }) {
            s.holidayMode.value = it
            Holidays.mode = it
            dialog = ""
        }
        "horizon" -> SelectDialog("提前產生", Recurrence.horizonLabels.indices.toList(), { Recurrence.horizonLabels[it] }, { dialog = "" }, isSelected = { it == horizon }, footer = { HorizonNote() } /* [G4] */) {
            s.horizon.value = it
            dialog = ""
            // [R2B] 產生完回報筆數（背景產生原本沒有任何回饋）
            scope.launch {
                val before = repo.dao.entryCount().first()
                repo.runGenerators()
                val added = repo.dao.entryCount().first() - before
                val until = Recurrence.horizon(LocalDate.now(), it)
                UiMessages.show(if (added > 0) "已產生 $added 筆，到 ${until.year}/${until.monthValue}/${until.dayOfMonth}" else "沒有新的紀錄要產生")
            }
        }
    }
}

@Composable
fun AppearanceScreen() {
    val repo = LocalRepo.current
    val s = repo.settings
    val accent by s.accent.flow.collectAsStateWithLifecycle()
    val dark by s.darkMode.flow.collectAsStateWithLifecycle()
    val colorMode by s.amountColorMode.flow.collectAsStateWithLifecycle()
    val decimal by s.decimalMode.flow.collectAsStateWithLifecycle()
    val tint by s.themeTint.flow.collectAsStateWithLifecycle()
    val amountStyle by s.amountStyle.flow.collectAsStateWithLifecycle()
    val stockMode by s.stockColorMode.flow.collectAsStateWithLifecycle() // [R2B]
    SubScreen(title = "外觀") { padding ->
        Column(Modifier.padding(padding)) {
        // [R2B] 頁首固定的金額預覽：顏色、樣式、小數一起看得到（金額用 formatMoney 產生，跟著小數設定變）
        key(decimal, colorMode, amountStyle) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("預覽", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AmountText("+" + formatMoney(120000), incomeColor())
                AmountText("-" + formatMoney(35050), expenseColor())
            }
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            SectionTitle("主題")
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                Modifier
                    .padding(horizontal = 16.dp)
                    .selectableGroup(), // [G2]
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Accents.forEachIndexed { i, (name, c) ->
                    // [G2] 單選語意（TalkBack 唸「名稱、已選取」）；勾選記號用跟底色對比夠的字色
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .widthIn(min = 56.dp) // [R2B] 大字級時名稱不換行撐高
                            .selectable(selected = i == accent, role = Role.RadioButton) { s.accent.value = i },
                    ) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(c),
                            contentAlignment = Alignment.Center,
                        ) { if (i == accent) Icon(Icons.Filled.Check, contentDescription = null, tint = onColor(c)) }
                        Text(name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
            SwitchRow(PaletteIcon, "背景跟著主題色", "整個 App 的底色帶一點主題色調", tint) { s.themeTint.value = it }
            SectionTitle("深色模式")
            ChoiceRows(listOf("跟隨系統", "淺色", "深色"), dark) { s.darkMode.value = it }
            SectionTitle("金額顏色")
            ChoiceRows(listOf("支出紅、收入綠", "支出綠、收入紅", "不上色"), colorMode) { s.amountColorMode.value = it }
            // [R2B] 股票漲跌顏色跟金額顏色一樣直接點選（原本要開對話框）
            SectionTitle("股票漲跌顏色")
            ChoiceRows(listOf("紅漲綠跌（台股習慣）", "跟隨收支顏色（收入色是漲）"), stockMode) { s.stockColorMode.value = it }
            SectionTitle("金額樣式")
            // [R2B] 實心色塊的字色依底色深淺自動選（深色模式是深色字），交給上方預覽呈現
            ChoiceRows(listOf("只有文字上色", "淡色底", "實心色塊"), amountStyle) { s.amountStyle.value = it }
            SectionTitle("小數顯示")
            ChoiceRows(listOf("自動（整數不顯示小數）", "不顯示小數", "固定兩位小數"), decimal) { s.decimalMode.value = it }
            Spacer(Modifier.height(32.dp))
        }
        }
    }
}

@Composable
private fun ChoiceRows(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    // [G2] 整列是一個單選項（TalkBack 一次唸出標籤與狀態），列高至少 48dp
    Column(Modifier.selectableGroup()) {
        options.forEachIndexed { i, label ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(selected = i == selected, role = Role.RadioButton) { onSelect(i) }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = i == selected, onClick = null, modifier = Modifier.padding(12.dp))
                Text(label)
            }
        }
    }
}

@Composable
fun CurrencyScreen() {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val s = repo.settings
    val base by s.baseCurrency.flow.collectAsStateWithLifecycle()
    val last by s.lastRateUpdate.flow.collectAsStateWithLifecycle()
    val rates by rememberFlow(emptyList<Rate>()) { repo.dao.rates() }
    val avKey by s.avKey.flow.collectAsStateWithLifecycle()
    val map = rates.associateBy { it.code }
    var dialog by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }
    // [R3E] 更新中狀態放在畫面外，工作在 repo.scope 跑：離開這頁也會更新完並正確回報，不會被當成失敗；
    // 回到這頁時看得到「更新中…」，也不會重複更新
    val loading by rateRefreshing.collectAsStateWithLifecycle()
    fun refresh() {
        if (!rateRefreshing.compareAndSet(false, true)) return
        repo.scope.launch {
            try {
                val r = catchingKeepCancel { repo.refreshRates() }
                // [R2B] 失敗原因白話化，不顯示 HTTP 代碼或英文例外
                UiMessages.show(r.fold({ "已更新 $it 種貨幣匯率" }, { "匯率更新失敗：${netReason(it, "匯率")}" }), long = r.isFailure)
            } finally {
                rateRefreshing.value = false
            }
        }
    }
    // [R2B] 股價也能在這頁手動更新，並看得到最後更新時間
    val lastPrice by s.lastPriceUpdate.flow.collectAsStateWithLifecycle()
    // [INTEG] 改用 StockRefresh（AccountScreens.kt）：和資產頁、帳戶詳細共用進行中狀態，同一時間只跑一次，
    // 不會重複耗用 Alpha Vantage 每日額度；離開這頁也會跑完並用提示列回報
    val priceLoading by StockRefresh.running.collectAsStateWithLifecycle()
    fun refreshPrices() = StockRefresh.start(repo)
    LaunchedEffect(Unit) { if (System.currentTimeMillis() - last > 12 * 3600_000L) refresh() } // [R3E] 已在更新中就不重複
    SubScreen(title = "匯率與股價", actions = { HeaderTextButton(if (loading) "更新中…" else "更新匯率") { if (!loading) refresh() } }) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            item { FormRow("本位幣（報表與總計使用）", "${currencyInfo(base).name}（$base）", onClick = { dialog = "base" }) }
            item {
                SectionTitle("股價來源")
                FormRow("海外股價金鑰（Alpha Vantage）", if (avKey.isBlank()) "未設定" else "已設定（…${avKey.takeLast(4)}）", onClick = { dialog = "av" })
                FormRow("股價最後更新", if (priceLoading) "更新中…" else lastPrice.asDateTime(), onClick = { refreshPrices() }) // [R2B] 點一下立即更新
                Text(
                    // [FINAL2] 金鑰只存在這支手機：備份檔、Google 雲端備份都不含
                    "台股（上市、上櫃）不用設定，會自動更新；點「股價最後更新」可以立即更新。美股、加股、陸股要用你自己申請的 Alpha Vantage 免費金鑰（免費版一天 25 次）；日股、港股目前沒有免費來源，要在個股頁手動輸入現價。" +
                        "金鑰只存在這支手機，備份檔和 Google 雲端自動備份都不含金鑰，換手機後要重新貼上。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                SectionTitle("匯率")
            }
            item {
                Text(
                    "匯率來源：open.er-api.com（ExchangeRate-API 公開資料，每日更新，僅供記帳換算參考）。最後更新：${last.asDateTime()}。點任一幣別可手動指定匯率。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            items(Currencies.filter { it.code != "TWD" }, key = { it.code }) { c ->
                val r = map[c.code]
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { editing = c.code }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text("${c.name} ${c.code}", modifier = Modifier.weight(1f))
                    Text(
                        if (r == null) "尚無匯率" else "1 ${c.code} = ${"%.4f".format(r.twdPerUnit).trimEnd('0').trimEnd('.')} TWD" + if (r.manual) "（手動）" else "",
                        color = if (r?.manual == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (dialog == "base") {
        SelectDialog("本位幣", Currencies, { "${it.name}（${it.code}）" }, { dialog = "" }, isSelected = { it.code == base }) {
            s.baseCurrency.value = it.code
            dialog = ""
        }
    }
    if (dialog == "av") {
        var v by remember { mutableStateOf(avKey) }
        AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text("Alpha Vantage 金鑰") },
            text = {
                Column {
                    Text("到 Alpha Vantage 網站免費申請，拿到的金鑰貼在這裡。", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.alphavantage.co/support/#api-key")))
                        }
                    }) { Text("開啟申請頁面") }
                    OutlinedTextField(
                        v, { v = it.trim().take(40) },
                        label = { Text("金鑰") },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    s.avKey.value = v
                    dialog = ""
                    if (v.isNotBlank()) refreshPrices() // [R2B] 失敗原因白話化（不會顯示成「null」）
                }) { Text("儲存") }
            },
            dismissButton = {
                Row {
                    if (avKey.isNotBlank()) TextButton(onClick = { s.avKey.value = ""; dialog = "" }) { Text("清除") }
                    TextButton(onClick = { dialog = "" }) { Text("取消") }
                }
            },
        )
    }
    editing?.let { code ->
        var v by remember(code) { mutableStateOf(map[code]?.twdPerUnit) }
        // [R2B] 空白或小於等於 0 時不能儲存，並說明原因（原本會直接關掉、沒有提示）
        val valid = (v ?: 0.0) > 0
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("手動匯率：$code") },
            text = {
                Column {
                    DecimalField("1 $code = ? TWD", v, { v = it })
                    if (!valid) {
                        Text(
                            "請輸入大於 0 的匯率",
                            color = if (v != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = {
                    v?.takeIf { it > 0 }?.let { rate ->
                        repo.scope.launch { // [R3E] 離開這頁也會存完
                            repo.dao.upsertRates(listOf(Rate(code, rate, manual = true)))
                            UiMessages.show("已改成手動匯率")
                        }
                    }
                    editing = null
                }) { Text("儲存") }
            },
            dismissButton = {
                Row {
                    if (map[code]?.manual == true) {
                        TextButton(onClick = {
                            val current = map[code]!!
                            repo.scope.launch { // [R3E] 離開這頁也會做完；取消不當成更新失敗
                                repo.dao.upsertRates(listOf(current.copy(manual = false)))
                                // [R2B] 依結果提示；更新失敗時先沿用目前的匯率，下次更新時套用
                                val r = catchingKeepCancel { repo.refreshRates() }
                                UiMessages.show(
                                    if (r.isSuccess) "已改回自動匯率" else "已改回自動，但匯率更新失敗：${netReason(r.exceptionOrNull()!!, "匯率")}；下次更新時套用",
                                    long = r.isFailure,
                                )
                            }
                            editing = null
                        }) { Text("改回自動") }
                    }
                    TextButton(onClick = { editing = null }) { Text("取消") }
                }
            },
        )
    }
}

@Composable
fun BackupScreen() {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = repo.settings
    val auto by s.autoBackup.flow.collectAsStateWithLifecycle()
    val lastAuto by s.lastAutoBackup.flow.collectAsStateWithLifecycle()
    var autoFiles by remember { mutableStateOf(Backup.autoBackups(context)) }
    var restoreTarget by remember { mutableStateOf<Any?>(null) }
    // [G2] 背景自動備份完成後清單也跟著更新
    LaunchedEffect(lastAuto) { autoFiles = Backup.autoBackups(context) }
    var backingUp by remember { mutableStateOf(false) } // [G2]
    // [G2][R2B] 回復狀態放在畫面外：旋轉螢幕後進度畫面還在，回復失敗時也一定會收掉
    val restoring by restoreRunning.collectAsStateWithLifecycle()
    val restartNeeded by restoreRestartReason.collectAsStateWithLifecycle() // [FINAL]
    // [R2B] 建立備份檔寫檔中；[R3E] 放在畫面外（工作在 repo.scope 跑，離開再回來或旋轉後仍顯示「備份中…」）
    val exporting by backupFileRunning.collectAsStateWithLifecycle()
    val csvExporting by csvRunning.collectAsStateWithLifecycle() // [R3E] 匯出 CSV 進行中
    val errAt by s.lastAutoBackupErrorAt.flow.collectAsStateWithLifecycle() // [R2B]
    val err by s.lastAutoBackupError.flow.collectAsStateWithLifecycle() // [R2B]
    val problem = backupProblem(auto, lastAuto, errAt, err)
    var fileMenu by remember { mutableStateOf<File?>(null) } // [R2B] 本機備份的選單（回復／另存／分享）
    var saveSource by rememberSaveable { mutableStateOf<String?>(null) } // [R2B] 「另存到…」要複製的那份（路徑；存檔畫面回來時 App 可能被重建）
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        if (!backupFileRunning.compareAndSet(false, true)) return@rememberLauncherForActivityResult
        // [R3E] 在 repo.scope 跑：離開這頁也會寫完並正確回報，不會被當成「備份失敗」
        val app = repo.app
        repo.scope.launch {
            try {
                // [G2] 打不開檔案時不可以報「備份完成」
                val r = catchingKeepCancel {
                    val out = app.contentResolver.openOutputStream(uri) ?: error("無法開啟檔案")
                    out.use { Backup.export(repo, it) }
                }
                UiMessages.show(if (r.isSuccess) "備份完成" else "備份失敗：${Backup.reason(r.exceptionOrNull()!!)}", long = true)
            } finally {
                backupFileRunning.value = false
            }
        }
    }
    // [R2B] 本機備份另存到使用者選的位置
    val saveCopy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val src = saveSource?.let { File(it) }
        saveSource = null
        if (uri == null || src == null) return@rememberLauncherForActivityResult
        val app = repo.app
        repo.scope.launch { // [R3E] 離開這頁也會存完；取消不當成失敗
            val r = catchingKeepCancel { Backup.saveCopy(app, src, uri) }
            UiMessages.show(if (r.isSuccess) "已另存備份" else "另存失敗：${Backup.reason(r.exceptionOrNull()!!)}", long = r.isFailure)
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) restoreTarget = uri }

    SubScreen(title = "備份與匯出") { padding ->
        LazyColumn(Modifier.padding(padding)) {
            item { SectionTitle("備份檔") }
            item {
                // [R2B] 寫檔時顯示「備份中…」並停用，避免以為沒反應而重按；照實寫出不含圖形鎖和金鑰
                SettingRow(
                    SaveIcon,
                    "建立備份檔",
                    if (exporting) "備份中…" else "可存到 Google 雲端硬碟、下載資料夾等位置（含收據照片，不含圖形鎖和金鑰）",
                    onClick = if (exporting) null else ({ create.launch("日常帳本-備份-${LocalDate.now()}.zip") }),
                )
            }
            item { SettingRow(Icons.Filled.Refresh, "從備份檔回復", "會取代目前所有資料（回復前會先另存一份本機備份），回復後 App 會重新啟動。圖形鎖和金鑰維持這支手機目前的設定") { open.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) } }
            item { SectionTitle("Google 雲端自動備份") }
            item {
                Text(
                    // [FINAL2] 圖形鎖和金鑰另存在 device_only.xml，不在備份規則裡
                    "帳本、設定、收據照片會透過 Android 的備份功能，自動存到你手機登入的 Google 帳戶（不用另外登入）。" +
                        "系統大約每天一次，在手機閒置、充電並連上 Wi-Fi 時備份。換手機或重新安裝時，用同一個 Google 帳戶還原就會自動回來。\n" +
                        "要先確認手機的「設定 › 系統 › 備份」（或 Google › 備份）有開啟。Google 對每個 App 的備份上限是 25MB，收據照片很多時可能超過而不備份，建議也定期「建立備份檔」另存。\n" +
                        "圖形鎖、指紋／臉部解鎖和 Alpha Vantage 金鑰只存在這支手機，不會備份，換手機後要重新設定。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            item { SectionTitle("本機自動備份") }
            item {
                SwitchRow(ScheduleIcon, "每天自動備份", "保留最近 7 份；最後備份：${lastAuto.asDateTime()}", auto) { s.autoBackup.value = it }
            }
            // [R2B] 自動備份失敗（原本錯誤被吞掉）或太久沒成功：寫出時間與原因
            problem?.let { msg ->
                item {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.padding(end = 8.dp).size(20.dp))
                        Text(
                            msg,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            }
            item {
                Text(
                    "自動備份存在手機本機（App 專屬資料夾），移除 App 時會一起被刪除，建議定期用「建立備份檔」另存一份。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            item {
                // [G2] 不看「每天自動備份」開關和間隔，真的備份一份；成功寫出時間，失敗寫出原因。
                // 用 App 層級的 scope 執行，離開這頁也會備份完。
                TextButton(
                    enabled = !backingUp,
                    onClick = {
                        backingUp = true
                        repo.scope.launch {
                            val r = catchingKeepCancel { Backup.autoBackupNow(repo) } // [R3E]
                            autoFiles = Backup.autoBackups(repo.app)
                            backingUp = false
                            r.fold(
                                { UiMessages.show("已備份（${it.asDateTime()}）") },
                                { UiMessages.show("備份失敗：${Backup.reason(it)}", long = true) },
                            )
                        }
                    },
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) { Text(if (backingUp) "備份中…" else "立即備份") }
            }
            items(autoFiles, key = { it.name }) { f ->
                // [G2] 標題用備份的日期時間；回復前自動保存的另外標示
                // [R2B] 點一下開選單：回復／另存到…／分享（本機備份移除 App 時會被刪，要能帶出手機）
                SettingRow(
                    ArchiveIcon,
                    f.lastModified().asDateTime(),
                    (if (Backup.isBeforeRestore(f)) "回復前自動保存・" else "") + "${f.length() / 1024} KB・點一下回復、另存或分享",
                ) { fileMenu = f }
            }
            item { SectionTitle("匯出") }
            item {
                // [R3E] 匯出中顯示「匯出中…」並停用，避免連按開出多個分享視窗；失敗用白話中文提示，不會閃退
                SettingRow(
                    Icons.Filled.Share,
                    "匯出 CSV",
                    if (csvExporting) "匯出中…" else "全部帳本的紀錄（含帳本、成員、標籤欄），可用 Excel 或 Google 試算表開啟", /* [R2B] */
                    onClick = if (csvExporting) null else ({ exportCsvAndShare(repo, context) }),
                )
            }
        }
    }
    restoreTarget?.let { target ->
        // [G2] 寫出要用哪一份回復；回復前會先另存目前的資料
        val source = remember(target) {
            when (target) {
                is File -> "${target.lastModified().asDateTime()} 的本機備份" + if (Backup.isBeforeRestore(target)) "（回復前自動保存）" else ""
                is android.net.Uri -> backupDisplayName(context, target) ?: "選擇的備份檔"
                else -> "選擇的備份檔"
            }
        }
        ConfirmDialog(
            "回復備份？",
            "要用「$source」回復嗎？\n目前的資料會先另存一份本機備份（在這頁的「本機自動備份」下面），回復後 App 會重新啟動。圖形鎖和金鑰維持這支手機目前的設定。",
            confirmLabel = "回復",
            onConfirm = {
                if (restoreRunning.value) return@ConfirmDialog
                restoreRunning.value = true
                // [G2] 用 App 層級的 scope：中途離開這頁也不會停在一半（資料庫已關閉卻沒重新啟動）
                val app = repo.app
                repo.scope.launch {
                    val r = runCatching {
                        val input = when (target) {
                            is File -> target.inputStream()
                            is android.net.Uri -> app.contentResolver.openInputStream(target) ?: error("無法開啟檔案")
                            else -> error("未知來源")
                        }
                        input.use { Backup.restore(repo, it) }
                    }
                    if (r.isSuccess) {
                        // [R2B] 進度對話框已寫明「完成後會自動重新啟動」，不另外跳系統提示
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { Backup.restartApp(app) }
                    } else {
                        val err = r.exceptionOrNull()!!
                        if (err is Backup.RestoreIncompleteException || Backup.restoring) {
                            // [FINAL] 資料庫已經關閉（可能已換成備份內容）：不回到可操作的狀態，
                            // 進度畫面改成說明原因和「重新啟動」按鈕（全畫面對話框會蓋住提示列，所以寫在對話框裡）
                            restoreRestartReason.value = (err as? Backup.RestoreIncompleteException)?.message
                                ?: "回復沒有全部完成（${Backup.reason(err)}）"
                        } else {
                            restoreRunning.value = false
                            UiMessages.show("回復失敗：${Backup.reason(err)}", long = true)
                        }
                    }
                }
            },
            onDismiss = { restoreTarget = null },
        )
    }
    // [R2B] 回復進行中：不可關閉、不可操作的全畫面進度，避免中途離開去記帳（資料庫這時已關閉）
    if (restoring) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = {},
            properties = androidx.compose.ui.window.DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
            ),
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(32.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val restartReason = restartNeeded
                    if (restartReason != null) {
                        // [FINAL] 資料庫已關閉但沒有全部完成：說明原因，只能重新啟動
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(40.dp))
                        Spacer(Modifier.height(16.dp))
                        Text("回復沒有全部完成", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "$restartReason\n\nApp 需要重新啟動才能繼續使用。",
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(24.dp))
                        Button(onClick = { Backup.restartApp(repo.app) }) { Text("重新啟動") }
                    } else {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(24.dp))
                        Text("正在回復備份", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "會先另存目前的資料再回復，完成後會自動重新啟動。請不要關閉 App。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
    // [R2B] 本機備份的選單：回復／另存到…／分享
    fileMenu?.let { f ->
        AlertDialog(
            onDismissRequest = { fileMenu = null },
            title = { Text("本機備份") },
            text = {
                Column {
                    Text(
                        f.lastModified().asDateTime() + (if (Backup.isBeforeRestore(f)) "（回復前自動保存）" else "") + "・${f.length() / 1024} KB",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    MenuRow(Icons.Filled.Refresh, "用這份回復", "會取代目前所有資料") {
                        fileMenu = null
                        restoreTarget = f
                    }
                    MenuRow(SaveIcon, "另存到…", "存到 Google 雲端硬碟、下載資料夾等位置") {
                        fileMenu = null
                        saveSource = f.path
                        saveCopy.launch(Backup.exportName(f))
                    }
                    MenuRow(Icons.Filled.Share, "分享", "用其他 App 傳送或儲存") {
                        fileMenu = null
                        scope.launch {
                            // [R3E] 離開這頁（取消）不當成「無法分享」
                            val r = catchingKeepCancel {
                                val copy = Backup.shareCopy(context, f)
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    setType("application/zip")
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(send, "分享備份檔"))
                            }
                            if (r.isFailure) UiMessages.show("無法分享：${Backup.reason(r.exceptionOrNull()!!)}", long = true)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { fileMenu = null }) { Text("關閉") } },
        )
    }
}

@Composable
fun ReminderScreen() {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val s = repo.settings
    val enabled by s.reminderEnabled.flow.collectAsStateWithLifecycle()
    val minutes by s.reminderMinutes.flow.collectAsStateWithLifecycle()
    var pickTime by remember { mutableStateOf(false) } // [R2B]
    // [G2] 回到這個畫面時重新檢查通知有沒有被關（例如剛去系統設定改過）
    var notifOk by remember { mutableStateOf(Reminders.canNotify(context)) }
    LifecycleResumeEffect(Unit) {
        notifOk = Reminders.canNotify(context)
        onPauseOrDispose { }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        notifOk = Reminders.canNotify(context)
        if (!ok) {
            // [G2] 不給權限就把開關關回去，不留一個不會響的提醒
            s.reminderEnabled.value = false
            Reminders.reschedule(context)
            UiMessages.show("沒有通知權限，已關閉提醒", long = true)
        }
    }
    fun enable(on: Boolean) {
        s.reminderEnabled.value = on
        Reminders.reschedule(context)
        if (on && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    SubScreen(title = "記帳提醒") { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) { // [R2B] 大字級時警示卡變高，可捲動
            if (!notifOk) {
                // [G2] 通知被關掉時說明，並提供到系統設定開啟的按鈕
                // [R2B] 警示用 error 色圖示與標題，跟一般設定列分得出來；按鈕放在說明下方，大字級時不壓縮說明
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("通知已關閉", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                            Text(
                                if (enabled) "提醒和測試通知都不會出現，請到系統設定開啟通知" else "要收到提醒，請先到系統設定開啟通知",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.height(8.dp))
                            FilledTonalButton(onClick = { openNotificationSettings(context) }) { Text("開啟通知設定") }
                        }
                    }
                }
            }
            SwitchRow(Icons.Filled.Notifications, "每天提醒記帳", "時間到會跳出通知，點一下直接開記帳畫面", enabled) { enable(it) }
            // [R2B] 改用 Material 3 的時間選擇器（跟 App 的主題色、深色模式一致）
            FormRow("提醒時間", "%02d:%02d".format(minutes / 60, minutes % 60), onClick = { pickTime = true })
            TextButton(onClick = {
                // [G2] 送不出去時要講
                if (Reminders.notify(context)) {
                    UiMessages.show("已送出測試通知")
                } else {
                    notifOk = false
                    UiMessages.show("通知已關閉，請先開啟通知設定", long = true)
                }
            }, modifier = Modifier.padding(8.dp)) { Text("送出一則測試通知") }
            Text(
                "提醒時間可能因為手機省電設定延後幾分鐘。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
    if (pickTime) {
        ReminderTimeDialog(minutes, onDismiss = { pickTime = false }) { m ->
            pickTime = false
            s.reminderMinutes.value = m
            Reminders.reschedule(context)
        }
    }
}

// ======================= 密碼鎖 =======================

private fun biometricAvailable(context: Context) =
    BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS

private fun showBiometric(context: Context, onSuccess: () -> Unit) {
    val activity = context.findActivity() ?: return
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
        },
    )
    prompt.authenticate(
        BiometricPrompt.PromptInfo.Builder()
            .setTitle("解鎖日常帳本")
            .setNegativeButtonText("改用圖形")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .build(),
    )
}

/** [FINAL] 這支手機有設定螢幕鎖（PIN、密碼或圖形）：忘記 App 的圖形時可以用它驗證 */
private fun deviceCredentialAvailable(context: Context): Boolean =
    (context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager)?.isDeviceSecure == true

/** [FINAL] 用手機螢幕鎖驗證（API 30 以上；有指紋／臉部時也可以用）。不可以設定取消按鈕文字，系統會自己提供 */
private fun showDeviceCredential(context: Context, onError: (String) -> Unit, onSuccess: () -> Unit) {
    val activity = context.findActivity() ?: return
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                // 使用者自己取消不算錯誤
                if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_CANCELED &&
                    errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                ) {
                    onError(errString.toString())
                }
            }
        },
    )
    prompt.authenticate(
        BiometricPrompt.PromptInfo.Builder()
            .setTitle("用手機螢幕鎖驗證")
            .setSubtitle("驗證後會關閉日常帳本的圖形鎖")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build(),
    )
}

@Composable
fun LockSettingsScreen() {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val s = repo.settings
    val enabled by s.lockEnabled.flow.collectAsStateWithLifecycle()
    val bio by s.biometric.flow.collectAsStateWithLifecycle()
    var setting by remember { mutableStateOf(false) }
    // [R2B] 從系統設定加好指紋／臉部回來時重新檢查
    var bioAvailable by remember { mutableStateOf(biometricAvailable(context)) }
    var deviceSecure by remember { mutableStateOf(deviceCredentialAvailable(context)) } // [FINAL]
    LifecycleResumeEffect(Unit) {
        bioAvailable = biometricAvailable(context)
        deviceSecure = deviceCredentialAvailable(context) // [FINAL]
        onPauseOrDispose { }
    }
    if (setting) {
        PatternSetup(onDone = { hash ->
            val wasEnabled = s.lockEnabled.value // [G2] 變更圖形和第一次開啟分開說
            s.patternHash.value = hash
            s.lockEnabled.value = true
            setting = false
            UiMessages.show(if (wasEnabled) "已變更解鎖圖形" else "已啟用圖形鎖")
        }, onCancel = { setting = false })
        return
    }
    SubScreen(title = "密碼鎖") { padding ->
        Column(Modifier.padding(padding)) {
            SwitchRow(Icons.Filled.Lock, "圖形鎖", "開啟 App 或離開超過 1 分鐘後需要解鎖", enabled) { on ->
                if (on) {
                    setting = true
                } else {
                    s.lockEnabled.value = false
                    UiMessages.show("已關閉圖形鎖") // [R3E] 跟開啟時一樣有提示
                }
            }
            if (enabled) {
                SettingRow(Icons.Filled.Edit, "變更解鎖圖形") { setting = true }
                if (bioAvailable) {
                    SwitchRow(Icons.Filled.Face, "指紋／臉部解鎖", "也可以用手機的生物辨識解鎖；忘記圖形時也能用它解鎖", bio) { s.biometric.value = it }
                } else {
                    // [R2B] 提供前往系統設定的入口
                    SettingRow(
                        Icons.Filled.Face,
                        "指紋／臉部解鎖",
                        "這支手機尚未設定生物辨識",
                        trailing = { TextButton(onClick = { openBiometricSettings(context) }) { Text("前往設定") } },
                    )
                }
            }
            // [R2B] 照實寫出忘記圖形時的做法（備份檔不含圖形鎖，回復後不會被舊圖形鎖住）
            // [FINAL] 改成用手機螢幕鎖驗證；手機沒有螢幕鎖時另外提醒
            Text(
                "忘記圖形時：在鎖定畫面按「忘記圖形？」，用這支手機的螢幕鎖（PIN、密碼或圖形）驗證，驗證後會關閉圖形鎖，再到這裡重新設定；" +
                    "有開「指紋／臉部解鎖」也可以直接用它解鎖。知道手機螢幕鎖的人都能用這個方式關閉圖形鎖。" +
                    (if (!deviceSecure) "\n\n這支手機還沒有設定螢幕鎖，忘記圖形時要先到手機設定加上螢幕鎖才能驗證。" else "") +
                    "\n\n備份檔和 Google 雲端備份都不含圖形鎖，回復後不會被舊圖形鎖住。建議定期「建立備份檔」。", // [FINAL2]
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Composable
private fun PatternSetup(onDone: (String) -> Unit, onCancel: () -> Unit) {
    BackHandler(onBack = onCancel) // [G2] 系統返回鍵只回到密碼鎖設定，不會整頁跳出
    var first by remember { mutableStateOf<List<Int>?>(null) }
    var message by remember { mutableStateOf("畫出新的解鎖圖形（至少連 4 點）") }
    var error by remember { mutableStateOf(false) } // [R2B] 畫錯時訊息變紅、線條變紅，讀螢幕會唸
    SubScreen(title = "設定解鎖圖形", onBack = onCancel) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(32.dp))
            Text(
                message,
                style = MaterialTheme.typography.titleMedium,
                color = if (error) MaterialTheme.colorScheme.error else Color.Unspecified,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            Spacer(Modifier.height(32.dp))
            // [R3E] 開始畫下一筆時清掉錯誤狀態，線恢復一般顏色
            PatternPad(error = error, onStart = { error = false }) { p ->
                val f = first
                when {
                    p.size < 4 -> {
                        error = true
                        message = "至少要連 4 個點，請再畫一次"
                    }
                    f == null -> {
                        error = false
                        first = p
                        message = "再畫一次確認"
                    }
                    f == p -> onDone(Security.hash(p))
                    else -> {
                        error = true
                        first = null
                        message = "兩次不一樣，請重新畫"
                    }
                }
            }
        }
    }
}

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val s = repo.settings
    var message by remember { mutableStateOf("畫出解鎖圖形") }
    var error by remember { mutableStateOf(false) }
    var forgot by remember { mutableStateOf(false) } // [R2B]
    val useBio = s.biometric.value && biometricAvailable(context)
    LaunchedEffect(Unit) { if (useBio) showBiometric(context, onUnlock) }
    // [FINAL] 忘記圖形：用手機螢幕鎖驗證成功後關閉圖形鎖並解鎖，提示到設定重新設定
    val unlockByDevice: () -> Unit = {
        s.lockEnabled.value = false
        onUnlock()
        UiMessages.show("已關閉圖形鎖，要再使用請到「更多 › 密碼鎖」重新設定", long = true)
    }
    // [FINAL] API 30 以下用 KeyguardManager 的確認畫面
    val keyguardLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) unlockByDevice()
    }
    val verifyDevice: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            showDeviceCredential(context, onError = { msg ->
                error = true
                message = "沒有完成驗證：$msg"
            }, onSuccess = unlockByDevice)
        } else {
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
            @Suppress("DEPRECATION")
            val intent = km?.createConfirmDeviceCredentialIntent("用手機螢幕鎖驗證", "驗證後會關閉日常帳本的圖形鎖")
            if (intent != null) {
                runCatching { keyguardLauncher.launch(intent) }.onFailure {
                    error = true
                    message = "無法開啟手機螢幕鎖驗證"
                }
            } else {
                error = true
                message = "這支手機沒有設定螢幕鎖"
            }
        }
    }
    // [R3E] 鎖定時按系統返回鍵：把 App 移到背景，不可以操作被蓋住的畫面（例如記帳頁的「放棄」對話框）
    val activity = context.findActivity()
    BackHandler { activity?.moveTaskToBack(true) }
    // [R3E] 鎖定時收起鍵盤（例如鎖定前正在輸入備註）
    val lockKeyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { lockKeyboard?.hide() }
    // [R3E] 同一個視窗先蓋一層不透明底：第一格畫面就蓋住記帳內容，也擋住點擊
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
    // [R3E] 鎖定畫面放在全螢幕的對話框視窗：比較晚建立的視窗會蓋在鎖定前已開著的對話框上面，
    // 那些對話框被擋住、點不到；返回鍵也由這個視窗攔截
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BackHandler { activity?.moveTaskToBack(true) }
        LockWindowBars()
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(72.dp))
                Icon(BookIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp)) // [G2] 不用 emoji 當介面圖示
                Text("日常帳本", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                Text(
                    message,
                    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    // [FINAL] 圖形錯誤、螢幕鎖驗證失敗時讀螢幕軟體會唸
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
                Spacer(Modifier.height(36.dp))
                // [R3E] 畫錯的線用紅色留約 0.8 秒；開始畫下一筆時清掉錯誤狀態
                PatternPad(error = error, onStart = { error = false }) { p ->
                    if (Security.hash(p) == s.patternHash.value) {
                        onUnlock()
                    } else {
                        error = true
                        message = "圖形不正確，請再試一次"
                    }
                }
                if (useBio) {
                    Spacer(Modifier.height(24.dp))
                    TextButton(onClick = { showBiometric(context, onUnlock) }) {
                        Icon(Icons.Filled.Face, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("使用指紋／臉部解鎖")
                    }
                }
                // [R2B] 忘記圖形時的說明
                Spacer(Modifier.height(if (useBio) 4.dp else 24.dp))
                TextButton(onClick = { forgot = true }) { Text("忘記圖形？") }
            }
        }
        if (forgot) {
            // [FINAL] 有設定手機螢幕鎖就能用它驗證（指紋／臉部要先設螢幕鎖，所以有生物辨識一定也有螢幕鎖）
            val canDevice = deviceCredentialAvailable(context)
            AlertDialog(
                onDismissRequest = { forgot = false },
                title = { Text("忘記圖形") },
                text = {
                    Text(
                        when {
                            canDevice ->
                                "可以用這支手機的螢幕鎖（PIN、密碼或圖形）驗證。驗證後會關閉 App 的圖形鎖，要再使用請到「更多 › 密碼鎖」重新設定。" +
                                    if (useBio) "\n\n也可以按畫面上的「使用指紋／臉部解鎖」直接解鎖，再到「更多 › 密碼鎖 › 變更解鎖圖形」重新設定。" else ""
                            useBio -> "可以用指紋或臉部解鎖，解鎖後到「更多 › 密碼鎖 › 變更解鎖圖形」重新設定。"
                            else ->
                                "這支手機沒有設定螢幕鎖，所以無法用螢幕鎖驗證。\n\n" +
                                    "請先到手機設定加上螢幕鎖（PIN、密碼或圖形），回來再按「忘記圖形？」驗證。\n\n" +
                                    "不建議清除 App 資料：帳本和本機自動備份會一起刪除，只能用另存的備份檔回復。"
                        },
                    )
                },
                confirmButton = {
                    when {
                        canDevice -> TextButton(onClick = {
                            forgot = false
                            verifyDevice()
                        }) { Text("用手機螢幕鎖驗證") }
                        useBio -> TextButton(onClick = {
                            forgot = false
                            showBiometric(context, onUnlock)
                        }) { Text("使用指紋／臉部解鎖") }
                        // [FINAL] 沒有螢幕鎖：直接開手機的安全性設定去加螢幕鎖
                        else -> TextButton(onClick = {
                            forgot = false
                            runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) }
                                .onFailure { runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } }
                        }) { Text("前往手機設定") }
                    }
                },
                dismissButton = { TextButton(onClick = { forgot = false }) { Text("取消") } },
            )
        }
    }
}

@Composable
fun PatternPad(error: Boolean = false, onStart: () -> Unit = {}, onComplete: (List<Int>) -> Unit) {
    val selected = remember { mutableStateListOf<Int>() }
    var finger by remember { mutableStateOf<Offset?>(null) }
    val line = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val dot = MaterialTheme.colorScheme.onSurfaceVariant
    val callback by rememberUpdatedState(onComplete)
    val startCallback by rememberUpdatedState(onStart) // [R3E]
    // [R3E] 放開手指後，剛畫完的那一筆先留在畫面上（值是第幾筆；0 = 沒有）：
    // 畫錯（呼叫端設 error）時用紅色留約 0.8 秒再清掉，畫對就馬上清掉；開始畫下一筆時立刻換成新的一筆
    var held by remember { mutableIntStateOf(0) }
    LaunchedEffect(held, error) {
        val id = held
        if (id == 0) return@LaunchedEffect
        if (error) delay(800)
        if (held == id) {
            selected.clear()
            held = 0
        }
    }
    Canvas(
        Modifier
            .size(280.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
            .pointerInput(Unit) {
                val w = size.width.toFloat()
                val cell = w / 3f
                val centers = (0 until 9).map { Offset(cell * (it % 3) + cell / 2, cell * (it / 3) + cell / 2) }
                fun add(i: Int) {
                    if (i in selected) return
                    // 跨過中間的點時自動補上（例如左上直接滑到左下，會經過左中）
                    selected.lastOrNull()?.let { last ->
                        val r = last / 3 + i / 3
                        val c = last % 3 + i % 3
                        if (r % 2 == 0 && c % 2 == 0) {
                            val mid = (r / 2) * 3 + c / 2
                            if (mid != last && mid != i && mid !in selected) selected.add(mid)
                        }
                    }
                    selected.add(i)
                }
                fun hit(p: Offset) {
                    centers.forEachIndexed { i, c -> if (hypot(c.x - p.x, c.y - p.y) < cell * 0.32f) add(i) }
                }
                var strokeNo = 0 // [R3E]
                awaitEachGesture {
                    // 從按下的位置就開始判斷，不必等到拖曳超過門檻
                    val down = awaitFirstDown()
                    held = 0 // [R3E] 上一筆不管還留不留著，都換成新的一筆
                    selected.clear()
                    startCallback() // [R3E] 呼叫端清掉錯誤狀態，新的一筆用一般顏色畫
                    finger = down.position
                    hit(down.position)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        change.consume()
                        finger = change.position
                        hit(change.position)
                    }
                    val result = selected.toList()
                    finger = null
                    if (result.isNotEmpty()) {
                        // [R3E] 先留著這一筆，由上面的 LaunchedEffect 依 error 決定馬上清或留 0.8 秒
                        strokeNo++
                        held = strokeNo
                        callback(result)
                    }
                }
            },
    ) {
        val cell = size.width / 3f
        val centers = (0 until 9).map { Offset(cell * (it % 3) + cell / 2, cell * (it / 3) + cell / 2) }
        for (i in 1 until selected.size) drawLine(line, centers[selected[i - 1]], centers[selected[i]], strokeWidth = 8.dp.toPx())
        val f = finger
        if (f != null && selected.isNotEmpty()) drawLine(line.copy(alpha = 0.5f), centers[selected.last()], f, strokeWidth = 6.dp.toPx())
        centers.forEachIndexed { i, c ->
            val on = i in selected
            drawCircle(if (on) line else dot, if (on) 14.dp.toPx() else 8.dp.toPx(), c)
        }
    }
}

// [G2] 選到的備份檔名稱（回復確認框用）
private fun backupDisplayName(context: Context, uri: android.net.Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()?.takeIf { it.isNotBlank() }

// [G2] 開啟這個 App 的系統通知設定；少數手機沒有這個頁面時改開 App 資訊
private fun openNotificationSettings(context: Context) {
    val notif = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
    runCatching { context.startActivity(notif) }.onFailure {
        runCatching {
            context.startActivity(
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)),
            )
        }
    }
}

// ======================= [R2B] 共用小工具 =======================

/** [R2B] 短日期時間，例如「11/17 21:03」 */
private fun Long.asShortDateTime(): String =
    if (this <= 0) "從未" else Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M/d HH:mm"))

/** [R2B] 回復備份進行中（放在畫面外：旋轉螢幕後進度畫面還在） */
private val restoreRunning = MutableStateFlow(false)

/** [FINAL] 回復時資料庫已關閉卻沒有全部完成：不是 null 時進度畫面改成說明原因和「重新啟動」按鈕 */
private val restoreRestartReason = MutableStateFlow<String?>(null)

/**
 * [R2B] 本機備份的問題：最近一次備份失敗（寫出時間與原因），或自動備份開著卻已 2 天以上沒有成功。沒問題回傳 null。
 */
private fun backupProblem(autoOn: Boolean, lastOk: Long, errAt: Long, err: String): String? {
    // [R3E] 舊版存下的英文原因不直接顯示
    if (errAt > lastOk && err.isNotBlank()) return "備份失敗（${errAt.asShortDateTime()}）：${if (err.any { it in '一'..'鿿' }) err else "發生未預期的錯誤"}"
    if (autoOn && lastOk > 0) {
        val days = (System.currentTimeMillis() - lastOk) / 86_400_000L
        if (days >= 2) return "已 $days 天沒有成功備份（上次：${lastOk.asShortDateTime()}）"
    }
    return null
}

/** [R2B] 設定列：副標與圖示可以用 error 色標出異常（SettingRow 的副標固定是灰色） */
@Composable
private fun StatusSettingRow(icon: ImageVector, title: String, subtitle: String, error: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle, color = if (error) MaterialTheme.colorScheme.error else Color.Unspecified) },
        leadingContent = {
            Icon(icon, contentDescription = null, tint = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/** [R2B] 對話框裡的選單列（透明底，不會在對話框裡變成一條條色帶） */
@Composable
private fun MenuRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    )
}

/** [R2B] 搜尋框輸入數字時比對金額：完全相同，或打到一半時開頭相同（轉帳也比對轉入金額） */
private fun amountMatches(e: Entry, prefix: String, exact: String?): Boolean {
    val amounts = if (e.type == EntryType.TRANSFER) listOf(e.amount, e.toAmount) else listOf(e.amount)
    return amounts.any { c ->
        val s = AmountInput.fromCents(c)
        s == exact || s.startsWith(prefix)
    }
}

/** [R2B] 依目前的每月起始日（含遇假日調整）算出本期與下期，例如「本期 10/25（六）～11/24（一），算 11 月；下期 11/25（二）～12/24（三）」 */
private fun periodPreview(startDay: Int): String {
    val today = LocalDate.now()
    val cur = Periods.periodOf(today, startDay)
    val (s, e) = Periods.monthRange(cur, startDay)
    val (ns, ne) = Periods.monthRange(cur.plusMonths(1), startDay)
    fun d(x: LocalDate) = "${x.monthValue}/${x.dayOfMonth}（${weekdayLabel(x).removePrefix("週")}）"
    val name = if (cur.year != today.year) "${cur.year} 年 ${cur.monthValue} 月" else "${cur.monthValue} 月"
    return "本期 ${d(s)}～${d(e)}，算 $name；下期 ${d(ns)}～${d(ne)}"
}

/** [R2B] 匯率、股價更新失敗的白話原因（不顯示 HTTP 代碼或英文例外） */
private fun netReason(t: Throwable, what: String): String {
    var c: Throwable? = t
    while (c != null) {
        if (c is java.io.IOException) return if (what == "匯率") "連不上網路，請確認網路後再按「更新匯率」" else "連不上網路，請確認網路後再試"
        c = c.cause
    }
    if (t is tw.dailyledger.net.QuotaException) return t.message?.takeIf { it.isNotBlank() } ?: "免費額度用完了，請明天再試"
    val m = t.message.orEmpty()
    Regex("HTTP (\\d{3})").find(m)?.groupValues?.get(1)?.toIntOrNull()?.let { code ->
        return when {
            code == 429 -> "查詢太頻繁，請稍後再試"
            code >= 500 -> "${what}來源暫時無法使用，請稍後再試"
            else -> "${what}來源暫時不接受查詢，請稍後再試"
        }
    }
    if (t is org.json.JSONException) return "${what}來源回應的資料看不懂，請稍後再試"
    // 已經是中文的訊息（例如「匯率來源回應異常」）直接用
    if (m.any { it in '一'..'鿿' }) return m
    return "請稍後再試"
}

/** [R2B] 前往系統設定加指紋／臉部；Android 11 以上直接開登錄畫面，不支援時改開安全性設定 */
private fun openBiometricSettings(context: Context) {
    val enroll = if (Build.VERSION.SDK_INT >= 30) {
        Intent(android.provider.Settings.ACTION_BIOMETRIC_ENROLL)
            .putExtra(android.provider.Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, BiometricManager.Authenticators.BIOMETRIC_WEAK)
    } else {
        Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)
    }
    runCatching { context.startActivity(enroll) }.onFailure {
        runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) }
    }
}

/** [R2B] 提醒時間：Material 3 的時間選擇器（24 小時制） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderTimeDialog(minutes: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val state = rememberTimePickerState(initialHour = minutes / 60, initialMinute = minutes % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("提醒時間") },
        text = { TimePicker(state = state) },
        confirmButton = { TextButton(onClick = { onPick(state.hour * 60 + state.minute) }) { Text("確定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ======================= [R3E] 一定要做完的工作、鎖定畫面 =======================

/**
 * [R3E] 跟 runCatching 一樣把失敗包成 Result，但協程被取消（例如離開頁面）時照樣往外丟，
 * 不會被當成失敗、顯示錯誤。
 */
private inline fun <T> catchingKeepCancel(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        Result.failure(t)
    }

/** [R3E] 匯率更新中（放在畫面外：離開再回來看得到「更新中…」，也不會重複更新） */
private val rateRefreshing = MutableStateFlow(false)

/** [R3E] 「建立備份檔」寫檔中 */
private val backupFileRunning = MutableStateFlow(false)

/** [R3E] 「匯出 CSV」進行中 */
private val csvRunning = MutableStateFlow(false)

/**
 * [R3E] 匯出 CSV 後開分享視窗。寫檔在 repo.scope 跑（離開這頁也會做完），同一時間只跑一次；
 * 失敗用白話中文提示，不會閃退。
 */
private fun exportCsvAndShare(repo: tw.dailyledger.Repo, context: Context) {
    if (!csvRunning.compareAndSet(false, true)) return
    val activity = context.findActivity()
    repo.scope.launch {
        try {
            val r = catchingKeepCancel { Backup.exportCsv(repo) }
            val file = r.getOrElse {
                UiMessages.show("匯出失敗：${Backup.reason(it)}", long = true)
                return@launch
            }
            if (file == null) {
                UiMessages.show("還沒有任何紀錄可以匯出")
                return@launch
            }
            withContext<Unit>(Dispatchers.Main) {
                // 寫檔途中畫面被關掉（例如旋轉螢幕）時，舊的畫面不能再開分享視窗
                val act = activity?.takeIf { !it.isFinishing && !it.isDestroyed }
                if (act == null) {
                    UiMessages.show("CSV 已準備好，請再按一次「匯出 CSV」分享")
                    return@withContext
                }
                val shared = catchingKeepCancel {
                    val uri = FileProvider.getUriForFile(act, "${act.packageName}.fileprovider", file)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        setType("text/csv")
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    act.startActivity(Intent.createChooser(send, "匯出記帳資料"))
                }
                if (shared.isFailure) UiMessages.show("匯出完成，但無法開啟分享視窗，請再試一次", long = true)
            }
        } finally {
            csvRunning.value = false
        }
    }
}

/** [R3E] 鎖定畫面的對話框視窗延伸到狀態列、導覽列後面：系統列圖示依底色深淺選黑色或白色 */
@Composable
private fun LockWindowBars() {
    val view = LocalView.current
    val lightBg = MaterialTheme.colorScheme.background.luminance() > 0.5f
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = lightBg
            isAppearanceLightNavigationBars = lightBg
        }
    }
}
