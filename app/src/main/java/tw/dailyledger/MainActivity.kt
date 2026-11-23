package tw.dailyledger

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import tw.dailyledger.motion.ComposeTuning
import tw.dailyledger.ui.LedgerRoot

/** FragmentActivity：指紋解鎖（BiometricPrompt）需要 */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // 頂部是彩色標題列，狀態列固定用白色圖示
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        val repo = Repo.get(this)
        setContent { LedgerRoot(repo) }
        // 無障礙與內容擷取的同步改成每 500ms 一批，不搶換頁動畫的畫格
        ComposeTuning.install(this)
    }

    override fun onResume() {
        super.onResume()
        // 從 Notion 匯入 ChatGPT 記的帳（距離上次超過一分鐘才會真的去抓）
        tw.dailyledger.notion.NotionSync.syncIfDue(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val action = intent?.getStringExtra(AppEvents.EXTRA) ?: return
        AppEvents.pending.value = action
        intent.removeExtra(AppEvents.EXTRA)
    }
}
