package tw.dailyledger.domain

import tw.dailyledger.data.Account
import tw.dailyledger.data.AccountType
import tw.dailyledger.data.Category
import tw.dailyledger.data.EntryType
import java.time.LocalDate

/**
 * 一句話記帳：從「今天午餐 120 現金」「昨天加油1500刷卡」「11/15 薪水 52,000」
 * 拆出金額、日期、收支類型，剩下的文字拿來對分類、帳戶與當備註。
 * 不用 AI，完全在手機上解析。
 */
object QuickParse {
    data class Parsed(
        val amount: Double?,
        val date: LocalDate?,
        /** 從關鍵字判斷是收入；null 表示看不出來 */
        val income: Boolean?,
        /** 去掉金額與日期後剩下的文字 */
        val rest: String,
    )

    private val incomeWords = listOf(
        "收入", "薪水", "薪資", "月薪", "獎金", "年終", "股利", "配息", "利息收入",
        "退款", "退費", "收到", "收紅包", "兼職", "入帳", "中獎", "發票中獎",
    )

    private val fullDate = Regex("""(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})""")
    private val monthDay = Regex("""(?<![\d.])(\d{1,2})/(\d{1,2})(?![\d/])""")
    private val chineseDate = Regex("""(\d{1,2})月(\d{1,2})[日號号]?""")
    private val number = Regex("""(?:NT\$|NTD|\$|＄)?\s*((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)\s*(元|塊錢|塊|圓|TWD|NTD)?""")
    private val parenthesizedQuantity = Regex("""[（(]\s*\d[\d,]*(?:\.\d+)?\s*\p{L}+\s*[）)]""")
    private val fillerWords = listOf("總共", "一共", "花了", "花費", "付了", "共")

    fun parse(text: String, today: LocalDate = LocalDate.now()): Parsed {
        var rest = text.replace('　', ' ').trim()
        var date: LocalDate? = null

        fun takeDate(re: Regex, build: (MatchResult) -> LocalDate?) {
            if (date != null) return
            val m = re.find(rest) ?: return
            val d = build(m) ?: return
            date = d
            rest = rest.removeRange(m.range)
        }
        takeDate(fullDate) { m -> runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull() }
        takeDate(chineseDate) { m -> monthDayToDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), today) }
        takeDate(monthDay) { m -> monthDayToDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), today) }
        if (date == null) {
            for ((word, offset) in listOf("大前天" to -3L, "前天" to -2L, "昨天" to -1L, "昨日" to -1L, "今天" to 0L, "今日" to 0L, "明天" to 1L)) {
                val i = rest.indexOf(word)
                if (i >= 0) {
                    date = today.plusDays(offset)
                    rest = rest.removeRange(i, i + word.length)
                    break
                }
            }
        }
        // 「今天」之類的字就算日期已經從別處取得也拿掉
        for (w in listOf("今天", "今日")) rest = rest.replace(w, " ")

        // 括號內帶單位的數字（「2包」）留在備註。有「元／$」標記的優先，否則取最大的數字。
        val quantities = parenthesizedQuantity.findAll(rest).map { it.range }.toList()
        val nums = number.findAll(rest).mapNotNull { m ->
            val v = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return@mapNotNull null
            val marked = m.groupValues[2].isNotEmpty() || m.value.trimStart().let { it.startsWith("$") || it.startsWith("＄") || it.startsWith("NT") }
            if (!marked && quantities.any { m.range.first in it }) return@mapNotNull null
            Triple(m, v, marked)
        }.filter { it.second > 0 }.toList()
        val pick = nums.filter { it.third }.maxByOrNull { it.second } ?: nums.maxByOrNull { it.second }
        val amount = pick?.second
        if (pick != null) rest = rest.removeRange(pick.first.range)

        fillerWords.forEach { rest = rest.replace(it, " ") }
        rest = rest.replace(Regex("""[\s,，、。；;:：]+"""), " ").trim()
        val income = if (incomeWords.any { text.contains(it) }) true else null
        return Parsed(amount, date, income, rest)
    }

    private fun monthDayToDate(month: Int, day: Int, today: LocalDate): LocalDate? {
        val d = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return null
        // 一月說「12/30」是指去年
        return if (d.isAfter(today.plusDays(31))) d.minusYears(1) else d
    }
}

/** 把文字對應到帳本裡的分類與帳戶 */
class LedgerMatcher(categories: List<Category>, accounts: List<Account>) {
    private val cats = categories.filter { !it.archived }
    private val accs = accounts.filter { !it.archived }

    fun accountByExactName(name: String): Account? = accs.singleOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /** 關鍵字 → 預設分類名稱（只有帳本裡真的有這個分類時才用） */
    private val categoryAliases = mapOf(
        "早餐" to listOf("早餐", "早午餐"),
        "午餐" to listOf("午餐", "午飯", "中餐", "便當"),
        "晚餐" to listOf("晚餐", "晚飯", "宵夜", "消夜"),
        "飲料" to listOf("飲料", "咖啡", "手搖", "奶茶", "珍奶", "星巴克", "茶飲"),
        "零食" to listOf("零食", "點心", "甜點", "餅乾"),
        "聚餐" to listOf("聚餐", "火鍋", "燒肉", "大餐"),
        "大眾運輸" to listOf("捷運", "公車", "客運"),
        "計程車" to listOf("計程車", "小黃", "Uber", "uber"),
        "加油" to listOf("加油", "油錢"),
        "停車" to listOf("停車"),
        "高鐵火車" to listOf("高鐵", "台鐵", "火車"),
        "日用品" to listOf("日用品", "衛生紙", "洗衣精", "牙膏"),
        "服飾" to listOf("服飾", "衣服", "褲子", "鞋子"),
        "房租" to listOf("房租", "租金"),
        "水電瓦斯" to listOf("水費", "電費", "瓦斯"),
        "電信網路" to listOf("電話費", "手機費", "網路費", "電信費"),
        "訂閱服務" to listOf("訂閱", "Netflix", "Spotify"),
        "電影" to listOf("電影"),
        "看診" to listOf("看診", "看醫生", "掛號", "診所"),
        "藥品" to listOf("藥局", "買藥"),
        "薪資" to listOf("薪資", "薪水", "月薪"),
        "獎金" to listOf("獎金", "年終"),
        "股利" to listOf("股利", "配息"),
        "退款" to listOf("退款", "退費"),
    )

    /** 依收支類型找分類：explicit 是使用者或 ChatGPT 指定的分類名稱，text 是整句話 */
    fun category(type: Int, explicit: String?, text: String): Category? {
        val pool = cats.filter { it.type == type }
        explicit?.trim()?.takeIf { it.isNotEmpty() }?.let { name -> byName(pool, name)?.let { return it } }
        // 句子裡直接出現分類名稱：取最長的，同長度時子類別優先
        pool.filter { text.contains(it.name) }
            .maxWithOrNull(compareBy<Category>({ it.name.length }, { if (it.parentId != null) 1 else 0 }))
            ?.let { return it }
        for ((target, words) in categoryAliases) {
            if (words.any { text.contains(it) }) pool.firstOrNull { it.name == target }?.let { return it }
        }
        return pool.firstOrNull { it.parentId == null && it.name == "其他" }
    }

    /** 名稱對應：「餐飲/午餐」、「午餐」、「餐飲」、部分相符 */
    private fun byName(pool: List<Category>, raw: String): Category? {
        val parts = raw.split('/', '／', '>', '＞', '›').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size >= 2) {
            val top = pool.firstOrNull { it.parentId == null && it.name == parts[0] }
            val sub = top?.let { t -> pool.firstOrNull { it.parentId == t.id && it.name == parts[1] } }
            if (sub != null) return sub
            if (top != null) return top
        }
        val name = parts.lastOrNull() ?: raw
        pool.firstOrNull { it.parentId != null && it.name == name }?.let { return it }
        pool.firstOrNull { it.parentId == null && it.name == name }?.let { return it }
        categoryAliases.entries.firstOrNull { (_, words) -> words.any { name.contains(it) } }
            ?.let { (target, _) -> pool.firstOrNull { it.name == target } }
            ?.let { return it }
        return pool.filter { it.name.length >= 2 && (name.contains(it.name) || it.name.contains(name)) }
            .maxByOrNull { it.name.length }
    }

    /** 收支類型：有指定就照指定，否則看關鍵字，再看是不是只對得到收入分類 */
    fun type(explicit: String?, parsedIncome: Boolean?, text: String): Int {
        when (explicit?.trim()?.lowercase()) {
            "收入", "income" -> return EntryType.INCOME
            "支出", "expense" -> return EntryType.EXPENSE
        }
        if (parsedIncome == true) return EntryType.INCOME
        val inc = cats.any { it.type == EntryType.INCOME && it.name != "其他" && text.contains(it.name) }
        val exp = cats.any { it.type == EntryType.EXPENSE && it.name != "其他" && text.contains(it.name) }
        return if (inc && !exp) EntryType.INCOME else EntryType.EXPENSE
    }

    /** 帳戶：指定名稱 → 句子裡的帳戶名稱 → 「刷卡、現金、LINE Pay」等說法 → 預設帳戶 */
    fun account(explicit: String?, text: String, defaultId: Long): Account? {
        val sorted = accs.sortedBy { it.sortOrder }
        explicit?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
            sorted.firstOrNull { it.name == name }?.let { return it }
            sorted.filter { it.name.contains(name) || name.contains(it.name) }.maxByOrNull { it.name.length }?.let { return it }
            aliasAccount(sorted, name)?.let { return it }
        }
        sorted.filter { text.contains(it.name) }.maxByOrNull { it.name.length }?.let { return it }
        aliasAccount(sorted, text)?.let { return it }
        return sorted.firstOrNull { it.id == defaultId } ?: sorted.firstOrNull()
    }

    private fun aliasAccount(sorted: List<Account>, text: String): Account? {
        val t = text.lowercase()
        val wanted = when {
            listOf("刷卡", "信用卡").any { t.contains(it) } -> AccountType.CREDIT
            listOf("line pay", "linepay", "街口", "悠遊付", "全支付", "apple pay", "google pay", "悠遊卡", "一卡通").any { t.contains(it) } -> AccountType.EMONEY
            listOf("現金", "付現").any { t.contains(it) } -> AccountType.CASH
            listOf("轉帳", "匯款").any { t.contains(it) } -> AccountType.BANK
            else -> return null
        }
        return sorted.firstOrNull { it.type == wanted }
    }

    /** 備註：拿掉帳戶說法後剩下的文字；跟分類同名就不重複寫 */
    fun note(rest: String, category: Category?, account: Account?): String {
        var n = rest
        listOfNotNull(account?.name, "刷卡", "付現", "現金", "信用卡").forEach { n = n.replace(it, " ") }
        n = n.replace(Regex("""\s+"""), " ").trim()
        return if (category != null && n == category.name) "" else n
    }
}
