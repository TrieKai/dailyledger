package tw.dailyledger.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tw.dailyledger.AppEvents
import tw.dailyledger.MainActivity
import tw.dailyledger.Repo
import tw.dailyledger.data.EntryType
import tw.dailyledger.domain.Fx
import tw.dailyledger.domain.Periods
import tw.dailyledger.formatMoney
import java.time.LocalDate

private val Brand = Color(0xFF1E8C7E)
private val White = ColorProvider(Color.White)
private val WhiteSoft = ColorProvider(Color(0xCCFFFFFF))

fun requestWidgetUpdate(context: Context) {
    val repo = Repo.get(context)
    repo.scope.launch {
        runCatching {
            QuickAddWidget().updateAll(context)
            MonthSummaryWidget().updateAll(context)
            BudgetWidget().updateAll(context)
            CategoryQuickWidget().updateAll(context)
            TodayWidget().updateAll(context)
            WeekWidget().updateAll(context)
        }
    }
}

/** 每個動作用不同的 data，避免系統把不同按鈕的 PendingIntent 當成同一個 */
private fun openIntent(context: Context, action: String) =
    Intent(context, MainActivity::class.java)
        .setData(Uri.parse("dailyledger://action/$action"))
        .putExtra(AppEvents.EXTRA, action)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

/** 期間內的支出（本位幣） */
private suspend fun expenseBetween(context: Context, start: LocalDate, end: LocalDate): Pair<Long, Int> {
    val repo = Repo.get(context)
    val s = repo.settings
    val entries = repo.dao.entriesBetween(s.bookId.value, start.toEpochDay(), end.toEpochDay()).first()
        .filter { it.type == EntryType.EXPENSE }
    val accounts = repo.dao.allAccounts().associateBy { it.id }
    val base = s.baseCurrency.value
    val total = entries.sumOf { Fx.convert(it.amount, accounts[it.accountId]?.currency ?: base, base, repo.rates.value) }
    return total to entries.size
}

private data class MonthNumbers(val expense: Long, val income: Long, val budget: Long, val label: String)

private suspend fun monthNumbers(context: Context): MonthNumbers {
    val repo = Repo.get(context)
    val s = repo.settings
    val ym = Periods.periodOf(LocalDate.now(), s.monthStartDay.value)
    val (start, end) = Periods.monthRange(ym, s.monthStartDay.value)
    val entries = repo.dao.entriesBetween(s.bookId.value, start.toEpochDay(), end.toEpochDay()).first()
    val accounts = repo.dao.allAccounts().associateBy { it.id }
    val base = s.baseCurrency.value
    val rates = repo.rates.value
    fun conv(e: tw.dailyledger.data.Entry) = Fx.convert(e.amount, accounts[e.accountId]?.currency ?: base, base, rates)
    val expense = entries.filter { it.type == EntryType.EXPENSE }.sumOf { conv(it) }
    val income = entries.filter { it.type == EntryType.INCOME }.sumOf { conv(it) }
    val budget = repo.dao.budgets(s.bookId.value).first().firstOrNull { it.period == 0 && it.categoryId == null }?.amount ?: 0L
    return MonthNumbers(expense, income, budget, "${ym.monthValue}月")
}

class QuickAddWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            Row(
                GlanceModifier.fillMaxSize().background(Brand).cornerRadius(20.dp).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                QuickButton(context, "－ 支出", "new:0")
                Spacer(GlanceModifier.width(6.dp))
                QuickButton(context, "＋ 收入", "new:1")
                Spacer(GlanceModifier.width(6.dp))
                QuickButton(context, "⇄ 轉帳", "new:2")
                Spacer(GlanceModifier.width(6.dp))
                QuickButton(context, "▣ 發票", "scan")
            }
        }
    }
}

@Composable
private fun QuickButton(context: Context, label: String, action: String) {
    Box(
        GlanceModifier
            .background(Color(0x33FFFFFF))
            .cornerRadius(14.dp)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .clickable(actionStartActivity(openIntent(context, action))),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TextStyle(color = White, fontSize = 14.sp, fontWeight = FontWeight.Bold))
    }
}

class MonthSummaryWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val n = runCatching { monthNumbers(context) }.getOrNull()
        provideContent {
            Column(
                GlanceModifier.fillMaxSize().background(Brand).cornerRadius(20.dp).padding(14.dp)
                    .clickable(actionStartActivity(openIntent(context, "home"))),
            ) {
                Text("${n?.label ?: ""}支出", style = TextStyle(color = WhiteSoft, fontSize = 13.sp))
                Text(formatMoney(n?.expense ?: 0), style = TextStyle(color = White, fontSize = 26.sp, fontWeight = FontWeight.Bold))
                Spacer(GlanceModifier.height(4.dp))
                Row(GlanceModifier.fillMaxWidth()) {
                    Text("收入 ${formatMoney(n?.income ?: 0)}", style = TextStyle(color = WhiteSoft, fontSize = 13.sp))
                    Spacer(GlanceModifier.width(12.dp))
                    Text("結餘 ${formatMoney((n?.income ?: 0) - (n?.expense ?: 0))}", style = TextStyle(color = WhiteSoft, fontSize = 13.sp))
                }
            }
        }
    }
}

class BudgetWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val n = runCatching { monthNumbers(context) }.getOrNull()
        provideContent {
            Column(
                GlanceModifier.fillMaxSize().background(Brand).cornerRadius(20.dp).padding(14.dp)
                    .clickable(actionStartActivity(openIntent(context, "budgets"))),
            ) {
                if (n == null || n.budget <= 0) {
                    Text("本月預算", style = TextStyle(color = WhiteSoft, fontSize = 13.sp))
                    Text("尚未設定", style = TextStyle(color = White, fontSize = 20.sp, fontWeight = FontWeight.Bold))
                } else {
                    val left = n.budget - n.expense
                    Text("${n.label}預算剩餘", style = TextStyle(color = WhiteSoft, fontSize = 13.sp))
                    Text(
                        if (left >= 0) formatMoney(left) else "超支 " + formatMoney(-left),
                        style = TextStyle(color = White, fontSize = 24.sp, fontWeight = FontWeight.Bold),
                    )
                    Spacer(GlanceModifier.height(4.dp))
                    Text("預算 ${formatMoney(n.budget)}・已花 ${formatMoney(n.expense)}", style = TextStyle(color = WhiteSoft, fontSize = 12.sp))
                }
            }
        }
    }
}

/** 常用分類一鍵記帳：依最近 90 天用得最多的支出大類別排序 */
class CategoryQuickWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val cats = runCatching {
            val repo = Repo.get(context)
            val all = repo.dao.allCategories().filter { it.type == EntryType.EXPENSE && !it.archived }
            val tops = all.filter { it.parentId == null }
            val parentOf = all.associate { it.id to (it.parentId ?: it.id) }
            val today = LocalDate.now()
            val recent = repo.dao.entriesBetween(repo.settings.bookId.value, today.minusDays(90).toEpochDay(), today.toEpochDay()).first()
            val usage = recent.filter { it.type == EntryType.EXPENSE }.groupingBy { parentOf[it.categoryId] ?: -1L }.eachCount()
            tops.sortedWith(compareByDescending<tw.dailyledger.data.Category> { usage[it.id] ?: 0 }.thenBy { it.sortOrder }).take(8)
        }.getOrDefault(emptyList())
        provideContent {
            Column(
                GlanceModifier.fillMaxSize().background(Brand).cornerRadius(20.dp).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                cats.chunked(4).forEach { row ->
                    Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        row.forEach { c ->
                            Column(
                                GlanceModifier
                                    .defaultWeight()
                                    .padding(horizontal = 3.dp)
                                    .cornerRadius(12.dp)
                                    .background(Color(0x33FFFFFF))
                                    .padding(vertical = 6.dp)
                                    .clickable(actionStartActivity(openIntent(context, "new:0:${c.id}"))),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(c.emoji, style = TextStyle(fontSize = 20.sp))
                                Text(c.name, style = TextStyle(color = White, fontSize = 12.sp), maxLines = 1)
                            }
                        }
                    }
                }
                if (cats.isEmpty()) Text("開啟 App 後就會顯示分類", style = TextStyle(color = White, fontSize = 13.sp))
            }
        }
    }
}

@Composable
private fun SmallAmount(context: Context, label: String, amount: Long, count: Int) {
    Column(
        GlanceModifier.fillMaxSize().background(Brand).cornerRadius(20.dp).padding(horizontal = 14.dp, vertical = 10.dp)
            .clickable(actionStartActivity(openIntent(context, "new:0"))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$label・$count 筆", style = TextStyle(color = WhiteSoft, fontSize = 12.sp))
        Text(formatMoney(amount), style = TextStyle(color = White, fontSize = 22.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

class TodayWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val today = LocalDate.now()
        val (amount, count) = runCatching { expenseBetween(context, today, today) }.getOrDefault(0L to 0)
        provideContent { SmallAmount(context, "今日支出", amount, count) }
    }
}

class WeekWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val today = LocalDate.now()
        val weekStart = Repo.get(context).settings.weekStart.value
        val first = if (weekStart == 1) java.time.DayOfWeek.MONDAY else java.time.DayOfWeek.SUNDAY
        val start = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(first))
        val (amount, count) = runCatching { expenseBetween(context, start, today) }.getOrDefault(0L to 0)
        provideContent { SmallAmount(context, "本週支出", amount, count) }
    }
}

class CategoryQuickWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CategoryQuickWidget()
}

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}

class WeekWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WeekWidget()
}

class QuickAddWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickAddWidget()
}

class MonthSummaryWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MonthSummaryWidget()
}

class BudgetWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BudgetWidget()
}
