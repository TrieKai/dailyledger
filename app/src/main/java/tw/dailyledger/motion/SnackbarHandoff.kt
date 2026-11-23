package tw.dailyledger.motion

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import java.util.WeakHashMap

/**
 * 讓 App 唯一的提示一次只出現在一個畫面上。
 *
 * App 只有一個提示狀態，但有三個地方會畫它：主分頁、每個次頁面（SubScreen）和記帳頁。以前每個畫面都畫目前的提示，
 * 提示就跟著畫面移動：換頁時兩份提示往相反方向滑；清單的「已記一筆」跟著下一個記帳頁升上來，蓋住分類列；
 * 存檔時先出現在關閉中的記帳頁，又在清單上再出現一次。
 *
 * - 頁面滑動期間，主分頁和次頁面都不畫提示：滑動開始時淡出（往前時可能先等新頁內容，見 EntranceGate），
 *   動作結束後出現在留下來的畫面上。
 * - 打開記帳頁時正在顯示的提示屬於下面的畫面：記帳頁一打開（還在載入欄位時）就收掉，也不畫在記帳頁上。
 *   記帳頁開著時才出現的提示（例如存檔失敗）照樣顯示。
 * - 記帳頁關閉中不畫提示，新的「已記一筆」只會在清單上出現一次。
 */
object SnackbarHandoff {
    private val main = Handler(Looper.getMainLooper())

    /** 換頁動畫進行中時不是 0；頁面的提示區會讀它，所以它一變就重組 */
    private val moving = mutableIntStateOf(0)
    private var movingUntil = 0L
    private val settle = object : Runnable {
        override fun run() {
            if (SystemClock.uptimeMillis() + 2 < movingUntil) {
                main.postAtTime(this, movingUntil)
            } else if (moving.intValue != 0) {
                moving.intValue = 0
            }
        }
    }

    /** 記帳頁（以它的「關閉中」狀態代表）→ 它打開時正在顯示的提示 */
    private val openedWith = WeakHashMap<Any, Any>()
    private val NONE = Any()

    /** App 的提示狀態（最後一次傳進提示區的那個） */
    private var shared: SnackbarHostState? = null

    /** 不畫提示時給提示區的空狀態 */
    private val idle by lazy { SnackbarHostState() }

    /** NavMotion：換頁動畫現在開始，大約持續 [durationMs] */
    internal fun pageTransition(durationMs: Long) {
        runCatching {
            val until = SystemClock.uptimeMillis() + maxOf(0L, durationMs)
            if (until > movingUntil) movingUntil = until
            if (moving.intValue == 0) moving.intValue = 1
            main.removeCallbacks(settle)
            main.postAtTime(settle, movingUntil)
        }
    }

    /** 返回動畫或返回手勢的每一格：頁面的提示再多藏一下 */
    internal fun keepMoving() {
        runCatching {
            val until = SystemClock.uptimeMillis() + 250
            if (until > movingUntil) movingUntil = until // 還沒執行的 settle 會自己延到那時
            if (moving.intValue == 0) {
                moving.intValue = 1
                main.removeCallbacks(settle)
                main.postAtTime(settle, movingUntil)
            }
        }
    }

    /** EntranceGate：往前的新頁面現在開始滑入，大約持續 [durationMs] */
    internal fun entranceStarts(durationMs: Long) = pageTransition(durationMs)

    /**
     * NavMotion：正在打開記帳頁。下面畫面的提示已經用完了：現在就收掉（記帳頁還在載入欄位的 40～80ms 內），
     * 清單才不會在升起的記帳頁底下重新排版。
     */
    internal fun editorOpens(durationMs: Long) {
        pageTransition(durationMs)
        runCatching { shared?.currentSnackbarData?.let { dismissSoon(it) } }
    }

    /** 主分頁與次頁面（SubScreen）的提示區 */
    fun pageHost(state: SnackbarHostState): SnackbarHostState {
        if (state !== idle) shared = state
        return if (moving.intValue != 0) idle else state
    }

    /** 記帳頁的提示區；[leaving] 是記帳頁的「關閉中」狀態 */
    fun editorHost(state: SnackbarHostState, leaving: State<Boolean>): SnackbarHostState {
        if (state !== idle) shared = state
        return try {
            val current = state.currentSnackbarData
            var opened = openedWith[leaving]
            if (opened == null) { // 這個記帳頁第一次組合
                opened = current ?: NONE
                openedWith[leaving] = opened
                if (current != null) dismissSoon(current) // 通常 editorOpens 已經收掉了
            }
            when {
                leaving.value -> idle
                current != null && current === opened -> idle
                else -> state
            }
        } catch (t: Throwable) {
            state
        }
    }

    private fun dismissSoon(data: SnackbarData) {
        main.post { runCatching { data.dismiss() } }
    }
}
