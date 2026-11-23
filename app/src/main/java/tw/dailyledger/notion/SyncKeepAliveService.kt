package tw.dailyledger.notion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

/**
 * Notion 匯入期間讓 App 維持前景服務，螢幕關掉後系統也不會切斷網路或凍結它。
 * 啟動 4 秒後每 2 秒看一次 NotionSync 是否還在同步，連續兩次沒有就自己結束；最多 3 小時。
 */
class SyncKeepAliveService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var startedAt = 0L
    private var idleChecks = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dailyledger:notion-sync")
                .apply {
                    setReferenceCounted(false)
                    acquire(MAX_MS)
                }
            startedAt = SystemClock.elapsedRealtime()
            handler.postDelayed(watchdog, GRACE_MS)
        }
        idleChecks = 0
        return START_NOT_STICKY
    }

    private fun goForeground(): Boolean = runCatching {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Notion 匯入進度", NotificationManager.IMPORTANCE_LOW))
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("正在從 Notion 匯入帳目")
            .setContentText("螢幕關掉也會繼續，匯入完成會自動結束")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            builder.setContentIntent(PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, builder.build())
        }
    }.isSuccess

    private val watchdog = object : Runnable {
        override fun run() {
            idleChecks = if (NotionSync.state.value.syncing) 0 else idleChecks + 1
            if (idleChecks >= 2 || SystemClock.elapsedRealtime() - startedAt > MAX_MS) {
                stopSelf()
                return
            }
            handler.postDelayed(this, POLL_MS)
        }
    }

    /** Android 15 起 dataSync 前景服務有時間上限，到了就結束 */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(watchdog)
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "notion_sync_progress"
        private const val NOTIF_ID = 0x4e53
        private const val GRACE_MS = 4_000L
        private const val POLL_MS = 2_000L
        private const val MAX_MS = 3L * 60 * 60 * 1000

        /**
         * 同步開始時呼叫。系統不允許時（例如背景定時工作不能啟動前景服務）什麼都不做：
         * 那種同步本來就在 WorkManager 的工作裡，有網路可用。
         */
        fun start(context: Context) {
            val app = context.applicationContext ?: context
            runCatching { app.startForegroundService(Intent(app, SyncKeepAliveService::class.java)) }
        }
    }
}
