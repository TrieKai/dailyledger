package tw.dailyledger.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.activity.compose.BackHandler // [R2E]
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import tw.dailyledger.AccountState
import tw.dailyledger.data.StockTrade
import tw.dailyledger.shortDate
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tw.dailyledger.compactMoney
import tw.dailyledger.data.AccountType
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import tw.dailyledger.domain.Fx
import tw.dailyledger.domain.Periods
import tw.dailyledger.domain.Stocks
import tw.dailyledger.formatMoney
import tw.dailyledger.motion.ChartEntrance
import tw.dailyledger.motion.RankReveal
import tw.dailyledger.motion.donutVisibleSweep
import tw.dailyledger.motion.rememberChartEntrance
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.launch
import kotlin.math.roundToLong
import kotlin.math.roundToInt // [R3C]
import androidx.compose.ui.layout.Layout // [R3C]
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max

data class Slice(val id: Long, val label: String, val emoji: String, val color: Long, val cents: Long, val count: Int)

private fun keyOf(ym: YearMonth) = ym.year * 12 + ym.monthValue - 1
private fun ymOf(k: Int): YearMonth = YearMonth.of(k / 12, k % 12 + 1)

@Composable
fun ReportsScreen() {
    val repo = LocalRepo.current
    val bookId by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    val startDay by repo.settings.monthStartDay.flow.collectAsStateWithLifecycle()
    var view by rememberSaveable { mutableIntStateOf(0) }
    var yearMode by rememberSaveable { mutableStateOf(false) }
    var key by rememberSaveable { mutableIntStateOf(keyOf(Periods.periodOf(LocalDate.now(), repo.settings.monthStartDay.value))) }
    var type by rememberSaveable { mutableIntStateOf(EntryType.EXPENSE) }
    var groupBy by rememberSaveable { mutableIntStateOf(0) }
    val startAdjust by repo.settings.monthStartAdjust.flow.collectAsStateWithLifecycle()
    var periodSig by rememberSaveable { mutableStateOf("$startDay/$startAdjust") }
    LaunchedEffect(startDay, startAdjust) {
        val sig = "$startDay/$startAdjust"
        if (sig != periodSig) {
            periodSig = sig
            Periods.startAdjust = startAdjust
            key = keyOf(Periods.periodOf(LocalDate.now(), startDay))
        }
    }
    val month = ymOf(key)
    // [G1] 年度以「期」的名稱所在年度為準（起始日 16 號以後，12 月底那幾天算下一年度的第一期）
    val currentPeriod = Periods.periodOf(LocalDate.now(), startDay)
    val year = Periods.yearOf(month.atDay(1))
    val currentYear = Periods.yearOf(currentPeriod.atDay(1))
    val step = if (yearMode) 12 else 1
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // [R2E] 從趨勢點進某月後，返回鍵先回到趨勢（回到原本捲到的位置）；自己點「收支／趨勢／資產」就不再算
    var fromTrend by rememberSaveable { mutableStateOf(false) }
    var trendIndex by rememberSaveable { mutableIntStateOf(0) }
    var trendOffset by rememberSaveable { mutableIntStateOf(0) }
    var restoreTrend by remember { mutableStateOf(false) }
    val hideAmounts = rememberHideAmounts() // [R3C]
    BackHandler(enabled = fromTrend && view == 0) {
        view = 1
        fromTrend = false
        restoreTrend = true // 趨勢讀到資料、長度確定後再捲回去（見 Trend 的 onLoaded）
    }

    LazyColumn(
        Modifier
            .fillMaxSize()
            .then(if (view == 0) Modifier.swipeMonths({ key -= step }, { key += step }) else Modifier),
        state = listState,
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item(key = "header") {
            HeaderBox {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                    SegmentToggle(listOf("收支", "趨勢", "資產"), view, onSelect = { view = it; fromTrend = false })
                    Spacer(Modifier.weight(1f))
                    if (view == 0) SegmentToggle(listOf("月", "年"), if (yearMode) 1 else 0, onSelect = { yearMode = it == 1 })
                    // [R3C] 資產頁打開「隱藏金額」時這裡也遮；比照帳戶詳細，在頁首放「顯示金額」
                    if (view == 2 && hideAmounts) HeaderTextButton("顯示金額") { repo.settings.hideAmounts.value = false }
                }
                if (view == 0) {
                    // [G1] 月模式沿用明細的月份切換（可點標題選月份、回到本期）；支出／收入移到內容區
                    if (yearMode) {
                        YearSwitcher(year, startDay, onPrev = { key -= 12 }, onNext = { key += 12 }, showBack = year != currentYear) {
                            key = keyOf(currentPeriod)
                        }
                    } else {
                        MonthSwitcher(
                            month,
                            onPrev = { key -= 1 },
                            onNext = { key += 1 },
                            startDay = startDay,
                            current = currentPeriod,
                            backLabel = if (startDay > 1) "回到本期" else "回到本月",
                            onJump = { key = keyOf(it) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
        when (view) {
            0 -> item(key = "breakdown") { Breakdown(bookId, month, yearMode, startDay, type, groupBy, onType = { type = it }) { groupBy = it } }
            1 -> item(key = "trend") {
                // [G1] 點每月明細的某一列：切到收支檢視的那個月
                Trend(
                    bookId,
                    startDay,
                    onLoaded = {
                        if (restoreTrend) {
                            restoreTrend = false
                            scope.launch { listState.scrollToItem(trendIndex, trendOffset) }
                        }
                    },
                ) { m ->
                    trendIndex = listState.firstVisibleItemIndex // [R2E]
                    trendOffset = listState.firstVisibleItemScrollOffset
                    fromTrend = true
                    view = 0
                    yearMode = false
                    key = keyOf(m)
                    scope.launch { listState.scrollToItem(0) }
                }
            }
            else -> item(key = "assets") { AssetsReport() }
        }
    }
}

/** [G1] 報表年模式的年度切換：起始日不是 1 號時列出實際日期範圍；不在今年時出現「回到今年」 */
@Composable
private fun YearSwitcher(year: Int, startDay: Int, onPrev: () -> Unit, onNext: () -> Unit, showBack: Boolean, onBack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .offset(x = (-12).dp),
    ) {
        IconButton(onClick = onPrev) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上一年", tint = onHeaderColor())
        }
        Column(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
            Text(
                Periods.yearLabel(year),
                color = onHeaderColor(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            if (startDay > 1) {
                val (s, e) = Periods.yearRange(year, startDay)
                Text("${shortDate(s)} – ${shortDate(e)}", color = onHeaderVariantColor(), style = MaterialTheme.typography.labelMedium)
            }
        }
        IconButton(onClick = onNext) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下一年", tint = onHeaderColor())
        }
        Spacer(Modifier.weight(1f))
        if (showBack) {
            TextButton(onClick = onBack) {
                Text(if (Periods.yearStartMonth <= 1) "回到今年" else "回到本年度", color = onHeaderColor(), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun Breakdown(bookId: Long, month: YearMonth, yearMode: Boolean, startDay: Int, type: Int, groupBy: Int, onType: (Int) -> Unit, onGroupBy: (Int) -> Unit) {
    val repo = LocalRepo.current
    val lk = LocalLookup.current
    // [G1] 年模式用對齊每月起始日的年度範圍，12 期月報加總會等於年報
    val (start, end) = if (yearMode) Periods.yearRange(Periods.yearOf(month.atDay(1)), startDay) else Periods.monthRange(month, startDay)
    // [R2E] 讀到資料前是 null：不先閃「這段期間沒有…紀錄」
    val entriesOrNull by rememberFlow<List<Entry>?>(null, bookId, start, end) {
        repo.dao.entriesBetween(bookId, start.toEpochDay(), end.toEpochDay())
    }
    val entries = entriesOrNull.orEmpty()
    val filtered = entries.filter { it.type == type }
    val total = filtered.sumOf { lk.toBase(it) }
    val slices = remember(filtered, groupBy, lk) { slicesOf(filtered, groupBy, lk) }
    // [G1] 換分組、收支或期間時收起展開的列（不同分組的 id 會撞號）
    var expanded by rememberSaveable(groupBy, type, start, end) { mutableLongStateOf(Long.MIN_VALUE) }
    var expandedSub by rememberSaveable(groupBy, type, start, end, expanded) { mutableLongStateOf(Long.MIN_VALUE) }
    val accent = if (type == EntryType.EXPENSE) expenseColor() else incomeColor()
    val label = if (type == EntryType.EXPENSE) "支出" else "收入"
    // [G1] 期間還沒過完時，平均只算到今天為止（含今天）的天數與金額，不把預先記的未來紀錄攤進去
    val today = LocalDate.now()
    val partial = !today.isBefore(start) && today.isBefore(end)
    val days = ((if (partial) today else end).toEpochDay() - start.toEpochDay() + 1).coerceAtLeast(1)
    val avgBase = if (partial) filtered.filter { it.epochDay <= today.toEpochDay() }.sumOf { lk.toBase(it) } else total

    Column {
        // [G1] 支出／收入從標題列移到這裡，放在分組選項前面
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) {
            SegmentToggle(listOf("支出", "收入"), type, onSelect = onType, onHeader = false)
            // [R2E] 只有一位成員時不顯示「依成員」（正選著依成員時先保留，選項不會憑空消失）；
            // 膠囊用 48dp 觸控高度，上下留白跟著縮小，整列高度不變
            val groups = listOf(0 to "類別", 1 to "帳戶", 2 to "成員", 3 to "標籤")
                .filter { (i, _) -> i != 2 || lk.members.size > 1 || groupBy == 2 }
            LazyRow(
                Modifier.weight(1f),
                contentPadding = PaddingValues(start = 12.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(groups) { (i, name) ->
                    Pill("依$name", selected = groupBy == i, minTouch = true) { onGroupBy(i) }
                }
            }
        }
        if (entriesOrNull == null) return@Column // [R2E]
        if (total == 0L) {
            EmptyHint("這段期間沒有${label}紀錄")
            return@Column
        }
        val donutLabel = if (yearMode) "全年$label" else "${month.monthValue}月$label"
        // 圖表進場（圓環、排行比例條、每日長條共用一個時鐘）：這個檢視出現時，或換了期間、收支、分組的新資料到齊時才重新開始。
        // 進場的 key（標題＋排行的項目與順序）只在資料變了的時候更新：換月份時會先用舊資料配新標題畫幾格，
        // 等新資料到了才開始，不會開始兩次；同一段期間多記一筆，排行的項目與順序沒變就不重來。重新開始時圓餅圖的選取一併取消
        val ids = slices.map { it.id }
        val entranceKey = remember(ids, total) { donutLabel to ids }
        val entrance = rememberChartEntrance(entranceKey)
        Donut(slices, total, donutLabel, entrance)
        Text(
            "平均每天 ${formatMoney(avgBase / days)}" + (if (partial) "（已過 $days 天）" else "") + "・共 ${filtered.size} 筆",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        if (groupBy == 3) {
            Text(
                "一筆紀錄可以有多個標籤，比例加總可能超過 100%",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 4.dp),
            )
        }
        // [R3C] 排行是圓餅圖唯一的圖例：緊接在圓餅圖下面，每日（每月）分布移到排行後面
        SectionTitle("排行")
        // [G1] 每一列都能展開，列出算進這個數字的紀錄（點紀錄進編輯）。
        // 展開後是一棵樹：類別先列子類別，直接記在這個類別的帳目算一個「未分細項」群組，跟子類別一樣可以展開；
        // 帳目永遠在最內層，每往下一層縮排 24dp。展開時從高度 0 長出、收合時往上收（RankReveal）。
        // 換分組、收支或期間時，展開的列直接收起，不播收合動畫
        key(groupBy, type, start, end) {
            slices.forEach { s ->
                key(s.id) {
                    val open = expanded == s.id
                    RankRow(s, total, expanded = open, entrance = entrance) { expanded = if (open) Long.MIN_VALUE else s.id }
                    RankReveal(
                        open,
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        val list = filtered.filter { belongsTo(it, groupBy, s.id, lk) }
                        val groups = if (groupBy == 0) categoryGroups(s.id, list, lk) else emptyList()
                        if (hasSubcategories(groups, s.id)) {
                            // 群組的展開狀態跟著第一層（expandedSub 的 key 有 expanded）：
                            // 第一層收起或改展開另一列時，群組裡的帳目直接拿掉，只有群組列跟著收回
                            key(expanded) {
                                groups.forEach { g ->
                                    key(g.id) {
                                        val subOpen = expandedSub == g.id
                                        Box(Modifier.padding(start = TreeIndent)) {
                                            RankRow(g, s.cents, small = true, expanded = subOpen, entrance = entrance) {
                                                expandedSub = if (subOpen) Long.MIN_VALUE else g.id
                                            }
                                        }
                                        RankReveal(subOpen) {
                                            ReportEntries(list.filter { (it.categoryId ?: -1L) == g.id }, level = 2)
                                        }
                                    }
                                }
                            }
                        } else {
                            // 沒有子類別（或依帳戶、成員、標籤分組）：帳目直接列在下一層
                            ReportEntries(list, level = 1)
                        }
                    }
                }
            }
        }
        SectionTitle(if (yearMode) "每月分布" else "每日分布") // [R3C] 從排行前面移過來
        PeriodBars(filtered, start, end, yearMode, startDay, accent, label, entrance)
    }
}

/** 排行樹每往下一層的縮排 */
private val TreeIndent = 24.dp

/** 直接記在大類別（沒選子類別）的帳目，在展開的類別裡用這個名字當成一個群組 */
internal const val OWN_ENTRIES_LABEL = "未分細項"

/**
 * 展開的類別 [parentId] 裡的群組：各個子類別，加上直接記在這個類別的帳目（名稱是「未分細項」，用類別自己的圖示和顏色），
 * 依金額由大到小（金額相同時照第一筆出現的順序）。
 */
internal fun categoryGroups(parentId: Long, list: List<Entry>, lk: Lookup): List<Slice> =
    list.groupBy { it.categoryId ?: -1L }
        .map { (id, l) ->
            val c = lk.categories[id]
            val name = if (id == parentId) OWN_ENTRIES_LABEL else c?.name ?: "未分類"
            Slice(id, name, c?.emoji ?: "❔", c?.color ?: 0xFF9E9E9E, l.sumOf { lk.toBase(it) }, l.size)
        }.sortedByDescending { it.cents }

/** 只要有一個真正的子類別就列群組；只有直接記在類別的帳目時，帳目直接列出來 */
internal fun hasSubcategories(groups: List<Slice>, parentId: Long): Boolean = groups.any { it.id != parentId }

/** [G1] 這筆紀錄屬於排行的哪一列（和 slicesOf 的分組方式一致） */
private fun belongsTo(e: Entry, groupBy: Int, id: Long, lk: Lookup): Boolean = when (groupBy) {
    0 -> (lk.top(e.categoryId)?.id ?: -1L) == id
    1 -> e.accountId == id
    2 -> (e.memberId ?: -1L) == id
    else -> lk.entryTags[e.id].orEmpty().ifEmpty { listOf(-1L) }.contains(id)
}

/**
 * 每串帳目先顯示幾筆。一次 30 筆時，Pixel 6a 上展開動畫的第一格要卡 130ms 左右；「再顯示」仍是每次加 30 筆
 */
private const val ENTRY_ROWS = 15

/** 單筆排行先顯示幾筆 */
private const val RANK_ROWS = 5

/**
 * [G1] 報表列出的紀錄：先列 [initialRows] 筆，筆數多（年報）時可以再多顯示。
 * [level] 是在排行樹裡的層級，每一層往右縮排 24dp（「再顯示」按鈕不縮排）
 */
@Composable
private fun ReportEntries(list: List<Entry>, level: Int = 0, initialRows: Int = ENTRY_ROWS) {
    val nav = LocalNav.current
    var limit by rememberSaveable(list.size) { mutableIntStateOf(initialRows) }
    list.take(limit).forEach { e ->
        if (level > 0) {
            Box(Modifier.padding(start = TreeIndent * level)) {
                EntryRow(e, onClick = { nav.navigate(Routes.entry(id = e.id)) }, showDate = true)
            }
        } else {
            EntryRow(e, onClick = { nav.navigate(Routes.entry(id = e.id)) }, showDate = true)
        }
    }
    val left = list.size - limit
    if (left > 0) {
        TextButton(onClick = { limit += 30 }, modifier = Modifier.padding(start = 8.dp)) {
            Text("再顯示 ${minOf(30, left)} 筆（還有 $left 筆）")
        }
    }
}

private fun slicesOf(list: List<Entry>, groupBy: Int, lk: Lookup): List<Slice> = when (groupBy) {
    0 -> list.groupBy { lk.top(it.categoryId)?.id ?: -1L }.map { (id, l) ->
        val c = lk.categories[id]
        Slice(id, c?.name ?: "未分類", c?.emoji ?: "❔", c?.color ?: 0xFF9E9E9E, l.sumOf { lk.toBase(it) }, l.size)
    }
    1 -> list.groupBy { it.accountId }.map { (id, l) ->
        val a = lk.accounts[id]
        Slice(id, a?.name ?: "?", a?.emoji ?: "💵", a?.color ?: 0xFF9E9E9E, l.sumOf { lk.toBase(it) }, l.size)
    }
    2 -> {
        // [G1] 依成員排序分配顏色，換月份也不會變色；「未指定」和已刪除的成員用灰色
        val order = lk.members.keys.toList()
        list.groupBy { it.memberId ?: -1L }.map { (id, l) ->
            val m = lk.members[id]
            val idx = order.indexOf(id)
            val color = if (idx < 0) 0xFF9E9E9E else SwatchColors[idx % SwatchColors.size]
            Slice(id, m?.name ?: "未指定", "👤", color, l.sumOf { lk.toBase(it) }, l.size)
        }
    }
    else -> {
        val map = LinkedHashMap<Long, MutableList<Entry>>()
        list.forEach { e ->
            val ids = lk.entryTags[e.id].orEmpty().ifEmpty { listOf(-1L) }
            ids.forEach { map.getOrPut(it) { mutableListOf() }.add(e) }
        }
        map.map { (id, l) ->
            val t = lk.tags[id]
            Slice(id, t?.name?.let { tagLabel(it) } ?: "無標籤" /* [FINAL2] */, "🏷️", t?.color ?: 0xFF9E9E9E, l.sumOf { lk.toBase(it) }, l.size)
        }
    }
}.sortedByDescending { it.cents }

/** 圓餅圖沒有選取任何一塊 */
internal const val NO_SLICE = Long.MIN_VALUE

/** 圓環的寬度 */
private val DonutStroke = 32.dp

/**
 * 圓餅圖。點圓環選取一塊：其他塊變暗，中間改顯示這一塊的名稱、比例與金額；再點一次、或點中間的洞，回到總額。
 * 點擊沒有漣漪，在圓環上拖曳照樣捲動頁面。[entrance] 換成新的（新的檢視、期間、收支、分組）時取消選取，圓環從 12 點鐘方向順時針畫出
 */
@Composable
fun Donut(slices: List<Slice>, total: Long, label: String, entrance: ChartEntrance? = null) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    // [R2E] 圓環跟著系統字級放大（200～260dp）；中央只用色環內圈的寬度，金額放不下先縮字
    val ring = (200.dp * LocalDensity.current.fontScale).coerceIn(200.dp, 260.dp)
    val selection = remember(entrance) { mutableLongStateOf(NO_SLICE) }
    val chosen = slices.firstOrNull { it.id == selection.longValue }
    val latestSlices by rememberUpdatedState(slices)
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            Modifier
                .size(ring)
                .pointerInput(selection) {
                    detectTapGestures { o ->
                        donutSelection(o.x, o.y, size.width.toFloat(), DonutStroke.toPx(), latestSlices, selection.longValue)
                            ?.let { selection.longValue = it }
                    }
                },
        ) {
            val stroke = DonutStroke.toPx()
            val topLeft = Offset(stroke / 2, stroke / 2)
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            val sum = slices.sumOf { it.cents }.coerceAtLeast(1)
            val gap = if (slices.size > 1) 1.5f else 0f
            val progress = entrance?.donut() ?: 1f
            val selected = selection.longValue
            var startAngle = -90f
            slices.forEach { s ->
                val sweep = 360f * s.cents / sum
                // 進場時只畫到目前轉到的角度；還沒轉到的塊不畫
                val shown = donutVisibleSweep(startAngle, sweep, progress)
                if (shown > 0f) {
                    val argb = if (selected == NO_SLICE || s.id == selected) s.color else dimmedArgb(s.color)
                    drawArc(Color(argb), startAngle + gap / 2, (shown - gap).coerceAtLeast(0.6f), false, topLeft, arcSize, style = Stroke(stroke))
                }
                startAngle += sweep
            }
        }
        Column(Modifier.width(ring - DonutStroke * 2 - 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                donutCenterLabel(label, chosen, total),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            FitText(formatMoney(chosen?.cents ?: total), MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center) // [R2E]
        }
    }
}

/**
 * 點在圓餅圖 ([size]：Canvas 邊長，[stroke]：圓環寬度) 的 ([x], [y])，新的選取是哪一塊：
 * 點在某一塊上選它，再點同一塊、或點中間的洞就回到總額（[NO_SLICE]）。圓環內外各多算 0.3 個圓環寬度；
 * 點在圓環外面回傳 null，選取不變。
 */
internal fun donutSelection(x: Float, y: Float, size: Float, stroke: Float, slices: List<Slice>, selected: Long): Long? {
    if (size <= 0f || slices.isEmpty()) return null
    val r = size / 2f
    val dx = x - r
    val dy = y - r
    val d = hypot(dx, dy)
    if (d > r + stroke * 0.3f) return null // 圓環外面
    var id = NO_SLICE
    if (d >= r - stroke * 1.3f) { // 在圓環上；再往內是中間的洞
        var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 90.0 // 從 12 點鐘方向順時針
        if (deg < 0) deg += 360.0
        val sum = slices.sumOf { it.cents }
        if (sum <= 0) return null
        var end = 0.0
        for (s in slices) {
            end += s.cents * 360.0 / sum
            if (deg < end) {
                id = s.id
                break
            }
        }
    }
    return if (id == NO_SLICE || id == selected) NO_SLICE else id
}

/** 選了某一塊時，其他塊的顏色（ARGB）：不透明度剩 30% */
internal fun dimmedArgb(argb: Long): Long {
    val alpha = (((argb ushr 24) and 0xFF) * 0.3f).roundToInt().toLong()
    return (argb and 0xFFFFFF) or (alpha shl 24)
}

/** 圓餅圖中間的小字：沒有選取時是「11月支出」這類標題，選了一塊是它的名稱與佔總額的比例 */
internal fun donutCenterLabel(label: String, chosen: Slice?, total: Long): String = when {
    chosen == null -> label
    total <= 0 -> chosen.label
    else -> chosen.label + " " + String.format(Locale.US, "%.1f%%", chosen.cents * 100.0 / total)
}

@Composable
private fun PeriodBars(entries: List<Entry>, start: LocalDate, end: LocalDate, yearMode: Boolean, startDay: Int, color: Color, label: String, entrance: ChartEntrance?) {
    val lk = LocalLookup.current
    val n = if (yearMode) 12 else (end.toEpochDay() - start.toEpochDay() + 1).toInt()
    // [G1] 年模式按「期」分組（起始日不是 1 號時，每根長條等於那個月的月報金額）
    val firstPeriod = Periods.periodOf(start, startDay)
    val totals = remember(entries, start, yearMode, startDay, lk) {
        LongArray(n).also { arr ->
            entries.forEach { e ->
                val i = if (yearMode) {
                    val p = Periods.periodOf(e.epochDay.toDate(), startDay)
                    (p.year * 12 + p.monthValue) - (firstPeriod.year * 12 + firstPeriod.monthValue)
                } else {
                    (e.epochDay - start.toEpochDay()).toInt()
                }
                if (i in 0 until n) arr[i] += lk.toBase(e)
            }
        }
    }
    val lastPeriod = firstPeriod.plusMonths(11)
    // [R2E] 圖上方標出最高的一天（年模式是一個月）和金額；點長條改看那一根，再點一次回到最高；讀螢幕唸出摘要
    var picked by remember(totals) { mutableIntStateOf(-1) }
    val top = totals.indices.maxByOrNull { totals[it] } ?: -1
    fun nameOf(i: Int): String = if (yearMode) {
        "${firstPeriod.plusMonths(i.toLong()).monthValue}月"
    } else {
        start.plusDays(i.toLong()).let { "${it.monthValue}月${it.dayOfMonth}日" }
    }
    val hasData = top >= 0 && totals[top] > 0
    val shown = if (picked >= 0) picked else top
    val description = (if (yearMode) "每月" else "每日") + "${label}分布，" + if (hasData) {
        "最高 ${nameOf(top)} ${formatMoney(totals[top])}，有紀錄 ${totals.count { it > 0 }} ${if (yearMode) "個月" else "天"}" +
            (if (picked >= 0) "，選取 ${nameOf(picked)} ${formatMoney(totals[picked])}" else "") // [R3C]
    } else {
        "沒有紀錄"
    }
    // [R3C] 日期和金額標在那一根正上方（沒點選時標最高的一根），那一根的底軌加深；讀螢幕改唸圖表的摘要
    Bars(
        totals.toList(),
        color,
        if (yearMode) listOf("${firstPeriod.monthValue}月", "", "${lastPeriod.monthValue}月") else listOf("${start.monthValue}/${start.dayOfMonth}", "", "${end.monthValue}/${end.dayOfMonth}"),
        highlight = picked,
        onTap = { i -> picked = if (picked == i) -1 else i },
        description = description,
        mark = if (hasData) shown else -1,
        callout = if (hasData) (if (picked >= 0) "" else "最高 ") + "${nameOf(shown)}　${formatMoney(totals[shown])}" else null,
        entrance = entrance,
    )
    // 長條下方：沒選長條時是「單筆排行」，這段期間的紀錄依金額由大到小，先列 5 筆；
    // 選了某一根就改列那一天（年模式是那個月）的紀錄，也是由大到小
    if (entries.isNotEmpty()) {
        val ranked = remember(entries, lk) { rankByAmount(entries, lk) }
        if (picked < 0) {
            // 換期間時回到 5 筆
            key(start, yearMode) {
                SectionTitle("單筆排行")
                ReportEntries(ranked, initialRows = RANK_ROWS)
            }
        } else {
            val picks = remember(entries, picked, start, yearMode, startDay, lk) { barEntries(entries, picked, start, yearMode, startDay, lk) }
            SectionTitle(nameOf(picked) + if (picks.isEmpty()) " 沒有紀錄" else " · ${picks.size} 筆")
            if (picks.isNotEmpty()) ReportEntries(picks)
        }
    }
}

/** 單筆排行：紀錄依金額（換成本位幣的絕對值）由大到小；金額相同時保持原本的順序 */
internal fun rankByAmount(entries: List<Entry>, lk: Lookup): List<Entry> {
    val amount = LongArray(entries.size) { abs(lk.toBase(entries[it])) }
    return entries.indices.sortedByDescending { amount[it] }.map { entries[it] }
}

/** 每日（每月）分布的第 [index] 根長條：那一天（年模式是那一期）的紀錄，依金額由大到小 */
internal fun barEntries(entries: List<Entry>, index: Int, start: LocalDate, yearMode: Boolean, startDay: Int, lk: Lookup): List<Entry> {
    val picks = if (yearMode) {
        val target = Periods.periodOf(start, startDay).plusMonths(index.toLong())
        entries.filter { Periods.periodOf(it.epochDay.toDate(), startDay) == target }
    } else {
        val day = start.toEpochDay() + index
        entries.filter { it.epochDay == day }
    }
    return picks.sortedByDescending { abs(lk.toBase(it)) }
}

@Composable
fun Bars(
    values: List<Long>,
    color: Color,
    labels: List<String>,
    second: List<Long>? = null,
    secondColor: Color = Color.Gray,
    // [R2E] highlight：選中的那一根（其他變淡）；onTap：點到第幾根；description：給讀螢幕軟體的摘要
    highlight: Int = -1,
    onTap: ((Int) -> Unit)? = null,
    description: String? = null,
    // [R3C] mark：要標示的那一根（底軌改用長條顏色）；callout：標在那一根正上方的文字（日期與金額）
    mark: Int = -1,
    callout: String? = null,
    // 進場：長條由左到右依序從底部長高（底軌與標示不動）
    entrance: ChartEntrance? = null,
) {
    val max = max(values.maxOrNull() ?: 0L, second?.maxOrNull() ?: 0L)
    val track = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    val markTrack = color.copy(alpha = 0.16f)
    val tap = rememberUpdatedState(onTap)
    val latestValues = rememberUpdatedState(values)
    val latestSecond = rememberUpdatedState(second)
    Column(Modifier.padding(horizontal = 16.dp)) {
        if (callout != null && mark in values.indices) {
            // [R3C] 文字中心對準那一根，碰到左右邊緣就靠邊；讀螢幕不重複唸（圖表摘要已經包含）
            val n = values.size
            Layout(
                content = {
                    Text(
                        callout,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp)
                    .clearAndSetSemantics { },
            ) { measurables, constraints ->
                val p = measurables.first().measure(constraints.copy(minWidth = 0))
                val w = constraints.maxWidth
                val center = w.toFloat() / n * (mark + 0.5f)
                val x = (center - p.width / 2f).roundToInt().coerceIn(0, (w - p.width).coerceAtLeast(0))
                layout(w, p.height) { p.place(x, 0) }
            }
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(110.dp)
                .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
                .then(
                    if (onTap != null) {
                        Modifier.pointerInput(Unit) {
                            detectTapGestures { o ->
                                val vs = latestValues.value
                                val sec = latestSecond.value
                                val n = vs.size.coerceAtLeast(1)
                                val slot = size.width.toFloat() / n
                                val under = (o.x / slot).toInt().coerceIn(0, n - 1)
                                // [R3C] 長條只有十幾 dp 寬：以點擊位置為中心、左右各 24dp（共 48dp）內，
                                // 挑中心最近、有金額的那一根；範圍內都沒有金額才用手指正下方那一格
                                val reach = maxOf(24.dp.toPx(), slot / 2f)
                                val near = vs.indices
                                    .filter { vs[it] > 0 || (sec?.getOrNull(it) ?: 0L) > 0 }
                                    .map { it to abs((it + 0.5f) * slot - o.x) }
                                    .filter { it.second <= reach }
                                    .minByOrNull { it.second }
                                    ?.first
                                tap.value?.invoke(near ?: under)
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            val n = values.size.coerceAtLeast(1)
            val slot = size.width / n
            val groups = if (second != null) 2 else 1
            val barW = slot * 0.6f / groups
            values.forEachIndexed { i, v ->
                val x0 = i * slot + slot * 0.2f
                drawRoundRect(if (i == mark) markTrack else track, Offset(x0, 0f), Size(barW * groups, size.height), CornerRadius(barW / 2)) // [R3C]
                val grow = entrance?.bar(i, values.size) ?: 1f
                listOfNotNull(v to color, second?.getOrNull(i)?.let { it to secondColor }).forEachIndexed { g, (value, c) ->
                    if (value > 0 && max > 0) {
                        val h = (size.height * value / max).coerceAtLeast(barW) * grow
                        val fill = if (highlight >= 0 && i != highlight) c.copy(alpha = 0.35f) else c // [R2E]
                        drawRoundRect(fill, Offset(x0 + g * barW, size.height - h), Size(barW, h), CornerRadius(barW / 2))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { i, l ->
                if (i > 0) Spacer(Modifier.weight(1f))
                Text(l, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 排行的一列；[entrance] 進場時比例條由左填滿 */
@Composable
fun RankRow(s: Slice, total: Long, small: Boolean = false, expanded: Boolean? = null, entrance: ChartEntrance? = null, onClick: (() -> Unit)? = null) {
    val pct = if (total == 0L) 0f else s.cents.toFloat() / total
    // [G1] 沒有動作的列不加點擊（不會出現沒反應的漣漪）；能展開的列有箭頭，讀螢幕唸「已展開／已收合」
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClickLabel = if (expanded == true) "收合紀錄" else "展開紀錄", onClick = onClick)
                } else {
                    Modifier
                },
            )
            .then(if (expanded != null) Modifier.semantics { stateDescription = if (expanded) "已展開" else "已收合" } else Modifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = if (small) 5.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Badge(s.emoji, s.color, if (small) 30.dp else 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.label, style = if (small) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge)
                Text(
                    String.format(Locale.US, " %.1f%% · %d 筆", pct * 100, s.count),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(formatMoney(s.cents), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(5.dp))
            ProgressBar(pct * (entrance?.fill() ?: 1f), Color(s.color), MaterialTheme.colorScheme.surfaceVariant)
        }
        if (expanded != null) {
            Spacer(Modifier.width(4.dp))
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun Trend(bookId: Long, startDay: Int, onLoaded: () -> Unit = {}, onMonth: (YearMonth) -> Unit) {
    val repo = LocalRepo.current
    val lk = LocalLookup.current
    val last = Periods.periodOf(LocalDate.now(), startDay)
    val months = (11 downTo 0).map { last.minusMonths(it.toLong()) }
    val first = Periods.monthRange(months.first(), startDay).first
    val end = Periods.monthRange(last, startDay).second
    // [R2E] 讀到資料前是 null：不先畫出一排 0
    val entriesOrNull by rememberFlow<List<Entry>?>(null, bookId, first, end) {
        repo.dao.entriesBetween(bookId, first.toEpochDay(), end.toEpochDay())
    }
    val entries = entriesOrNull.orEmpty()
    val loaded = entriesOrNull != null
    val latestOnLoaded by rememberUpdatedState(onLoaded)
    LaunchedEffect(loaded) { if (loaded) latestOnLoaded() }
    val rows = remember(entries, lk, startDay) {
        months.map { m ->
            val (s, e) = Periods.monthRange(m, startDay)
            val inRange = entries.filter { it.epochDay in s.toEpochDay()..e.toEpochDay() }
            Triple(
                m,
                inRange.filter { it.type == EntryType.INCOME }.sumOf { lk.toBase(it) },
                inRange.filter { it.type == EntryType.EXPENSE }.sumOf { lk.toBase(it) },
            )
        }
    }
    val inc = incomeColor()
    val exp = expenseColor()
    Column {
        SectionTitle("近 12 個月收支")
        if (entriesOrNull == null) return@Column // [R2E]
        // 圖表進場：趨勢檢視出現、資料到齊時，長條與折線一起開始；之後資料再變也不重來
        val entrance = rememberChartEntrance(Unit)
        Row(Modifier.padding(horizontal = 16.dp)) {
            LegendDot(inc, "收入")
            Spacer(Modifier.width(16.dp))
            LegendDot(exp, "支出")
        }
        Spacer(Modifier.height(6.dp))
        Bars(
            rows.map { it.second },
            inc,
            listOf("${months.first().monthValue}月", "", "${last.monthValue}月"),
            rows.map { it.third },
            exp,
            entrance = entrance,
        )
        SectionTitle("累計結餘")
        LineChart(
            rows.runningFold(0L) { acc, r -> acc + r.second - r.third }.drop(1),
            MaterialTheme.colorScheme.primary,
            listOf("${months.first().monthValue}月", "${last.monthValue}月"),
            entrance = entrance,
        )
        SectionTitle("每月明細")
        // [G1] 加表頭；數字靠右、用等寬數字對齊位數；點一列看那個月的收支
        val num = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
        val head = MaterialTheme.typography.labelMedium
        val headColor = MaterialTheme.colorScheme.onSurfaceVariant
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Text("月份", style = head, color = headColor, modifier = Modifier.weight(1f))
            Text("收入", style = head, color = headColor, textAlign = TextAlign.End, modifier = Modifier.weight(1.2f).padding(start = 4.dp))
            Text("支出", style = head, color = headColor, textAlign = TextAlign.End, modifier = Modifier.weight(1.2f).padding(start = 4.dp))
            Text("結餘", style = head, color = headColor, textAlign = TextAlign.End, modifier = Modifier.weight(1.2f).padding(start = 4.dp))
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        rows.reversed().forEach { (m, i, e) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = "看這個月的收支") { onMonth(m) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${m.year}/${m.monthValue}", style = num, modifier = Modifier.weight(1f))
                Text(if (i == 0L) "0" else "+${formatMoney(i)}", color = inc, style = num, textAlign = TextAlign.End, modifier = Modifier.weight(1.2f).padding(start = 4.dp))
                Text(if (e == 0L) "0" else "-${formatMoney(e)}", color = exp, style = num, textAlign = TextAlign.End, modifier = Modifier.weight(1.2f).padding(start = 4.dp))
                Text(formatMoney(i - e), fontWeight = FontWeight.SemiBold, style = num, textAlign = TextAlign.End, modifier = Modifier.weight(1.2f).padding(start = 4.dp))
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
fun LineChart(
    values: List<Long>,
    color: Color,
    labels: List<String> = emptyList(),
    hideValues: Boolean = false, // [R3C] 隱藏金額：只畫線不標數字
    // 進場：零線、折線與圓點一起由左往右畫出
    entrance: ChartEntrance? = null,
) {
    val zeroColor = MaterialTheme.colorScheme.outlineVariant
    Column(Modifier.padding(horizontal = 16.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(120.dp),
        ) {
            if (values.isEmpty()) return@Canvas
            val drawn = entrance?.line() ?: 1f
            if (drawn < 1f) {
                // 只裁右邊；畫完就不裁，兩端的圓點才完整
                clipRect(left = -CLIP_FAR, top = -CLIP_FAR, right = size.width * drawn, bottom = CLIP_FAR) {
                    drawLineChart(values, color, zeroColor)
                }
            } else {
                drawLineChart(values, color, zeroColor)
            }
        }
        if (labels.isNotEmpty()) {
            Row(Modifier.fillMaxWidth()) {
                labels.forEachIndexed { i, l ->
                    if (i > 0) Spacer(Modifier.weight(1f))
                    Text(l, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // [G1] 還沒有資料（例如資產趨勢還在計算）時不顯示「最新：0」
        if (values.isNotEmpty() && !hideValues) {
            Text(
                "最新：${formatMoney(values.last())}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 折線進場時裁切範圍的上、下、左邊：夠遠，只有右邊會切到 */
private const val CLIP_FAR = 100_000f

/** 折線圖：零線、折線與每個點的圓點 */
private fun DrawScope.drawLineChart(values: List<Long>, color: Color, zeroColor: Color) {
    val maxV = max(values.max(), 0L).toFloat()
    val minV = minOf(values.min(), 0L).toFloat()
    val span = (maxV - minV).takeIf { it > 0 } ?: 1f
    fun y(v: Long) = size.height - (v - minV) / span * size.height
    val step = if (values.size > 1) size.width / (values.size - 1) else 0f
    drawLine(zeroColor, Offset(0f, y(0)), Offset(size.width, y(0)), strokeWidth = 2f)
    val path = Path()
    values.forEachIndexed { i, v -> if (i == 0) path.moveTo(0f, y(v)) else path.lineTo(i * step, y(v)) }
    drawPath(path, color, style = Stroke(width = 3.dp.toPx()))
    values.forEachIndexed { i, v -> drawCircle(color, 4.dp.toPx(), Offset(i * step, y(v))) }
}

@Composable
private fun AssetsReport() {
    val repo = LocalRepo.current
    val lk = LocalLookup.current
    val nav = LocalNav.current
    // [G1] 還沒讀到資料前是 null：不先用空資料算出 0 的總額和趨勢
    val statesOrNull by rememberFlow<List<AccountState>?>(null) { repo.accountStates() }
    val tradesOrNull by rememberFlow<List<StockTrade>?>(null) { repo.dao.allTrades() }
    val loading = statesOrNull == null
    val states = statesOrNull.orEmpty()
    val trades = tradesOrNull.orEmpty()
    // [R3C] 資產／負債跟資產分頁同一個算法（AssetSummary.kt）：每個帳戶換成本位幣後，正的算資產、負的算負債
    val summary = assetSummary(states, lk)
    // [R3C] 遵守資產頁的「隱藏金額」
    val hide = rememberHideAmounts()
    fun money(v: Long) = if (loading) "—" else maskMoney(hide, formatMoney(v))

    val history by rememberFlow(emptyList<tw.dailyledger.data.PriceHistory>()) { repo.dao.priceHistory() }
    val prices by rememberFlow(emptyList<tw.dailyledger.data.StockPrice>()) { repo.dao.prices() }
    LaunchedEffect(Unit) { repo.scope.launch { runCatching { repo.refreshPriceHistory() } } }
    var trend by remember { mutableStateOf<List<Pair<YearMonth, Long>>>(emptyList()) }
    var usedCost by remember { mutableStateOf(false) }
    LaunchedEffect(statesOrNull, tradesOrNull, history, prices) {
        if (statesOrNull == null || tradesOrNull == null) return@LaunchedEffect
        val today = LocalDate.now()
        val accounts = states.map { it.account }.filter { !it.archived && !it.excludeFromTotal }
        val hist = history.groupBy { it.market to it.symbol }.mapValues { (_, l) -> l.sortedBy { it.month } }
        val now = prices.associate { (it.market to it.symbol) to it.price }
        var fallback = false
        val tradeLegs = repo.dao.tradeLegsOnce().associate { it.id to it.total } // [G6] 交割轉帳金額，抵銷投資帳戶現金
        trend = (11 downTo 0).map { i ->
            val ym = YearMonth.from(today).minusMonths(i.toLong())
            val d = minOf(ym.atEndOfMonth(), today).toEpochDay()
            val outs = repo.dao.outDeltasOnce(d).associate { it.id to it.total }
            val ins = repo.dao.inDeltasOnce(d).associate { it.id to it.total }
            val holdings = Stocks.holdings(trades.filter { it.epochDay <= d })
            ym to accounts.sumOf { a ->
                var v = a.initialBalance + (outs[a.id] ?: 0L) + (ins[a.id] ?: 0L)
                if (a.type == AccountType.INVEST) {
                    v += Stocks.cashAdjust(trades, a.id, d, a.currency, lk.rates, tradeLegs) // [G6] 市場幣別換成帳戶幣別
                    holdings.filter { it.accountId == a.id && it.shares > 1e-9 }.forEach { h ->
                        val key = h.market to h.symbol
                        val p = (if (i == 0) now[key] else null)
                            ?: hist[key]?.lastOrNull { it.month <= tw.dailyledger.monthInt(ym) }?.close
                        val mc = tw.dailyledger.data.Markets.firstOrNull { it.code == h.market }?.currency ?: a.currency
                        if (p == null) fallback = true
                        val mv = if (p != null) (h.shares * p * 100).roundToLong() else h.cost
                        v += Fx.convert(mv, mc, a.currency, lk.rates)
                    }
                }
                Fx.convert(v, a.currency, lk.base, lk.rates)
            }
        }
        usedCost = fallback
    }

    Column {
        // [R3C] 缺匯率時跟資產分頁一樣提示「暫用 1:1」
        if (!loading && summary.missingRates.isNotEmpty()) {
            MissingRatesNotice(summary.missingRates) { nav.navigate("settings/currency") }
        }
        Row(Modifier.padding(16.dp)) {
            StatBox("資產", money(summary.assets), incomeColor(), Modifier.weight(1f))
            StatBox("負債", money(abs(summary.debts)), expenseColor(), Modifier.weight(1f))
            StatBox("淨資產", money(summary.net), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
        }
        SectionTitle("淨資產趨勢")
        if (trend.isEmpty()) {
            // [R3C] 趨勢還在計算：不要留一片空白
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(120.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("計算中…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            // 圖表進場：趨勢算好、折線第一次出現時由左往右畫出；之後股價更新重算不重來
            val entrance = rememberChartEntrance(Unit)
            LineChart(
                trend.map { it.second },
                MaterialTheme.colorScheme.primary,
                listOf("${trend.first().first.monthValue}月", "${trend.last().first.monthValue}月"),
                hideValues = hide, // [R3C]
                entrance = entrance,
            )
        }
        if (trades.isNotEmpty()) {
            Text(
                "股票以各月月底收盤價計算（台股會自動補齊過去 12 個月）" + if (usedCost) "；還沒有股價的月份暫時以成本計。" else "。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        SectionTitle("資產負債表")
        // [R3C] 跟資產分頁一樣：計入淨資產的帳戶依類型分組，小計是本位幣
        val groups = summary.counted.groupBy { it.account.type }.toSortedMap()
        groups.forEach { (t, list) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    // [R3C] 類型標題是介面框架，不用 emoji；TalkBack 當成標題（連小計一起唸）
                    .semantics(mergeDescendants = true) { heading() }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Text(AccountType.labels[t], style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Text(money(list.sumOf { lk.toBase(it.balance, it.account.currency) }), style = MaterialTheme.typography.labelLarge)
            }
            list.forEach { st ->
                AssetSheetRow(st, hide, summary.missingRates) { nav.navigate(Routes.account(st.account.id)) }
            }
        }
    }
}

/**
 * [R3C] 資產負債表的帳戶列：左邊是帳戶自選的圖示（內容），右邊原幣金額；
 * 外幣帳戶下面多一行「≈ NT$…」（缺匯率時註明暫用 1:1），點一下看帳戶明細
 */
@Composable
private fun AssetSheetRow(st: AccountState, hide: Boolean, missingRates: Set<String>, onClick: () -> Unit) {
    val lk = LocalLookup.current
    val a = st.account
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "看帳戶明細", onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Badge(a.emoji, a.color, 32.dp)
        Spacer(Modifier.width(12.dp))
        Text(a.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Column(Modifier.padding(start = 8.dp), horizontalAlignment = Alignment.End) {
            Text(
                maskMoney(hide, formatMoney(st.balance, a.currency)),
                style = MaterialTheme.typography.bodyLarge,
                color = if (st.balance < 0 && !hide) expenseColor() else MaterialTheme.colorScheme.onSurface,
            )
            if (a.currency != lk.base && !hide) {
                val approx = a.currency in missingRates || lk.base in missingRates
                Text(
                    "≈ " + baseMoneyLabel(lk.toBase(st.balance, a.currency), lk.base) + if (approx) "（暫用 1:1）" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(start = 4.dp)
                .size(20.dp),
        )
    }
}

@Composable
fun StatBox(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    // [G1] 數字放不下時先縮字（最小 12sp），還放不下就換行，絕不默默切掉位數（[R2E] 邏輯抽到 FitText，圓餅中央也用）
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FitText(value, MaterialTheme.typography.titleMedium, color = color)
    }
}

@Suppress("unused")
private fun compact(v: Long) = compactMoney(v)

/** 圖例：小色塊＋文字（取代「■」字元） */
@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color),
        )
        Spacer(Modifier.width(6.dp))
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * [R2E] 粗體數字：一行放不下時先縮字（每次 9 折，最小 12sp），還放不下才換成兩行，絕不默默切掉位數；
 * 量好之前不畫，避免閃一下被切掉的數字。從 StatBox 抽出來，圓餅中央的金額也用。
 */
@Composable
fun FitText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
) {
    var fontSize by remember(text, style) { mutableStateOf(style.fontSize) }
    var wrap by remember(text, style) { mutableStateOf(false) }
    var ready by remember(text, style) { mutableStateOf(false) }
    Text(
        text,
        style = style.copy(fontSize = fontSize),
        fontWeight = FontWeight.Bold,
        color = color,
        textAlign = textAlign,
        maxLines = if (wrap) 2 else 1,
        softWrap = wrap,
        onTextLayout = { r ->
            if (!wrap && r.didOverflowWidth) {
                if (fontSize.value > 12f) {
                    fontSize = (fontSize.value * 0.9f).coerceAtLeast(12f).sp
                } else {
                    wrap = true
                }
            } else {
                ready = true
            }
        },
        modifier = modifier.drawWithContent { if (ready) drawContent() },
    )
}
