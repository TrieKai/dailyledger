package tw.dailyledger.motion

import android.app.Activity
import android.util.Log
import android.view.View
import android.view.ViewGroup

/**
 * 不讓 Compose 的無障礙與內容擷取同步搶走動畫的畫格。
 *
 * 只要開著任何無障礙服務（例如 MeshiLens 的 MapsAccessibilityService），版面一變 Compose 就會依位置重新走訪、
 * 排序整棵語意樹；開著內容擷取（Android System Intelligence）時還會重建擷取結構。每次在主執行緒上花 7～12ms，
 * 而且只要畫面在動就每 100ms 排一次，200～300ms 的換頁中大約每 100ms 掉一格。
 * 兩者都改成每 500ms 一批，就不會落在換頁動畫中間；輔助服務仍會收到每個變動，最多晚半秒。
 *
 * 這兩個間隔是 Compose 的內部欄位，沒有公開的設定方式，只能用反射改；改不了就維持原狀。
 */
object ComposeTuning {
    private const val INTERVAL_MS = 500L
    private const val COMPOSE_VIEW = "androidx.compose.ui.platform.AndroidComposeView"

    /** MainActivity.onCreate 在 setContent 之後呼叫 */
    fun install(activity: Activity) {
        runCatching {
            val decor = activity.window.decorView
            decor.post(object : Runnable {
                private var attempts = 0
                override fun run() {
                    if (!tune(decor) && ++attempts < 20) decor.postDelayed(this, 50)
                }
            })
        }
    }

    private fun tune(root: View): Boolean {
        val view = find(root) ?: return false
        val a11y = runCatching {
            read(view, "composeAccessibilityDelegate")?.let { write(it, "SendRecurringAccessibilityEventsIntervalMillis", INTERVAL_MS) } != null
        }.getOrDefault(false)
        val capture = runCatching {
            read(view, "contentCaptureManager")?.let { write(it, "SendRecurringContentCaptureEventsIntervalMillis", INTERVAL_MS) } != null
        }.getOrDefault(false)
        Log.i("DailyLedgerMotion", "semantics sync every $INTERVAL_MS ms: accessibility=$a11y, contentCapture=$capture")
        return true
    }

    private fun find(v: View?): View? {
        if (v == null) return null
        if (v.javaClass.name == COMPOSE_VIEW) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun read(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun write(target: Any, name: String, value: Long) {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.setLong(target, value)
    }
}
