package tw.dailyledger.motion

import android.animation.ValueAnimator
import android.os.Build

/** 系統的動畫設定（開發人員選項的「動畫時間長度」、無障礙的「移除動畫」） */
internal object SystemMotion {
    /** 測試用：當成系統開了「移除動畫」 */
    const val SIMULATE_REDUCED_MOTION = false

    /** 動畫時間要乘上的倍數；移除動畫時是 0 */
    fun durationScale(): Float {
        if (SIMULATE_REDUCED_MOTION) return 0f
        return runCatching {
            when {
                Build.VERSION.SDK_INT >= 33 -> ValueAnimator.getDurationScale()
                ValueAnimator.areAnimatorsEnabled() -> 1f
                else -> 0f
            }
        }.getOrDefault(1f)
    }

    fun animationsOn(): Boolean {
        if (SIMULATE_REDUCED_MOTION) return false
        return runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
    }
}
