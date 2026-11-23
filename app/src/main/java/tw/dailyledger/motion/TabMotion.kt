package tw.dailyledger.motion

import android.view.Choreographer
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer

/**
 * 底部分頁切換的淡入（Material 3 fade through 的進場那一半），加在分頁容器上；底部導覽列不在這層裡。
 *
 * 分頁內容是同一個 composable，換分頁時直接換掉，畫面上不會同時有新舊兩個分頁。
 * 這一層看到新的分頁時，讓新分頁從 70% 不透明、98% 大小淡入並回到原大小。
 *
 * 進度依實際畫出的畫格前進，每格最多算一格 60Hz（16.7ms），而且新分頁第一格畫出來之後才開始算：
 * 分頁第一次組合可能要 30～60ms，用時鐘計時的話那一格會吃掉一半的淡入，看起來像直接切換。
 * 時間跟著系統的動畫縮放；移除動畫時直接切換。
 */
@Composable
fun rememberTabFadeThrough(tab: IntState): Modifier = remember(tab) {
    val layer = TabFadeLayer(tab)
    Modifier.graphicsLayer { layer.update(this) }
}

private class TabFadeLayer(private val tab: IntState) : Choreographer.FrameCallback {
    private val tick = mutableIntStateOf(0)
    private var lastTab = UNSET
    private var animating = false
    private var waitingFirstFrame = false
    private var lastFrameNanos = 0L
    private var elapsedMs = 0f
    private var durationMs = 1f
    private var looping = false

    fun update(scope: GraphicsLayerScope) {
        val current = tab.intValue // 換分頁時重新執行這一層
        tick.intValue // 動畫中每一格重新執行
        if (lastTab == UNSET) {
            lastTab = current // 第一次畫：不做動畫
        } else if (current != lastTab) {
            lastTab = current
            val d = BASE_MS * SystemMotion.durationScale()
            if (d > 0f) {
                durationMs = d
                elapsedMs = 0f
                animating = true
                waitingFirstFrame = true // 新分頁的第一格畫出來之後才開始算
                startLoop()
            } else {
                animating = false
            }
        }
        val p = if (animating) minOf(1f, elapsedMs / durationMs) else 1f
        val alpha = START_ALPHA + (1f - START_ALPHA) * FADE.transform(minOf(1f, p / FADE_PORTION))
        val scale = START_SCALE + (1f - START_SCALE) * SETTLE.transform(p)
        scope.alpha = alpha
        scope.scaleX = scale
        scope.scaleY = scale
    }

    private fun startLoop() {
        if (looping) return
        looping = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!animating) {
            looping = false
            return
        }
        if (waitingFirstFrame) {
            waitingFirstFrame = false
            lastFrameNanos = frameTimeNanos
        } else {
            val delta = (frameTimeNanos - lastFrameNanos) / 1_000_000f
            lastFrameNanos = frameTimeNanos
            elapsedMs += delta.coerceIn(0f, MAX_STEP_MS)
        }
        if (elapsedMs >= durationMs) {
            elapsedMs = durationMs
            animating = false
            looping = false
        } else {
            Choreographer.getInstance().postFrameCallback(this)
        }
        tick.intValue++ // 用新的進度重畫這一層
    }

    private companion object {
        const val UNSET = Int.MIN_VALUE
        const val BASE_MS = 360f
        const val START_SCALE = 0.98f
        const val START_ALPHA = 0.70f
        const val FADE_PORTION = 0.70f
        const val MAX_STEP_MS = 16.7f
        val FADE = CubicBezierEasing(0f, 0f, 1f, 1f) // 線性
        val SETTLE = CubicBezierEasing(0f, 0f, 0.2f, 1f) // 減速
    }
}
