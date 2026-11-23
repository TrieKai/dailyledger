package tw.dailyledger.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/** [R3F] 圖示庫搜尋：預設分類的名稱都要搜得到圖示；英文不分大小寫、全形也找得到 */
class EmojiSearchTest {
    // 跟 data/Database.kt 的預設分類一致（支出、收入，含子類別）
    private val defaultCategoryNames = listOf(
        "餐飲", "早餐", "午餐", "晚餐", "飲料", "零食", "聚餐",
        "交通", "大眾運輸", "計程車", "加油", "停車", "高鐵火車",
        "購物", "日用品", "服飾", "3C", "家電",
        "居家", "房租", "水電瓦斯", "電信網路", "管理費",
        "娛樂", "電影", "遊戲", "運動", "訂閱服務",
        "醫療保健", "看診", "藥品", "保健食品",
        "學習", "書籍", "課程",
        "美容美髮", "旅遊", "人情", "紅包", "禮物", "寵物", "保險",
        "汽機車", "保養", "稅費", "貸款利息", "其他",
        "薪資", "獎金", "投資收益", "股利", "利息", "兼職", "禮金", "退款",
    )

    @Test
    fun everyDefaultCategoryNameFindsAnIcon() {
        defaultCategoryNames.forEach { name ->
            assertTrue("搜尋「$name」找不到圖示", searchIcons(name).isNotEmpty())
        }
    }

    @Test
    fun searchIgnoresCaseAndFullWidth() {
        listOf("atm", "ATM", "ktv", "uber", "youbike", "line", "ＡＴＭ", "ａｔｍ").forEach { q ->
            assertTrue("搜尋「$q」找不到圖示", searchIcons(q).isNotEmpty())
        }
    }

    @Test
    fun taxAndFeeKeywords() {
        assertTrue("🧾" in searchIcons("稅"))
        assertTrue("🏦" in searchIcons("利息"))
        assertTrue("💱" in searchIcons("手續費"))
        assertTrue("🛡️" in searchIcons("健保"))
        assertTrue("🪪" in searchIcons("悠遊卡"))
    }
}
