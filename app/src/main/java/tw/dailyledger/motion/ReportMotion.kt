package tw.dailyledger.motion

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlin.math.max
import kotlin.math.min

/** 報表的動畫要不要播：系統移除動畫、或動畫時間長度設成關閉時都不播，直接顯示最後的樣子 */
internal fun reportMotionOn(): Boolean = SystemMotion.animationsOn() && SystemMotion.durationScale() > 0f

/** 進場的元素：第一格就開始動，慢慢停下 */
private val DECELERATE = CubicBezierEasing(0f, 0f, 0.2f, 1f)

/**
 * 報表圖表的進場時鐘（收支、趨勢、資產三個檢視各自一個）。
 *
 * 檢視出現時，或收支換了期間、收支類型、分組的新資料到齊時，換一個新的時鐘從頭開始（[rememberChartEntrance]），
 * 每個圖表畫的時候讀它：
 * - 圓環從 12 點鐘方向順時針畫出
 * - 每日（每月）長條從底部長高，由左到右依序開始
 * - 排行的比例條由左填滿
 * - 折線由左往右畫出
 * 同一段期間多了一筆紀錄（記帳、同步）不換時鐘，圖表直接顯示新的數字；
 * 時鐘跑完之後才組合的圖表（例如展開類別後的子類別比例條）直接是完整的樣子。
 *
 * 時鐘依實際畫出的畫格前進：開始後的第一格只算一格 60Hz（16.7ms），之後每格最多也只算 16.7ms，
 * 新檢視的第一格畫得慢也不會吃掉動作的開頭。時間跟著系統的動畫縮放；移除動畫時圖表直接畫完整。
 */
@Stable
class ChartEntrance internal constructor(animate: Boolean, private val scale: Float = 1f) {
    /**
     * 開始後經過的時間（已除以動畫縮放）；跑完或不播時是 [DONE]。
     * 圓環、長條、折線在畫的時候讀它，每格只重畫；排行比例條在組合時讀，每格重組那一列
     */
    private var elapsedMs by mutableFloatStateOf(if (animate) 0f else DONE)
    private var lastFrameNanos = NO_FRAME

    /** 圓環已經畫出的比例（0～1），從 12 點鐘方向順時針，見 [donutVisibleSweep] */
    fun donut(): Float = at(0f, DONUT_MS)

    /** [n] 根長條裡第 [i] 根的高度比例：左邊第一根先長，最右邊一根晚 280ms */
    fun bar(i: Int, n: Int): Float = at(BAR_DELAY_MS + if (n > 1) BAR_SPREAD_MS * i / (n - 1) else 0f, BAR_MS)

    /** 排行比例條填滿的比例 */
    fun fill(): Float = at(FILL_DELAY_MS, FILL_MS)

    /** 折線畫到寬度的多少 */
    fun line(): Float = at(0f, LINE_MS)

    /** 開始後 [delayMs] 才起步、持續 [durationMs] 的一段，目前的進度 */
    private fun at(delayMs: Float, durationMs: Float): Float {
        val x = (elapsedMs - delayMs) / durationMs
        return when {
            x <= 0f -> 0f
            x >= 1f -> 1f
            else -> DECELERATE.transform(x)
        }
    }

    /** 每畫一格前進一次；回傳還要不要下一格 */
    internal fun onFrame(frameTimeNanos: Long): Boolean {
        if (elapsedMs == DONE) return false
        val stepMs = if (lastFrameNanos == NO_FRAME) {
            // 新檢視出現的那一格：只算一格，不算它實際花的（通常很長的）時間，圖表從下一格開始動
            MAX_STEP_MS
        } else {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000f).coerceIn(0f, MAX_STEP_MS)
        }
        lastFrameNanos = frameTimeNanos
        val next = elapsedMs + stepMs / scale
        elapsedMs = if (next >= TOTAL_MS) DONE else next
        return elapsedMs != DONE
    }

    internal suspend fun run() {
        var running = elapsedMs != DONE
        while (running) running = withFrameNanos { onFrame(it) }
    }

    private companion object {
        const val DONUT_MS = 650f
        const val BAR_DELAY_MS = 80f
        /** 最後一根長條比第一根晚開始多久 */
        const val BAR_SPREAD_MS = 280f
        const val BAR_MS = 420f
        const val FILL_DELAY_MS = 120f
        const val FILL_MS = 600f
        const val LINE_MS = 700f
        /** 所有動作都在這之前結束 */
        const val TOTAL_MS = 800f
        const val MAX_STEP_MS = 16.7f
        const val DONE = Float.MAX_VALUE
        const val NO_FRAME = Long.MIN_VALUE
    }
}

/**
 * 圖表的進場時鐘。[key] 變了（用 equals 比較）就換一個新的時鐘從頭開始；第一次組合時也會開始。
 * 呼叫的位置要在「有資料才畫圖表」的判斷之後，資料到齊、圖表第一次出現時才開始。
 */
@Composable
internal fun rememberChartEntrance(key: Any?): ChartEntrance {
    val entrance = remember(key) {
        val scale = SystemMotion.durationScale()
        ChartEntrance(animate = scale > 0f && SystemMotion.animationsOn(), scale = scale)
    }
    LaunchedEffect(entrance) { entrance.run() }
    return entrance
}

/**
 * 圓環上從 [startDeg]（-90 = 12 點鐘方向）開始、應該掃過 [sweepDeg] 度的一塊，在進度 [progress] 時要畫幾度。
 * 0 以下就不畫這一塊。
 */
internal fun donutVisibleSweep(startDeg: Float, sweepDeg: Float, progress: Float): Float =
    max(0f, min(sweepDeg, 360f * progress - (startDeg + 90f)))

/**
 * 排行裡展開的內容（類別底下的子項目、群組裡的帳目）。
 *
 * 展開時高度從 0 長出，長到 40% 之前同時淡入；收合時保持不透明，被往上收的下緣切掉，
 * 下面的列跟著下緣移動，收完才移除內容。移除動畫時直接出現、直接消失。
 */
@Composable
internal fun RankReveal(visible: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (reportMotionOn()) {
        AnimatedVisibility(visible, enter = RevealEnter, exit = RevealExit) {
            Column(modifier, content = content)
        }
    } else if (visible) {
        Column(modifier, content = content)
    }
}

private const val OPEN_MS = 350
private const val CLOSE_MS = 300

/** 展開時，高度長到這個比例就完全不透明 */
private const val FADE_PORTION = 0.4f

private val RevealFade = Easing { x -> min(1f, DECELERATE.transform(x) / FADE_PORTION) }

private val RevealEnter: EnterTransition =
    expandVertically(tween(OPEN_MS, easing = DECELERATE), expandFrom = Alignment.Top) +
        fadeIn(tween(OPEN_MS, easing = RevealFade))

private val RevealExit: ExitTransition = shrinkVertically(tween(CLOSE_MS, easing = DECELERATE), shrinkTowards = Alignment.Top)
