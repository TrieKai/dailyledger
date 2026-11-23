package tw.dailyledger.motion

import android.os.SystemClock
import android.util.Log
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.navigation.NavBackStackEntry

/**
 * 一次往前換頁的延後進場，類似 Fragment 的 postponeEnterTransition()。
 *
 * 記帳頁的欄位是非同步載入，分類格子來自 Room 的 Flow；App 剛啟動後第一次打開時，畫面有 100～200ms 沒有內容。
 * 只按時間跑的滑入會先出現在半路、內容空白，等格子組好時停一下，再衝到頂；帳戶頁也會先閃一下「還沒有紀錄」。
 *
 * 新頁面的動畫（lead）會停在起點，直到畫面組好、而且它開始載入的每個清單都拿到第一筆結果（FlowCache），
 * 最多等 [MAX_WAIT_MS]。舊頁面的動畫（follow）跟著 lead 一起開始，所以下面那頁要等新頁真的開始動才變暗。
 *
 * 開始之後，每一格依畫格時間前進，最多比一格 60Hz 多一點：App 晚到的那一格讓動作停一格，而不是跳過一段，滑動就不會跳。
 * 回報給 Compose 的總時間包含最長的等待和晚到畫格的寬限；超過之後 Compose 直接顯示終點。
 */
internal class EntranceGate private constructor(
    private val target: NavBackStackEntry,
    private val startUptime: Long,
    private val flowSequence: Long,
    durationScale: Float,
) {
    /** 記帳頁：要等它自己的清單；它是先載入欄位、之後才組出清單 */
    private val editor = NavMotion.routeOf(target).startsWith("entry")

    /** 播放時間的單位：Compose 會把實際時間除以動畫縮放 */
    private val scale = if (durationScale > 0.05f) durationScale else 1f
    private val capNanos = (STEP_CAP_NS / scale).toLong()
    private val extraNanos = ((MAX_WAIT_MS + SLACK_MS) * 1_000_000L / scale).toLong()
    private var leadStarted = false
    private var leadMoved = false
    private var leadClock = -1L
    private var followClock = -1L

    /** 新頁面的動畫 */
    fun <T> lead(inner: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = Spec(inner, this, lead = true)

    /** 舊頁面的動畫 */
    fun <T> follow(inner: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = Spec(inner, this, lead = false)

    /** 新頁面開始移動：頁面的提示在剩下的滑動期間先讓開 */
    private fun leadMoving(innerPlayNanos: Long) {
        if (leadMoved) return
        leadMoved = true
        val s = SystemMotion.durationScale()
        SnackbarHandoff.entranceStarts((innerPlayNanos / 1_000_000L * (if (s > 0f) s else 1f)).toLong() + 50)
    }

    private fun timedOut() = SystemClock.uptimeMillis() - startUptime >= MAX_WAIT_MS

    /** 這次換頁的某個動畫現在能不能開始 */
    private fun mayStart(lead: Boolean, initial: AnimationVector, target: AnimationVector): Boolean {
        if (!lead) return leadStarted || timedOut()
        if (initial == target) return true // 沒有要移動
        if (leadStarted) return true
        val timedOut = timedOut()
        if (timedOut || FlowCache.readySince(flowSequence, editor)) {
            leadStarted = true
            if (DEBUG) Log.i(TAG, "entrance held ${SystemClock.uptimeMillis() - startUptime} ms" + if (timedOut) " (timed out)" else "")
            return true
        }
        return false
    }

    private class Spec<T>(
        private val inner: FiniteAnimationSpec<T>,
        private val gate: EntranceGate,
        private val lead: Boolean,
    ) : FiniteAnimationSpec<T> {
        override fun <V : AnimationVector> vectorize(converter: TwoWayConverter<T, V>): VectorizedFiniteAnimationSpec<V> =
            Clock(inner.vectorize(converter), gate, lead)
    }

    /**
     * 一個動畫的時鐘。動畫值的起點或終點一變（例如記帳頁拿到尺寸），Compose 就會建一個新的；
     * 角色（lead／follow）已經開始後才建的時鐘，從角色目前的時間接著走，不會重新開始。
     */
    private class Clock<V : AnimationVector>(
        private val inner: VectorizedFiniteAnimationSpec<V>,
        private val gate: EntranceGate,
        private val lead: Boolean,
    ) : VectorizedFiniteAnimationSpec<V> {
        private var started = false

        /** 開始時沒有要移動；之後真的要動就重新等閘門 */
        private var startedStill = false
        private var lastPlay = 0L
        private var clock = 0L
        private var lastTickNanos = 0L

        private fun tick(play: Long, initial: V, target: V) {
            val moves = initial != target
            if (started && startedStill && moves) started = false
            if (!started) {
                lastPlay = play
                if (!gate.mayStart(lead, initial, target)) return
                started = true
                startedStill = !moves
                val shared = if (lead) gate.leadClock else gate.followClock
                clock = if (moves && shared > 0) shared else 0
                lastTickNanos = System.nanoTime()
                if (lead && moves) gate.leadMoving(inner.getDurationNanos(initial, target, initial))
                return
            }
            if (play <= lastPlay) { // 同一格，或 Compose 倒回去：停住
                lastPlay = minOf(lastPlay, play)
                return
            }
            val now = System.nanoTime()
            val frameNanos = ((play - lastPlay) * gate.scale).toLong() // 這一格的實際時間
            val catchUp = now - lastTickNanos < frameNanos * CATCH_UP_SHARE
            lastTickNanos = now
            // 晚到的一格之後，下一格會馬上跟上，兩格只看得到一格：跟上的那格停住，不多走一步
            if (!catchUp) clock += minOf(play - lastPlay, gate.capNanos)
            lastPlay = play
            if (moves) {
                if (lead) gate.leadClock = clock else gate.followClock = clock
            }
        }

        override fun getValueFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V): V {
            tick(playTimeNanos, initialValue, targetValue)
            if (!started) return initialValue
            return inner.getValueFromNanos(clock, initialValue, targetValue, initialVelocity)
        }

        override fun getVelocityFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V): V =
            inner.getVelocityFromNanos(if (started) clock else 0L, initialValue, targetValue, initialVelocity)

        override fun getDurationNanos(initialValue: V, targetValue: V, initialVelocity: V): Long =
            inner.getDurationNanos(initialValue, targetValue, initialVelocity) + gate.extraNanos

        override fun getEndVelocity(initialValue: V, targetValue: V, initialVelocity: V): V =
            inner.getEndVelocity(initialValue, targetValue, initialVelocity)
    }

    companion object {
        /** 最多等新頁面的內容這麼久，時間到就照樣開始 */
        private const val MAX_WAIT_MS = 350L

        /** 開始移動後，給晚到畫格的寬限 */
        private const val SLACK_MS = 200L

        /** 每格最多前進的時間：一格 60Hz 再加一點誤差 */
        private const val STEP_CAP_NS = 20_000_000L

        /** 同一次換頁在這段時間內建立的動畫共用一個閘門 */
        private const val SAME_NAVIGATION_MS = 1000L

        /** 和上一格的間隔不到自己畫格時間這個比例，就是晚到之後的補格，兩格只看得到一格。用比例，任何更新率都適用 */
        private const val CATCH_UP_SHARE = 0.2f

        /** 每次延後進場都記到 logcat（DailyLedgerMotion） */
        private const val DEBUG = false
        private const val TAG = "DailyLedgerMotion"

        private var current: EntranceGate? = null

        /** 往 [target] 這次換頁的閘門；同一次換頁的 enter() 和 exit() 共用 */
        @Synchronized
        fun forTarget(target: NavBackStackEntry): EntranceGate {
            val now = SystemClock.uptimeMillis()
            current?.let { if (it.target === target && now - it.startUptime < SAME_NAVIGATION_MS) return it }
            return EntranceGate(target, now, FlowCache.sequence(), SystemMotion.durationScale()).also { current = it }
        }
    }
}
