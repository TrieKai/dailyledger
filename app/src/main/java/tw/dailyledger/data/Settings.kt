package tw.dailyledger.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 所有偏好設定，每一項都是可觀察的 StateFlow */
class Settings(context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /**
     * [FINAL2] 只屬於這支手機的設定（圖形鎖、生物辨識、Alpha Vantage 金鑰）另存在 device_only.xml。
     * Google 雲端備份與換機轉移只備份 settings.xml（res/xml 的備份規則），所以這些值不會被帶到別支手機。
     */
    val devicePrefs: SharedPreferences = context.getSharedPreferences(DEVICE_FILE, Context.MODE_PRIVATE)

    init {
        // [FINAL2] 舊版把這些值存在 settings.xml：搬到 device_only.xml 後從 settings.xml 移除。
        // 先寫好新檔再刪舊值；中途被中斷時下次啟動會接著做（新檔已有的值不會被舊值蓋掉）。
        val legacy = DEVICE_ONLY_KEYS.filter { prefs.contains(it) }
        if (legacy.isNotEmpty()) {
            val all = prefs.all
            val d = devicePrefs.edit()
            for (k in legacy) if (!devicePrefs.contains(k)) when (val v = all[k]) {
                is Boolean -> d.putBoolean(k, v)
                is String -> d.putString(k, v)
                is Int -> d.putInt(k, v)
                is Long -> d.putLong(k, v)
            }
            if (d.commit()) prefs.edit().apply { legacy.forEach { remove(it) } }.commit()
        }
    }

    inner class LongPref(private val key: String, def: Long) {
        private val state = MutableStateFlow(prefs.getLong(key, def))
        val flow: StateFlow<Long> = state.asStateFlow()
        var value: Long
            get() = state.value
            set(v) {
                prefs.edit().putLong(key, v).apply()
                state.value = v
            }
    }

    inner class IntPref(private val key: String, def: Int) {
        private val state = MutableStateFlow(prefs.getInt(key, def))
        val flow: StateFlow<Int> = state.asStateFlow()
        var value: Int
            get() = state.value
            set(v) {
                prefs.edit().putInt(key, v).apply()
                state.value = v
            }
    }

    inner class BoolPref(private val key: String, def: Boolean, private val store: SharedPreferences = prefs /* [FINAL2] */) {
        private val state = MutableStateFlow(store.getBoolean(key, def))
        val flow: StateFlow<Boolean> = state.asStateFlow()
        var value: Boolean
            get() = state.value
            set(v) {
                store.edit().putBoolean(key, v).apply()
                state.value = v
            }
    }

    inner class StringPref(private val key: String, def: String, private val store: SharedPreferences = prefs /* [FINAL2] */) {
        private val state = MutableStateFlow(store.getString(key, def) ?: def)
        val flow: StateFlow<String> = state.asStateFlow()
        var value: String
            get() = state.value
            set(v) {
                store.edit().putString(key, v).apply()
                state.value = v
            }
    }

    val bookId = LongPref("book_id", 0L)
    val lastAccount = LongPref("last_account", 0L)

    /** 上次記支出／收入用的分類（新增時預設帶入） */
    val lastExpenseCat = LongPref("last_expense_cat", 0L)
    val lastIncomeCat = LongPref("last_income_cat", 0L)
    val baseCurrency = StringPref("base_currency", "TWD")

    /** 每月從幾號開始算（1~28） */
    val monthStartDay = IntPref("month_start_day", 1)

    /** 0 週日、1 週一 */
    val weekStart = IntPref("week_start", 0)

    /** 主題色索引 */
    val accent = IntPref("accent", 0)

    /** 0 跟隨系統、1 淺色、2 深色 */
    val darkMode = IntPref("dark_mode", 0)

    /** 0 支出紅收入綠、1 支出綠收入紅、2 不上色 */
    val amountColorMode = IntPref("amount_color_mode", 0)

    /** 0 自動（整數不顯示小數）、1 不顯示小數、2 固定兩位小數 */
    val decimalMode = IntPref("decimal_mode", 0)

    /** 固定收支提前產生：0 到今天、1 到月底、2 到下月底、3 到年底、4 到明年底 */
    val horizon = IntPref("horizon", 0)

    val notePredict = BoolPref("note_predict", true)
    val hideAmounts = BoolPref("hide_amounts", false)

    // [FINAL2] 這三項和 avKey 存在 devicePrefs（不進 Google 雲端備份、不進備份檔）
    val lockEnabled = BoolPref("lock_enabled", false, devicePrefs)
    val patternHash = StringPref("pattern_hash", "", devicePrefs)
    val biometric = BoolPref("biometric", false, devicePrefs)

    val reminderEnabled = BoolPref("reminder_enabled", false)

    /** 一天中的第幾分鐘 */
    val reminderMinutes = IntPref("reminder_minutes", 21 * 60)

    val autoBackup = BoolPref("auto_backup", true)
    val lastAutoBackup = LongPref("last_auto_backup", 0L)
    val lastRateUpdate = LongPref("last_rate_update", 0L)
    val lastPriceUpdate = LongPref("last_price_update", 0L)

    /** 假日判斷：0 台灣國定假日（含補班）、1 只看週末 */
    val holidayMode = IntPref("holiday_mode", 0)

    /** 每月起始日遇假日：0 不調整、1 提前、2 順延 */
    val monthStartAdjust = IntPref("month_start_adjust", 0)

    /** 年度從幾月開始（1~12） */
    val yearStartMonth = IntPref("year_start_month", 1)

    /** 背景跟著主題色微微染色 */
    val themeTint = BoolPref("theme_tint", false)

    /** 金額樣式：0 文字上色、1 色塊底色 */
    val amountStyle = IntPref("amount_style", 0)

    /** Alpha Vantage 免費金鑰（使用者自己申請），用來更新海外股價 */
    val avKey = StringPref("av_key", "", devicePrefs) // [FINAL2]

    // [G6] 股票漲跌顏色：0 紅漲綠跌（台股習慣）、1 跟隨收支顏色
    val stockColorMode = IntPref("stock_color_mode", 0)

    // [G7] 圖示庫的「最近使用」：最多 8 個，以換行分隔，最近的在前
    val recentIcons = StringPref("recent_icons", "")

    // [R2B] 本機自動備份最近一次失敗的時間與原因（成功時清掉）；備份頁、更多頁用來顯示失敗
    val lastAutoBackupErrorAt = LongPref("last_auto_backup_error_at", 0L)
    val lastAutoBackupError = StringPref("last_auto_backup_error", "")

    companion object {
        const val FILE = "settings"
        const val DEVICE_FILE = "device_only" // [FINAL2] 不在備份規則的 include 清單裡

        /** [R2B] 只屬於這支手機的設定：不寫進備份檔，回復備份時保留這支手機目前的值（圖形鎖、生物辨識、Alpha Vantage 金鑰） */
        val DEVICE_ONLY_KEYS = setOf("lock_enabled", "pattern_hash", "biometric", "av_key")
    }
}
