package tw.dailyledger.motion

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.navigation.NavBackStackEntry

/**
 * 換頁動畫（NavHost）。
 *
 * - 往下一層（帳戶、清單、貸款…）：新頁面的內容備好後（EntranceGate），從右邊整頁滑入蓋住舊頁；
 *   舊頁往左移四分之一並變暗。返回時反過來，預測式返回手勢會讓上層頁面跟著手指移動。
 * - 表單（記帳、交易、各種 *Edit）：欄位與清單載入後，從底部升起蓋住變暗的上一頁，關閉時往下收。
 * - 照片與發票掃描：短暫淡入淡出，讓畫面本身先出現。
 *
 * 移動中的頁面一律不透明，只有下面那頁會變暗、最暗到 72%：第一格畫得慢也不會露出空白視窗，兩頁也不會疊在一起。
 * 往前時新頁畫在上面，返回時離開的頁面畫在上面。下面的時間是基準值，Compose 會乘上系統的動畫縮放；移除動畫時直接切換。
 */
object NavMotion {
    private const val LATERAL = 0
    private const val TASK = 1
    private const val MEDIA = 2

    private const val ENTER_MS = 450
    private const val TASK_ENTER_MS = 500
    /** 往前的動畫在新頁內容備好（EntranceGate）後再等一兩格才開始：組出內容的那一格不算進移動時間 */
    private const val ENTER_DELAY_MS = 32
    private const val BACK_MS = 300
    private const val TASK_BACK_MS = 380
    /** 關閉表單時先等存檔和清單重組，再往下收 */
    private const val TASK_CLOSE_DELAY_MS = 100
    private const val MEDIA_IN_MS = 220
    private const val MEDIA_OUT_MS = 160
    private const val DIM = 0.72f

    /** 往前與返回用：起步平緩，新頁第一格晚到時跳過的只有幾個像素，不像減速曲線一跳就是四分之一個畫面 */
    private val FAST_OUT_SLOW_IN = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
    private val DECELERATE = CubicBezierEasing(0f, 0f, 0.2f, 1f)
    private val LINEAR = CubicBezierEasing(0f, 0f, 1f, 1f)

    /** 往前，新頁面（畫在上面）：等內容備好才開始，見 EntranceGate */
    fun enter(scope: AnimatedContentTransitionScope<NavBackStackEntry>): EnterTransition {
        if (!SystemMotion.animationsOn()) return EnterTransition.None
        val target = scope.targetState
        val kind = kindOf(target)
        if (kind == TASK) {
            // 記帳頁先載入欄位（40～80ms），這段時間先把清單上的提示收掉
            SnackbarHandoff.editorOpens(120 + ((ENTER_DELAY_MS + TASK_ENTER_MS) * SystemMotion.durationScale()).toLong() + 50)
        }
        return when (kind) {
            TASK -> slideInVertically(EntranceGate.forTarget(target).lead(tween(TASK_ENTER_MS, ENTER_DELAY_MS, FAST_OUT_SLOW_IN))) { it }
            MEDIA -> fadeIn(tween(MEDIA_IN_MS, 0, DECELERATE), 0f)
            else -> slideInHorizontally(EntranceGate.forTarget(target).lead(tween(ENTER_MS, ENTER_DELAY_MS, FAST_OUT_SLOW_IN))) { it }
        }
    }

    /** 往前，舊頁面（在下面）：和新頁面同時開始 */
    fun exit(scope: AnimatedContentTransitionScope<NavBackStackEntry>): ExitTransition {
        if (!SystemMotion.animationsOn()) return ExitTransition.None
        val target = scope.targetState
        return when (kindOf(target)) {
            TASK -> fadeOut(EntranceGate.forTarget(target).follow(tween(TASK_ENTER_MS, ENTER_DELAY_MS, LINEAR)), DIM)
            MEDIA -> fadeOut(tween(MEDIA_IN_MS, 0, LINEAR), 1f) // 不動
            else -> {
                val gate = EntranceGate.forTarget(target)
                slideOutHorizontally(gate.follow(tween(ENTER_MS, ENTER_DELAY_MS, FAST_OUT_SLOW_IN))) { -it / 4 } +
                    fadeOut(gate.follow(tween(ENTER_MS, ENTER_DELAY_MS, LINEAR)), DIM)
            }
        }
    }

    /** 返回，露出來的頁面（在下面） */
    fun popEnter(scope: AnimatedContentTransitionScope<NavBackStackEntry>): EnterTransition {
        if (!SystemMotion.animationsOn()) return EnterTransition.None
        val kind = kindOf(scope.initialState)
        val moving = if (kind == TASK) TASK_CLOSE_DELAY_MS + TASK_BACK_MS else BACK_MS
        SnackbarHandoff.pageTransition((moving * SystemMotion.durationScale()).toLong() + 50)
        return when (kind) {
            TASK -> fadeIn(Watched(tween(TASK_BACK_MS, TASK_CLOSE_DELAY_MS, LINEAR)), DIM)
            MEDIA -> EnterTransition.None
            else -> slideInHorizontally(Watched(tween(BACK_MS, 0, FAST_OUT_SLOW_IN))) { -it / 4 } +
                fadeIn(tween(BACK_MS, 0, LINEAR), DIM)
        }
    }

    /** 返回，離開的頁面（畫在上面） */
    fun popExit(scope: AnimatedContentTransitionScope<NavBackStackEntry>): ExitTransition {
        if (!SystemMotion.animationsOn()) return ExitTransition.None
        return when (kindOf(scope.initialState)) {
            TASK -> slideOutVertically(tween(TASK_BACK_MS, TASK_CLOSE_DELAY_MS, FAST_OUT_SLOW_IN)) { it }
            MEDIA -> fadeOut(tween(MEDIA_OUT_MS, 0, LINEAR), 0f)
            else -> slideOutHorizontally(tween(BACK_MS, 0, FAST_OUT_SLOW_IN)) { it }
        }
    }

    internal fun routeOf(entry: NavBackStackEntry?): String = entry?.destination?.route.orEmpty()

    private fun kindOf(entry: NavBackStackEntry): Int {
        val route = routeOf(entry)
        return when {
            route.isEmpty() -> LATERAL
            route.startsWith("photos") || route.startsWith("scan") -> MEDIA
            route.startsWith("entry") || route.startsWith("trade") || route.contains("Edit") -> TASK
            else -> LATERAL
        }
    }

    /** 返回用的動畫（可被預測式返回手勢拖動），本身不變；只要還在產生畫格，頁面的提示就先別出現 */
    private class Watched<T>(private val inner: FiniteAnimationSpec<T>) : FiniteAnimationSpec<T> {
        override fun <V : AnimationVector> vectorize(converter: TwoWayConverter<T, V>): VectorizedFiniteAnimationSpec<V> {
            val v = inner.vectorize(converter)
            return object : VectorizedFiniteAnimationSpec<V> {
                override fun getValueFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V): V {
                    SnackbarHandoff.keepMoving()
                    return v.getValueFromNanos(playTimeNanos, initialValue, targetValue, initialVelocity)
                }

                override fun getVelocityFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V): V =
                    v.getVelocityFromNanos(playTimeNanos, initialValue, targetValue, initialVelocity)

                override fun getDurationNanos(initialValue: V, targetValue: V, initialVelocity: V): Long =
                    v.getDurationNanos(initialValue, targetValue, initialVelocity)

                override fun getEndVelocity(initialValue: V, targetValue: V, initialVelocity: V): V =
                    v.getEndVelocity(initialValue, targetValue, initialVelocity)
            }
        }
    }
}
