package tw.dailyledger.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest

/**
 * App 內的提示訊息（取代 Toast）：任何地方都可以送，App 根部收下來用 Snackbar 顯示。
 * 各畫面的框架（主分頁、次頁面、記帳頁）負責放 SnackbarHost。
 */
object UiMessages {
    class Msg(
        val text: String,
        val actionLabel: String?,
        val long: Boolean,
        val onAction: () -> Unit,
        val onDismiss: () -> Unit,
    )

    private val messages = MutableSharedFlow<Msg>(extraBufferCapacity = 16)
    val flow: SharedFlow<Msg> = messages

    fun show(text: String, long: Boolean = false) {
        messages.tryEmit(Msg(text, null, long, {}, {}))
    }

    /**
     * 帶一個動作（例如「復原」）。
     * [R3B] onDismiss 只在「時間到」或「使用者關掉提示列」時呼叫；被新訊息取代、或畫面被關掉（轉向、App 被收掉）時不呼叫。
     * 所以 onDismiss 只能放「沒做也沒關係」的清理（例如刪除紀錄後清收據檔：沒清到的由啟動時的 sweepUnusedReceipts 處理）。
     */
    fun showWithAction(text: String, actionLabel: String, onAction: () -> Unit, onDismiss: () -> Unit) {
        messages.tryEmit(Msg(text, actionLabel, true, onAction, onDismiss))
    }
}

val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }

/**
 * 在 App 根部收訊息；新的訊息會蓋掉還在顯示的舊訊息。
 * [R3B] 舊訊息被蓋掉時不呼叫它的 onDismiss（以前會當成「沒按動作」，例如馬上把剛刪除紀錄的收據檔刪掉）；
 * 只有時間到或使用者關掉時才呼叫。showSnackbar 被取消會丟 CancellationException，直接往外傳，不當成關掉。
 */
@Composable
fun MessagesEffect(state: SnackbarHostState) {
    LaunchedEffect(state) {
        UiMessages.flow.collectLatest { m ->
            val result = state.showSnackbar(
                message = m.text,
                actionLabel = m.actionLabel,
                withDismissAction = m.actionLabel != null,
                duration = if (m.long) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) m.onAction() else m.onDismiss()
        }
    }
}
