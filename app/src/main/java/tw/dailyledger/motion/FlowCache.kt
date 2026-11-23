package tw.dailyledger.motion

import android.os.SystemClock
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong

/**
 * rememberFlow() 的「先顯示上次的資料，再換成最新的」快取。
 *
 * 原本每個畫面都從預設值（通常是空清單）開始，等 Room 查詢回來才顯示，所以換分頁、從記帳頁回來時，
 * 會先閃約 80ms 的「沒有紀錄」。現在每個 Flow 都會記住最新一筆結果，以呼叫位置（factory lambda 的類別）
 * 加上 remember 的 key（帳本、日期範圍…）為鍵；同一個位置、同樣的 key 再組合時，先用上次的值，
 * 最新的查詢結果隨後蓋上。key 不同（別的月份、別的帳本）就和以前一樣。
 *
 * 只有主分頁的畫面參與，而且它們的查詢在背景保持訂閱（最多 16 個，最久沒用的連同快取一起丟掉）：
 * 被其他畫面蓋住時寫入的資料（在記帳頁存了一筆）回來時已經在快取裡，清單直接顯示新的一筆，
 * 不會先顯示舊清單再跳一下。Room 只在資料表有變時才重新查詢；背景訂閱的錯誤一律忽略。
 *
 * 也記錄「新畫面開始載入的清單是否都已拿到第一筆結果」，給換頁動畫的 [EntranceGate] 用。
 */
object FlowCache {
    private const val MAX_ENTRIES = 96
    private const val MAX_WARM = 16

    /** 參與的畫面檔案。只有在背景保持更新時才會拿快取的值，所以只載入一次欄位的表單看到的仍是資料庫目前的狀態 */
    private val PREFIXES = listOf(
        "tw.dailyledger.ui.HomeScreenKt", // 明細、日曆分頁
        "tw.dailyledger.ui.ReportsScreenKt", // 報表分頁
        "tw.dailyledger.ui.AccountScreensKt", // 資產分頁與帳戶明細
        "tw.dailyledger.ui.MoreScreensKt", // 更多分頁
        "tw.dailyledger.ui.EditorScreenKt", // 記帳頁（分類格子、帳戶…）
    )
    private const val EDITOR = "tw.dailyledger.ui.EditorScreenKt"

    /** null 的結果用這個記，快取才不會拿更舊的非 null 值頂替 */
    private val NULL = Any()

    /** 新畫面還在等的清單（等待期間 EntranceGate 先不讓它進場） */
    private val SEQUENCE = AtomicLong()

    /** key → [開始載入時的序號, 當時的 uptime]；以自己為鎖 */
    private val PENDING = HashMap<List<Any?>, LongArray>()
    private const val PENDING_TTL_MS = 2000L

    /** 記帳頁的清單、其他畫面最後一次組合時的序號 */
    @Volatile
    private var editorSeq = 0L

    @Volatile
    private var screenSeq = 0L

    private val LAST: MutableMap<List<Any?>, Any> = Collections.synchronizedMap(
        object : LinkedHashMap<List<Any?>, Any>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Any?>, Any>) = size > MAX_ENTRIES
        },
    )

    private val WARM = object : LinkedHashMap<List<Any?>, Job>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Any?>, Job>): Boolean {
            if (size <= MAX_WARM) return false
            runCatching { eldest.value.cancel() }
            LAST.remove(eldest.key) // 不再保持更新：之後不能再拿它的值
            return true
        }
    }

    private fun key(keys: Array<out Any?>, factory: Any): List<Any?> = buildList(keys.size + 1) {
        add(factory.javaClass.name)
        addAll(keys)
    }

    private fun eligible(factory: Any): Boolean {
        val name = factory.javaClass.name
        return PREFIXES.any { name.startsWith(it) }
    }

    /**
     * collectAsStateWithLifecycle 的初始值。只有這組 key 目前在背景保持訂閱時才拿快取，
     * 拿到的就是資料庫目前的狀態，不會是表單可能載入後又存回去的舊資料。
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> initial(initial: T, keys: Array<out Any?>, factory: Any): T {
        if (!eligible(factory)) return initial
        return try {
            val key = key(keys, factory)
            synchronized(WARM) { if (!WARM.containsKey(key)) return initial }
            when (val cached = LAST[key]) {
                null -> initial // 還沒記到
                NULL -> null as T
                else -> cached as T
            }
        } catch (t: Throwable) {
            initial
        }
    }

    /** 目前的序號；之後才開始載入的清單，對 [pendingSince] 來說都算還在等 */
    internal fun sequence(): Long = SEQUENCE.get()

    /** SubScreen（除了主分頁和記帳頁以外，每個畫面的框架）組合後呼叫 */
    fun screenComposed() {
        screenSeq = SEQUENCE.incrementAndGet()
    }

    /**
     * 在 [sequence] 時開始換過去的畫面，是否已組出內容、而且它開始載入的每個清單都拿到第一筆結果。
     * 記帳頁要先載入欄位才組出畫面，所以它只看記帳頁自己的清單。
     */
    internal fun readySince(sequence: Long, editor: Boolean): Boolean {
        val composed = if (editor) editorSeq > sequence else screenSeq > sequence || editorSeq > sequence
        return composed && !pendingSince(sequence)
    }

    /** 在 [sequence] 之後開始載入的清單，是否還有沒拿到第一筆結果的 */
    private fun pendingSince(sequence: Long): Boolean {
        val now = SystemClock.uptimeMillis()
        synchronized(PENDING) {
            var waiting = false
            val it = PENDING.values.iterator()
            while (it.hasNext()) {
                val p = it.next()
                if (now - p[1] > PENDING_TTL_MS) it.remove() else if (p[0] > sequence) waiting = true
            }
            return waiting
        }
    }

    private fun record(key: List<Any?>, value: Any?) {
        LAST[key] = value ?: NULL
        synchronized(PENDING) { if (PENDING.isNotEmpty()) PENDING.remove(key) }
    }

    /** 包住 remember 的 Flow：每次有新結果都記下來，給下一次組合用 */
    fun <T> track(flow: Flow<T>, keys: Array<out Any?>, factory: Any): Flow<T> {
        val seq = SEQUENCE.incrementAndGet()
        if (factory.javaClass.name.startsWith(EDITOR)) editorSeq = seq else screenSeq = seq
        if (!eligible(factory)) return flow
        return try {
            val key = key(keys, factory)
            if (LAST[key] == null) synchronized(PENDING) { PENDING[key] = longArrayOf(seq, SystemClock.uptimeMillis()) }
            keepWarm(key, flow)
            flow.onEach { record(key, it) }
        } catch (t: Throwable) {
            flow
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun keepWarm(key: List<Any?>, upstream: Flow<*>) {
        synchronized(WARM) {
            if (WARM[key] != null) return // 已經在背景訂閱（get 也會更新最近使用的順序）
            runCatching {
                WARM[key] = upstream.onEach { record(key, it) }.catch { }.launchIn(GlobalScope)
            }
        }
    }
}
