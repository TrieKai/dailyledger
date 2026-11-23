package tw.dailyledger.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode // [R3B]
import androidx.compose.ui.semantics.liveRegion // [R3B]
import androidx.compose.foundation.selection.selectable
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.SnackbarHost
import android.Manifest
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import tw.dailyledger.AmountInput
import tw.dailyledger.motion.SnackbarHandoff
import tw.dailyledger.data.AccountType
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import tw.dailyledger.data.Tag
import tw.dailyledger.domain.Fx
import tw.dailyledger.domain.Photos
import tw.dailyledger.domain.currencyInfo
import tw.dailyledger.formatMoney
import java.io.File
import java.time.LocalDate

data class EditorInit(
    val entry: Entry?,
    val tagIds: List<Long>,
    val type: Int,
    val day: Long,
    val accountId: Long,
    val toAccountId: Long,
    val categoryId: Long?,
    val amount: Long?,
    val toAmount: Long?,
    val note: String,
    val memberId: Long?,
    val photos: String,
    val starred: Boolean,
    val invoiceNo: String?,
    /** [FINAL6] 信用卡「繳這期」的預填：帳單金額（卡片幣別，分）；0 = 不是繳帳單 */
    val payBill: Long = 0L,
)

@Composable
fun EditorRoute(id: Long, day: Long, type: Int, invoice: String, account: Long, category: Long = 0, toAccount: Long = 0, amount: Long = 0 /* [R3D] */) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    var init by remember { mutableStateOf<EditorInit?>(null) }
    val routeEntry = androidx.lifecycle.compose.LocalLifecycleOwner.current as? NavBackStackEntry // [R3B]
    LaunchedEffect(id, invoice) {
        val s = repo.settings
        val accounts = repo.dao.allAccounts().filter { !it.archived }.sortedBy { it.sortOrder }
        val defaultAcc = when {
            account > 0 -> account
            accounts.any { it.id == s.lastAccount.value } -> s.lastAccount.value
            else -> accounts.firstOrNull()?.id ?: 0L
        }
        if (id > 0) {
            val e = repo.dao.entry(id)
            if (e == null) {
                nav.popBackStack()
                return@LaunchedEffect
            }
            // [R3B] 股票交易產生的紀錄（買賣的轉帳、股利收入）：改開那筆交易。在這裡改會跟交易對不起來，
            // 而且下次存交易時又會被蓋掉。明細、搜尋、帳戶詳細點到這類紀錄都走這裡。
            // 找不到交易（不該發生）時才照一般紀錄打開，不默默改資料。
            val trade = e.stockTradeId?.let { repo.dao.trade(it) }
            if (trade != null) {
                // 只在這個記帳頁還在最上層時換頁（使用者已經離開就不動）
                if (routeEntry == null || nav.currentBackStackEntry?.id == routeEntry.id) {
                    UiMessages.show("這筆是股票交易產生的，請在交易裡修改")
                    nav.popBackStack()
                    nav.navigate(Routes.trade(trade.accountId, trade.id, trade.market, trade.symbol))
                }
                return@LaunchedEffect
            }
            init = EditorInit(
                e, repo.dao.tagIdsOf(id), e.type, e.epochDay, e.accountId, e.toAccountId ?: 0L, e.categoryId,
                e.amount, if (e.type == EntryType.TRANSFER) e.toAmount else null, e.note, e.memberId, e.photos, e.starred, e.invoiceNo,
            )
        } else {
            // [R3D] 信用卡帳單「繳這期」：轉帳，從扣款帳戶（沒設定就空白，讓使用者自己選）轉到這張卡，金額是這期未繳
            if (toAccount > 0) {
                init = payBillInit(repo, accounts, type, day, account, toAccount, amount)
                return@LaunchedEffect
            }
            // [G7] 這張發票已經記過帳（以紀錄為準，發票刪掉再掃也算）：改開原本那筆，不再新增第二筆
            val recorded = if (invoice.isNotBlank()) repo.dao.entryIdByInvoice(invoice) else null
            if (recorded != null) {
                repo.dao.linkInvoice(invoice, recorded)
                UiMessages.show("這張發票已經記過帳，打開原本的紀錄")
                nav.popBackStack()
                nav.navigate(Routes.entry(id = recorded))
                return@LaunchedEffect
            }
            val inv = if (invoice.isNotBlank()) repo.dao.invoice(invoice) else null
            val note = inv?.let { v ->
                val names = v.items.lines().map { it.substringBefore(" x ").substringBefore(" = ").trim() }.filter { it.isNotBlank() }
                listOfNotNull(v.sellerName.ifBlank { null }, names.joinToString("、").ifBlank { null }).joinToString(" ").take(50)
            }.orEmpty()
            init = EditorInit(
                null, emptyList(), type, inv?.epochDay ?: day, defaultAcc,
                accounts.firstOrNull { it.id != defaultAcc }?.id ?: 0L, category.takeIf { it > 0 }, inv?.total, null, note, null, "", false, inv?.number,
            )
        }
    }
    init?.let { EditorScreen(it) }
}

@Suppress("UNUSED_PARAMETER")
private fun toast(context: Context, msg: String) = UiMessages.show(msg)

@Composable
fun EditorScreen(init: EditorInit) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = repo.settings
    val categories by rememberFlow(emptyList()) { repo.dao.categories() }
    val allTags by rememberFlow(emptyList()) { repo.dao.tags() }
    val members by rememberFlow(emptyList()) { repo.dao.members() }
    val notePredict by s.notePredict.flow.collectAsStateWithLifecycle()
    val editing = init.entry

    var type by rememberSaveable { mutableIntStateOf(init.type) }
    var expr by rememberSaveable { mutableStateOf(init.amount?.let { AmountInput.fromCents(it) } ?: "") }
    var toExpr by rememberSaveable { mutableStateOf(init.toAmount?.let { AmountInput.fromCents(it) } ?: "") }
    var toEdited by rememberSaveable { mutableStateOf(init.toAmount != null) }
    var target by rememberSaveable { mutableIntStateOf(0) }
    var note by rememberSaveable { mutableStateOf(init.note) }
    var day by rememberSaveable { mutableLongStateOf(init.day) }
    var accountId by rememberSaveable { mutableLongStateOf(init.accountId) }
    var toAccountId by rememberSaveable { mutableLongStateOf(init.toAccountId) }
    // 沒指定分類時，預設用上次記這種收支的分類（第一次使用才退回清單第一個）
    var expenseCat by rememberSaveable {
        mutableLongStateOf((if (init.type == EntryType.EXPENSE) init.categoryId else null) ?: s.lastExpenseCat.value.takeIf { it > 0 } ?: -1L)
    }
    var incomeCat by rememberSaveable {
        mutableLongStateOf((if (init.type == EntryType.INCOME) init.categoryId else null) ?: s.lastIncomeCat.value.takeIf { it > 0 } ?: -1L)
    }
    var memberId by rememberSaveable { mutableLongStateOf(init.memberId ?: -1L) }
    var tagCsv by rememberSaveable { mutableStateOf(init.tagIds.joinToString(",")) }
    var photos by rememberSaveable { mutableStateOf(init.photos) }
    // [FINAL2] 這次在記帳頁匯入的照片（登記成 pending，離開記帳頁時取消登記）
    var imported by rememberSaveable { mutableStateOf("") }
    /** [FINAL2] 離開記帳頁（存檔、放棄、返回、刪除）時取消這次匯入照片的登記；沒存進紀錄的照片之後由啟動清理刪掉 */
    fun releaseImported() = repo.releasePendingPhotos(imported.split('|').filter { it.isNotBlank() })

    // [FINAL3] 存檔、刪除、放棄、返回都只做一次（存檔要等資料庫寫完才退頁，這段時間連點會存成兩筆）
    val leavingState = remember { mutableStateOf(false) }
    var leaving by leavingState
    // [FINAL4] 這個記帳頁自己的 back stack entry：存完只退「自己」，不會退到下面的畫面
    val selfEntry = androidx.lifecycle.compose.LocalLifecycleOwner.current as? NavBackStackEntry
    fun popSelf() {
        if (selfEntry == null || nav.currentBackStackEntry?.id == selfEntry.id) nav.popBackStack()
    }
    // [FINAL4] 記帳頁不管怎麼離開（包含小工具、通知直接跳回主畫面）都取消照片登記：entry 真的被移除時 ViewModel 會被清掉
    val releaser = viewModel { PendingPhotoReleaser() }
    releaser.release = { releaseImported() }
    // [FINAL5] 存檔在 ViewModel 裡跑（轉向、換深淺色重建畫面時不會中斷），存完由目前的畫面退頁；
    // 重建後也知道「已經存過」，不會再存一筆
    val locked = leaving || releaser.saving || releaser.saved
    LaunchedEffect(releaser.saved) { if (releaser.saved) popSelf() }
    // [FINAL5] 正在匯入的照片數：匯入完才能存，不然照片不會存進這筆
    var importing by remember { mutableIntStateOf(0) }
    // [FINAL3] 刪除鍵打開 0.6 秒後才有作用：從收據檢視連點「開啟紀錄」時，第二下會落在同一個位置的刪除鍵
    var deleteArmed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(600)
        deleteArmed = true
    }
    var starred by rememberSaveable { mutableStateOf(init.starred) }
    var dialog by remember { mutableStateOf("") }

    val tagIds = tagCsv.split(',').mapNotNull { it.toLongOrNull() }
    // 有沒有還沒存的輸入（按返回鍵時要不要先確認）
    val initialExpr = remember { init.amount?.let { AmountInput.fromCents(it) } ?: "" }
    val dirty = expr != initialExpr || note != init.note || photos != init.photos ||
        tagCsv != init.tagIds.joinToString(",") || starred != init.starred ||
        memberId != (init.memberId ?: -1L) || // [R3B] 改了成員也算
        (editing != null && (type != editing.type || day != editing.epochDay || accountId != editing.accountId ||
            (if (type == EntryType.EXPENSE) expenseCat else incomeCat).let { it > 0 && it != editing.categoryId } ||
            // [R3B] 轉帳改了轉入帳戶、跨幣轉入金額也算
            (type == EntryType.TRANSFER && toAccountId != init.toAccountId) ||
            (toEdited && toExpr != (init.toAmount?.let { AmountInput.fromCents(it) } ?: ""))))
    BackHandler(enabled = dirty && dialog.isEmpty() && !locked) { dialog = "discard" } // [FINAL4] 存檔中不再問放棄
    // [FINAL2] 沒有未存的輸入，但這次匯入過照片（例如加了又移除）：返回時也要取消登記
    BackHandler(enabled = !dirty && imported.isNotBlank() && dialog.isEmpty() && !locked) {
        leaving = true // [FINAL3]
        releaseImported()
        popSelf()
    }
    // [FINAL4] 存檔中按返回什麼都不做（存完會自己退頁），不然會先退一頁、存完再退一頁
    BackHandler(enabled = locked) {}
    val photoList = photos.split('|').filter { it.isNotBlank() }
    val isTransfer = type == EntryType.TRANSFER

    val tops = categories.filter { it.type == type && it.parentId == null && !it.archived }
    val chosenId = if (type == EntryType.EXPENSE) expenseCat else incomeCat
    val chosen = categories.firstOrNull { it.id == chosenId && it.type == type && !it.archived } ?: tops.firstOrNull()
    val chosenTop = chosen?.let { c -> c.parentId?.let { pid -> categories.firstOrNull { it.id == pid } } ?: c }
    val children = chosenTop?.let { t -> categories.filter { it.parentId == t.id && !it.archived } }.orEmpty()
    fun setCat(id: Long) {
        if (type == EntryType.EXPENSE) expenseCat = id else incomeCat = id
    }

    val account = lk.accounts[accountId]
    val toAccount = lk.accounts[toAccountId]
    val cur = account?.currency ?: lk.base
    val toCur = toAccount?.currency ?: lk.base
    val cross = isTransfer && cur != toCur
    val amountCents = AmountInput.evaluate(expr) ?: 0L
    val autoTo = Fx.convert(amountCents, cur, toCur, lk.rates)
    val activeExpr = if (target == 1 && cross) toExpr else expr
    val pendingCalc = AmountInput.hasOperator(activeExpr)

    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(chosen?.id, notePredict, type) {
        suggestions = if (notePredict && chosen != null && !isTransfer) repo.dao.noteSuggestions(chosen.id) else emptyList()
    }

    fun setActive(v: String) {
        if (target == 1 && cross) {
            toExpr = v
            toEdited = true
        } else {
            expr = v
        }
    }

    // [R3B] 剛在照片對話框移除的照片（位置, 檔名）：對話框裡顯示「已移除照片　復原」
    var removedPhoto by remember { mutableStateOf<Pair<Int, String>?>(null) }
    LaunchedEffect(dialog) { if (dialog != "photos") removedPhoto = null }
    fun removePhoto(name: String) {
        removedPhoto = photoList.indexOf(name) to name
        photos = (photoList - name).joinToString("|")
    }
    fun undoRemovePhoto() {
        val (i, name) = removedPhoto ?: return
        removedPhoto = null
        if (name in photoList || photoList.size >= 3) return
        // 移除只是從這筆拿掉，檔案還在（之後沒用到才由啟動清理刪掉）
        if (!File(repo.receiptsDir, name).exists()) return toast(context, "這張照片已經找不到")
        photos = photoList.toMutableList().apply { add(i.coerceIn(0, size), name) }.joinToString("|")
    }

    fun addPhoto(uri: Uri) {
        importing++ // [FINAL5]
        scope.launch {
            try {
                val name = Photos.importPhoto(context, uri, repo.receiptsDir)
                if (name == null) {
                    toast(context, "照片讀取失敗")
                } else {
                    repo.markPendingPhotos(listOf(name)) // [FINAL2]
                    imported = (imported.split('|').filter { it.isNotBlank() } + name).joinToString("|")
                    // [R3B] 用最新的 photos（匯入中可能移除或復原過），不用匯入開始時的 photoList
                    photos = (photos.split('|').filter { it.isNotBlank() } + name).take(3).joinToString("|")
                    removedPhoto = null // [R3B] 加了新照片後不能再「復原」剛移除的（會超過 3 張）
                }
            } finally {
                importing--
            }
        }
    }


    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { addPhoto(it) } }
    val shotFile = remember { File(context.cacheDir, "camera/shot.jpg").apply { parentFile?.mkdirs() } }
    val shotUri = remember { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shotFile) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) addPhoto(Uri.fromFile(shotFile)) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            takePhoto.launch(shotUri)
        } else {
            // [R3B] 被拒絕時給下一步：關掉照片對話框（提示列才按得到），提示列可以直接打開這個 App 的權限設定
            dialog = ""
            val app = context.applicationContext
            UiMessages.showWithAction(
                "需要相機權限才能拍照，也可以改用「從相簿」",
                "設定",
                onAction = {
                    try {
                        app.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", app.packageName, null),
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    } catch (e: android.content.ActivityNotFoundException) {
                        UiMessages.show("打不開設定，請到系統設定的「應用程式」開啟相機權限")
                    }
                },
                onDismiss = {},
            )
        }
    }

    fun done() {
        if (locked) return // [FINAL3][FINAL5]
        if (importing > 0) return toast(context, "照片還在處理中，請稍候再按") // [FINAL5]
        if (pendingCalc) {
            val v = AmountInput.evaluate(activeExpr)
            when {
                v == null -> toast(context, "算式有誤")
                v < 0 -> toast(context, "金額不能小於 0")
                else -> setActive(if (v == 0L) "" else AmountInput.fromCents(v))
            }
            return
        }
        if (amountCents <= 0) return toast(context, "請輸入金額")
        if (account == null) return toast(context, "請選擇帳戶")
        if (isTransfer && (toAccount == null || toAccountId == accountId)) return toast(context, "請選擇不同的轉入帳戶")
        if (!isTransfer && chosen == null) return toast(context, "請選擇分類")
        // [FINAL2] 照片檔已經不見（例如被清掉）就不要存進紀錄；先拿掉並告訴使用者，再按一次完成才存
        val missing = photoList.filterNot { File(repo.receiptsDir, it).exists() }
        if (missing.isNotEmpty()) {
            photos = (photoList - missing.toSet()).joinToString("|")
            return toast(context, "有 ${missing.size} 張收據照片已經找不到，已從這筆移除，請確認後再按一次完成")
        }
        val toAmt = when {
            !isTransfer -> 0L
            cross && toEdited -> AmountInput.evaluate(toExpr) ?: autoTo
            cross -> autoTo
            else -> amountCents
        }
        val base = editing ?: Entry(bookId = s.bookId.value, type = type, amount = amountCents, accountId = accountId, epochDay = day)
        val e = base.copy(
            type = type,
            amount = amountCents,
            accountId = accountId,
            toAccountId = if (isTransfer) toAccountId else null,
            toAmount = toAmt,
            categoryId = if (isTransfer) null else chosen?.id,
            memberId = memberId.takeIf { it > 0 },
            note = note.trim(),
            epochDay = day,
            starred = starred,
            photos = photos,
            invoiceNo = editing?.invoiceNo ?: init.invoiceNo,
        )
        s.lastAccount.value = accountId
        if (!isTransfer && chosen != null) {
            if (type == EntryType.EXPENSE) s.lastExpenseCat.value = chosen.id else s.lastIncomeCat.value = chosen.id
        }
        val newTags = if (isTransfer) emptyList() else tagIds
        val before = editing
        val beforeTags = init.tagIds
        leaving = true // [FINAL3]
        releaser.saving = true // [FINAL5]
        releaser.viewModelScope.launch {
            try {
                // [FINAL4] 寫入不可中斷：畫面被關掉時紀錄、標籤、發票連結也一定寫完，存好的照片就不用再登記
                withContext(NonCancellable) {
                    repo.saveEntry(e, newTags)
                    releaseImported()
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                leaving = false
                releaser.saving = false
                toast(context, "儲存失敗，請再按一次儲存") // [R3B] 不露出英文例外原文
                return@launch
            }
            // 修改既有紀錄後可以「復原修改」（還原成修改前的內容與標籤）
            if (before != null && (before != e || beforeTags.toSet() != newTags.toSet())) {
                val what = if (e.type == EntryType.TRANSFER) "轉帳" else lk.categoryLabel(e.categoryId)
                UiMessages.showWithAction(
                    "已更新 $what ${formatMoney(e.amount, lk.accounts[e.accountId]?.currency ?: lk.base)}",
                    "復原",
                    onAction = { repo.scope.launch { repo.saveEntry(before, beforeTags) } },
                    onDismiss = {},
                )
            } else if (before == null) {
                // 新增：確認記好了，並可以馬上再記一筆（連記好幾筆時不用回列表再按＋）
                val what = if (e.type == EntryType.TRANSFER) "轉帳" else lk.categoryLabel(e.categoryId)
                val nextDay = e.epochDay
                val nextType = e.type
                UiMessages.showWithAction(
                    "已記一筆 $what ${formatMoney(e.amount, lk.accounts[e.accountId]?.currency ?: lk.base)}",
                    "再記一筆",
                    onAction = { nav.navigate(Routes.entry(day = nextDay, type = nextType)) },
                    onDismiss = {},
                )
            }
            releaser.saving = false
            releaser.saved = true // [FINAL5] 由 LaunchedEffect(releaser.saved) 在目前的畫面退頁
        }
    }

    Box(Modifier.fillMaxSize()) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(headerColor())
                .statusBarsPadding()
                .height(56.dp),
        ) {
            IconButton(onClick = {
                if (locked) return@IconButton // [FINAL3]
                if (dirty) {
                    dialog = "discard"
                } else {
                    leaving = true
                    releaseImported() // [FINAL2]
                    popSelf() // [FINAL4]
                }
            }, modifier = Modifier.align(Alignment.CenterStart)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = onHeaderColor())
            }
            Box(Modifier.align(Alignment.Center)) {
                SegmentToggle(listOf("支出", "收入", "轉帳"), type, onSelect = {
                    type = it
                    target = 0
                })
            }
            if (editing != null) {
                IconButton(onClick = {
                    if (locked || !deleteArmed) return@IconButton // [FINAL3]
                    leaving = true
                    // 直接刪除，回到列表後可按「復原」（比先跳確認框更不打斷，也救得回來）
                    val e = editing
                    val what = if (e.type == EntryType.TRANSFER) "轉帳" else lk.categoryLabel(e.categoryId)
                    val money = formatMoney(e.amount, lk.accounts[e.accountId]?.currency ?: lk.base)
                    repo.scope.launch {
                        val d = repo.deleteEntryForUndo(e)
                        UiMessages.showWithAction(
                            "已刪除 $what $money",
                            "復原",
                            onAction = { repo.scope.launch { repo.restoreEntry(d) } },
                            // [R3B] 只在提示列時間到或被關掉時清檔；被新訊息蓋掉時不清，留給啟動時的 sweepUnusedReceipts
                            onDismiss = { repo.scope.launch { repo.purgeReceipts(d.entry) } },
                        )
                    }
                    releaseImported() // [FINAL2]
                    popSelf() // [FINAL4]
                }, modifier = Modifier.align(Alignment.CenterEnd)) {
                    Icon(Icons.Filled.Delete, contentDescription = "刪除", tint = onHeaderColor())
                }
            }
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (isTransfer) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AccountCard("從", account?.let { "${it.emoji} ${it.name}" } ?: "選擇帳戶", account?.currency) { dialog = "from" }
                    TextButton(onClick = {
                        val a = accountId
                        accountId = toAccountId
                        toAccountId = a
                        toEdited = false
                    }) {
                        Icon(SwapVertIcon, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("對調")
                    }
                    AccountCard("到", toAccount?.let { "${it.emoji} ${it.name}" } ?: "選擇帳戶", toAccount?.currency) { dialog = "to" }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(5),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(tops, key = { it.id }) { cat ->
                        val isSel = cat.id == chosenTop?.id
                        Column(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .selectable(selected = isSel, role = Role.RadioButton) { setCat(cat.id) }
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CategoryBadge(cat, size = 44.dp, filled = isSel)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                cat.name,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isSel) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }

        if (!isTransfer && children.isNotEmpty() && chosenTop != null) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { Pill("全部 ${chosenTop.name}", selected = chosen?.id == chosenTop.id) { setCat(chosenTop.id) } }
                items(children, key = { it.id }) { c -> Pill("${c.emoji} ${c.name}", selected = chosen?.id == c.id) { setCat(c.id) } }
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            shadowElevation = 12.dp,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        ) {
            Column(
                Modifier
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!isTransfer) item { Pill("${account?.emoji ?: "💵"} ${account?.name ?: "選擇帳戶"}", trailingIcon = Icons.Filled.ArrowDropDown) { dialog = "account" } }
                    if (members.size > 1) {
                        item { Pill(members.firstOrNull { it.id == memberId }?.name ?: "成員", selected = memberId > 0, icon = Icons.Filled.Person) { dialog = "member" } }
                    }
                    if (!isTransfer) {
                        item {
                            val names = tagIds.mapNotNull { id -> allTags.firstOrNull { it.id == id }?.name }
                            Pill(if (names.isEmpty()) "標籤" else names.joinToString(" ") { tagLabel(it) } /* [FINAL2] */, selected = names.isNotEmpty(), icon = LabelIcon) { dialog = "tags" }
                        }
                    }
                    item { Pill("星號", selected = starred, icon = if (starred) Icons.Filled.Star else StarBorderIcon) { starred = !starred } }
                    item { Pill(if (importing > 0) "收據 處理中…" else if (photoList.isEmpty()) "收據" else "收據 ${photoList.size}", selected = photoList.isNotEmpty(), icon = PhotoCameraIcon) /* [FINAL5] */ { dialog = "photos" } }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                    if (isTransfer) {
                        Text("轉出金額", style = MaterialTheme.typography.titleSmall)
                    } else if (chosen != null) {
                        CategoryBadge(chosen, size = 30.dp, filled = true)
                        Spacer(Modifier.width(8.dp))
                        Text(lk.categoryLabel(chosen.id), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(12.dp))
                    // [R3B] 顯示時才加千分位（state 仍是原字串），大額多打少打一個 0 看得出來
                    val shown = if (expr.isEmpty()) "0" else groupAmountExpr(expr)
                    Text(
                        (if (cur != lk.base) currencyInfo(cur).symbol + " " else "") + shown,
                        style = when {
                            shown.length > 16 -> MaterialTheme.typography.titleMedium
                            shown.length > 10 -> MaterialTheme.typography.titleLarge
                            else -> MaterialTheme.typography.headlineMedium
                        },
                        fontWeight = FontWeight.SemiBold,
                        color = when (type) {
                            EntryType.INCOME -> incomeColor()
                            EntryType.EXPENSE -> expenseColor()
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        textAlign = TextAlign.End,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { target = 0 }
                            .then(if (cross && target == 0) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp) else Modifier),
                    )
                }
                ExprResultLine(expr, if (cur != lk.base) currencyInfo(cur).symbol + " " else "") // [R3B] 有算式時即時顯示「= 1,235」
                if (cross) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
                        Text("轉入金額（${currencyInfo(toCur).name}）", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.weight(1f))
                        Text(
                            // [R3B] 跨幣轉入金額也加千分位
                            currencyInfo(toCur).symbol + " " + groupAmountExpr(if (toEdited) toExpr.ifEmpty { "0" } else AmountInput.fromCents(autoTo)),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clickable {
                                    if (!toEdited) toExpr = AmountInput.fromCents(autoTo)
                                    toEdited = true
                                    target = 1
                                }
                                .then(if (target == 1) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp) else Modifier),
                        )
                    }
                    if (toEdited) ExprResultLine(toExpr, currencyInfo(toCur).symbol + " ") // [R3B]
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(80) },
                    placeholder = { Text("備註（選填）") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (suggestions.isNotEmpty() && suggestions.none { it == note }) {
                    LazyRow(
                        contentPadding = PaddingValues(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(suggestions) { sug -> Pill(sug) { note = sug } }
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                }
                Keypad(
                    dateLabel = editorDateLabel(day.toDate()),
                    doneLabel = when {
                        pendingCalc -> "="
                        editing != null -> "儲存"
                        else -> "完成"
                    },
                    onKey = { setActive(AmountInput.press(activeExpr, it)) },
                    onBackspace = { setActive(AmountInput.backspace(activeExpr)) },
                    onDate = { pickDate(context, day.toDate()) { day = it.toEpochDay() } },
                    onDone = { done() },
                )
            }
        }
    }
    }
    // 記帳頁下方是數字鍵盤，提示放在標題列下面。打開時下面畫面留下的提示、關閉中的提示都不畫在這裡（SnackbarHandoff）
    SnackbarHost(
        SnackbarHandoff.editorHost(LocalSnackbar.current, leavingState),
        Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(top = 56.dp),
    )
    // [FINAL4] 存檔中整頁不接受點擊（不會在存檔時又打開收據檢視、再按一次完成等）
    if (locked) {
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

    val pickable = lk.accounts.values.filter { !it.archived }.sortedBy { it.sortOrder }
    if (dialog == "discard") {
        ConfirmDialog(
            title = if (editing == null) "放棄這筆？" else "放棄修改？",
            text = "剛才輸入的內容不會儲存。",
            confirmLabel = "放棄",
            onConfirm = {
                if (!locked) { // [FINAL3]
                    leaving = true
                    releaseImported() // [FINAL2]
                    popSelf() // [FINAL4]
                }
            },
            onDismiss = { dialog = "" },
        )
    }
    when (dialog) {
        "account", "from", "to" -> SelectDialog(
            title = if (dialog == "to") "轉入帳戶" else "帳戶",
            items = pickable,
            label = { "${it.name}（${AccountType.labels[it.type]}${if (it.currency != lk.base) "・" + it.currency else ""}）" },
            leading = { it.emoji },
            isSelected = { it.id == (if (dialog == "to") toAccountId else accountId) },
            onDismiss = { dialog = "" },
        ) {
            // [FINAL6] 繳信用卡帳單的預填：換轉出帳戶時，轉入卡片的金額維持帳單金額（或使用者改過的數字），
            // 轉出金額依新帳戶的幣別換算；沒有匯率就留空讓使用者輸入實際扣款金額，不拿同一個數字當別的幣別
            val keepBill = init.payBill > 0 && isTransfer && dialog != "to" && toAccount != null && toAccountId == init.toAccountId
            if (keepBill) {
                val cardAmt = when {
                    cross && toEdited -> AmountInput.evaluate(toExpr) ?: autoTo
                    cross -> autoTo
                    else -> amountCents
                }.coerceAtLeast(0L)
                if (it.currency != cur) {
                    expr = when {
                        it.currency == toCur -> billCents(cardAmt)
                        hasFxRate(it.currency, lk.rates) && hasFxRate(toCur, lk.rates) -> billCents(Fx.convert(cardAmt, toCur, it.currency, lk.rates))
                        else -> ""
                    }
                }
                toExpr = billCents(cardAmt)
            }
            if (dialog == "to") toAccountId = it.id else accountId = it.id
            toEdited = keepBill
            dialog = ""
        }
        "member" -> SelectDialog(
            title = "成員",
            items = listOf<tw.dailyledger.data.Member?>(null) + members,
            label = { it?.name ?: "不指定" },
            leading = { null },
            isSelected = { (it?.id ?: -1L) == memberId },
            onDismiss = { dialog = "" },
        ) {
            memberId = it?.id ?: -1L
            dialog = ""
        }
        "tags" -> TagPickerDialog(
            all = allTags,
            selected = tagIds,
            onToggle = { id -> tagCsv = (if (id in tagIds) tagIds - id else tagIds + id).joinToString(",") },
            onCreate = { name ->
                scope.launch {
                    val id = repo.dao.insertTag(Tag(name = name, color = SwatchColors[allTags.size % SwatchColors.size], sortOrder = allTags.size))
                    tagCsv = (tagIds + id).joinToString(",")
                }
            },
            onDismiss = { dialog = "" },
        )
        "photos" -> AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text("收據照片（最多 3 張）") },
            text = {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        photoList.forEachIndexed { i, name ->
                            // [R3B] 移除鈕放在縮圖下方、48dp 的 IconButton，不疊在縮圖上（點偏不會開成全螢幕檢視）
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                AsyncImage(
                                    model = File(repo.receiptsDir, name),
                                    contentDescription = "收據 ${i + 1}",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(80.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        // [R2B] 點縮圖開全螢幕檢視（可縮放、左右滑看其他張）；還沒存檔的照片也看得到
                                        .clickable(onClickLabel = "放大查看") {
                                            dialog = "" // 先關掉照片對話框，換頁時不會疊在檢視畫面上
                                            nav.navigate(photoViewerRoute(names = photoList, start = i))
                                        },
                                )
                                IconButton(onClick = { removePhoto(name) }) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = "移除第 ${i + 1} 張照片",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    // [R3B] 匯入中在對話框裡也看得到進度
                    if (importing > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("照片處理中…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else if (photoList.isEmpty()) {
                        Text("還沒有照片", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // [R3B] 移除後的提示列放在對話框裡（放在畫面上會被對話框蓋住、按不到）
                    removedPhoto?.let {
                        Snackbar(
                            action = {
                                TextButton(
                                    onClick = { undoRemovePhoto() },
                                    colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor),
                                ) { Text("復原") }
                            },
                            modifier = Modifier
                                .padding(top = 12.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        ) { Text("已移除照片") }
                    }
                }
            },
            confirmButton = {
                Row {
                    if (photoList.size < 3) {
                        TextButton(onClick = { cameraPermission.launch(Manifest.permission.CAMERA) }) { Text("拍照") }
                        TextButton(onClick = {
                            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }) { Text("從相簿") }
                    }
                    TextButton(onClick = { dialog = "" }) { Text("完成") }
                }
            },
        )
    }
}

@Composable
private fun AccountCard(label: String, name: String, currency: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .clickable(onClick = onClick)
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        currency?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
    }
}

@Composable
fun Pill(
    text: String,
    selected: Boolean = false,
    icon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    // [G2] true 時版面至少 48dp 高（膠囊外觀不變、置中），給版面不擠的地方用；記帳頁維持原本高度
    minTouch: Boolean = false,
    onClick: () -> Unit,
) {
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .then(if (minTouch) Modifier.minimumInteractiveComponentSize() else Modifier)
            .clip(RoundedCornerShape(50))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (selected) Modifier.semantics { this.selected = true } else Modifier)
            .padding(start = if (icon != null) 10.dp else 12.dp, end = if (trailingIcon != null) 6.dp else 12.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, color = fg)
        if (trailingIcon != null) Icon(trailingIcon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun TagPickerDialog(all: List<Tag>, selected: List<Long>, onToggle: (Long) -> Unit, onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("標籤") },
        text = {
            Column {
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(all, key = { it.id }) { t ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onToggle(t.id) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = t.id in selected, onCheckedChange = { onToggle(t.id) })
                            TagChip(t)
                        }
                    }
                }
                if (all.isEmpty()) Text("還沒有標籤，在下面新增一個", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        // [R2D] 標籤名稱不含開頭的 #；字數上限跟管理頁一樣（NAME_MAX）
                        onValueChange = { newName = stripTagHash(it).take(NAME_MAX) },
                        placeholder = { Text("新標籤名稱") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        if (newName.isNotBlank()) {
                            // [R2D] 已有同名標籤：直接勾選那一個，不重複新增
                            val same = all.firstOrNull { sameTagName(it.name, newName) }
                            if (same == null) onCreate(newName.trim()) else if (same.id !in selected) onToggle(same.id)
                            newName = ""
                        }
                    }) { Text("新增") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

private fun editorDateLabel(d: LocalDate): String {
    val today = LocalDate.now()
    return when (d) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> if (d.year == today.year) "${d.monthValue}/${d.dayOfMonth}" else "${d.year}/${d.monthValue}/${d.dayOfMonth}"
    }
}

@Composable
fun Keypad(
    dateLabel: String,
    doneLabel: String,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onDate: () -> Unit,
    onDone: () -> Unit,
) {
    val rows = listOf(
        listOf("7", "8", "9", "date"),
        listOf("4", "5", "6", "+"),
        listOf("1", "2", "3", "-"),
        listOf(".", "0", "back", "done"),
    )
    val keyBg = MaterialTheme.colorScheme.surfaceVariant
    val doneBg = headerColor()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { k ->
                    val label = when (k) {
                        "date" -> "日期 $dateLabel"
                        "back" -> "退格"
                        "done" -> doneLabel
                        "+" -> "加"
                        "-" -> "減"
                        "." -> "小數點"
                        else -> k
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(50.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (k == "done") doneBg else keyBg)
                            .clearAndSetSemantics { contentDescription = label; role = Role.Button }
                            .clickable {
                                when (k) {
                                    "date" -> onDate()
                                    "back" -> onBackspace()
                                    "done" -> onDone()
                                    else -> onKey(k[0])
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        when (k) {
                            "date" -> Row(verticalAlignment = Alignment.CenterVertically) {
                                if (dateLabel.length <= 5) {
                                    Icon(Icons.Filled.DateRange, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(dateLabel, style = MaterialTheme.typography.labelLarge)
                            }
                            "back" -> Icon(BackspaceIcon, contentDescription = null, modifier = Modifier.size(22.dp))
                            "done" -> Text(doneLabel, color = onHeaderColor(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            else -> Text(k, fontSize = 22.sp)
                        }
                    }
                }
            }
        }
    }
}

/** [FINAL4] 記帳頁的 back stack entry 被移除（不是轉向、不是 App 被系統關掉）時，取消這次匯入照片的登記 */
private class PendingPhotoReleaser : ViewModel() {
    var release: (() -> Unit)? = null
    // [FINAL5] 存檔中／已存好：放在 ViewModel 裡，畫面重建（轉向）後仍然記得
    var saving by mutableStateOf(false)
    var saved by mutableStateOf(false)
    override fun onCleared() {
        release?.invoke()
        release = null
    }
}

// [R3B] 金額輸入只在「顯示」時加千分位：算式依 +／- 切段，每段的整數部分加逗號，小數部分（含打到一半的「12.」）照原樣。
// state 仍存原字串（AmountInput 用的就是原字串）。
internal fun groupAmountExpr(expr: String): String {
    val out = StringBuilder()
    val num = StringBuilder()
    fun flush() {
        if (num.isEmpty()) return
        val s = num.toString()
        val whole = s.substringBefore('.')
        val grouped = if (whole.length > 3 && whole.all { it.isDigit() }) whole.reversed().chunked(3).joinToString(",").reversed() else whole
        out.append(grouped)
        if ('.' in s) out.append('.').append(s.substringAfter('.'))
        num.setLength(0)
    }
    for (c in expr) {
        if (AmountInput.isOp(c)) {
            flush()
            out.append(c)
        } else {
            num.append(c)
        }
    }
    flush()
    return out.toString()
}

// [R3B] 有算式時在金額下方用小字即時顯示結果「= 1,235」（按「=」或完成之前就看得到會存多少）
@Composable
private fun ExprResultLine(expr: String, prefix: String) {
    if (!AmountInput.hasOperator(expr)) return
    val v = AmountInput.evaluate(expr) ?: return
    Text(
        "= " + (if (v < 0) "-" else "") + prefix + groupAmountExpr(AmountInput.fromCents(kotlin.math.abs(v))),
        style = MaterialTheme.typography.bodyMedium,
        color = if (v < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
    )
}

/**
 * [R3D] 信用卡帳單「繳這期」的記帳頁初值：轉帳，from（扣款帳戶；0 或已停用就空白）→ card，金額 bill（卡片幣別，分）。
 * 扣款帳戶幣別跟卡片不同時：轉入卡片的金額固定是帳單金額，轉出金額先用目前匯率換算（使用者可以改成實際扣款金額）。
 */
private suspend fun payBillInit(
    repo: tw.dailyledger.Repo,
    accounts: List<tw.dailyledger.data.Account>,
    type: Int,
    day: Long,
    from: Long,
    card: Long,
    bill: Long,
): EditorInit {
    val fromAcc = accounts.firstOrNull { it.id == from }
    val cardAcc = repo.dao.account(card)
    // [FINAL6] 還沒有扣款帳戶時，記帳頁把轉出金額當本位幣：用本位幣當暫定的轉出幣別，卡片是外幣時轉入金額一樣固定是帳單金額
    val fromCur = fromAcc?.currency ?: repo.settings.baseCurrency.value
    val cross = cardAcc != null && fromCur != cardAcc.currency
    val rates = repo.rates.value
    val out = when {
        !cross -> bill
        // [FINAL6] 沒有匯率就不猜轉出金額（留空），不把同一個數字當成另一個幣別
        hasFxRate(cardAcc!!.currency, rates) && hasFxRate(fromCur, rates) -> Fx.convert(bill, cardAcc.currency, fromCur, rates)
        else -> 0L
    }
    return EditorInit(
        null, emptyList(), type, day, fromAcc?.id ?: 0L, card, null,
        out.takeIf { it > 0 }, if (cross && bill > 0) bill else null, "", null, "", false, null,
        payBill = if (cardAcc != null) bill.coerceAtLeast(0L) else 0L, // [FINAL6]
    )
}

/** [FINAL6] 有沒有這個幣別的匯率（Fx.convert 找不到匯率時會原數字照搬，換算前先確認） */
private fun hasFxRate(currency: String, rates: Map<String, Double>): Boolean = currency == "TWD" || rates.containsKey(currency)

/** [FINAL6] 金額（分）→ 記帳頁的輸入字串；0 以下留空 */
private fun billCents(cents: Long): String = if (cents > 0) AmountInput.fromCents(cents) else ""
