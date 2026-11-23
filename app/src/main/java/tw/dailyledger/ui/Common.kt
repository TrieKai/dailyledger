package tw.dailyledger.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup // [G7]
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState // [FINAL2]
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import kotlinx.coroutines.flow.Flow
import tw.dailyledger.AmountInput
import tw.dailyledger.Repo
import tw.dailyledger.motion.FlowCache
import tw.dailyledger.motion.SnackbarHandoff
import tw.dailyledger.data.Account
import tw.dailyledger.data.Category
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import tw.dailyledger.data.Member
import tw.dailyledger.data.Tag
import tw.dailyledger.dayLabel
import tw.dailyledger.domain.Fx
import tw.dailyledger.formatMoney
import java.time.LocalDate
import java.time.YearMonth

val LocalRepo = staticCompositionLocalOf<Repo> { error("Repo not provided") }
val LocalNav = staticCompositionLocalOf<NavHostController> { error("Nav not provided") }
val LocalLookup = compositionLocalOf { Lookup() }

/** 畫面上常用的對照表（分類、帳戶、標籤…） */
data class Lookup(
    val categories: Map<Long, Category> = emptyMap(),
    val accounts: Map<Long, Account> = emptyMap(),
    val tags: Map<Long, Tag> = emptyMap(),
    val entryTags: Map<Long, List<Long>> = emptyMap(),
    val members: Map<Long, Member> = emptyMap(),
    val base: String = "TWD",
    val rates: Map<String, Double> = mapOf("TWD" to 1.0),
) {
    fun currencyOf(accountId: Long?) = accountId?.let { accounts[it]?.currency } ?: base
    fun toBase(e: Entry): Long = Fx.convert(e.amount, currencyOf(e.accountId), base, rates)
    fun toBase(cents: Long, currency: String): Long = Fx.convert(cents, currency, base, rates)
    fun top(id: Long?): Category? {
        val c = id?.let { categories[it] } ?: return null
        return c.parentId?.let { categories[it] } ?: c
    }
    fun categoryLabel(id: Long?): String {
        val c = id?.let { categories[it] } ?: return "未分類"
        val p = c.parentId?.let { categories[it] }
        return if (p != null) "${p.name}・${c.name}" else c.name
    }
    fun tagsOf(entryId: Long): List<Tag> = entryTags[entryId].orEmpty().mapNotNull { tags[it] }
}

/**
 * 收集資料庫的 Flow。主分頁的清單會先顯示上次的結果、在背景保持訂閱（FlowCache），
 * 換頁動畫也會等新畫面的清單拿到第一筆結果才開始滑入。
 */
@Composable
fun <T> rememberFlow(initial: T, vararg keys: Any?, factory: () -> Flow<T>): State<T> {
    val flow = remember(*keys) { FlowCache.track(factory(), keys, factory) }
    val start = remember(*keys) { FlowCache.initial(initial, keys, factory) }
    return flow.collectAsStateWithLifecycle(start)
}

fun Long.toDate(): LocalDate = LocalDate.ofEpochDay(this)

// ---------------- 標題列 ----------------

/** 主分頁的彩色標題區，延伸到狀態列後面 */
@Composable
fun HeaderBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .background(headerColor())
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // 標題列上沒指定顏色的字與圖示，預設用標題列字色
        CompositionLocalProvider(LocalContentColor provides onHeaderColor()) { content() }
    }
}

/** 次頁面：標題列 + 返回鍵 */
@Composable
fun SubScreen(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    fab: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val nav = LocalNav.current
    // 告訴換頁動畫：新頁面已經組好（EntranceGate 等到這個和清單的第一筆結果才讓它滑入）
    SideEffect { FlowCache.screenComposed() }
    Scaffold(
        snackbarHost = { SnackbarHost(SnackbarHandoff.pageHost(LocalSnackbar.current)) },
        topBar = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(headerColor())
                    .statusBarsPadding()
                    .height(56.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { if (onBack != null) onBack() else nav.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = onHeaderColor())
                }
                Text(
                    title,
                    color = onHeaderColor(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                actions()
            }
        },
        floatingActionButton = fab,
        // App 是 edge-to-edge，manifest 的 adjustResize 不會縮小畫面：要自己把鍵盤高度算進去，
        // 表單底部的欄位和提示列才不會被鍵盤蓋住
        contentWindowInsets = WindowInsets.navigationBars.union(WindowInsets.ime),
        containerColor = MaterialTheme.colorScheme.background,
        content = content,
    )
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun HeaderIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    // 只有圖示的按鈕：長按會顯示文字說明（例如 ★ 是「星號紀錄」）
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(description) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick) { Icon(icon, contentDescription = description, tint = onHeaderColor()) }
    }
}

@Composable
fun HeaderTextButton(label: String, icon: ImageVector? = null, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = onHeaderColor(), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(label, color = onHeaderColor(), fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun AddFab(description: String = "新增", onClick: () -> Unit) {
    FloatingActionButton(
        onClick = onClick,
        containerColor = headerColor(),
        contentColor = onHeaderColor(),
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        Icon(Icons.Filled.Add, contentDescription = null)
    }
}

/**
 * 標題列上的月份切換。onJump 有給時：點標題可以選月份；不在 current 那一期時右邊出現「回到本期」。
 */
@Composable
fun MonthSwitcher(
    month: YearMonth,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    startDay: Int = 1,
    current: YearMonth? = null,
    backLabel: String = "回到本期",
    onJump: ((YearMonth) -> Unit)? = null,
) {
    var picking by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .offset(x = (-12).dp),
    ) {
        IconButton(onClick = onPrev) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上個月", tint = onHeaderColor())
        }
        Column(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .then(if (onJump != null) Modifier.clickable(onClickLabel = "選擇月份") { picking = true } else Modifier)
                .padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            Text(
                "${month.year} 年 ${month.monthValue} 月",
                color = onHeaderColor(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            if (startDay > 1) {
                Text(tw.dailyledger.domain.Periods.rangeLabel(month, startDay), color = onHeaderVariantColor(), style = MaterialTheme.typography.labelMedium)
            }
        }
        IconButton(onClick = onNext) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下個月", tint = onHeaderColor())
        }
        Spacer(Modifier.weight(1f))
        if (onJump != null && current != null && current != month) {
            TextButton(onClick = { onJump(current) }) {
                Text(backLabel, color = onHeaderColor(), fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (picking && onJump != null) {
        MonthPickerDialog(
            selected = month,
            current = current,
            backLabel = backLabel,
            note = periodNote(startDay),
            onDismiss = { picking = false },
            onPick = {
                picking = false
                onJump(it)
            },
        )
    }
}

/** 選月份：上方切換年份，下面 12 個月；目前這一期加框 */
@Composable
fun MonthPickerDialog(selected: YearMonth, current: YearMonth?, backLabel: String, note: String = "", onDismiss: () -> Unit, onPick: (YearMonth) -> Unit) {
    var year by remember { mutableIntStateOf(selected.year) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { year-- }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "前一年") }
                Text(
                    "$year 年",
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                )
                IconButton(onClick = { year++ }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下一年") }
            }
        },
        text = {
            Column {
                for (r in 0 until 4) {
                    Row {
                        for (c in 1..3) {
                            val ym = YearMonth.of(year, r * 3 + c)
                            val isSel = ym == selected
                            val isCur = ym == current
                            Box(
                                Modifier
                                    .weight(1f)
                                    .padding(4.dp)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isSel) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .border(
                                        width = if (isCur && !isSel) 1.dp else 0.dp,
                                        color = if (isCur && !isSel) MaterialTheme.colorScheme.primary else Color.Transparent,
                                        shape = RoundedCornerShape(12.dp),
                                    )
                                    .clickable(onClickLabel = "選擇") { onPick(ym) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "${ym.monthValue} 月",
                                    color = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (isSel || isCur) FontWeight.SemiBold else FontWeight.Normal,
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                        }
                    }
                }
                if (note.isNotBlank()) {
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        dismissButton = {
            if (current != null && current != selected) TextButton(onClick = { onPick(current) }) { Text(backLabel) }
        },
    )
}

/** 起始日不是 1 號時，說明期間怎麼算（在選月份的視窗裡顯示） */
fun periodNote(startDay: Int): String {
    if (startDay <= 1) return ""
    val adjust = when (tw.dailyledger.domain.Periods.startAdjust) {
        1 -> "，遇假日提前到前一個上班日"
        2 -> "，遇假日順延到下一個上班日"
        else -> ""
    }
    val naming = if (startDay >= 16) "以結束的月份命名（${startDay} 日起算的 10/$startDay～11/${startDay - 1} 算 11 月）"
    else "以開始的月份命名（${startDay} 日起算的 11/$startDay～12/${startDay - 1} 算 11 月）"
    return "每期從每月 $startDay 日起算$adjust；$naming。可在「更多 › 一般設定」修改。"
}

/** 左右滑動換月份（往右滑看上個月、往左滑看下個月）；仍保留箭頭給無法滑動的人 */
@Composable
fun Modifier.swipeMonths(onPrev: () -> Unit, onNext: () -> Unit): Modifier {
    val prev by rememberUpdatedState(onPrev)
    val next by rememberUpdatedState(onNext)
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }
    return pointerInput(Unit) {
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onDragEnd = {
                if (total > threshold) prev() else if (total < -threshold) next()
            },
            onDragCancel = { total = 0f },
        ) { change, dx ->
            total += dx
            change.consume()
        }
    }
}

/** 換月份時的左右滑入（Material shared axis），約 0.2 秒；系統關閉動畫時會直接切換 */
@Composable
fun MonthTransition(month: YearMonth, content: @Composable (YearMonth) -> Unit) {
    AnimatedContent(
        targetState = month,
        transitionSpec = {
            val dir = if (targetState > initialState) 1 else -1
            (slideInHorizontally(tween(220)) { it * dir / 6 } + fadeIn(tween(220))) togetherWith
                (slideOutHorizontally(tween(160)) { -it * dir / 6 } + fadeOut(tween(160)))
        },
        label = "month",
    ) { m -> content(m) }
}

/** 標題列上的分段切換（支出／收入／轉帳…） */
@Composable
fun SegmentToggle(options: List<String>, selected: Int, onSelect: (Int) -> Unit, onHeader: Boolean = true) {
    val shape = RoundedCornerShape(50)
    val fg = if (onHeader) onHeaderColor() else MaterialTheme.colorScheme.primary
    val selectedText = if (onHeader) headerColor() else MaterialTheme.colorScheme.onPrimary
    Row(Modifier.clip(shape).border(1.dp, fg, shape).selectableGroup() /* [FINAL2] */) {
        options.forEachIndexed { i, label ->
            val isSel = i == selected
            Text(
                label,
                color = if (isSel) selectedText else fg,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .background(if (isSel) fg else Color.Transparent)
                    .selectable(selected = isSel, role = Role.Tab) { onSelect(i) }
                    // 高約 40dp（Compose 會再把點擊範圍補到 48dp），比原本好點
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

// ---------------- 列表元件 ----------------

@Composable
fun Badge(emoji: String, color: Long, size: Dp = 40.dp, filled: Boolean = false) {
    val c = Color(color)
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            // 深色模式下 18% 幾乎看不出分類顏色，提高到 30%
            .background(if (filled) c else c.copy(alpha = if (LocalPalette.current.dark) 0.30f else 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(emoji, fontSize = (size.value * 0.46f).sp, modifier = Modifier.clearAndSetSemantics { })
    }
}

@Composable
fun CategoryBadge(category: Category?, size: Dp = 40.dp, filled: Boolean = false) =
    Badge(category?.emoji ?: "❔", category?.color ?: 0xFF9E9E9E, size, filled)

@Composable
fun EntryRow(
    entry: Entry,
    onClick: () -> Unit,
    showDate: Boolean = false,
    // [G6] 在某個帳戶的明細裡：從這個帳戶轉出的轉帳加「-」；hide = 資產頁的「隱藏金額」
    accountView: Long? = null,
    hide: Boolean = false,
) {
    val lk = LocalLookup.current
    val account = lk.accounts[entry.accountId]
    val cur = account?.currency ?: lk.base
    val isTransfer = entry.type == EntryType.TRANSFER
    val title: String
    val badgeEmoji: String
    val badgeColor: Long
    if (isTransfer) {
        val to = entry.toAccountId?.let { lk.accounts[it] }
        title = "${account?.name ?: "?"} → ${to?.name ?: "?"}"
        badgeEmoji = "🔁"
        badgeColor = 0xFF6C9BD2
    } else {
        val c = entry.categoryId?.let { lk.categories[it] }
        title = c?.name ?: "未分類"
        badgeEmoji = c?.emoji ?: "❔"
        badgeColor = c?.color ?: 0xFF9E9E9E
    }
    val tags = lk.tagsOf(entry.id)
    val sub = buildList {
        if (showDate) add(dayLabel(entry.epochDay.toDate()))
        if (!isTransfer && account != null) add(account.name)
        entry.memberId?.let { lk.members[it] }?.let { if (lk.members.size > 1) add(it.name) }
        if (entry.note.isNotBlank()) add(entry.note)
    }.joinToString(" · ")
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Badge(badgeEmoji, badgeColor)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (entry.starred) {
                    Icon(Icons.Filled.Star, contentDescription = "星號", tint = Color(0xFFF2B33D), modifier = Modifier.padding(start = 4.dp).size(14.dp))
                }
                if (entry.photos.isNotBlank()) {
                    Icon(
                        AttachIcon,
                        contentDescription = "有收據照片",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp).size(16.dp),
                    )
                }
            }
            if (sub.isNotBlank()) {
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (tags.isNotEmpty()) {
                Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    tags.take(3).forEach { TagChip(it) }
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        AmountText(
            when {
                hide -> "＊＊＊＊"
                entry.type == EntryType.INCOME -> "+" + formatMoney(entry.amount, cur)
                entry.type == EntryType.EXPENSE -> "-" + formatMoney(entry.amount, cur)
                // [R2A] 帳戶明細裡轉入這個帳戶的轉帳：用轉入金額與轉入帳戶的幣別（取代原本的 TransferInRow）
                accountView != null && isTransfer && entry.toAccountId == accountView && entry.accountId != accountView ->
                    "+" + formatMoney(entry.toAmount, lk.accounts[accountView]?.currency ?: cur)
                accountView != null && entry.accountId == accountView -> "-" + formatMoney(entry.amount, cur)
                else -> formatMoney(entry.amount, cur)
            },
            when (entry.type) {
                EntryType.INCOME -> incomeColor()
                EntryType.EXPENSE -> expenseColor()
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            colored = !isTransfer,
        )
    }
}

/** 依「金額樣式」設定顯示：文字上色／淡色底／實心色塊 */
@Composable
fun AmountText(text: String, color: Color, colored: Boolean = true) {
    val style = LocalPalette.current.amountStyle
    if (!colored || style == 0) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = color)
        return
    }
    val solid = style == 2
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        // 實心底：依底色亮度選白字或深色字，對比較高（深色模式的收支顏色偏淺）
        color = if (solid) (if (color.luminance() > 0.2f) Color(0xFF1B1B1B) else Color.White) else color,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (solid) color else color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** [FINAL2] 標籤顯示成「#名稱」；舊資料名稱本身帶 # 時不會變成「##」 */
fun tagLabel(name: String): String = "#" + stripTagHash(name)

@Composable
fun TagChip(tag: Tag) {
    Text(
        tagLabel(tag.name),
        style = MaterialTheme.typography.labelSmall,
        color = Color(tag.color),
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(tag.color).copy(alpha = 0.14f))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

@Composable
fun DayHeader(
    day: LocalDate,
    entries: List<Entry>,
    // [G6] 帳戶明細用：以帳戶幣別顯示當日淨流量（含轉入轉出）與當日結束餘額
    accountId: Long? = null,
    endBalance: Long? = null,
    hide: Boolean = false,
) {
    if (accountId != null) {
        AccountDayHeader(day, entries, accountId, endBalance, hide)
        return
    }
    val lk = LocalLookup.current
    val expense = entries.filter { it.type == EntryType.EXPENSE }.sumOf { lk.toBase(it) }
    val income = entries.filter { it.type == EntryType.INCOME }.sumOf { lk.toBase(it) }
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
        // [R3A] 先「支」後「收」，跟頁首「支出／收入」、日曆格「-／+」同順序；兩者都用收支色，跟日曆格一致
        if (expense > 0) {
            Text(
                "支 ${formatMoney(expense)}",
                style = MaterialTheme.typography.labelMedium,
                color = expenseColor(),
                modifier = Modifier.padding(start = 10.dp),
            )
        }
        if (income > 0) {
            Text(
                "收 ${formatMoney(income)}",
                style = MaterialTheme.typography.labelMedium,
                color = incomeColor(),
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp),
    )
}

@Composable
fun EmptyHint(title: String, subtitle: String = "", actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 56.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (subtitle.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            FilledTonalButton(onClick = onAction) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(actionLabel)
            }
        }
    }
}

@Composable
fun ProgressBar(fraction: Float, color: Color, track: Color, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    val shape = RoundedCornerShape(height / 2)
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(track),
    ) {
        if (fraction > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                    .fillMaxHeight()
                    .clip(shape)
                    .background(color),
            )
        }
    }
}

@Composable
fun SettingRow(
    icon: ImageVector?,
    title: String,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = icon?.let { { Icon(it, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) } },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

@Composable
fun SwitchRow(icon: ImageVector?, title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(icon, title, subtitle, trailing = { Switch(checked = checked, onCheckedChange = onChange) }) { onChange(!checked) }
}

// ---------------- 對話框 ----------------

@Composable
fun <T> SelectDialog(
    title: String,
    items: List<T>,
    label: (T) -> String,
    onDismiss: () -> Unit,
    leading: (T) -> String? = { null },
    isSelected: ((T) -> Boolean)? = null, // [FINAL2] null：沒有「目前選的」，列不標成單選
    footer: (@Composable () -> Unit)? = null,
    onSelect: (T) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            // [FINAL2] 打開時捲到目前選的項目（例如起始日 25 號），選項也標成單選讓讀螢幕軟體唸出「已選取」
            val firstSel = remember(items) { isSelected?.let { sel -> items.indexOfFirst(sel) } ?: -1 }
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = (firstSel - 2).coerceAtLeast(0))
            // [FINAL2] 清單晚一點才載入（例如分類）時，載入後再捲一次；只捲一次，之後不搶使用者的捲動
            var scrolled by remember { mutableStateOf(firstSel >= 0) }
            LaunchedEffect(firstSel) {
                if (!scrolled && firstSel >= 0) {
                    listState.scrollToItem((firstSel - 2).coerceAtLeast(0))
                    scrolled = true
                }
            }
            Column {
                LazyColumn(Modifier.heightIn(max = 420.dp).then(if (isSelected != null) Modifier.selectableGroup() else Modifier), state = listState) {
                    items(items) { item ->
                        val sel = isSelected?.invoke(item) == true
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .then(
                                    if (isSelected != null) Modifier.selectable(selected = sel, role = Role.RadioButton) { onSelect(item) }
                                    else Modifier.clickable { onSelect(item) },
                                )
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            leading(item)?.let { Text(it, fontSize = 20.sp, modifier = Modifier.padding(end = 12.dp)) }
                            Text(label(item), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            if (sel) Icon(Icons.Filled.Check, contentDescription = null /* [FINAL2] 已由單選狀態唸出 */, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                footer?.invoke()
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("關閉") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirmLabel: String = "刪除", onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = true /* [G3] false：確認鍵用一般主色 */) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(confirmLabel, color = if (destructive) MaterialTheme.colorScheme.error else Color.Unspecified) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun TextInputDialog(title: String, initial: String, label: String, onDismiss: () -> Unit, keyboardType: KeyboardType = KeyboardType.Text, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(40) },
                label = { Text(label) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            )
        },
        confirmButton = {
            TextButton(onClick = { if (text.isNotBlank()) onSave(text.trim()) }) { Text("儲存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/**
 * 選日期。[R3B] 改用 Material 3 的日期對話框（跟 App 的主題色、深淺色設定走，不再是系統舊版的青綠色對話框），
 * 呼叫方式不變；對話框由 App 根部的 PickDateHost() 畫出來。context 保留只是為了不用改呼叫處。
 */
@Suppress("UNUSED_PARAMETER")
fun pickDate(context: Context, day: LocalDate, onPick: (LocalDate) -> Unit) {
    DateRequests.current = DateRequest(day, onPick)
}

// ---------------- 表單 ----------------

@Composable
fun FormRow(label: String, value: String, onClick: () -> Unit, emoji: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        emoji?.let { Text(it, modifier = Modifier.padding(end = 6.dp)) }
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun FormText(label: String, value: String, onChange: (String) -> Unit, keyboardType: KeyboardType = KeyboardType.Text, maxLen: Int = 40) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.take(maxLen)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

/** 金額輸入（分）；空白時回傳 null */
@Composable
fun MoneyField(label: String, cents: Long?, onChange: (Long?) -> Unit, prefix: String = "") {
    var text by remember { mutableStateOf(cents?.let { AmountInput.fromCents(it) } ?: "") }
    OutlinedTextField(
        value = text,
        onValueChange = { v ->
            val f = v.filter { it.isDigit() || it == '.' }.take(14)
            text = f
            onChange(if (f.isBlank()) null else AmountInput.evaluate(f))
        },
        label = { Text(label) },
        prefix = if (prefix.isNotEmpty()) ({ Text(prefix) }) else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
fun DecimalField(label: String, value: Double?, onChange: (Double?) -> Unit, suffix: String = "") {
    var text by remember { mutableStateOf(value?.let { if (it == Math.floor(it)) it.toLong().toString() else it.toString() } ?: "") }
    OutlinedTextField(
        value = text,
        onValueChange = { v ->
            val f = v.filter { it.isDigit() || it == '.' }.take(14)
            text = f
            onChange(f.toDoubleOrNull())
        },
        label = { Text(label) },
        suffix = if (suffix.isNotEmpty()) ({ Text(suffix) }) else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
fun IntField(label: String, value: Int?, onChange: (Int?) -> Unit, suffix: String = "") {
    var text by remember { mutableStateOf(value?.toString() ?: "") }
    OutlinedTextField(
        value = text,
        onValueChange = { v ->
            val f = v.filter { it.isDigit() }.take(5)
            text = f
            onChange(f.toIntOrNull())
        },
        label = { Text(label) },
        suffix = if (suffix.isNotEmpty()) ({ Text(suffix) }) else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

val SwatchColors = listOf(
    0xFFF28B50, 0xFF4FB3BF, 0xFFE57399, 0xFF5B8DEF, 0xFFF2B33D,
    0xFF7CB65A, 0xFF9C7BD8, 0xFF3FA796, 0xFFEB6A5B, 0xFF6C9BD2, 0xFF8D6E63, 0xFF78909C,
)

/** [G7] 色票的名稱（讀螢幕軟體唸的），順序對應 SwatchColors */
val SwatchNames = listOf("橘", "青", "粉紅", "藍", "黃", "綠", "紫", "藍綠", "紅", "淺藍", "棕", "灰")

/**
 * [G7] 色票：可換行，對話框裡也一次看得到全部顏色。
 * 每格 48dp 觸控區、色圓 40dp；是單選（selected + 顏色名稱），讀螢幕軟體會唸出「藍，已選取」。
 * contentPadding：在對話框裡傳 PaddingValues(vertical = 8.dp)，不要左右留白。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPickerRow(
    selected: Long,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    onSelect: (Long) -> Unit,
) {
    FlowRow(
        Modifier
            .fillMaxWidth()
            .padding(contentPadding)
            .then(Modifier.selectableGroup()),
    ) {
        SwatchColors.forEachIndexed { i, c ->
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .selectable(selected = c == selected, role = Role.RadioButton) { onSelect(c) }
                    .semantics { contentDescription = SwatchNames.getOrElse(i) { "顏色 ${i + 1}" } },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(c)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (c == selected) Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White)
                }
            }
        }
    }
}

/** 統計分頁的圓餅圖示（Material Icons 的 pie_chart 路徑，Apache 2.0） */
val PieChartIcon: ImageVector by lazy {
    ImageVector.Builder(name = "PieChart", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = addPathNodes(
                "M11,2v20c-5.07,-0.5 -9,-4.79 -9,-10s3.93,-9.5 9,-10z" +
                    "M13.03,2v8.99H22c-0.47,-4.74 -4.24,-8.52 -8.97,-8.99z" +
                    "M13.03,13.01V22c4.74,-0.47 8.5,-4.25 8.97,-8.99h-8.97z",
            ),
            fill = SolidColor(Color.Black),
        ).build()
}

/** 迴紋針圖示（收據照片；Material Icons 的 attach_file 路徑，Apache 2.0） */
val AttachIcon: ImageVector by lazy {
    ImageVector.Builder(name = "AttachFile", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(pathData = addPathNodes(ATTACH_PATH), fill = SolidColor(Color.Black))
        .build()
}

internal const val ATTACH_PATH =
    "M16.5,6v11.5c0,2.21 -1.79,4 -4,4s-4,-1.79 -4,-4V5c0,-1.38 1.12,-2.5 2.5,-2.5s2.5,1.12 2.5,2.5v10.5" +
        "c0,0.55 -0.45,1 -1,1s-1,-0.45 -1,-1V6H10v9.5c0,1.38 1.12,2.5 2.5,2.5s2.5,-1.12 2.5,-2.5V5" +
        "c0,-2.21 -1.79,-4 -4,-4S7,2.79 7,5v12.5c0,3.04 2.46,5.5 5.5,5.5s5.5,-2.46 5.5,-5.5V6h-1.5z"

/** 錢包圖示（資產分頁用） */
val WalletIcon: ImageVector by lazy {
    ImageVector.Builder(name = "Wallet", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = addPathNodes(
                "M21,18v1c0,1.1 -0.9,2 -2,2H5c-1.11,0 -2,-0.9 -2,-2V5c0,-1.1 0.89,-2 2,-2h14c1.1,0 2,0.9 2,2v1h-9" +
                    "c-1.11,0 -2,0.9 -2,2v8c0,1.1 0.89,2 2,2h9zM12,16h10V8H12v8zM16,13.5c-0.83,0 -1.5,-0.67 -1.5,-1.5" +
                    "s0.67,-1.5 1.5,-1.5 1.5,0.67 1.5,1.5 -0.67,1.5 -1.5,1.5z",
            ),
            fill = SolidColor(Color.Black),
        ).build()
}

/** 圓圈和文字都可以點的單選項 */
@Composable
fun RadioChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .selectable(selected = selected, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
            .padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
        Text(label)
    }
}

// ---------------- [R3B] 日期對話框 ----------------

// [R3B] pickDate() 的請求：一次只有一個（對話框是模態的，開著時點不到別的地方）
private class DateRequest(val day: LocalDate, val onPick: (LocalDate) -> Unit)

private object DateRequests {
    var current by mutableStateOf<DateRequest?>(null)
}

private const val DAY_MS = 86_400_000L

/**
 * [R3B] 畫 pickDate() 要的日期對話框。放在 App 根部、LedgerTheme 裡面（LedgerApp.kt 的 LedgerRoot），
 * 所以跟 App 的主題色、深淺色設定一致。標題列有「今天」「昨天」，按了直接選好並關掉。
 * 確定、取消、點外面都只處理一次（連點不會選兩次）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickDateHost() {
    // 整個畫面被收掉（例如轉向重建）時丟掉舊請求：舊畫面的 onPick 已經改不到新畫面
    DisposableEffect(Unit) { onDispose { DateRequests.current = null } }
    val req = DateRequests.current ?: return
    key(req) {
        // DatePicker 用 UTC 午夜的毫秒表示「哪一天」
        val state = rememberDatePickerState(initialSelectedDateMillis = req.day.toEpochDay() * DAY_MS)
        fun finish(d: LocalDate?) {
            if (DateRequests.current !== req) return
            DateRequests.current = null
            if (d != null) req.onPick(d)
        }
        val today = LocalDate.now()
        DatePickerDialog(
            onDismissRequest = { finish(null) },
            confirmButton = {
                TextButton(
                    onClick = { state.selectedDateMillis?.let { finish(LocalDate.ofEpochDay(Math.floorDiv(it, DAY_MS))) } },
                    enabled = state.selectedDateMillis != null,
                ) { Text("確定") }
            },
            dismissButton = { TextButton(onClick = { finish(null) }) { Text("取消") } },
        ) {
            DatePicker(
                state = state,
                // 標題列放快捷鈕（對話框高度固定，放在別處會把月曆擠掉一列）
                title = {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 24.dp, end = 12.dp, top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("選擇日期", modifier = Modifier.weight(1f))
                        TextButton(onClick = { finish(today) }) { Text("今天") }
                        TextButton(onClick = { finish(today.minusDays(1)) }) { Text("昨天") }
                    }
                },
            )
        }
    }
}
