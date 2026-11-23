package tw.dailyledger.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.NavGraphBuilder
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import tw.dailyledger.AppEvents
import tw.dailyledger.MoneyFormat
import tw.dailyledger.Repo
import tw.dailyledger.domain.Periods
import tw.dailyledger.motion.NavMotion
import tw.dailyledger.motion.SnackbarHandoff
import tw.dailyledger.motion.rememberTabFadeThrough
import java.time.LocalDate
import java.time.YearMonth

object Routes {
    // [R3D] toAccount／amount：信用卡帳單「繳這期」預填轉入帳戶與金額（分）；0 = 不預填
    fun entry(id: Long = 0, day: Long = LocalDate.now().toEpochDay(), type: Int = 0, invoice: String = "", account: Long = 0, category: Long = 0, toAccount: Long = 0, amount: Long = 0) =
        "entry?id=$id&day=$day&type=$type&invoice=$invoice&account=$account&category=$category&toAccount=$toAccount&amount=$amount"
    fun account(id: Long) = "account/$id"
    fun accountEdit(id: Long = 0) = "accountEdit?id=$id"
    fun templateEdit(id: Long = 0) = "templateEdit?id=$id"
    fun installment(id: Long) = "installment/$id"
    fun loan(id: Long) = "loan/$id"
    fun trade(account: Long, id: Long = 0, market: String = "TW", symbol: String = "") =
        "trade?account=$account&id=$id&market=$market&symbol=$symbol"
    fun stock(account: Long, market: String, symbol: String) = "stock/$account/$market/$symbol"

    // [G5] 分期、貸款的新增／編輯（id = 0 是新增）
    fun installmentEdit(id: Long = 0) = "installmentEdit?id=$id"
    fun loanEdit(id: Long = 0) = "loanEdit?id=$id"
}

@Composable
fun LedgerRoot(repo: Repo) {
    val s = repo.settings
    val accent by s.accent.flow.collectAsStateWithLifecycle()
    val darkMode by s.darkMode.flow.collectAsStateWithLifecycle()
    val colorMode by s.amountColorMode.flow.collectAsStateWithLifecycle()
    val decimalMode by s.decimalMode.flow.collectAsStateWithLifecycle()
    val base by s.baseCurrency.flow.collectAsStateWithLifecycle()
    val tint by s.themeTint.flow.collectAsStateWithLifecycle()
    val amountStyle by s.amountStyle.flow.collectAsStateWithLifecycle()
    MoneyFormat.decimalMode = decimalMode
    MoneyFormat.baseCurrency = base
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(snackbar)
    LedgerTheme(accent, darkMode, colorMode, tint, amountStyle) {
        CompositionLocalProvider(LocalRepo provides repo, LocalSnackbar provides snackbar) {
            LockGate { LedgerNav() }
            PickDateHost() // [R3B] pickDate() 的日期對話框（在 App 主題裡，跟主題色與深淺色設定）
        }
    }
}

private fun longArg(name: String, def: Long = 0L): NamedNavArgument = navArgument(name) {
    type = NavType.LongType
    defaultValue = def
}

private fun intArg(name: String, def: Int = 0): NamedNavArgument = navArgument(name) {
    type = NavType.IntType
    defaultValue = def
}

private fun strArg(name: String, def: String = ""): NamedNavArgument = navArgument(name) {
    type = NavType.StringType
    defaultValue = def
}

private fun NavBackStackEntry.long(name: String) = arguments?.getLong(name) ?: 0L
private fun NavBackStackEntry.int(name: String) = arguments?.getInt(name) ?: 0
private fun NavBackStackEntry.str(name: String) = arguments?.getString(name).orEmpty()

@Composable
private fun LedgerNav() {
    val repo = LocalRepo.current
    val nav = rememberNavController()
    val categories by rememberFlow(emptyList()) { repo.dao.categories() }
    val accounts by rememberFlow(emptyList()) { repo.dao.accounts() }
    val tags by rememberFlow(emptyList()) { repo.dao.tags() }
    val links by rememberFlow(emptyList()) { repo.dao.entryTags() }
    val members by rememberFlow(emptyList()) { repo.dao.members() }
    val rates by repo.rates.collectAsStateWithLifecycle()
    val base by repo.settings.baseCurrency.flow.collectAsStateWithLifecycle()
    val lookup = remember(categories, accounts, tags, links, members, rates, base) {
        Lookup(
            categories = categories.associateBy { it.id },
            accounts = accounts.associateBy { it.id },
            tags = tags.associateBy { it.id },
            entryTags = links.groupBy({ it.entryId }, { it.tagId }),
            members = members.associateBy { it.id },
            base = base,
            rates = rates,
        )
    }

    val pending by AppEvents.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        val act = pending ?: return@LaunchedEffect
        AppEvents.pending.value = null
        nav.popBackStack("main", inclusive = false)
        when {
            act.startsWith("new:") -> {
                val parts = act.removePrefix("new:").split(':')
                nav.navigate(Routes.entry(type = parts[0].toIntOrNull() ?: 0, category = parts.getOrNull(1)?.toLongOrNull() ?: 0L))
            }
            act == "scan" -> nav.navigate("scan")
            act == "budgets" -> nav.navigate("budgets")
            act == "notion" -> nav.navigate("settings/notion") // [INTEG] Notion 金鑰失效通知（NotionSync.notifyAuthFailed）點開到 ChatGPT 記帳設定
        }
    }

    CompositionLocalProvider(LocalNav provides nav, LocalLookup provides lookup) {
        // 換頁動畫：往下一層從右邊滑入、表單從底部升起、照片淡入（NavMotion）
        // [FINAL4] 把整個 App（activity）的 lifecycle 交給 TapGuard，用來分辨「換頁中」和「整個 App 暫停」
        val hostLifecycle = LocalLifecycleOwner.current.lifecycle
        CompositionLocalProvider(LocalHostLifecycle provides hostLifecycle) {
        NavHost(
            nav,
            startDestination = "main",
            enterTransition = { NavMotion.enter(this) },
            exitTransition = { NavMotion.exit(this) },
            popEnterTransition = { NavMotion.popEnter(this) },
            popExitTransition = { NavMotion.popExit(this) },
        ) {
            screen("main") { MainTabs() }
            screen(
                "entry?id={id}&day={day}&type={type}&invoice={invoice}&account={account}&category={category}&toAccount={toAccount}&amount={amount}", // [R3D] toAccount／amount
                arguments = listOf(longArg("id"), longArg("day", LocalDate.now().toEpochDay()), intArg("type"), strArg("invoice"), longArg("account"), longArg("category"), longArg("toAccount"), longArg("amount")),
            ) { EditorRoute(it.long("id"), it.long("day"), it.int("type"), it.str("invoice"), it.long("account"), it.long("category"), it.long("toAccount"), it.long("amount")) }
            screen("search") { SearchScreen() }
            screen("starred") { StarredScreen() }
            screen("recent") { RecentScreen() }
            screen("receipts") { ReceiptsScreen() }
            // [R2B] 收據照片全螢幕檢視（收據牆帶 entry；記帳畫面帶 names）
            screen(PHOTO_VIEWER_ROUTE, arguments = listOf(longArg("entry"), strArg("names"), intArg("start"))) {
                PhotoViewerScreen(it.long("entry"), it.str("names"), it.int("start"))
            }
            screen("account/{id}", arguments = listOf(longArg("id"))) { AccountDetailScreen(it.long("id")) }
            screen("accountEdit?id={id}", arguments = listOf(longArg("id"))) { AccountEditScreen(it.long("id")) }
            screen("categories") { CategoriesScreen() }
            screen("tags") { TagsScreen() }
            screen("books") { BooksScreen() }
            screen("members") { MembersScreen() }
            screen("templates") { TemplatesScreen() }
            screen("templateEdit?id={id}", arguments = listOf(longArg("id"))) { TemplateEditScreen(it.long("id")) }
            screen("installments") { InstallmentsScreen() }
            screen("installmentEdit?id={id}", arguments = listOf(longArg("id"))) { InstallmentEditScreen(it.long("id")) } // [G5] 新增／編輯分期
            screen("installment/{id}", arguments = listOf(longArg("id"))) { InstallmentDetailScreen(it.long("id")) }
            screen("loans") { LoansScreen() }
            screen("loanEdit?id={id}", arguments = listOf(longArg("id"))) { LoanEditScreen(it.long("id")) } // [G5] 新增貸款／編輯貸款資料
            screen("loan/{id}", arguments = listOf(longArg("id"))) { LoanDetailScreen(it.long("id")) }
            screen("budgets") { BudgetsScreen() }
            screen(
                "trade?account={account}&id={id}&market={market}&symbol={symbol}",
                arguments = listOf(longArg("account"), longArg("id"), strArg("market", "TW"), strArg("symbol")),
            ) { TradeEditScreen(it.long("account"), it.long("id"), it.str("market"), it.str("symbol")) }
            screen(
                "stock/{account}/{market}/{symbol}",
                arguments = listOf(longArg("account"), strArg("market"), strArg("symbol")),
            ) { StockDetailScreen(it.long("account"), it.str("market"), it.str("symbol")) }
            screen("invoices") { InvoicesScreen() }
            screen("scan") { ScanScreen() }
            screen("settings/general") { GeneralSettingsScreen() }
            screen("settings/appearance") { AppearanceScreen() }
            screen("settings/currency") { CurrencyScreen() }
            screen("settings/backup") { BackupScreen() }
            screen("settings/lock") { LockSettingsScreen() }
            screen("settings/reminder") { ReminderScreen() }
            screen("settings/notion") { NotionScreen() }
        }
        }
    }
}

private enum class Tab(val label: String, val icon: () -> ImageVector) {
    LIST("明細", { Icons.AutoMirrored.Filled.List }),
    CALENDAR("日曆", { Icons.Filled.DateRange }),
    REPORT("報表", { PieChartIcon }),
    ASSETS("資產", { WalletIcon }),
    MORE("更多", { Icons.Filled.Menu }),
}

private fun monthKey(ym: YearMonth) = ym.year * 12 + ym.monthValue - 1
private fun fromKey(k: Int): YearMonth = YearMonth.of(k / 12, k % 12 + 1)

@Composable
private fun MainTabs() {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val s = repo.settings
    val startDay by s.monthStartDay.flow.collectAsStateWithLifecycle()
    val tabState = rememberSaveable { mutableIntStateOf(0) }
    var tab by tabState
    var key by rememberSaveable { mutableIntStateOf(monthKey(Periods.periodOf(LocalDate.now(), s.monthStartDay.value))) }
    var selectedDay by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    // 改了每月起始日或遇假日調整，就跳回今天所在的那一期
    val startAdjust by s.monthStartAdjust.flow.collectAsStateWithLifecycle()
    var periodSig by rememberSaveable { mutableStateOf("$startDay/$startAdjust") }
    LaunchedEffect(startDay, startAdjust) {
        val sig = "$startDay/$startAdjust"
        if (sig != periodSig) {
            periodSig = sig
            Periods.startAdjust = startAdjust
            key = monthKey(Periods.periodOf(LocalDate.now(), startDay))
            selectedDay = LocalDate.now().toEpochDay()
        }
    }
    val month = fromKey(key)
    // [G1] 日曆顯示的是自然月，由選取的日子推導（起始日不是 1 號時，期間名稱和自然月可能不同）
    val calMonth = YearMonth.from(selectedDay.toDate())

    /** [G1] 明細換期後，日曆選的日子放在這一期裡：今天在期內就選今天，否則選期名那個月裡最早的一天 */
    fun pinDayToPeriod(m: YearMonth) {
        val (s, e) = Periods.monthRange(m, startDay)
        val t = LocalDate.now()
        selectedDay = (if (!t.isBefore(s) && !t.isAfter(e)) t else maxOf(s, m.atDay(1))).toEpochDay()
    }

    fun shift(delta: Int) {
        key += delta
        pinDayToPeriod(fromKey(key))
    }

    /** 直接跳到某一期（選月份、回到本期） */
    fun jump(m: YearMonth) {
        key = monthKey(m)
        pinDayToPeriod(m)
    }

    /** [G1] 日曆選日子：明細也跟著換到包含這天的那一期 */
    fun selectCal(d: LocalDate) {
        selectedDay = d.toEpochDay()
        key = monthKey(Periods.periodOf(d, startDay))
    }

    /** [G1] 日曆換月：本月選今天，其他月選 1 號 */
    fun calGo(m: YearMonth) = selectCal(if (m == YearMonth.now()) LocalDate.now() else m.atDay(1))
    val currentPeriod = Periods.periodOf(LocalDate.now(), startDay)
    // [G1] 切換分頁時保留各分頁的捲動位置與 rememberSaveable 狀態（報表的月／年、分組…）
    val tabStates = rememberSaveableStateHolder()
    // [R2E] 在其他分頁按返回，先回到明細分頁（Android 底部導覽慣例）；在明細才離開 App。
    // 分頁裡自己的返回（例如報表從趨勢跳到某月）在子畫面註冊得比較晚，會先處理
    androidx.activity.compose.BackHandler(enabled = tab != 0) { tab = 0 }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(SnackbarHandoff.pageHost(LocalSnackbar.current)) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(t.icon(), contentDescription = null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
        floatingActionButton = {
            if (tab == 0 || tab == 1) {
                AddFab("記一筆") {
                    val day = if (tab == 1) selectedDay else LocalDate.now().toEpochDay()
                    nav.navigate(Routes.entry(day = day))
                }
            }
        },
    ) { padding ->
        // 換分頁時新分頁淡入（底部導覽列不在這層裡）
        Box(Modifier.padding(padding).then(rememberTabFadeThrough(tabState))) {
            tabStates.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> MonthTransition(month) { m ->
                        HomeScreen(m, startDay, onPrev = { shift(-1) }, onNext = { shift(1) }, current = currentPeriod, onJump = { jump(it) })
                    }
                    1 -> MonthTransition(calMonth) { m ->
                        CalendarScreen(
                            month = m,
                            selectedDay = selectedDay.toDate(),
                            onSelectDay = { selectCal(it) },
                            onPrev = { calGo(calMonth.minusMonths(1)) },
                            onNext = { calGo(calMonth.plusMonths(1)) },
                            current = YearMonth.now(),
                            onJump = { calGo(it) },
                        )
                    }
                    2 -> ReportsScreen()
                    3 -> AccountsScreen()
                    else -> MoreScreen()
                }
            }
        }
    }
}

/** App 鎖：冷啟動或離開超過 1 分鐘後要解鎖 */
@Composable
private fun LockGate(content: @Composable () -> Unit) {
    val repo = LocalRepo.current
    val enabled by repo.settings.lockEnabled.flow.collectAsStateWithLifecycle()
    // [G2] 不存「locked = false」，只存「在哪個程序解鎖的」。
    // 旋轉螢幕（同一個程序）還原後識別碼相同，維持解鎖；程序被系統回收後重建，識別碼一定不同，
    // 就算畫面狀態被還原也要重新解鎖。冷啟動、從最近使用重開都從空字串開始，也就是上鎖。
    var unlockedIn by rememberSaveable { mutableStateOf("") }
    var unlocked by remember {
        // 第一次組合就決定：只有同一個程序、而且沒離開超過 1 分鐘（例如旋轉螢幕）才維持解鎖，
        // 不會先畫出一格記帳內容才鎖上
        mutableStateOf(unlockedIn == LockSession.token && !LockSession.awayTooLong())
    }
    fun setUnlocked(v: Boolean) {
        unlocked = v
        unlockedIn = if (v) LockSession.token else ""
    }
    // 鎖沒開時視同已解鎖：剛在設定裡開啟鎖之後旋轉螢幕，不會被鎖住
    LaunchedEffect(enabled) { if (!enabled) setUnlocked(true) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP -> LockSession.stoppedAt = System.currentTimeMillis()
                Lifecycle.Event.ON_START -> {
                    if (repo.settings.lockEnabled.value && LockSession.awayTooLong()) setUnlocked(false)
                    LockSession.stoppedAt = 0L
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    Box {
        content()
        if (enabled && !unlocked) LockScreen(onUnlock = { setUnlocked(true) })
    }
}

/**
 * [G2] 這個程序的解鎖狀態，放在記憶體裡：程序被系統回收後一定是新的，不會從 savedInstanceState 還原成「已解鎖」。
 */
private object LockSession {
    /** 每個程序都不一樣的識別碼 */
    val token: String = java.util.UUID.randomUUID().toString()

    /** App 最後一次離開畫面（ON_STOP）的時間；0 表示這個程序還沒離開過，或已經回來檢查過 */
    var stoppedAt = 0L

    fun awayTooLong(): Boolean = stoppedAt > 0 && System.currentTimeMillis() - stoppedAt > 60_000
}

/**
 * [FINAL3] 每個畫面都包一層：畫面不在「完全顯示」（RESUMED）時不接受點擊。
 * 換頁動畫期間，要離開的畫面還畫在最上層、還能點；不擋的話，連點「完成」會存兩筆、
 * 連按返回會把主畫面也退掉變成空白，連點「開啟紀錄」會點到下一頁同位置的按鈕。
 */
private fun NavGraphBuilder.screen(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit,
) = composable(route, arguments = arguments) { entry -> TapGuard { content(entry) } }

// [FINAL4] NavHost 外層（activity）的 lifecycle
private val LocalHostLifecycle = staticCompositionLocalOf<Lifecycle?> { null }

@Composable
private fun TapGuard(content: @Composable () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    // [FINAL4] 只在「這頁落後整個 App」時擋（換頁動畫中）。整個 App 暫停但還看得到時（Android 8～9 分割畫面
    // 另一邊有焦點）不擋，不然切回來的第一下會被吃掉。
    val host = LocalHostLifecycle.current
    val hostState = host?.currentStateFlow?.collectAsState()?.value ?: Lifecycle.State.RESUMED
    val limit = if (hostState < Lifecycle.State.RESUMED) hostState else Lifecycle.State.RESUMED
    Box(Modifier.fillMaxSize()) {
        content()
        if (state < limit) {
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                        }
                    },
            )
        }
    }
}
