package tw.dailyledger.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * group 不同的項目之間不能互換位置（例如帳戶依類型分組），會顯示成小標題。
 * [R3F] dot：沒有 emoji 時畫一個小色點（標籤排序用，跟標籤清單一樣）
 */
data class ReorderItem(val id: Long, val label: String, val emoji: String? = null, val color: Long? = null, val note: String = "", val group: String = "", val dot: Long? = null)

/** 拖曳右邊的把手（DragIndicatorIcon）調整順序 */
@Composable
fun ReorderDialog(title: String, items: List<ReorderItem>, hint: String = "", onDismiss: () -> Unit, onSave: (List<Long>) -> Unit) {
    var list by remember(items) { mutableStateOf(items) }
    // [R2D] 改過順序後按返回鍵或點外面：先問要不要放棄，不默默關掉也不默默吞掉
    var confirmDiscard by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val a = list.indexOfFirst { it.id == from.key }
        val b = list.indexOfFirst { it.id == to.key }
        if (a >= 0 && b >= 0 && list[a].group == list[b].group) {
            list = list.toMutableList().apply { add(b, removeAt(a)) }
        }
    }
    /** 讀螢幕軟體用的「上移／下移」（拖曳做不到時）；跟拖曳一樣不能跨組 */
    fun move(id: Long, d: Int): Boolean {
        val i = list.indexOfFirst { it.id == id }
        val j = i + d
        if (i < 0 || j !in list.indices || list[j].group != list[i].group) return false
        list = list.toMutableList().apply { add(j, removeAt(i)) }
        return true
    }
    /** [R3F] 讀螢幕軟體用的「移到最上面／最下面」：只在同一組裡移動 */
    fun moveToEdge(id: Long, top: Boolean): Boolean {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return false
        val g = list[i].group
        val j = if (top) list.indexOfFirst { it.group == g } else list.indexOfLast { it.group == g }
        if (j < 0 || j == i) return false
        list = list.toMutableList().apply { add(j, removeAt(i)) }
        return true
    }
    // 沒改過順序就直接關；改過的話跳「放棄變更？」確認，免得排好的順序沒存就不見
    Dialog(onDismissRequest = { if (list == items) onDismiss() else confirmDiscard = true }) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            // [R2D] 標題字級與內距跟 AlertDialog 一致（headlineSmall、24dp）
            Column(Modifier.padding(top = 24.dp, bottom = 16.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 24.dp))
                Text(
                    hint.ifBlank { "按住右邊的把手上下拖曳" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                )
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        // [R3F] 先量標題、說明和按鈕列，剩下的高度才給清單：橫向、大字級時「取消／儲存」也不會被擠掉
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .heightIn(max = 460.dp),
                ) {
                    list.groupBy { it.group }.forEach { (group, groupItems) ->
                    if (group.isNotBlank()) {
                        item(key = "h:$group") {
                            Text(
                                group,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .padding(start = 24.dp, top = 10.dp, bottom = 2.dp)
                                    // [R2D] 讀螢幕軟體可以依標題跳組
                                    .semantics { heading() },
                            )
                        }
                    }
                    items(groupItems, key = { it.id }) { item ->
                        ReorderableItem(reorderState, key = item.id) { dragging ->
                            val elevation by animateDpAsState(if (dragging) 6.dp else 0.dp, label = "drag")
                            Surface(
                                shadowElevation = elevation,
                                color = if (dragging) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                val idx = list.indexOfFirst { it.id == item.id }
                                val canUp = idx > 0 && list[idx - 1].group == item.group
                                val canDown = idx >= 0 && idx < list.lastIndex && list[idx + 1].group == item.group
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = 20.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (item.emoji != null) {
                                        Badge(item.emoji, item.color ?: 0xFF9E9E9E, 32.dp)
                                        Spacer(Modifier.width(10.dp))
                                    } else if (item.dot != null) {
                                        // [R3F] 標籤的顏色點（樣式跟標籤清單一樣）
                                        Box(Modifier.size(14.dp).background(Color(item.dot), CircleShape))
                                        Spacer(Modifier.width(12.dp))
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(item.label, style = MaterialTheme.typography.bodyLarge)
                                        if (item.note.isNotBlank()) {
                                            Text(item.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Box(
                                        Modifier
                                            .draggableHandle()
                                            .semantics {
                                                contentDescription = "拖曳 ${item.label}"
                                                // 讀螢幕軟體沒辦法拖曳：提供「上移／下移」動作
                                                customActions = listOfNotNull(
                                                    if (canUp) CustomAccessibilityAction("上移") { move(item.id, -1) } else null,
                                                    if (canDown) CustomAccessibilityAction("下移") { move(item.id, 1) } else null,
                                                    // [R3F] 長清單一次移到頂端或底端（同一組內）
                                                    if (canUp) CustomAccessibilityAction("移到最上面") { moveToEdge(item.id, top = true) } else null,
                                                    if (canDown) CustomAccessibilityAction("移到最下面") { moveToEdge(item.id, top = false) } else null,
                                                )
                                            }
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                    ) {
                                        // [R2D] 拖曳把手用 drag_indicator（⋮⋮），不用代表導覽選單的 ☰
                                        Icon(DragIndicatorIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    TextButton(onClick = {
                        onSave(list.map { it.id })
                        onDismiss()
                    }) { Text("儲存") }
                }
            }
        }
    }
    // [R2D] 疊在排序對話框上面
    if (confirmDiscard) {
        ConfirmDialog(
            title = "放棄變更？",
            text = "剛才調整的順序不會儲存。",
            confirmLabel = "放棄",
            onConfirm = onDismiss,
            onDismiss = { confirmDiscard = false },
        )
    }
}
