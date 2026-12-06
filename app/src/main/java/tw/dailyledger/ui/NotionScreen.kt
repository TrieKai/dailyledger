package tw.dailyledger.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.foundation.clickable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.os.Build // [R3E]
import kotlinx.coroutines.CancellationException // [R3E]
import kotlinx.coroutines.Dispatchers // [R3E]
import kotlinx.coroutines.flow.MutableStateFlow // [R3E]
import kotlinx.coroutines.launch
import tw.dailyledger.notion.InboxSchema
import tw.dailyledger.notion.NotionSync
import tw.dailyledger.notion.NotionTarget
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 給 ChatGPT 的說明：貼到 ChatGPT 的「自訂指令」；db 是實際連結的資料庫名稱 */
private fun chatgptInstruction(db: String) =
    "我說要記帳或管理固定收支時，先判斷是單筆、固定收支或排程管理，再寫入我的 Notion「$db」。" +
        "「已匯入」留空，由日常帳本 App 同步後填寫。" +
        "記帳或建立排程時，「名稱」寫品項，「金額」填數字，「類型」選支出或收入。\n\n" +
        "單筆記帳（例如「今天午餐 120 現金」）：填交易日（台灣時間），「操作」「頻率」留空。「分類」「帳戶」我有講才填。\n\n" +
        "只要我要求按週期記帳，例如「每個月25號 收入52000」或「每週一支出500」，就是固定收支。" +
        "只補記某一期時，依單筆記帳處理。固定收支的資料齊全時，現在新增一列固定收支設定。" +
        "在「操作」選「固定收支」，「頻率」選對應選項（例如「每月」「每週」）。若只說每月收入，可命名「每月固定收入」。" +
        "「帳戶」填日常帳本裡的完整名稱，「日期」填首次記帳日。知道週期和付款日就以台灣時間算出下一個符合的日期；" +
        "若我說這期已經記過，就從下一期開始。金額、帳戶或首次記帳日不明確時先問我；要從過去開始也先確認是否補記。" +
        "日常帳本 App 負責每期記帳。請勿為同一週期建立 ChatGPT 任務、Notion 自動化或另外新增單筆帳。\n\n" +
        "暫停或恢復固定收支（例如「暫停停車月費」）。新增一列，在「操作」選「暫停固定收支」或「恢復固定收支」，" +
        "「名稱」填 App 裡的排程全名；「金額」和「日期」留空。有同名排程時可填「類型」「帳戶」或「頻率」辨識。" +
        "名稱不清楚時先問我。若收件匣缺少欄位或操作選項，請提醒我到 App 按「立即同步」。\n\n" +
        "收到 Notion 新增成功的結果後，回我該列的連結和「已送出，待 App 同步」。" +
        "若尚未寫入，直接說明需要補的資料或寫入失敗的原因；等 App 的「匯入結果」確認後，才回報固定收支已建立。"

/** [R3E] 設定步驟或立即同步進行中（放在畫面外：離開再回來也看得到，不會重按而建立兩個收件匣） */
private val notionBusy = MutableStateFlow(false)

@Composable
fun NotionScreen() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val repo = LocalRepo.current // [R3E] 一定要做完的工作放在 App 層的 repo.scope，離開這頁也會做完
    val app = context.applicationContext
    val st by NotionSync.state.collectAsStateWithLifecycle()
    var tokenInput by remember { mutableStateOf("") }
    val busy by notionBusy.collectAsStateWithLifecycle() // [R3E]
    var error by remember { mutableStateOf("") }
    var targets by remember { mutableStateOf<List<NotionTarget>?>(null) }
    var confirm by remember { mutableStateOf<NotionTarget?>(null) }
    var unlinkAsk by remember { mutableStateOf(false) }
    var changeKeyAsk by remember { mutableStateOf(false) } // [R3E] 「換一個金鑰」先確認
    // [R2B] null = 還沒手動展開／收合：同步成功過就收合，否則展開
    var guideOpen by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var rulesOpen by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val showGuide = guideOpen ?: (st.lastSync == 0L)
    val showRules = rulesOpen ?: (st.lastSync == 0L)

    fun toast(s: String) = UiMessages.show(s, long = true)
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    // [R3E] 在 repo.scope（主執行緒）跑：離開這頁也會做完，結果用提示列告知；
    // 取消不當成失敗（不寫錯誤、不跳提示），錯誤一律轉成白話中文
    fun work(block: suspend () -> Unit) {
        if (!notionBusy.compareAndSet(false, true)) return
        error = ""
        repo.scope.launch(Dispatchers.Main) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = NotionSync.reason(e)
                error = msg
                // 錯誤文字在列表上方，捲動後看不到；提示列不受捲動影響，TalkBack 也會唸
                toast(msg)
            } finally {
                notionBusy.value = false
            }
        }
    }
    fun loadTargets() = work { targets = NotionSync.targets(app) }

    // [R3E] 進到第 2 步自動載入一次；別的工作還在跑時等它做完再載入，失敗不會一直重試
    var autoLoaded by remember(st.hasToken) { mutableStateOf(false) }
    LaunchedEffect(st.hasToken, st.linked, busy) {
        if (!busy && !autoLoaded && st.hasToken && !st.linked && targets == null) {
            autoLoaded = true
            loadTargets()
        }
    }

    // 已連結時用實際連結的資料庫名稱（可能是使用者自己已有的資料庫，不一定叫「記帳收件匣」）
    val dbName = if (st.linked) st.title.ifBlank { InboxSchema.DB_TITLE } else InboxSchema.DB_TITLE

    SubScreen(title = "ChatGPT 記帳（Notion）") { padding ->
        LazyColumn(
            Modifier.padding(padding).consumeWindowInsets(padding).imePadding(),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            item {
                Text(
                    "在 ChatGPT 說「今天午餐 120」，ChatGPT 會寫進你 Notion 的「$dbName」，" +
                        "日常帳本打開時、或在背景約每 15 分鐘匯入一次，匯入的紀錄會加上 #ChatGPT 標籤。",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
            // 第 1 步的錯誤直接顯示在金鑰欄位下方，這裡就不重複
            if (error.isNotBlank() && st.hasToken) {
                item {
                    Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }

            when {
                // ---------- 第 1 步：貼上金鑰 ----------
                !st.hasToken -> {
                    item { SectionTitle("第 1 步：建立 Notion 金鑰") }
                    item {
                        Text(
                            "1. 在 Notion 的整合設定頁新增一個內部整合（integration），名稱例如「日常帳本」。\n" +
                                "2. 權限勾選「讀取內容」「更新內容」「插入內容」。\n" +
                                "3. 複製它的金鑰（ntn_ 開頭），回到這裡貼上。\n" +
                                "4. 到你要放收件匣的 Notion 頁面，右上角「⋯ → 連結（Connections）」加入這個整合。",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    item {
                        Text(
                            "金鑰只存在這支手機、只用來連 Notion，不會寫進備份檔，也不會進 Google 雲端備份。", // [R2B] 照實說明
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                        )
                    }
                    item {
                        TextButton(onClick = { open("https://www.notion.so/profile/integrations") }, modifier = Modifier.padding(horizontal = 8.dp)) {
                            Text("開啟 Notion 整合設定頁")
                        }
                    }
                    item {
                        OutlinedTextField(
                            value = tokenInput,
                            onValueChange = { tokenInput = it.trim().take(200); error = "" },
                            label = { Text("Notion 金鑰") },
                            singleLine = true,
                            isError = error.isNotBlank(),
                            supportingText = if (error.isNotBlank()) { { Text(error) } } else null,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        )
                    }
                    item {
                        Row(Modifier.padding(horizontal = 8.dp)) {
                            TextButton(onClick = { tokenInput = clipboard.getText()?.text?.trim().orEmpty().take(200); error = "" }) { Text("從剪貼簿貼上") }
                            Spacer(Modifier.weight(1f))
                            Button(enabled = tokenInput.isNotBlank() && !busy, onClick = {
                                val input = tokenInput
                                work {
                                    val ws = NotionSync.setToken(app, input)
                                    tokenInput = ""
                                    toast(if (ws.isNotBlank()) "已連上 Notion：$ws" else "已連上 Notion")
                                    targets = NotionSync.targets(app)
                                }
                            }) {
                                // [R2B] 回饋放在剛按的按鈕上（鍵盤開著時看不到清單最上方的進度條）
                                if (busy) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(if (busy) "連線中…" else "下一步")
                            }
                        }
                    }
                }

                // ---------- 第 2 步：選資料庫或頁面 ----------
                !st.linked -> {
                    item { SectionTitle("第 2 步：選擇收件匣位置") }
                    val list = targets.orEmpty()
                    val sources = list.filter { it.isDataSource }
                    val pages = list.filter { !it.isDataSource }
                    if (targets != null && list.isEmpty()) {
                        item {
                            Text(
                                "找不到分享給這個整合的頁面。請到 Notion 頁面右上角「⋯ → 連結（Connections）」加入你的整合，再按「重新整理」。",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                    }
                    if (pages.isNotEmpty()) {
                        item { Text("在這個頁面底下建立「${InboxSchema.DB_TITLE}」（建議）", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 16.dp, top = 8.dp)) }
                        items(pages, key = { "p" + it.id }) { t -> SettingRow(DescriptionIcon, t.title, "點一下建立收件匣") { if (!busy) confirm = t } } // [R3E] 進行中不再開確認框
                    }
                    if (sources.isNotEmpty()) {
                        item { Text("或使用已有的資料庫", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 16.dp, top = 8.dp)) }
                        items(sources, key = { "d" + it.id }) { t ->
                            SettingRow(Icons.Filled.List, t.title, if (t.ready) "可以直接使用" else "會補上缺少的欄位（不會刪改原有欄位）") { if (!busy) confirm = t } // [R3E]
                        }
                    }
                    item {
                        Row(Modifier.padding(horizontal = 8.dp)) {
                            TextButton(enabled = !busy, onClick = { loadTargets() }) { Text("重新整理") } // [R3E] 進行中停用
                            Spacer(Modifier.weight(1f))
                            TextButton(enabled = !busy, onClick = { changeKeyAsk = true }) { Text("換一個金鑰") } // [R3E] 先確認，不直接刪金鑰
                        }
                    }
                }

                // ---------- 已連結 ----------
                else -> {
                    item { SectionTitle("狀態") }
                    item {
                        // 只顯示上次「成功」同步的時間；失敗原因另外用紅字列在下面
                        val time = when {
                            st.lastSync > 0 -> "上次成功同步：" + SimpleDateFormat("M/d HH:mm", Locale.TAIWAN).format(Date(st.lastSync))
                            st.failed -> "還沒同步成功過"
                            else -> "還沒同步"
                        }
                        val subtitle = if (!st.failed && st.message.isNotBlank()) "$time・${st.message}" else time
                        SettingRow(if (st.failed) Icons.Filled.Warning else Icons.Filled.CheckCircle, "已連結「${st.title}」", subtitle)
                    }
                    if (st.failed && st.message.isNotBlank()) {
                        item {
                            Text(
                                if (st.message.startsWith("同步失敗")) st.message else "同步失敗：${st.message}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .padding(horizontal = 16.dp)
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                    if (st.authFailed) {
                        // [R2B] 只換金鑰：保留已連結的收件匣和同步紀錄，不用回到第 1 步重新選收件匣
                        item {
                            OutlinedTextField(
                                value = tokenInput,
                                onValueChange = { tokenInput = it.trim().take(200); error = "" },
                                label = { Text("新的 Notion 金鑰") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                            )
                        }
                        item {
                            Row(Modifier.padding(horizontal = 8.dp)) {
                                TextButton(onClick = { tokenInput = clipboard.getText()?.text?.trim().orEmpty().take(200); error = "" }) { Text("從剪貼簿貼上") }
                                Spacer(Modifier.weight(1f))
                                Button(enabled = tokenInput.isNotBlank() && !busy, onClick = {
                                    val input = tokenInput
                                    work {
                                        NotionSync.replaceToken(app, input)
                                        tokenInput = ""
                                        toast("已更新金鑰")
                                        NotionSync.sync(app, background = false)
                                    }
                                }) {
                                    if (busy) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(if (busy) "確認中…" else "更新金鑰")
                                }
                            }
                        }
                    }
                    item {
                        Row(Modifier.padding(horizontal = 8.dp)) {
                            // [R3E] 在 repo.scope 跑：中途離開這頁也會同步完，不會被記成「同步失敗」；
                            // 提示列一律顯示同步結果（含「m 筆無法匯入」）
                            Button(enabled = !st.syncing && !busy, onClick = {
                                if (notionBusy.compareAndSet(false, true)) {
                                    repo.scope.launch(Dispatchers.Main) {
                                        try {
                                            NotionSync.sync(app, background = false)
                                            val s = NotionSync.state.value
                                            if (s.message.isNotBlank()) {
                                                toast(if (s.failed && !s.message.startsWith("同步失敗")) "同步失敗：${s.message}" else s.message)
                                            }
                                        } finally {
                                            notionBusy.value = false
                                        }
                                    }
                                }
                            }) { Text(if (st.syncing || busy) "同步中…" else "立即同步") }
                            Spacer(Modifier.width(8.dp))
                            NotionSync.databaseUrl()?.let { url -> OutlinedButton(onClick = { open(url) }) { Text("在 Notion 開啟") } }
                        }
                    }
                    // [R2B] 第一次同步成功後，說明與匯入規則預設收合，畫面上方只留狀態和常用按鈕
                    item {
                        ExpandRow("接著在 ChatGPT 設定", showGuide) { guideOpen = !showGuide }
                    }
                    if (showGuide) {
                        item {
                            Text(
                                "• 確認 ChatGPT 已連上 Notion，並能存取放「$dbName」的那個頁面。ChatGPT 要自己連 Notion，這裡貼的 Notion 金鑰只給日常帳本用。\n" +
                                    "• 複製下面這段，貼到 ChatGPT 的「自訂指令」，或跟 ChatGPT 說「請記住：」再貼上。\n" +
                                    "• 試記一筆後，回來按「立即同步」確認。同步也會為這個收件匣補上固定收支要用的「操作」和「頻率」欄位。",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                        item {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                            ) { Text(chatgptInstruction(dbName), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp)) }
                        }
                        item {
                            TextButton(onClick = {
                                clipboard.setText(AnnotatedString(chatgptInstruction(dbName)))
                                // [R3E] Android 13 以上系統會自己顯示剪貼簿提示，不重複
                                if (Build.VERSION.SDK_INT < 33) UiMessages.show("已複製")
                            }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("複製說明") }
                        }
                    }
                    item { ExpandRow("匯入規則", showRules) { rulesOpen = !showRules } }
                    if (showRules) item {
                        Text(
                            "• 只處理「已匯入」未勾選的列，結果會寫回「匯入結果」。修正失敗的列後，取消勾選即可重試。\n" +
                                "• 單筆記帳的「操作」「頻率」留空，帳戶空白時會嘗試從名稱辨識，或使用最近一次的帳戶。修改或刪除 Notion 的單筆帳會同步回 App。\n" +
                                "• 建立固定收支時，選「固定收支」與頻率，填首次記帳日和帳戶全名。\n" +
                                "• 暫停或恢復時，選對應的操作並填固定收支全名。暫停會保留已產生的紀錄，恢復從今天起繼續記帳。\n" +
                                "• 單筆帳與固定收支都匯入目前選擇的帳本。",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    item {
                        TextButton(onClick = { unlinkAsk = true }, modifier = Modifier.padding(8.dp)) {
                            Text("解除連結", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    confirm?.let { t ->
        ConfirmDialog(
            title = if (t.isDataSource) "使用「${t.title}」" else "建立收件匣",
            text = if (t.isDataSource) {
                "會從這個資料庫匯入「已匯入」沒勾的資料列${if (t.ready) "" else "，並補上缺少的欄位"}。"
            } else {
                "會在 Notion 頁面「${t.title}」底下建立「${InboxSchema.DB_TITLE}」資料庫。"
            },
            confirmLabel = if (t.isDataSource) "使用" else "建立",
            destructive = false,
            onConfirm = {
                confirm = null
                work {
                    if (t.isDataSource) NotionSync.useDataSource(app, t.id) else NotionSync.createInbox(app, t.id)
                    toast("已連結「${NotionSync.state.value.title}」")
                    NotionSync.sync(app, background = false)
                }
            },
            onDismiss = { confirm = null },
        )
    }
    if (unlinkAsk) {
        ConfirmDialog(
            title = "解除連結",
            text = "會刪除手機上的 Notion 金鑰並停止匯入。已匯入的紀錄會保留，Notion 裡的資料也不會動。",
            confirmLabel = "解除",
            onConfirm = {
                unlinkAsk = false
                NotionSync.unlink(context)
                targets = null
            },
            onDismiss = { unlinkAsk = false },
        )
    }
    // [R3E] 換金鑰會刪掉手機上的金鑰：先確認（不是刪資料，用一般主色）
    if (changeKeyAsk) {
        ConfirmDialog(
            title = "換一個金鑰？",
            text = "目前的金鑰會從這支手機刪除，回到第 1 步重新貼上新的金鑰。Notion 裡的資料不會動。",
            confirmLabel = "換金鑰",
            destructive = false,
            onConfirm = {
                changeKeyAsk = false
                NotionSync.unlink(app)
                targets = null
                error = ""
            },
            onDismiss = { changeKeyAsk = false },
        )
    }
}

/** [R2B] 可展開／收合的分組標題（樣式同 SectionTitle）；讀螢幕會唸「已展開／已收合」 */
@Composable
private fun ExpandRow(title: String, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = if (expanded) "收合" else "展開", onClick = onToggle)
            .semantics { stateDescription = if (expanded) "已展開" else "已收合" }
            .padding(start = 16.dp, end = 12.dp, top = 8.dp),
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
