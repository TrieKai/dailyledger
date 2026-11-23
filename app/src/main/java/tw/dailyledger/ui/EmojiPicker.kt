package tw.dailyledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlinx.coroutines.launch
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/** 圖示庫：每個圖示附中文關鍵字，可以搜尋 */
private data class IconEntry(val emoji: String, val keywords: String)

private data class IconGroup(val name: String, val items: List<IconEntry>)

private fun group(name: String, vararg pairs: Pair<String, String>) = IconGroup(name, pairs.map { IconEntry(it.first, it.second) })

private val IconLibrary = listOf(
    group(
        "金融帳戶",
        "💵" to "現金 鈔票 錢", "💰" to "錢袋 存錢 儲蓄 現金", "👛" to "零錢包 錢包", "👝" to "小包 零錢", "💳" to "信用卡 卡片 刷卡",
        "🪪" to "金融卡 簽帳卡 證件 卡 悠遊卡 一卡通", "🏦" to "銀行 帳戶 存款 利息 貸款利息 存款利息", "🏧" to "提款機 ATM 領錢", "🐷" to "小豬 撲滿 存錢 儲蓄", "🪙" to "硬幣 零錢 銅板",
        "💴" to "日圓 日幣", "💶" to "歐元", "💷" to "英鎊", "💲" to "美元 美金", "💱" to "外幣 換匯 匯率 手續費",
        "📈" to "股票 投資 證券 上漲 基金 投資收益", "📉" to "下跌 虧損", "📊" to "報表 統計 投資", "💹" to "股價 股利 收益", "🏛️" to "政府 機關 郵局",
        "📮" to "郵局 郵政 郵寄", "🧾" to "收據 發票 帳單 貸款 稅 稅費 所得稅 牌照稅 房屋稅 地價稅", "📒" to "帳本 記帳", "📘" to "帳本 筆記", "📕" to "帳本",
        "📗" to "帳本", "📙" to "帳本", "🔐" to "保險箱 密碼 安全", "🗝️" to "鑰匙 房屋", "💎" to "鑽石 珠寶 資產 黃金",
        "🥇" to "黃金 金牌", "📲" to "電子支付 行動支付 手機 轉帳", "📱" to "手機 電子錢包 LINE Pay 街口", "💻" to "網銀 電腦 網路銀行", "🤝" to "借出 借款 朋友 合作",
        "🧑‍💼" to "工作 公司 薪水", "🏢" to "公司 大樓 管理費", "🏠" to "房貸 房子 家 居家", "🚗" to "車貸 汽車", "🎓" to "學貸 學費 教育",
        "🛡️" to "保險 保障 保費 健保 勞保", "₿" to "比特幣 加密貨幣", "🎫" to "票券 禮券 點數", "🎟️" to "票 禮券", "⭐" to "點數 紅利 積分",
    ),
    group(
        "餐飲",
        "🍜" to "麵 拉麵 餐飲 吃飯", "🍱" to "便當 午餐", "🍲" to "火鍋 晚餐 湯", "🥪" to "早餐 三明治", "🍳" to "早餐 蛋 煮飯",
        "🍙" to "飯糰 早餐", "🥐" to "麵包 早餐", "🍞" to "麵包 吐司", "🧋" to "飲料 手搖 珍奶", "☕" to "咖啡 下午茶",
        "🍵" to "茶", "🥤" to "飲料 可樂", "🍺" to "啤酒 喝酒", "🍷" to "紅酒 酒", "🍻" to "聚餐 喝酒 乾杯",
        "🍪" to "零食 餅乾 點心", "🍰" to "蛋糕 甜點", "🍦" to "冰淇淋 甜點", "🍩" to "甜甜圈 點心", "🍫" to "巧克力 零食",
        "🍎" to "水果 蘋果", "🍌" to "水果 香蕉", "🥗" to "沙拉 健康 保健 保健食品", "🍕" to "披薩 外送", "🍔" to "漢堡 速食",
        "🍟" to "薯條 速食", "🍗" to "雞 炸雞", "🍣" to "壽司 日料", "🥟" to "水餃 小吃", "🍚" to "飯 白飯",
        "🥩" to "肉 牛排", "🐟" to "魚 海鮮", "🥬" to "菜 蔬菜 買菜", "🛒" to "超市 買菜 購物車 量販", "🥡" to "外帶 外送",
    ),
    group(
        "交通",
        "🚌" to "公車 交通", "🚇" to "捷運 地鐵 大眾運輸", "🚆" to "火車 台鐵", "🚄" to "高鐵 火車 高鐵火車", "🚕" to "計程車 小黃 Uber",
        "🚗" to "汽車 開車", "🛵" to "機車 摩托車 汽機車", "🚲" to "腳踏車 單車 YouBike", "⛽" to "加油 油錢", "🅿️" to "停車 停車費",
        "🛣️" to "過路費 ETC 高速公路", "✈️" to "機票 飛機 旅遊", "🚢" to "船 渡輪", "🔧" to "保養 維修 修理", "🚙" to "休旅車",
        "🛞" to "輪胎", "🔋" to "充電 電池", "🗺️" to "地圖 旅行",
    ),
    group(
        "購物居家",
        "🛍️" to "購物 逛街", "👕" to "衣服 服飾", "👗" to "洋裝 服飾", "👟" to "鞋子 球鞋", "👜" to "包包 皮包",
        "👓" to "眼鏡", "⌚" to "手錶", "💍" to "戒指 珠寶", "🧻" to "日用品 衛生紙", "🧴" to "保養品 沐浴乳",
        "🧼" to "肥皂 清潔", "🧹" to "打掃 清潔", "🔌" to "家電 電器", "📺" to "電視 訂閱 串流 訂閱服務", "🖥️" to "電腦 3C",
        "🎧" to "耳機 3C", "📷" to "相機", "🎮" to "遊戲 電玩", "🛋️" to "家具 沙發", "🛏️" to "床 寢具",
        "🔑" to "房租 租屋 鑰匙", "💡" to "電費 水電 水電瓦斯", "💧" to "水費", "🔥" to "瓦斯 瓦斯費", "📶" to "網路 電信 手機費 電信網路",
        "📦" to "網購 包裹 其他", "🧺" to "洗衣", "🪴" to "植物 園藝", "🔨" to "修繕 裝潢", "🏪" to "超商 便利商店",
    ),
    group(
        "生活娛樂",
        "🎬" to "電影 娛樂", "🎞️" to "電影", "🎤" to "唱歌 KTV", "🎵" to "音樂 訂閱", "🎨" to "畫畫 藝術 興趣",
        "⚽" to "運動 足球", "🏀" to "籃球 運動", "🏸" to "羽球", "🏊" to "游泳", "🏋️" to "健身 健身房",
        "🧘" to "瑜伽", "🎳" to "保齡球", "🎯" to "目標 遊戲", "🎲" to "桌遊", "📚" to "書 學習 書籍",
        "📖" to "書 閱讀", "✏️" to "文具", "🎓" to "課程 學費 補習", "💇" to "剪髮 美髮 美容美髮", "💅" to "美甲 美容",
        "💄" to "化妝品 美妝", "🏨" to "飯店 住宿", "🏖️" to "旅遊 度假 海邊", "⛰️" to "登山", "🎡" to "遊樂園",
        "🐾" to "寵物", "🐶" to "狗 寵物", "🐱" to "貓 寵物", "🎁" to "禮物 送禮 人情", "🧧" to "紅包 獎金 過年",
        "💐" to "花 送禮", "🎂" to "生日 蛋糕", "💒" to "婚禮 結婚 禮金", "🙏" to "捐款 宗教 香油錢", "❤️" to "愛心 捐款 公益",
    ),
    group(
        "健康家庭",
        "💊" to "藥 藥品 醫療 醫療保健", "🩺" to "看診 醫生 診所", "🏥" to "醫院", "🦷" to "牙醫 牙齒", "👶" to "小孩 嬰兒 育兒",
        "🍼" to "奶粉 嬰兒", "🧸" to "玩具", "👨‍👩‍👧" to "家庭 家用", "👴" to "長輩 孝親", "👵" to "長輩 孝親費",
        "🧑‍🏫" to "老師 家教", "🏫" to "學校 學費",
    ),
    group(
        "收入",
        "💼" to "薪資 薪水 上班", "🧧" to "獎金 紅包", "💪" to "兼職 打工", "↩️" to "退款 退費", "🏆" to "獎金 比賽",
        "🎉" to "中獎 發票", "🤑" to "收入 賺錢", "📬" to "收款", "🧑‍💻" to "接案 自由業", "🏘️" to "租金收入 房租",
    ),
    group(
        "其他",
        "🏷️" to "標籤 其他", "❔" to "未分類 其他", "📌" to "重要", "⚠️" to "注意", "🔁" to "固定 定期",
        "📅" to "日曆 每月", "⏰" to "提醒", "🌱" to "成長", "🌙" to "夜", "☀️" to "日",
        "🔴" to "紅色", "🟠" to "橘色", "🟡" to "黃色", "🟢" to "綠色", "🔵" to "藍色", "🟣" to "紫色", "⚫" to "黑色", "⚪" to "白色",
    ),
)

private fun looksLikeEmoji(s: String): Boolean {
    if (s.isBlank() || s.codePointCount(0, s.length) > 4) return false
    val cp = s.codePointAt(0)
    return cp >= 0x2190 && Character.getType(cp) != Character.OTHER_LETTER.toInt()
}

/** 「最近使用」最多幾個 */
private const val RECENT_MAX = 8

private val LibraryByEmoji: Map<String, IconEntry> by lazy {
    IconLibrary.flatMap { it.items }.distinctBy { it.emoji }.associateBy { it.emoji }
}

/** [R3F] 全形英數字（例如注音輸入法打出的ＡＴＭ）轉成半形，搜尋時才找得到 */
private fun toHalfWidth(s: String): String = buildString {
    s.forEach { ch -> append(if (ch in '！'..'～') (ch - 0xFEE0) else if (ch == '　') ' ' else ch) }
}

private fun searchEntries(query: String): List<IconEntry> {
    val q = toHalfWidth(query.trim())
    if (q.isEmpty()) return emptyList()
    // [R3F] 不分大小寫：打小寫的 atm、ktv、uber、youbike 也找得到
    return IconLibrary.flatMap { it.items }.filter { it.keywords.contains(q, ignoreCase = true) || it.emoji == q }.distinctBy { it.emoji }
}

/** [R3F] 圖示庫搜尋（測試用）：回傳找到的 emoji */
internal fun searchIcons(query: String): List<String> = searchEntries(query).map { it.emoji }

@Composable
fun EmojiPickerDialog(current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val settings = LocalRepo.current.settings
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val q = query.trim()
    // 最近使用（存在 Settings，最近的在前）
    val recent = remember { settings.recentIcons.value.split('\n').filter { it.isNotBlank() } }
    val pick: (String) -> Unit = { emoji ->
        if ('\n' !in emoji) {
            settings.recentIcons.value = (listOf(emoji) + recent.filter { it != emoji }).take(RECENT_MAX).joinToString("\n")
        }
        onPick(emoji)
    }
    val groups = remember(q) {
        if (q.isEmpty()) {
            val recentGroup = recent.map { LibraryByEmoji[it] ?: IconEntry(it, "最近使用的圖示") }
            (if (recentGroup.isNotEmpty()) listOf(IconGroup("最近使用", recentGroup)) else emptyList()) + IconLibrary
        } else {
            listOf(IconGroup("搜尋結果", searchEntries(q))) // [R3F] 不分大小寫、全形半形
        }
    }
    // 每組標題在格子清單裡的位置，給上方的分組捷徑跳轉用
    val headerIndex: List<Pair<String, Int>> = remember(groups) {
        var i = 0
        groups.map { g ->
            val at = i
            i += 1 + (if (g.items.isEmpty()) 1 else 0) + g.items.size
            g.name to at
        }
    }
    val gridState = rememberLazyGridState()
    val chipState = rememberLazyListState()
    // [R3F] 格子裡的 emoji 是圖示不是內文：大小固定成 24dp，系統字級放大時不會比 48dp 的格子大而被裁掉
    val iconSize = with(LocalDensity.current) { 24.dp.toSp() }
    val currentGroup by remember(headerIndex) {
        derivedStateOf { headerIndex.lastOrNull { it.second <= gridState.firstVisibleItemIndex }?.first }
    }
    // 捲動格子時，讓目前分組的捷徑保持看得到
    LaunchedEffect(currentGroup, q.isEmpty()) {
        val at = headerIndex.indexOfFirst { it.first == currentGroup }
        if (q.isEmpty() && at >= 0) chipState.animateScrollToItem(at)
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            // [R2D] 標題字級與內距跟 AlertDialog 一致（headlineSmall、24dp）
            Column(Modifier.padding(top = 24.dp, bottom = 12.dp)) {
                Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("選擇圖示", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    if (current.isNotBlank()) Text("目前：$current", style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedTextField(
                    query, { query = it.take(12) },
                    placeholder = { Text("搜尋，例如：銀行、咖啡、房租") },
                    singleLine = true,
                    // [R2D] 有字時顯示清除鈕
                    trailingIcon = if (query.isNotEmpty()) {
                        { IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = "清除搜尋") } }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
                if (looksLikeEmoji(q)) {
                    TextButton(onClick = { pick(q) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("使用輸入的「$q」") }
                }
                if (q.isEmpty()) {
                    // 分組捷徑：點了直接跳到那一組
                    LazyRow(
                        state = chipState,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(headerIndex, key = { it.first }) { (name, at) ->
                            FilterChip(
                                selected = name == currentGroup,
                                onClick = { scope.launch { gridState.animateScrollToItem(at) } },
                                label = { Text(name) },
                            )
                        }
                    }
                }
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(48.dp),
                    modifier = Modifier
                        // [R2D] 鍵盤彈出、空間不夠時先縮格子，「取消」一定留在對話框裡
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .padding(horizontal = 12.dp),
                ) {
                    groups.forEach { g ->
                        item(span = { GridItemSpan(maxLineSpan) }, key = "h-${g.name}") {
                            Text(
                                g.name,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(start = 6.dp, top = 10.dp, bottom = 4.dp)
                                    .semantics { heading() },
                            )
                        }
                        if (g.items.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                                // [R2D] 說清楚要輸入在哪裡
                                Text(
                                    "找不到。可以切到表情符號鍵盤，直接在上面的搜尋框輸入一個 emoji，再按「使用輸入的…」。",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(6.dp),
                                )
                            }
                        }
                        items(g.items, key = { "${g.name}-${it.emoji}" }) { e ->
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (e.emoji == current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                                    // [R2D] 單選語意：讀螢幕軟體會唸出目前的圖示「已選取」
                                    .selectable(selected = e.emoji == current, role = Role.RadioButton) { pick(e.emoji) }
                                    .semantics { contentDescription = e.keywords.substringBefore(' ') },
                                contentAlignment = Alignment.Center,
                            ) { Text(e.emoji, fontSize = iconSize) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
            }
        }
    }
}
