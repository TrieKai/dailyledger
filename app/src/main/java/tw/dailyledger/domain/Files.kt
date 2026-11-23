package tw.dailyledger.domain

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tw.dailyledger.AmountInput
import tw.dailyledger.Repo
import tw.dailyledger.data.EntryType
import tw.dailyledger.data.LedgerDatabase
import tw.dailyledger.data.Settings
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max

/** 收據照片：縮到長邊 1600px 後存成 JPEG */
object Photos {
    suspend fun importPhoto(context: Context, uri: Uri, dir: File): String? = withContext(Dispatchers.IO) {
        var out: File? = null
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
            val raw = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@withContext null
            // [R3B] BitmapFactory 不會套用 EXIF 方向，重新壓成 JPEG 也不帶 EXIF：先照 EXIF 轉正再存，不然直拍的收據會存成橫的
            val bmp = applyExifOrientation(raw, exifOrientation(context, uri))
            val name = UUID.randomUUID().toString() + ".jpg"
            val f = File(dir, name)
            out = f
            val ok = f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            bmp.recycle()
            if (!ok) return@withContext null
            out = null // 存好了，不要在 finally 刪掉
            name
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c // [R3B] 取消不當成讀取失敗
        } catch (t: Throwable) {
            null // 讀不到、格式不支援、記憶體不夠：回傳 null，記帳頁顯示「照片讀取失敗」
        } finally {
            out?.delete() // [R3B] 壓縮失敗時不留半個檔
        }
    }

    // [R3B] 讀照片的 EXIF 方向（android.media.ExifInterface，minSdk 26 可以直接讀 InputStream）；讀不到當作正向
    private fun exifOrientation(context: Context, uri: Uri): Int = try {
        context.contentResolver.openInputStream(uri)?.use {
            android.media.ExifInterface(it).getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL,
            )
        } ?: android.media.ExifInterface.ORIENTATION_NORMAL
    } catch (c: kotlinx.coroutines.CancellationException) {
        throw c
    } catch (e: Exception) {
        android.media.ExifInterface.ORIENTATION_NORMAL
    }

    // [R3B] 依 EXIF 方向轉正（含鏡像的四種）；不用轉時回傳原圖，有轉時回收原圖
    private fun applyExifOrientation(src: Bitmap, orientation: Int): Bitmap {
        val m = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.setScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.setRotate(180f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                m.setRotate(180f)
                m.postScale(-1f, 1f)
            }
            android.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.setRotate(90f)
                m.postScale(-1f, 1f)
            }
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.setRotate(90f)
            android.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.setRotate(-90f)
                m.postScale(-1f, 1f)
            }
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.setRotate(-90f)
            else -> return src
        }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (rotated !== src) src.recycle()
        return rotated
    }
}

/** 備份：資料庫 + 設定 + 收據照片打包成 zip */
object Backup {
    private const val DB = "ledger.db"
    private const val PREFS = "settings.xml"

    private fun checkpoint(repo: Repo) {
        repo.db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
    }

    suspend fun export(repo: Repo, out: OutputStream) = withContext(Dispatchers.IO) {
        checkpoint(repo)
        val ctx = repo.app
        ZipOutputStream(out).use { zip ->
            fun add(name: String, file: File) {
                if (!file.exists()) return
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            add(DB, ctx.getDatabasePath(LedgerDatabase.NAME))
            // [R2B] 設定檔不含圖形鎖與金鑰（Settings.DEVICE_ONLY_KEYS）：另寫一份過濾過的設定檔再放進備份
            synchronized(prefsExportLock) {
                val filtered = writeExportPrefs(repo)
                try {
                    add(PREFS, filtered)
                } finally {
                    ctx.deleteSharedPreferences(EXPORT_PREFS)
                }
            }
            repo.receiptsDir.listFiles()?.forEach { add("receipts/${it.name}", it) }
        }
    }

    /** 從 zip 回復；成功後需要重新啟動 App */
    suspend fun restore(repo: Repo, input: InputStream) = withContext(Dispatchers.IO) {
        val ctx = repo.app
        val tmp = File(ctx.cacheDir, "restore").apply {
            deleteRecursively()
            mkdirs()
        }
        ZipInputStream(input).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                val target = File(tmp, e.name).canonicalFile
                require(target.path.startsWith(tmp.canonicalPath)) { "備份檔格式錯誤" }
                if (!e.isDirectory) {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                }
                e = zip.nextEntry
            }
        }
        val dbFile = File(tmp, DB)
        val header = ByteArray(15)
        if (dbFile.exists()) dbFile.inputStream().use { it.read(header) }
        if (String(header) != "SQLite format 3") {
            tmp.deleteRecursively()
            throw IllegalArgumentException("不是日常帳本的備份檔")
        }
        // [G2] 回復前先把目前的資料另存一份本機備份；存不了就不回復，避免目前的資料找不回來。
        // 不寫設定（lastAutoBackup）：設定檔等一下會被備份裡的覆蓋，這時寫入可能蓋掉回復的設定。
        // [R2B] 從這裡到換好資料庫都拿著 autoLock，並標記回復中：背景的自動備份不會在資料庫關閉時插進來，
        // 也不會寫設定（設定一寫就會把記憶體裡的舊設定整份寫回，蓋掉剛回復的設定檔）。
        autoLock.withLock { restoreLocked(repo, ctx, tmp) }
    }

    // [R2B] 回復的後半段（呼叫端持有 autoLock）
    private suspend fun restoreLocked(repo: Repo, ctx: Context, tmp: File) {
        try {
            writeAutoBackup(repo, BEFORE_RESTORE)
        } catch (t: Throwable) {
            tmp.deleteRecursively()
            if (t is kotlinx.coroutines.CancellationException) throw t // [R3E] 取消照樣往外丟，不包成失敗
            throw IllegalStateException("目前的資料無法先另存（${reason(t)}），所以沒有回復", t)
        }
        // [R2B] 先準備好要換上的設定檔：備份裡的設定，但圖形鎖、生物辨識、金鑰維持這支手機目前的值
        val stagedPrefs = try {
            File(tmp, PREFS).takeIf { it.exists() }?.let { stageRestoredPrefs(repo, it) }
        } catch (t: Throwable) {
            tmp.deleteRecursively()
            throw t
        }
        val dbFile = File(tmp, DB)
        val dbPath = ctx.getDatabasePath(LedgerDatabase.NAME)
        // [G2] 先把資料庫複製到旁邊，複製成功才關資料庫換上去，複製失敗時原本的資料庫不受影響
        val staged = File(dbPath.path + ".restore")
        try {
            dbFile.copyTo(staged, overwrite = true)
            // [FINAL] 收據照片也在關資料庫之前複製：照片多、空間不足時最容易在這一步失敗，
            // 這時資料庫和設定都還沒動，App 照常可以用（這次新複製的照片會刪掉）
            copyReceipts(File(tmp, "receipts"), repo.receiptsDir)
        } catch (t: Throwable) {
            staged.delete()
            tmp.deleteRecursively()
            throw t
        }
        restoring = true // [R2B] 之後 App 會重新啟動，不再做自動備份、不再寫設定
        // [FINAL] 資料庫一關閉就只能重新啟動 App：之後任何一步失敗都丟出 RestoreIncompleteException，
        // 畫面看到這個例外就說明並重新啟動，不回到可操作的狀態
        var dbReplaced = false
        try {
            repo.db.close()
            File(dbPath.path + "-wal").delete()
            File(dbPath.path + "-shm").delete()
            if (!staged.renameTo(dbPath)) {
                staged.copyTo(dbPath, overwrite = true)
                staged.delete()
            }
            dbReplaced = true
            // [FINAL] 先寫到暫存檔再改名：寫到一半失敗時，原本的設定檔不會變成壞掉的半份
            stagedPrefs?.let { replaceFile(it, File(ctx.dataDir, "shared_prefs/${Settings.FILE}.xml")) }
        } catch (t: Throwable) {
            throw RestoreIncompleteException(
                if (dbReplaced) {
                    "帳本資料已換成備份內容，但設定沒有回復（${reason(t)}），設定維持回復前的樣子"
                } else {
                    "帳本資料沒有換好（${reason(t)}）。重新啟動後如果資料不對，請在這頁用「回復前自動保存」那份本機備份回復"
                },
                t,
            )
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** [FINAL] 回復時資料庫已關閉但沒有全部完成：只能重新啟動 App，畫面不可以回到可操作的狀態 */
    class RestoreIncompleteException(message: String, cause: Throwable) : Exception(message, cause)

    /**
     * [FINAL] 把備份裡的收據照片複製到收據資料夾。檔名是隨機產生的，已經有同名、同大小的檔案就是同一張，跳過；
     * 每張先寫到 .part 再改名，不會留下寫一半的照片。中途失敗時刪掉這次新增的照片，再丟出例外。
     */
    private fun copyReceipts(from: File, to: File) {
        val files = from.listFiles() ?: return
        to.mkdirs()
        val added = mutableListOf<File>()
        try {
            for (f in files) {
                if (!f.isFile) continue
                val target = File(to, f.name)
                if (target.exists() && target.length() == f.length()) continue
                val existed = target.exists()
                replaceFile(f, target)
                if (!existed) added += target
            }
        } catch (t: Throwable) {
            added.forEach { it.delete() }
            throw t
        }
    }

    /** [FINAL] 先複製到同資料夾的暫存檔，完整寫完才改名蓋過 target；失敗時 target 維持原樣 */
    private fun replaceFile(src: File, target: File) {
        val part = File(target.path + ".part")
        try {
            src.copyTo(part, overwrite = true)
            if (!part.renameTo(target)) error("無法寫入 ${target.name}")
        } finally {
            part.delete()
        }
    }

    fun autoDir(context: Context): File = File(context.getExternalFilesDir(null) ?: context.filesDir, "backups").apply { mkdirs() }

    fun autoBackups(context: Context): List<File> =
        autoDir(context).listFiles { f -> f.name.endsWith(".zip") }?.sortedByDescending { it.name } ?: emptyList()

    /** 每天最多自動備份一次，保留最近 7 份 */
    suspend fun autoBackupIfDue(repo: Repo) {
        autoLock.withLock {
            val s = repo.settings
            if (restoring) return // [R2B]
            if (!s.autoBackup.value) return
            if (System.currentTimeMillis() - s.lastAutoBackup.value < 20 * 3600_000L) return
            backupNowLocked(repo)
        }
    }

    // ---------------- [G2] 立即備份、回復前備份 ----------------

    /** 回復前自動保存的檔名後綴 */
    const val BEFORE_RESTORE = "-before-restore"

    /** 同一時間只做一份本機備份（啟動、背景工作、按鈕可能同時觸發） */
    private val autoLock = Mutex()

    /** 立即備份到本機，不看「每天自動備份」開關和間隔；失敗會丟出例外。回傳完成時間 */
    suspend fun autoBackupNow(repo: Repo): Long = autoLock.withLock { backupNowLocked(repo) }

    private suspend fun backupNowLocked(repo: Repo): Long {
        // [R2B] 回復進行中（資料庫已關閉、App 即將重新啟動）不備份，也不寫設定
        if (restoring) error("正在回復備份")
        try {
            writeAutoBackup(repo)
        } catch (t: Throwable) {
            // [R2B] 記下失敗的時間與原因，備份頁、更多頁才看得到（背景自動備份失敗原本只會被吞掉）
            // [R3E] 被取消（例如背景工作被系統停掉）不算備份失敗，不記錄
            if (!restoring && t !is kotlinx.coroutines.CancellationException) {
                repo.settings.lastAutoBackupError.value = reason(t)
                repo.settings.lastAutoBackupErrorAt.value = System.currentTimeMillis()
            }
            throw t
        }
        val now = System.currentTimeMillis()
        repo.settings.lastAutoBackup.value = now
        repo.settings.lastAutoBackupError.value = "" // [R2B]
        repo.settings.lastAutoBackupErrorAt.value = 0L // [R2B]
        autoBackups(repo.app).drop(7).forEach { it.delete() }
        return now
    }

    /** 先寫到 .part 暫存檔，完整寫完才改名成 .zip；失敗不會留下寫一半、出現在回復清單裡的檔案 */
    private suspend fun writeAutoBackup(repo: Repo, suffix: String = ""): File = withContext(Dispatchers.IO) {
        val dir = autoDir(repo.app)
        // 上次被中斷留下的暫存檔（呼叫端持有 autoLock，這時不會有別的備份在寫）
        dir.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
        val name = "auto-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + suffix + ".zip"
        val part = File(dir, "$name.part")
        val target = File(dir, name)
        try {
            part.outputStream().use { export(repo, it) }
            if (!part.renameTo(target)) error("無法寫入備份檔")
        } catch (t: Throwable) {
            part.delete()
            throw t
        }
        target
    }

    /** 回復前自動保存的那一份 */
    fun isBeforeRestore(f: File): Boolean = f.name.endsWith("$BEFORE_RESTORE.zip")

    /**
     * 把例外轉成看得懂的原因。
     * [R3E] 一律是白話中文：不顯示英文例外原文或類別名稱（這段原因也會存下來，顯示在更多頁）。
     */
    fun reason(t: Throwable): String {
        val chain = generateSequence(t) { it.cause }.take(8).toList()
        val text = chain.joinToString(" ") { it.message.orEmpty() }
        val m = t.message.orEmpty()
        return when {
            // 自己丟出的中文原因（例如「不是日常帳本的備份檔」「無法開啟檔案」「目前的資料無法先另存（…）」）直接用
            m.any { it in '一'..'鿿' } -> m
            chain.any { it is android.database.sqlite.SQLiteFullException } ||
                text.contains("ENOSPC") || text.contains("No space", ignoreCase = true) -> "手機儲存空間不足"
            chain.any { it is SecurityException } ||
                text.contains("EACCES") || text.contains("Permission denied", ignoreCase = true) -> "沒有存取這個檔案的權限"
            chain.any { it is java.util.zip.ZipException || it is java.io.EOFException } -> "備份檔損壞或不是日常帳本的備份"
            chain.any { it is java.io.FileNotFoundException } -> "找不到檔案，或沒有讀取權限"
            chain.any { it is android.database.SQLException } -> "讀取帳本資料失敗"
            chain.any { it is java.io.IOException } -> "讀寫檔案失敗"
            else -> "發生未預期的錯誤"
        }
    }

    fun restartApp(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        val restart = Intent.makeRestartActivityTask(launch.component)
        context.startActivity(restart)
        Runtime.getRuntime().exit(0)
    }

    /** 全部紀錄匯出成 CSV（含 BOM，Excel 開中文不會亂碼） */
    suspend fun exportCsv(repo: Repo): File? = withContext(Dispatchers.IO) {
        val dao = repo.dao
        val all = dao.allEntries()
        if (all.isEmpty()) return@withContext null
        val cats = dao.allCategories().associateBy { it.id }
        val accs = dao.allAccounts().associateBy { it.id }
        // [R2B] 帳本、成員、標籤也匯出（全部帳本混在一起時才分得出來）
        val books = dao.books().first().associateBy { it.id }
        val members = dao.members().first().associateBy { it.id }
        val tags = dao.tags().first().associateBy { it.id }
        val tagsOf = dao.entryTags().first().groupBy({ it.entryId }, { it.tagId })
        val dir = File(repo.app.cacheDir, "exports").apply {
            deleteRecursively()
            mkdirs()
        }
        val file = File(dir, "ledger-${LocalDate.now()}.csv")
        fun cell(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
        file.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("﻿日期,類型,大類別,類別,帳戶,轉入帳戶,金額,幣別,轉入金額,備註,帳本,成員,標籤\n")
            for (e in all) {
                val cat = e.categoryId?.let { cats[it] }
                val parent = cat?.parentId?.let { cats[it] }
                val acc = accs[e.accountId]
                val to = e.toAccountId?.let { accs[it] }
                val row = listOf(
                    LocalDate.ofEpochDay(e.epochDay).toString(),
                    EntryType.label(e.type),
                    parent?.name ?: cat?.name.orEmpty(),
                    if (parent != null) cat.name else "",
                    acc?.name.orEmpty(),
                    to?.name.orEmpty(),
                    AmountInput.fromCents(e.amount),
                    acc?.currency.orEmpty(),
                    if (e.type == EntryType.TRANSFER) AmountInput.fromCents(e.toAmount) else "",
                    e.note,
                    books[e.bookId]?.name.orEmpty(), // [R2B]
                    e.memberId?.let { members[it]?.name }.orEmpty(), // [R2B]
                    tagsOf[e.id].orEmpty().mapNotNull { tags[it]?.name }.joinToString(" ") { "#" + tw.dailyledger.ui.stripTagHash(it) }, // [R2B] [INTEG] 舊標籤存成「#xxx」時不輸出「##xxx」
                )
                w.write(row.joinToString(",") { cell(it) })
                w.write("\n")
            }
        }
        file
    }

    // ---------------- [R2B] 備份檔不含圖形鎖與金鑰、本機備份另存／分享 ----------------

    /** [R2B] 回復進行中：資料庫已關閉、App 即將重新啟動；這時不做自動備份、不寫設定 */
    @Volatile
    var restoring = false
        private set

    private const val EXPORT_PREFS = "settings_export"
    private val prefsExportLock = Any()

    /** [R2B] 用記憶體裡目前的設定另寫一份設定檔，去掉只屬於這支手機的設定（Settings.DEVICE_ONLY_KEYS） */
    private fun writeExportPrefs(repo: Repo): File {
        val ctx = repo.app
        val e = ctx.getSharedPreferences(EXPORT_PREFS, Context.MODE_PRIVATE).edit().clear()
        for ((k, v) in repo.settings.prefs.all) if (k !in Settings.DEVICE_ONLY_KEYS) putPref(e, k, v)
        if (!e.commit()) error("無法寫入設定檔")
        return File(ctx.dataDir, "shared_prefs/$EXPORT_PREFS.xml")
    }

    /**
     * [R2B] 回復用的設定檔：備份裡的設定，但圖形鎖、生物辨識、金鑰換成這支手機目前的值
     * （舊版備份檔裡的圖形鎖不會被帶回來，忘記圖形後清除資料再回復，不會又被舊圖形鎖住）。
     */
    private fun stageRestoredPrefs(repo: Repo, backupPrefs: File): File {
        val ctx = repo.app
        val name = "settings_restore_" + System.currentTimeMillis()
        val staged = File(ctx.dataDir, "shared_prefs/$name.xml")
        try {
            backupPrefs.copyTo(staged, overwrite = true)
            val e = try {
                ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            } catch (t: Throwable) {
                throw IllegalArgumentException("備份檔裡的設定讀不到，所以沒有回復", t)
            }
            val current = repo.settings.prefs.all
            for (k in Settings.DEVICE_ONLY_KEYS) {
                val v = current[k]
                if (v == null) e.remove(k) else putPref(e, k, v)
            }
            if (!e.commit()) error("無法寫入設定檔")
            return staged.copyTo(File(backupPrefs.parentFile, "settings.final.xml"), overwrite = true)
        } finally {
            ctx.deleteSharedPreferences(name)
        }
    }

    private fun putPref(e: android.content.SharedPreferences.Editor, k: String, v: Any?) {
        when (v) {
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is Long -> e.putLong(k, v)
            is Float -> e.putFloat(k, v)
            is String -> e.putString(k, v)
            is Set<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
        }
    }

    /** [R2B] 本機備份另存或分享時用的檔名，例如「日常帳本-備份-2026-11-18-0300.zip」 */
    fun exportName(f: File): String =
        "日常帳本-備份-" + java.time.Instant.ofEpochMilli(f.lastModified()).atZone(java.time.ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")) + ".zip"

    /** [R2B] 把一份本機備份複製到使用者在存檔對話框選的位置 */
    suspend fun saveCopy(context: Context, f: File, uri: Uri) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri) ?: error("無法開啟檔案")
        out.use { o -> f.inputStream().use { it.copyTo(o) } }
    }

    /** [R2B] 分享用的副本：放在 cache/exports（FileProvider 只開放這個資料夾） */
    suspend fun shareCopy(context: Context, f: File): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports/backup").apply {
            deleteRecursively()
            mkdirs()
        }
        f.copyTo(File(dir, exportName(f)), overwrite = true)
    }
}

/** 圖形鎖 */
object Security {
    fun hash(pattern: List<Int>): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(("dailyledger:" + pattern.joinToString("-")).toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
