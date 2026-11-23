package tw.dailyledger.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import tw.dailyledger.BookDeletePlan
import tw.dailyledger.bookDeletePlan
import tw.dailyledger.data.Book
import tw.dailyledger.data.Category
import tw.dailyledger.data.EntryType
import tw.dailyledger.data.Member
import tw.dailyledger.data.Tag

/** 分類、標籤、帳本、成員名稱的字數上限（記帳頁快速新增標籤也用這個） */
internal const val NAME_MAX = 16

/** [R2D] 標籤名稱本身不含開頭的「#」（畫面上會自己加），輸入或舊資料裡的 # 都去掉 */
internal fun stripTagHash(s: String): String = s.trimStart().trimStart('#', '＃')

/** [R2D] 比對名稱是否重複：去掉前後空白、不分大小寫 */
private fun nameKey(s: String): String = s.trim().lowercase()

/** [R2D] 標籤是否同名（不管有沒有 #） */
internal fun sameTagName(a: String, b: String): Boolean = nameKey(stripTagHash(a)) == nameKey(stripTagHash(b))

/** 名稱＋圖示＋顏色的通用編輯框 */
@Composable
private fun ItemDialog(
    title: String,
    name: String,
    emoji: String?,
    color: Long?,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    // [R2D] 標籤：名稱前面固定顯示「#」，輸入的 # 會去掉
    isTag: Boolean = false,
    // [R2D] 同一層已有同名項目時回傳說明（例如「已有同名標籤」），這時不能儲存
    duplicateText: (String) -> String? = { null },
    extra: @Composable ColumnScope.() -> Unit = {},
    // [R3F] 呼叫端自己管的欄位（隱藏、所屬大類別）有沒有改過
    extraDirty: Boolean = false,
    onSave: (name: String, emoji: String, color: Long) -> Unit,
) {
    fun clean(s: String) = if (isTag) stripTagHash(s) else s
    var n by remember { mutableStateOf(clean(name)) }
    var e by remember { mutableStateOf(emoji.orEmpty()) }
    var c by remember { mutableLongStateOf(color ?: SwatchColors[0]) }
    var picking by remember { mutableStateOf(false) }
    // 防連按：按一次「儲存」就停用
    var saving by remember { mutableStateOf(false) }
    val dup = duplicateText(n.trim())
    // [R3F] 改過內容後點外面或按返回：先問「放棄變更？」（跟排序對話框一樣）；「取消」按鈕維持直接關
    val dirty = extraDirty || n != clean(name) || e != emoji.orEmpty() || (color != null && c != color)
    var confirmDiscard by remember { mutableStateOf(false) }
    if (picking) EmojiPickerDialog(e, onDismiss = { picking = false }) { e = it; picking = false }
    AlertDialog(
        onDismissRequest = { if (dirty) confirmDiscard = true else onDismiss() },
        title = { Text(title) },
        text = {
            // [R3F] 內容可以捲動：大字級、橫向或鍵盤打開時，下方的「所屬大類別」「隱藏」不會被裁掉
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    n, { n = clean(it).take(NAME_MAX) },
                    label = { Text("名稱") },
                    singleLine = true,
                    prefix = if (isTag) { { Text("#") } } else null,
                    isError = dup != null,
                    supportingText = { Text(dup ?: "${n.length}/$NAME_MAX") },
                )
                if (emoji != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { picking = true }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Badge(e.ifBlank { "🏷️" }, if (color != null) c else 0xFF9E9E9E, 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("換圖示", color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (color != null) {
                    Spacer(Modifier.height(4.dp))
                    ColorPickerRow(c, contentPadding = PaddingValues(vertical = 8.dp)) { c = it }
                }
                extra()
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!saving) {
                        saving = true
                        onSave(n.trim(), e.trim(), c)
                    }
                },
                enabled = n.isNotBlank() && dup == null && !saving,
            ) { Text("儲存") }
        },
        dismissButton = {
            Row {
                onDelete?.let { TextButton(onClick = it) { Text("刪除", color = MaterialTheme.colorScheme.error) } }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
    // [R3F] 疊在編輯框上面
    if (confirmDiscard) {
        ConfirmDialog(
            title = "放棄變更？",
            text = "剛才的修改不會儲存。",
            confirmLabel = "放棄",
            onConfirm = {
                confirmDiscard = false
                onDismiss()
            },
            onDismiss = { confirmDiscard = false },
        )
    }
}

@Composable
fun CategoriesScreen() {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val categories by rememberFlow(emptyList<Category>()) { repo.dao.categories() }
    var type by rememberSaveable { mutableIntStateOf(EntryType.EXPENSE) }
    // editing: Triple(分類或 null, parentId, 是否顯示)
    var editing by remember { mutableStateOf<Pair<Category?, Long?>?>(null) }
    var deleting by remember { mutableStateOf<Category?>(null) }
    var ordering by remember { mutableStateOf<Pair<String, List<Category>>?>(null) }
    val tops = categories.filter { it.type == type && it.parentId == null }

    SubScreen(
        title = "分類",
        actions = {
            SegmentToggle(listOf("支出", "收入"), type, onSelect = { type = it })
            // [R3F] 大類別排序跟標籤、帳本、成員一樣放在標題列（圖示按鈕，長按有說明）
            if (tops.size >= 2) HeaderIcon(SwapVertIcon, "大類別排序") { ordering = "大類別排序" to tops } else Spacer(Modifier.width(8.dp))
        },
        fab = { AddFab("新增大類別") { editing = null to null; editing = Pair(null, null) } },
    ) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Text(
                    "點分類可以修改或刪除；大類別右邊的「更多」可以新增子類別、調整子類別順序。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            tops.forEach { top ->
                // 子類別排序放在大類別這一列（2 個以上才顯示），不放在編輯框裡，免得編輯到一半被丟掉
                val children = categories.filter { it.parentId == top.id }
                item(key = top.id) {
                    // [R3F] 每列只留一個「更多」按鈕，新增子類別、子類別排序收進選單，名稱比按鈕醒目
                    var menu by remember { mutableStateOf(false) }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { editing = top to top.parentId }
                            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CategoryBadge(top)
                        Spacer(Modifier.width(12.dp))
                        Text(top.name + if (top.archived) "（隱藏）" else "", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "「${top.name}」更多動作", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("新增子類別") },
                                    leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        editing = null to top.id
                                    },
                                )
                                if (children.size >= 2) {
                                    DropdownMenuItem(
                                        text = { Text("子類別排序") },
                                        leadingIcon = { Icon(SwapVertIcon, contentDescription = null) },
                                        onClick = {
                                            menu = false
                                            ordering = "「${top.name}」子類別排序" to children
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                items(children, key = { it.id }) { c ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            // [R2D] 觸控高度至少 48dp
                            .heightIn(min = 48.dp)
                            .clickable { editing = c to c.parentId }
                            .padding(start = 56.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CategoryBadge(c, size = 30.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(c.name + if (c.archived) "（隱藏）" else "", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }

    editing?.let { (cat, parentId) ->
        var archived by remember(cat) { mutableStateOf(cat?.archived ?: false) }
        // [R2D] 子類別可以改到同類型的別的大類別底下（紀錄掛在子類別上，會一起移過去）
        var parentSel by remember(cat, parentId) { mutableStateOf(parentId) }
        var pickingParent by remember(cat) { mutableStateOf(false) }
        val parent = parentId?.let { pid -> categories.firstOrNull { it.id == pid } }
        val catType = cat?.type ?: type
        ItemDialog(
            title = when {
                cat != null -> "編輯分類"
                parent != null -> "新增「${parent.name}」的子類別"
                else -> if (type == EntryType.INCOME) "新增收入大類別" else "新增支出大類別" // [R3F] 寫明是支出還是收入
            },
            name = cat?.name.orEmpty(),
            emoji = cat?.emoji ?: parent?.emoji ?: "🏷️",
            color = cat?.color ?: parent?.color ?: SwatchColors[tops.size % SwatchColors.size],
            onDismiss = { editing = null },
            // [R2D] 刪除確認框疊在編輯框上面：按「取消」回到編輯框，沒存的修改還在
            onDelete = cat?.let { c -> { deleting = c } },
            extraDirty = cat != null && (archived != cat.archived || parentSel != cat.parentId), // [R3F]
            // [R2D] 同類型、同一層（同一個大類別底下）不能同名
            duplicateText = { nm ->
                val key = nameKey(nm)
                // [FINAL] 名稱和所屬大類別都沒改時不檢查：舊資料本來就同名的，換顏色、圖示或勾「隱藏」照樣可以存
                val unchanged = cat != null && key == nameKey(cat.name) && parentSel == cat.parentId
                val clash = !unchanged && key.isNotEmpty() && categories.any {
                    it.id != cat?.id && it.type == catType && it.parentId == parentSel && nameKey(it.name) == key
                }
                when {
                    !clash -> null
                    parentSel == null -> "已有同名的大類別"
                    else -> "這個大類別底下已有同名的子類別"
                }
            },
            extra = {
                if (cat != null && cat.parentId != null) {
                    // [R2D] 所屬大類別：點了換到別的大類別底下
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(onClickLabel = "更換所屬大類別") { pickingParent = true },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("所屬大類別", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(
                            categories.firstOrNull { it.id == parentSel }?.name.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (cat != null) {
                    // 整列可點（48dp），讀螢幕軟體唸「隱藏（記帳時不顯示），核取方塊，已勾選」
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(value = archived, role = Role.Checkbox, onValueChange = { archived = it }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(archived, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Text("隱藏（記帳時不顯示）")
                    }
                }
            },
        ) { n, e, c ->
            scope.launch {
                if (cat == null) {
                    val siblings = categories.count { it.parentId == parentId && it.type == type }
                    repo.dao.insertCategory(Category(name = n, emoji = e.ifBlank { "🏷️" }, color = c, type = type, parentId = parentId, sortOrder = siblings))
                } else {
                    // [R2D] 換了大類別：排到新大類別底下的最後面
                    val moved = parentSel != cat.parentId
                    val order = if (moved) categories.count { it.parentId == parentSel && it.type == cat.type } else cat.sortOrder
                    repo.dao.updateCategory(
                        cat.copy(name = n, emoji = e.ifBlank { cat.emoji }, color = c, archived = archived, parentId = parentSel, sortOrder = order),
                    )
                }
            }
            editing = null
        }
        if (pickingParent) {
            SelectDialog(
                title = "所屬大類別",
                items = categories.filter { it.type == catType && it.parentId == null },
                label = { it.name + if (it.archived) "（隱藏）" else "" },
                leading = { it.emoji },
                isSelected = { it.id == parentSel },
                onDismiss = { pickingParent = false },
            ) {
                parentSel = it.id
                pickingParent = false
            }
        }
    }
    ordering?.let { (title, list) ->
        ReorderDialog(
            title,
            list.map { ReorderItem(it.id, it.name, it.emoji, it.color) },
            onDismiss = { ordering = null },
        ) { ids -> scope.launch { repo.reorder(ids, repo.dao::setCategoryOrder) } }
    }
    deleting?.let { c ->
        // [R2D] 先查會影響幾筆紀錄，寫進確認框
        val childIds = categories.filter { it.parentId == c.id }.map { it.id }
        var count by remember(c.id) { mutableStateOf<Int?>(null) }
        var plans by remember(c.id) { mutableIntStateOf(0) } // [FINAL3]
        var budgets by remember(c.id) { mutableIntStateOf(0) }
        LaunchedEffect(c.id) {
            val ids = listOf(c.id) + childIds
            plans = repo.dao.countPlansOfCategories(ids)
            budgets = repo.dao.countBudgetsOfCategories(ids)
            count = repo.dao.countEntriesOfCategories(ids)
        }
        val parentName = c.parentId?.let { pid -> categories.firstOrNull { it.id == pid }?.name } ?: "大類別"
        count?.let { n ->
            ConfirmDialog(
                "刪除「${c.name}」？",
                categoryDeleteText(c, childIds.size, n, parentName, plans, budgets),
                onConfirm = {
                    editing = null
                    // [R3F] 刪完用提示列說結果（跟刪除帳本一樣）；一定要做完，放在 repo.scope
                    repo.scope.launch {
                        repo.deleteCategory(c)
                        UiMessages.show(
                            "已刪除" + (if (c.parentId == null) "分類" else "子類別") + "「${c.name}」" + when {
                                n == 0 -> ""
                                c.parentId == null -> "，$n 筆紀錄改為未分類"
                                else -> "，$n 筆紀錄歸到「$parentName」"
                            },
                        )
                    }
                },
                onDismiss = { deleting = null },
            )
        }
    }
}

/** [R2D] 刪除分類確認框的說明：寫出會影響的紀錄筆數，並提醒可以改用「隱藏」 */
private fun categoryDeleteText(c: Category, children: Int, entries: Int, parentName: String, plans: Int = 0, budgets: Int = 0): String = buildString {
    if (c.parentId == null) {
        if (children > 0) append("底下 $children 個子類別會一起刪除。")
        append(
            when {
                entries == 0 -> "目前沒有紀錄。"
                children > 0 -> "這些分類的 $entries 筆紀錄會變成「未分類」，無法復原。"
                else -> "這個分類的 $entries 筆紀錄會變成「未分類」，無法復原。"
            },
        )
    } else {
        append(if (entries == 0) "這個子類別目前沒有紀錄。" else "這個子類別的 $entries 筆紀錄會歸到「$parentName」，無法復原。")
    }
    // [FINAL3] 也寫出固定收支／分期／貸款與預算會怎麼變
    if (plans > 0) append(if (c.parentId == null) "\n另有 $plans 個固定收支、分期或貸款用到，會改成「未分類」。" else "\n另有 $plans 個固定收支、分期或貸款用到，會改成「$parentName」。")
    if (budgets > 0) append("\n這個分類的 $budgets 個預算會一起刪除。")
    if (!c.archived) append("\n\n如果只是不想在記帳時看到，可以改勾「隱藏」。")
}

@Composable
fun TagsScreen() {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val tags by rememberFlow(emptyList<Tag>()) { repo.dao.tags() }
    val links by rememberFlow(emptyList()) { repo.dao.entryTags() }
    var editing by remember { mutableStateOf<Tag?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Tag?>(null) }
    var ordering by remember { mutableStateOf(false) }
    SubScreen(
        title = "標籤",
        actions = { if (tags.size >= 2) HeaderTextButton("排序") { ordering = true } },
        fab = { AddFab { adding = true } },
    ) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            if (tags.isEmpty()) item { EmptyHint("還沒有標籤", "標籤可以跨分類標記紀錄，例如 #日本旅行、#公司報帳") }
            items(tags, key = { it.id }) { t ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { editing = t }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(14.dp).background(Color(t.color), androidx.compose.foundation.shape.CircleShape))
                    Spacer(Modifier.width(12.dp))
                    Text(tagLabel(t.name), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text("${links.count { it.tagId == t.id }} 筆", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (adding || editing != null) {
        val t = editing
        ItemDialog(
            title = if (t == null) "新增標籤" else "編輯標籤",
            name = t?.name.orEmpty(),
            emoji = null,
            color = t?.color ?: SwatchColors[tags.size % SwatchColors.size],
            onDismiss = {
                adding = false
                editing = null
            },
            // [R2D] 刪除確認框疊在編輯框上面，按「取消」回到編輯框
            onDelete = t?.let { { deleting = it } },
            isTag = true,
            // [FINAL] 名稱沒改（不管有沒有 #）時不檢查：舊資料「#xxx」和「xxx」並存時，照樣可以存（存的時候會去掉 #）、換顏色
            duplicateText = { nm ->
                val unchanged = t != null && sameTagName(nm, t.name)
                if (!unchanged && nm.isNotBlank() && tags.any { it.id != t?.id && sameTagName(it.name, nm) }) "已有同名標籤" else null
            },
        ) { n, _, c ->
            scope.launch {
                if (t == null) repo.dao.insertTag(Tag(name = n, color = c, sortOrder = tags.size)) else repo.dao.updateTag(t.copy(name = n, color = c))
            }
            adding = false
            editing = null
        }
    }
    if (ordering) {
        ReorderDialog("標籤排序", tags.map { ReorderItem(it.id, tagLabel(it.name), dot = it.color /* [R3F] */) }, onDismiss = { ordering = false }) { ids ->
            scope.launch { repo.reorder(ids, repo.dao::setTagOrder) }
        }
    }
    deleting?.let { t ->
        // [R3F] 寫出會移除幾筆紀錄上的這個標籤；刪完用提示列說結果
        val used = links.count { it.tagId == t.id }
        val label = "#${stripTagHash(t.name)}"
        ConfirmDialog(
            "刪除標籤 $label？",
            (if (used > 0) "$used 筆紀錄會移除這個標籤，" else "目前沒有紀錄用到這個標籤，") + "紀錄本身不會被刪除。",
            onConfirm = {
                adding = false
                editing = null
                repo.scope.launch {
                    repo.dao.deleteTagLinks(t.id)
                    repo.dao.deleteTagRow(t.id)
                    UiMessages.show("已刪除標籤 $label" + if (used > 0) "，$used 筆紀錄已移除這個標籤" else "")
                }
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
fun BooksScreen() {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val books by rememberFlow(emptyList<Book>()) { repo.dao.books() }
    val current by repo.settings.bookId.flow.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Book?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Book?>(null) }
    var ordering by remember { mutableStateOf(false) }
    if (ordering) {
        ReorderDialog("帳本排序", books.map { ReorderItem(it.id, it.name, it.emoji, 0xFF9E9E9E) }, onDismiss = { ordering = false }) { ids ->
            scope.launch { repo.reorder(ids, repo.dao::setBookOrder) }
        }
    }
    SubScreen(title = "帳本", actions = { if (books.size >= 2) HeaderTextButton("排序") { ordering = true } }, fab = { AddFab { adding = true } }) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            item {
                Text(
                    "每本帳本的紀錄、預算、固定收支各自獨立；帳戶與分類是共用的。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            items(books, key = { it.id }) { b ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { editing = b }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // [R3F] 跟分類清單、帳本排序一樣放在灰色圓裡；Badge 不唸 emoji，讀螢幕軟體只唸帳本名稱
                    Badge(b.emoji, 0xFF9E9E9E, 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(b.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    if (b.id == current) {
                        Text("使用中", color = MaterialTheme.colorScheme.primary)
                    } else {
                        TextButton(onClick = { repo.settings.bookId.value = b.id }) { Text("切換") }
                    }
                }
            }
        }
    }
    if (adding || editing != null) {
        val b = editing
        ItemDialog(
            title = if (b == null) "新增帳本" else "編輯帳本",
            name = b?.name.orEmpty(),
            emoji = b?.emoji ?: "📘",
            color = null,
            onDismiss = {
                adding = false
                editing = null
            },
            // 只剩一本帳本時不提供刪除
            // [R2D] 刪除確認框疊在編輯框上面，按「取消」回到編輯框
            onDelete = b?.takeIf { books.size > 1 }?.let { { deleting = it } },
            duplicateText = { nm ->
                val unchanged = b != null && nameKey(nm) == nameKey(b.name) // [FINAL] 名稱沒改時不檢查，舊的同名帳本照樣可以換圖示
                if (!unchanged && nm.isNotBlank() && books.any { it.id != b?.id && nameKey(it.name) == nameKey(nm) }) "已有同名帳本" else null
            },
        ) { n, e, _ ->
            scope.launch {
                if (b == null) repo.dao.insertBook(Book(name = n, emoji = e.ifBlank { "📘" }, sortOrder = books.size)) else repo.dao.updateBook(b.copy(name = n, emoji = e.ifBlank { b.emoji }))
            }
            adding = false
            editing = null
        }
    }
    deleting?.let { b ->
        // 帳戶層級的紀錄（股票交易、信用卡自動繳款）移到使用中的帳本；刪的就是使用中的那本時，移到清單裡的下一本
        val fallback = books.firstOrNull { it.id == current && it.id != b.id } ?: books.firstOrNull { it.id != b.id }
        var plan by remember(b.id) { mutableStateOf<BookDeletePlan?>(null) }
        LaunchedEffect(b.id) { plan = repo.bookDeletePlan(b.id) }
        if (fallback == null) {
            LaunchedEffect(b.id) {
                UiMessages.show("至少要保留一本帳本")
                deleting = null
            }
        } else {
            plan?.let { p ->
                // [R2D] 刪的是使用中的帳本：事前寫明會切到哪一本，刪完再提示一次
                val isCurrent = b.id == current
                ConfirmDialog("刪除帳本「${b.name}」？", bookDeleteText(p, fallback.name, switchTo = fallback.name.takeIf { isCurrent }), onConfirm = {
                    adding = false
                    editing = null
                    scope.launch {
                        repo.deleteBook(b.id, fallback.id)
                        UiMessages.show(if (isCurrent) "已刪除「${b.name}」，現在使用「${fallback.name}」" else "已刪除帳本「${b.name}」")
                    }
                }, onDismiss = { deleting = null })
            }
        }
    }
}

/** 刪除帳本確認框的說明：寫出實際會刪掉、會移走的數量 */
private fun bookDeleteText(p: BookDeletePlan, fallbackName: String, switchTo: String? = null): String = buildString {
    // [R2D] 刪的是使用中的帳本
    if (switchTo != null) append("這本目前使用中，刪除後會切換到「$switchTo」。\n\n")
    val parts = listOfNotNull(
        "紀錄 ${p.entries} 筆".takeIf { p.entries > 0 },
        "固定收支 ${p.templates} 個".takeIf { p.templates > 0 },
        "分期 ${p.installments} 筆".takeIf { p.installments > 0 },
        "貸款 ${p.loans} 筆（含還款與調整紀錄）".takeIf { p.loans > 0 },
        "預算 ${p.budgets} 項".takeIf { p.budgets > 0 },
    )
    append(
        when {
            parts.isNotEmpty() -> "會一起刪除：${parts.joinToString("、")}。"
            p.moved > 0 -> "沒有其他資料要刪除。"
            else -> "這本帳本是空的。"
        },
    )
    if (p.moved > 0) append("\n\n股票交易、信用卡自動繳款產生的 ${p.moved} 筆紀錄屬於帳戶，會移到「$fallbackName」，不會刪除。")
    append(if (p.entries > 0 || p.loans > 0) "\n\n共用帳戶的餘額會跟著改變，無法復原。" else "\n\n無法復原。")
}

@Composable
fun MembersScreen() {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val members by rememberFlow(emptyList<Member>()) { repo.dao.members() }
    var editing by remember { mutableStateOf<Member?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Member?>(null) }
    var ordering by remember { mutableStateOf(false) }
    if (ordering) {
        ReorderDialog("成員排序", members.map { ReorderItem(it.id, it.name) }, onDismiss = { ordering = false }) { ids ->
            scope.launch { repo.reorder(ids, repo.dao::setMemberOrder) }
        }
    }
    SubScreen(title = "成員", actions = { if (members.size >= 2) HeaderTextButton("排序") { ordering = true } }, fab = { AddFab { adding = true } }) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            item {
                Text(
                    "有兩位以上成員時，記帳畫面會出現「成員」選項，報表也能依成員統計。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            items(members, key = { it.id }) { m ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { editing = m }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(16.dp))
                        Text(m.name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
    if (adding || editing != null) {
        val m = editing
        ItemDialog(
            title = if (m == null) "新增成員" else "編輯成員",
            name = m?.name.orEmpty(),
            emoji = null,
            color = null,
            onDismiss = {
                adding = false
                editing = null
            },
            // [R2D] 刪除確認框疊在編輯框上面，按「取消」回到編輯框
            onDelete = m?.let { { deleting = it } },
            duplicateText = { nm ->
                val unchanged = m != null && nameKey(nm) == nameKey(m.name) // [FINAL] 名稱沒改時不檢查
                if (!unchanged && nm.isNotBlank() && members.any { it.id != m?.id && nameKey(it.name) == nameKey(nm) }) "已有同名成員" else null
            },
        ) { n, _, _ ->
            scope.launch {
                if (m == null) repo.dao.insertMember(Member(name = n, sortOrder = members.size)) else repo.dao.updateMember(m.copy(name = n))
            }
            adding = false
            editing = null
        }
    }
    deleting?.let { m ->
        // [R3F] 先查用到這位成員的紀錄與固定收支／分期／貸款數，寫進確認框（比照刪除分類）
        var count by remember(m.id) { mutableStateOf<Int?>(null) }
        var plans by remember(m.id) { mutableIntStateOf(0) }
        LaunchedEffect(m.id) {
            plans = repo.dao.countPlansOfMember(m.id)
            count = repo.dao.countEntriesOfMember(m.id)
        }
        count?.let { n ->
            val parts = listOfNotNull("$n 筆紀錄".takeIf { n > 0 }, "$plans 個固定收支、分期或貸款".takeIf { plans > 0 })
            ConfirmDialog(
                "刪除成員「${m.name}」？",
                if (parts.isEmpty()) "目前沒有紀錄用到這位成員。" else "${parts.joinToString("和")}會變成「未指定成員」，金額不會改變，無法復原。",
                onConfirm = {
                    adding = false
                    editing = null
                    // [FINAL3] 連固定收支、分期、貸款一起改成「不指定」；[R3F] 刪完用提示列說結果
                    repo.scope.launch {
                        repo.deleteMember(m.id)
                        UiMessages.show("已刪除成員「${m.name}」" + if (n > 0) "，$n 筆紀錄改為未指定成員" else "")
                    }
                },
                onDismiss = { deleting = null },
            )
        }
    }
}
