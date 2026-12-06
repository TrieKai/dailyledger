# Notion 匯入與同步

ChatGPT 把帳目寫進 Notion 的「記帳收件匣」，App 定時匯入。原本每列只匯入一次，之後的修改不會回到 App；v6.8 起以 Notion 為準，收件匣上的修改和刪除都會同步回 App。

程式都在 `app/src/main/java/tw/dailyledger/notion/`：

| 檔案 | 內容 |
|---|---|
| `NotionSync.kt` | 連結收件匣、匯入（`NotionSync.sync`）、Notion API（`NotionApi`）、背景工作（`NotionWorker`） |
| `InboxMapping.kt` | 收件匣的一列換算成帳目的規則，匯入和讀回共用 |
| `NotionMirror.kt` | 讀回 Notion 上的修改與刪除 |
| `RetryOnIoInterceptor.kt` | 網路錯誤自動重試 |
| `SyncKeepAliveService.kt` | 匯入期間的前景服務 |

## 什麼時候執行

會呼叫 `NotionSync.sync` 的地方：背景每 15 分鐘的 `NotionWorker`、App 回到前景時的 `syncIfDue`（距上次超過一分鐘），以及 Notion 頁面上的按鈕。

`sync` 先匯入；匯入成功才接著執行 `NotionMirror.run`，讀回完成後才返回。匯入失敗或被取消時不讀回。同一時間只會有一個讀回在跑。

## 匯入

1. 查詢收件匣裡「已匯入」沒勾的列，依建立時間，每次最多 200 列。
2. 用 `InboxMapping` 換算：
   - `QuickParse` 解析名稱，`LedgerMatcher`（全部分類與帳戶）決定類型、分類、帳戶。
   - 金額 ×100 四捨五入成「分」。
   - 備註優先使用 Notion 的「備註」。欄位空白時，有填「金額」就保留原始「名稱」，否則用整句名稱解析後的文字。都只取前 100 字。
   - 日期：Notion 的日期，否則名稱裡的日期，否則頁面建立日。
   - 帳戶：Notion 沒寫、名稱裡也對不到時，用上次使用的帳戶。
3. 新增帳目（`autoKey` = `notion:<頁面 ID>`，標上 ChatGPT 標籤），再把那一列勾成已匯入、寫上匯入結果。每筆之間等 150ms。
4. 匯入期間以 dataSync 前景服務（`SyncKeepAliveService`）維持 App，關掉螢幕也不會被中斷；系統不允許時（背景定時工作）就不啟動，那種同步本來就在 WorkManager 的工作裡。
5. 網路錯誤由 `RetryOnIoInterceptor` 重試，依序等 1、2、4、8、16 秒，最多 5 次；只重試讀取、更新頁面屬性與查詢。還是失敗時，訊息是「Notion 連線中斷（已自動重試 5 次），下次同步會從中斷處接著匯入」。

### 固定收支

- 連結或升級後首次同步會補上「操作」和「頻率」欄位與新選項，保留原有選項。Notion 整合要有更新資料庫的權限。這兩欄都空白的列當成單筆帳匯入。
- 「操作」選「固定收支」，「頻率」選「每週」「每月」等現有頻率。「日期」填第一筆要記帳的日期，並填名稱、金額、收支類型與 App 的帳戶全名。要從下一期開始，日期就填下一次付款日。
- 「每個月 25 號收入」等口語指令也屬於固定收支。資料齊全時，ChatGPT 立即在收件匣新增一列設定並回傳連結。週期由 App 執行，從「匯入結果」確認排程建立成功。
- 「操作」選「暫停固定收支」或「恢復固定收支」時，「名稱」填現有排程全名。App 只找目前帳本裡的排程，同名時可補「類型」「帳戶」或「頻率」縮小範圍。暫停保留已產生的帳目，恢復時跳過暫停期間漏掉的舊期數。
- App 在同一次資料庫交易內建立或更新排程，並儲存 Notion 頁面 ID 的匯入結果。同一列重試會回傳原本結果，避免舊操作蓋掉後來的暫停或恢復。
- 「更多 → 固定收支」可編輯、暫停、恢復或刪除排程。每期紀錄由現有的固定收支機制產生，也適用「提前產生」的設定。

## 讀回修改與刪除

1. **讀取**：查詢收件匣，通常只讀上次之後修改過的頁面。首次執行、換算規則版本更新後，或距上次完整讀取超過 6 小時時，會讀取全部頁面。
2. **換算**：每個已匯入的頁面用同一套 `InboxMapping` 重新換算。唯一的差別是帳戶：Notion 沒寫時保留 App 原本的帳戶，不改用上次使用的帳戶。
3. **更新**：類型、金額、日期、分類、帳戶、備註任何一項不同，就更新 `autoKey` 是 `notion:<頁面 ID>` 的那筆。標籤、照片、星號、建立時間不動。
4. **刪除**：只在完整讀取、而且整個收件匣都讀完時檢查。App 裡有、收件匣沒有的頁面逐頁向 Notion 確認：已刪除、在垃圾桶，或已移出收件匣，才刪掉那筆帳（`Repo.deleteEntry`）。一次最多刪 max(20, 一成)，超過就整批暫停。

在 App 裡直接記、沒有 `notion:` 的帳不會被動到。從 Notion 匯入的帳如果在 App 裡改了，該頁在 Notion 下次被修改時、以及每次完整讀取時，都會被 Notion 的內容蓋回去。

### 安全措施

- 一次要改 50 筆以上時，先呼叫 App 自己的 `Backup.autoBackupNow`（和「備份與匯出 → 立即備份」相同），備份失敗就整批不改。
- 所有更新放在同一次資料庫交易裡（`withTransaction`）：全部成功或完全不改，畫面也只重新整理一次。
- 自己送 Notion 請求：讀取逾時 60 秒，每秒約 3 次；網路錯誤重試 4 次、429 重試 5 次、5xx 重試 3 次。每個請求都在 logcat 的 `NotionMirror` 留下狀態碼、大小和耗時，不記內容。
- 收件匣沒讀完時：已算出的更新照樣寫入，但不檢查刪除，也不推進「上次讀到哪裡」。

### 停用開關與報告

都在 App 的外部檔案資料夾，release 版也能用 adb 讀寫：

| 檔案 | 用途 |
|---|---|
| `/sdcard/Android/data/tw.dailyledger/files/notion-mirror-dryrun` | 存在時只試跑，不修改 App |
| `/sdcard/Android/data/tw.dailyledger/files/notion-mirror-report.txt` | 每次有發現時寫入：模式、範圍、每筆的差異、刪除、無法同步的原因 |

暫停寫入：

```bash
adb shell touch /sdcard/Android/data/tw.dailyledger/files/notion-mirror-dryrun
```

恢復：

```bash
adb shell rm /sdcard/Android/data/tw.dailyledger/files/notion-mirror-dryrun
```

看報告和記錄：

```bash
adb shell cat /sdcard/Android/data/tw.dailyledger/files/notion-mirror-report.txt
```

```bash
adb logcat -s NotionMirror
```

### 驗證紀錄（補丁版 v6.8.x）

- **試跑**（2026-11-22，v6.8.1）：讀完收件匣 2,919 頁，2,909 筆只差在備註，是 ChatGPT 在 Notion 清理過的備註；金額、日期、分類、帳戶、類型全部一致，所以換算規則和匯入時相同。
- **第一次正式執行**（2026-11-23 00:08，v6.8.4）：先自動備份，再在同一次交易裡更新 2,909 筆，全程 15 秒。比對套用前後兩份備份：備註改變的剛好 2,909 筆，其他欄位和標籤完全沒變。

### 退回

1. 先放 `notion-mirror-dryrun` 檔，或在 Notion 把內容改回去，否則下次同步又會套用 Notion 的內容。
2. 把套用前的自動備份（`backups/auto-*.zip`）放到手機的「下載」資料夾，在 App 的「更多 → 備份與匯出 → 從備份檔回復」選它。
