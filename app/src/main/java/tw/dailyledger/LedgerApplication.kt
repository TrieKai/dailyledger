package tw.dailyledger

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import tw.dailyledger.domain.Backup
import tw.dailyledger.domain.Holidays
import tw.dailyledger.widget.requestWidgetUpdate
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class LedgerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val repo = Repo.get(this)
        repo.start()
        repo.scope.launch { runCatching { Backup.autoBackupIfDue(repo) } }
        repo.scope.launch { runCatching { repo.sweepUnusedReceipts() } } // [FINAL2]
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "daily",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DailyWorker>(6, TimeUnit.HOURS).build(),
        )
        Reminders.reschedule(this)
        tw.dailyledger.notion.NotionSync.init(this)
    }
}

/** 每 6 小時：產生固定收支／貸款／自動繳款、自動備份、更新匯率與股價、更新小工具 */
class DailyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val repo = Repo.get(applicationContext)
        repo.ensureSeeded()
        runCatching { Holidays.update(applicationContext) }
        repo.runGenerators()
        runCatching { Backup.autoBackupIfDue(repo) }
        val now = System.currentTimeMillis()
        val s = repo.settings
        if (now - s.lastRateUpdate.value > 12 * 3600_000L) runCatching { repo.refreshRates() }
        if (now - s.lastPriceUpdate.value > 12 * 3600_000L) runCatching { repo.refreshStockPrices() }
        runCatching { repo.refreshPriceHistory() }
        requestWidgetUpdate(applicationContext)
        return Result.success()
    }
}

/** 外部（小工具、通知）要求 App 開啟某個畫面 */
object AppEvents {
    /** 例如 "new:0"（新增支出）、"new:1"、"new:2"、"scan" */
    val pending = MutableStateFlow<String?>(null)
    const val EXTRA = "tw.dailyledger.ACTION"
}

object Reminders {
    private const val CHANNEL = "reminder"

    fun reschedule(context: Context) {
        val s = Repo.get(context).settings
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            context, 1, Intent(context, ReminderReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        am.cancel(pi)
        if (!s.reminderEnabled.value) return
        val m = s.reminderMinutes.value
        var next = LocalDate.now().atTime(m / 60, m % 60)
        if (!next.isAfter(LocalDateTime.now())) next = next.plusDays(1)
        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** [G2] 通知能不能出現：App 的通知沒被關、「記帳提醒」這個類別也沒被關（Android 13 以上沒給權限也算關） */
    fun canNotify(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val ch = context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)
        return ch == null || ch.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** 送出提醒通知；通知被關掉時不送，回傳 false（[G2] 讓測試按鈕能告訴使用者） */
    fun notify(context: Context): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "記帳提醒", NotificationManager.IMPORTANCE_DEFAULT))
        if (!canNotify(context)) return false
        val open = Intent(context, MainActivity::class.java)
            .putExtra(AppEvents.EXTRA, "new:0")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(context, 2, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("今天記帳了嗎？")
            .setContentText("花 10 秒把今天的花費記下來吧")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        // Android 13 以上剛好在這之間被收回權限時會丟 SecurityException
        return runCatching { nm.notify(100, n) }.isSuccess
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders.notify(context)
        Reminders.reschedule(context)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders.reschedule(context)
    }
}
