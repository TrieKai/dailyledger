package tw.dailyledger.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning // [R3A]
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit // [R3A]
import androidx.compose.ui.text.TextStyle // [R3A]
import androidx.compose.ui.text.style.TextOverflow // [R3A]
import androidx.compose.ui.draw.alpha // [R3A]
import androidx.compose.ui.draw.drawWithContent // [R3A]
import androidx.compose.ui.platform.LocalDensity // [R3A]
import androidx.compose.ui.semantics.semantics // [R3A]
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tw.dailyledger.data.Budget // [R3A]
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import tw.dailyledger.domain.Periods
import tw.dailyledger.formatMoney
import java.time.YearMonth

private val Warning = Color(0xFFFFD180)

@SuppressLint("UnusedBoxWithConstraintsScope")
@Composable
fun HomeScreen(
    month: YearMonth,
    startDay: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    current: YearMonth? = null,
    onJump: ((YearMonth) -> Unit)? = null,
) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val bookId by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    val books by rememberFlow(emptyList()) { repo.dao.books() }
    val (start, end) = Periods.monthRange(month, startDay)
    // [R3A] 讀到資料前是 null（比照日曆）：換月時每個月是新的組合，不先閃 0 元與「還沒有紀錄」
    val entriesOrNull by rememberFlow<List<Entry>?>(null, bookId, start, end) {
        repo.dao.entriesBetween(bookId, start.toEpochDay(), end.toEpochDay())
    }
    val loading = entriesOrNull == null
    val entries = entriesOrNull.orEmpty()
    val budgetsOrNull by rememberFlow<List<Budget>?>(null, bookId) { repo.dao.budgets(bookId) }
    val budget = budgetsOrNull?.firstOrNull { it.period == 0 && it.categoryId == null }?.amount ?: 0L
    // [R3A] 記住這本帳本上次有沒有總預算：讀到前照上次的樣子保留預算條高度，頁首不跳動
    if (budgetsOrNull != null) SideEffect { lastHadBudget[bookId] = budget > 0 }
    val unit = if (startDay > 1) "本期" else "本月" // [R3A] 起始日不是 1 號時跟「回到本期」用同一套說法
    val expense = entries.filter { it.type == EntryType.EXPENSE }.sumOf { lk.toBase(it) }
    val income = entries.filter { it.type == EntryType.INCOME }.sumOf { lk.toBase(it) }
    val byDay = remember(entries) { entries.groupBy { it.epochDay } }
    var showBooks by remember { mutableStateOf(false) }
    val book = books.firstOrNull { it.id == bookId }

    LazyColumn(
        Modifier
            .fillMaxSize()
            .swipeMonths(onPrev, onNext),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item(key = "summary") {
            HeaderBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 切換帳本：按鈕至少 40dp 高（觸控範圍由 Compose 補到 48dp），讀螢幕唸「目前帳本：XX」＋「切換帳本」
                    Row(
                        Modifier
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(50))
                            .background(onHeaderColor().copy(alpha = 0.14f))
                            .clickable(role = Role.Button, onClickLabel = "切換帳本") { showBooks = true }
                            .clearAndSetSemantics { contentDescription = "目前帳本：${book?.name ?: ""}" }
                            .padding(start = 14.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            book?.let { "${it.emoji} ${it.name}" } ?: "", // [R3A] 帳本還沒讀到時不放 emoji 當介面圖示
                            color = onHeaderColor(),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = onHeaderColor())
                    }
                    Spacer(Modifier.weight(1f))
                    HeaderIcon(Icons.Filled.Search, "搜尋") { nav.navigate("search") }
                    HeaderIcon(Icons.Filled.Star, "星號紀錄") { nav.navigate("starred") }
                }
                MonthSwitcher(month, onPrev, onNext, startDay, current, if (startDay > 1) "回到本期" else "回到本月", onJump)
                // 支出是主角；收入與結餘放在右邊兩行，頁首少一整列，第一屏能多看幾筆
                // [R3A] 讀到資料前金額顯示「—」；支出放不下時逐步縮字（不切掉位數）；字級 1.5 倍以上時收入／結餘改排到支出下方
                val expText = if (loading) "—" else formatMoney(expense)
                val incText = if (loading) "—" else formatMoney(income)
                val balText = if (loading) "—" else formatMoney(income - expense)
                if (LocalDensity.current.fontScale >= 1.5f) {
                    Text("${unit}支出", color = onHeaderVariantColor(), style = MaterialTheme.typography.bodyMedium)
                    HeaderExpense(expText, loading, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    HeaderStatLine("收入", incText)
                    HeaderStatLine("結餘", balText)
                } else {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            Text("${unit}支出", color = onHeaderVariantColor(), style = MaterialTheme.typography.bodyMedium)
                            HeaderExpense(expText, loading)
                        }
                        Column(
                            horizontalAlignment = Alignment.End,
                            modifier = Modifier.padding(start = 12.dp, bottom = 6.dp),
                        ) {
                            HeaderStatLine("收入", incText)
                            HeaderStatLine("結餘", balText)
                        }
                    }
                }
                // [R3A] 預算還沒讀到：照上次的樣子先佔好預算條的高度（看不見、不能點），讀到後才畫真的
                if (budgetsOrNull == null) {
                    if (lastHadBudget[bookId] != false) {
                        Spacer(Modifier.height(14.dp))
                        BudgetBar(1L, 0L, unit, Modifier.alpha(0f).clearAndSetSemantics { }, onClick = null)
                    }
                } else if (budget > 0) {
                    Spacer(Modifier.height(14.dp))
                    BudgetBar(budget, if (loading) null else expense, unit) { nav.navigate("budgets") }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        if (!loading && entries.isEmpty()) { // [R3A] 讀到資料前不顯示空白提示
            item(key = "empty") {
                val span = if (startDay > 1) "這一期" else "這個月" // [R3A]
                EmptyHint("${span}還沒有紀錄", "記下${span}的第一筆收支", "記一筆") {
                    val today = java.time.LocalDate.now()
                    val day = if (today.isBefore(start) || today.isAfter(end)) start else today
                    nav.navigate(Routes.entry(day = day.toEpochDay()))
                }
            }
        }
        byDay.forEach { (day, list) ->
            item(key = "day-$day") { DayHeader(day.toDate(), list) }
            items(list, key = { it.id }) { e ->
                EntryRow(e, onClick = { nav.navigate(Routes.entry(id = e.id)) })
            }
        }
    }

    if (showBooks) {
        SelectDialog(
            title = "切換帳本",
            items = books,
            label = { it.name },
            leading = { it.emoji },
            isSelected = { it.id == bookId },
            onDismiss = { showBooks = false },
            footer = {
                Text(
                    "管理帳本…",
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .clickable {
                            showBooks = false
                            nav.navigate("books")
                        }
                        .padding(8.dp),
                )
            },
        ) {
            repo.settings.bookId.value = it.id
            showBooks = false
        }
    }
}

@Composable
private fun HeaderStatLine(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = onHeaderVariantColor(), style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.width(8.dp))
        Text(value, color = onHeaderColor(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** [R3A] 頁首的本期支出：放不下時逐步縮到 22sp，還放不下才換行，不會被切成看似完整的數字 */
@Composable
private fun HeaderExpense(text: String, loading: Boolean, modifier: Modifier = Modifier) {
    ShrinkText(
        text,
        MaterialTheme.typography.displaySmall,
        minSize = 22.sp,
        color = onHeaderColor(),
        fontWeight = FontWeight.Bold,
        wrapAtMin = true,
        modifier = modifier.then(if (loading) Modifier.semantics { contentDescription = "讀取中" } else Modifier),
    )
}

/** spent = null：支出還沒讀到，剩餘顯示「—」；onClick = null：只用來佔高度的隱形預算條 */
@Composable
private fun BudgetBar(budget: Long, spent: Long?, unit: String, modifier: Modifier = Modifier, onClick: (() -> Unit)?) {
    val left = budget - (spent ?: 0L)
    val over = spent != null && left < 0
    val fg = onHeaderColor()
    // [R3A] 淺色標題列字（深色底）：暖黃往白色調到對標題列底 ≥ 4.5:1（所有主題、淺色／深色都成立）；
    // 亮色主題（深色字）用字色本身。兩種都靠警告圖示＋「超支」字樣＋粗體表達，不只靠顏色
    val header = headerColor()
    val warn = remember(header, fg) { if (fg.luminance() > 0.5f) headerWarning(header, fg) else fg }
    Column(modifier.then(if (onClick != null) Modifier.clickable(onClickLabel = "查看預算", onClick = onClick) else Modifier)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${unit}預算 ${formatMoney(budget)}", color = onHeaderVariantColor(), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            if (over) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = warn, modifier = Modifier.padding(start = 8.dp, end = 4.dp).size(16.dp))
            }
            Text(
                when {
                    spent == null -> "剩餘 —"
                    over -> "超支 ${formatMoney(-left)}"
                    else -> "剩餘 ${formatMoney(left)}"
                },
                color = if (over) warn else fg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(6.dp))
        ProgressBar((spent ?: 0L).toFloat() / budget, if (over) warn else fg, fg.copy(alpha = 0.25f))
    }
}

@Composable
fun CalendarScreen(
    month: YearMonth,
    selectedDay: java.time.LocalDate,
    onSelectDay: (java.time.LocalDate) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    current: YearMonth? = null,
    onJump: ((YearMonth) -> Unit)? = null,
) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val bookId by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    val weekStart by repo.settings.weekStart.flow.collectAsStateWithLifecycle()
    val monthStartDay by repo.settings.monthStartDay.flow.collectAsStateWithLifecycle() // [G1]
    // [R2E] 讀到資料前是 null：不先畫出 0 元和「這天沒有紀錄」（換月時每個月都是新的組合）
    val entriesOrNull by rememberFlow<List<Entry>?>(null, bookId, month) {
        repo.dao.entriesBetween(bookId, month.atDay(1).toEpochDay(), month.atEndOfMonth().toEpochDay())
    }
    val loading = entriesOrNull == null
    val entries = entriesOrNull.orEmpty()
    val byDay = remember(entries) { entries.groupBy { it.epochDay } }
    val expense = entries.filter { it.type == EntryType.EXPENSE }.sumOf { lk.toBase(it) }
    val income = entries.filter { it.type == EntryType.INCOME }.sumOf { lk.toBase(it) }
    val dayEntries = byDay[selectedDay.toEpochDay()].orEmpty()
    val today = java.time.LocalDate.now()
    val labels = if (weekStart == 1) "一二三四五六日" else "日一二三四五六"
    val offset = (month.atDay(1).dayOfWeek.value % 7 - weekStart + 7) % 7
    val days = month.lengthOfMonth()
    val rows = (offset + days + 6) / 7
    // [R2E] 選取格是 primaryContainer 底：格子裡的收支小字對這個底色也要 4.5:1
    val selBg = MaterialTheme.colorScheme.primaryContainer
    val expC = expenseColor()
    val incC = incomeColor()
    val expOnSel = remember(expC, selBg) { readableOn(expC, selBg) }
    val incOnSel = remember(incC, selBg) { readableOn(incC, selBg) }

    LazyColumn(
        Modifier
            .fillMaxSize()
            .swipeMonths(onPrev, onNext),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item(key = "header") {
            HeaderBox {
                MonthSwitcher(month, onPrev, onNext, current = current, backLabel = "回到今天", onJump = onJump)
                // [G1] 日曆是整個自然月（1 號到月底）；每月起始日不是 1 號時標「整月」，避免和明細的「期」金額混淆
                val whole = if (monthStartDay > 1) "整月" else ""
                Row(Modifier.padding(bottom = 6.dp)) {
                    // [R2E] 讀到資料前顯示「—」，不先閃 0
                    Text("${whole}支出 ${if (loading) "—" else formatMoney(expense)}", color = onHeaderColor(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text("${whole}收入 ${if (loading) "—" else formatMoney(income)}", color = onHeaderColor(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                }
            }
        }
        item(key = "grid") {
            Column(Modifier.padding(8.dp)) {
                Row {
                    labels.forEach { w ->
                        Text(
                            w.toString(),
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 4.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                for (r in 0 until rows) {
                    // [R3A] 同一列的格子等高：字級放大時某格多一行，整列一起長高，選取底色也跟整列一樣高
                    Row(Modifier.height(IntrinsicSize.Min)) {
                        for (c in 0 until 7) {
                            val d = r * 7 + c - offset + 1
                            if (d in 1..days) {
                                val date = month.atDay(d)
                                val list = byDay[date.toEpochDay()].orEmpty()
                                val exp = list.filter { it.type == EntryType.EXPENSE }.sumOf { lk.toBase(it) }
                                val inc = list.filter { it.type == EntryType.INCOME }.sumOf { lk.toBase(it) }
                                val transfers = list.count { it.type == EntryType.TRANSFER } // [R2E]
                                val selected = date == selectedDay
                                val off = tw.dailyledger.domain.Holidays.isOff(date)
                                // [G1] 讀螢幕唸完整日期（含「今天」、假日）與當天收支；已選取由 selectable 告知
                                val cellLabel = buildString {
                                    append(tw.dailyledger.dayLabel(date, today))
                                    tw.dailyledger.domain.Holidays.name(date)?.let { append("，").append(it) }
                                    if (exp > 0) append("，支出 ").append(formatMoney(exp))
                                    if (inc > 0) append("，收入 ").append(formatMoney(inc))
                                    if (transfers > 0) append("，有 ").append(transfers).append(" 筆轉帳") // [R2E]
                                }
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight() // [R3A]
                                        .padding(2.dp)
                                        .heightIn(min = 60.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                        .selectable(selected = selected, onClick = { onSelectDay(date) })
                                        .clearAndSetSemantics { contentDescription = cellLabel }
                                        .padding(top = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    // [G1] 今天用外框圈起來（同 M3 日期選擇器），字色保留假日紅，不被主題色蓋掉
                                    Box(
                                        Modifier
                                            .sizeIn(minWidth = 28.dp, minHeight = 28.dp)
                                            .then(
                                                if (date == today) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "$d",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (date == today) FontWeight.Bold else FontWeight.Normal,
                                            color = if (off) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                    val small = MaterialTheme.typography.labelSmall.copy(lineHeight = 14.sp)
                                    // [R3A] 放不下時以「…」收尾，不會被切成像別的數字；讀螢幕照樣唸完整金額（格子的 cellLabel）
                                    // [FINAL6] 最小字級跟起始字級一樣是 12sp（規範下限），不再縮到 10sp
                                    if (exp > 0) ShrinkText("-" + tw.dailyledger.compactMoney(exp), small, minSize = 12.sp, color = if (selected) expOnSel else expC)
                                    if (inc > 0) ShrinkText("+" + tw.dailyledger.compactMoney(inc), small, minSize = 12.sp, color = if (selected) incOnSel else incC)
                                    if (exp == 0L && inc == 0L) {
                                        tw.dailyledger.domain.Holidays.name(date)?.let {
                                            Text(tw.dailyledger.domain.Holidays.shortName(it), style = small, color = if (off) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                        }
                                    }
                                    // [R3A] 只要當天有轉帳（繳卡費、帳戶間轉帳）就畫小圓點，放在金額／假日名下方，意思固定；月曆下方有圖例
                                    if (transfers > 0) TransferDot(Modifier.padding(top = 4.dp))
                                }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                // [R3A] 圖例：小圓點代表有轉帳；起始日不是 1 號時順便說明「整月」是 1 號到月底
                CalendarLegend(if (monthStartDay > 1) month else null)
            }
        }
        item(key = "dayHeader") { DayHeader(selectedDay, dayEntries) }
        if (!loading && dayEntries.isEmpty()) { // [R2E] 讀到資料前不顯示「這天沒有紀錄」
            item(key = "none") {
                // [G1] 空白日直接提供「記在這天」
                EmptyHint("這天沒有紀錄", actionLabel = "記在這天") {
                    nav.navigate(Routes.entry(day = selectedDay.toEpochDay()))
                }
            }
        }
        items(dayEntries, key = { it.id }) { e ->
            EntryRow(e, onClick = { nav.navigate(Routes.entry(id = e.id)) })
        }
    }
}

/** [R2E] 字色對 bg 不到 4.5:1 時，往黑或白（對 bg 對比較高的那邊）一點一點調；本來就夠就不動 */
private fun readableOn(c: Color, bg: Color): Color {
    val toward = if (contrastRatio(bg, Color.Black) >= contrastRatio(bg, Color.White)) Color.Black else Color.White
    var out = c
    var t = 0f
    while (contrastRatio(out, bg) < 4.5f && t < 1f) {
        t = (t + 0.05f).coerceAtMost(1f)
        out = androidx.compose.ui.graphics.lerp(c, toward, t)
    }
    return out
}

/**
 * [R3A] 金額放不下一行時逐步縮字（每次 9 折，到 minSize 為止），量好之前不畫，絕不默默切掉位數。
 * 縮到 minSize 還放不下：wrapAtMin = true 換成兩行（頁首總額）；否則以「…」收尾（日曆格，看得出被省略）。
 */
@Composable
private fun ShrinkText(
    text: String,
    style: TextStyle,
    minSize: TextUnit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    wrapAtMin: Boolean = false,
) {
    var fontSize by remember(text, style) { mutableStateOf(style.fontSize) }
    var atMin by remember(text, style) { mutableStateOf(false) }
    var ready by remember(text, style) { mutableStateOf(false) }
    val wrap = atMin && wrapAtMin
    // 換成兩行時行高跟著字縮，不留一大段空白；一行時保留原本行高，縮字時頁首不跳動
    val lineHeight = if (wrap && style.lineHeight.isSp && style.fontSize.isSp) {
        (style.lineHeight.value * fontSize.value / style.fontSize.value).sp
    } else {
        style.lineHeight
    }
    Text(
        text,
        style = style.copy(fontSize = fontSize, lineHeight = lineHeight),
        fontWeight = fontWeight,
        color = color,
        maxLines = if (wrap) 2 else 1,
        softWrap = wrap,
        overflow = if (atMin) TextOverflow.Ellipsis else TextOverflow.Clip,
        onTextLayout = { r ->
            if (!atMin && r.didOverflowWidth) {
                if (fontSize.value > minSize.value) {
                    fontSize = (fontSize.value * 0.9f).coerceAtLeast(minSize.value).sp
                } else {
                    atMin = true
                }
            } else {
                ready = true
            }
        },
        modifier = modifier.drawWithContent { if (ready) drawContent() },
    )
}

/** [R3A] 日曆格的「有轉帳」小圓點（圖例用同一個） */
@Composable
private fun TransferDot(modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(5.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurfaceVariant),
    )
}

/** [R3A] 月曆下方的小圖例：● 有轉帳；whole 不是 null 時（起始日不是 1 號）說明「整月」是 1 號到月底 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarLegend(whole: YearMonth?) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    FlowRow(
        Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clearAndSetSemantics { contentDescription = "圖例：日期下方有小圓點，表示當天有轉帳" },
        ) {
            TransferDot()
            Spacer(Modifier.width(6.dp))
            Text("有轉帳", style = MaterialTheme.typography.labelSmall, color = muted)
        }
        if (whole != null) {
            val last = whole.lengthOfMonth()
            Text(
                "整月：${whole.monthValue}/1–${whole.monthValue}/$last",
                style = MaterialTheme.typography.labelSmall,
                color = muted,
                modifier = Modifier.clearAndSetSemantics { contentDescription = "整月是 ${whole.monthValue} 月 1 日到 $last 日" },
            )
        }
    }
}

/**
 * [R3A] 標題列上的「超支」字色：暖黃往標題列字色（白）一點一點調，直到對標題列底 ≥ 4.5:1；
 * 調不到就直接用標題列字色（headerColors 已保證它 ≥ 4.5:1）。淺色模式的青綠、抹茶、奶茶會接近白色，靠警告圖示區分。
 */
private fun headerWarning(header: Color, onHeader: Color): Color {
    var out = Warning
    var t = 0f
    while (contrastRatio(out, header) < 4.5f && t < 1f) {
        t = (t + 0.02f).coerceAtMost(1f)
        out = androidx.compose.ui.graphics.lerp(Warning, onHeader, t)
    }
    return if (contrastRatio(out, header) >= 4.5f) out else onHeader
}

/** [R3A] 各帳本上次讀到時有沒有總預算（只存在記憶體）：換月時新組合讀到預算前，照上次的樣子保留預算條高度 */
private val lastHadBudget = HashMap<Long, Boolean>()
