# 資料與 Notion 收件匣

## 帳本資料庫

- Room 資料庫 `ledger.db`（`data/Database.kt`），目前是第 4 版，結構記錄在 `app/schemas/`。
- 資料表：accounts、entries、categories、books、budgets、installments、loans、loan_events、members、tags、entry_tags、templates、invoices、rates、price_history、stock_prices、stock_trades。
- `entries`：
  - `amount` 以「分」為單位。
  - `type` 0 是支出、1 是收入。
  - `epochDay` 是日期。
  - `autoKey` 有唯一索引；從 Notion 匯入的帳目是 `notion:<頁面 ID>`，用來防止重複匯入，也用來把 Notion 上的修改對回這一筆。
- `notion_schedule_receipts` 以 Notion 頁面 ID 儲存固定收支的匯入結果。這張表在 v3 → v4 時新增，既有帳本資料照原樣保留。
- 資料庫介面是 `LedgerDao`，取得方式是 `Repo.get(context)`；寫入後呼叫 `Repo.changed()`。
- 改資料表結構要提高資料庫版本並寫 Migration：手機上的帳本是真實資料，不能用破壞性的遷移。

## Notion 記帳收件匣

- 每列可記一筆帳，或建立、暫停、恢復一個固定收支。共用欄位為名稱、金額、類型、日期、分類、帳戶、備註、已匯入和匯入結果。固定收支另用「操作」和「頻率」。
- App 只匯入「已匯入」沒勾的列，匯入後勾起來並寫上匯入結果。
- Notion 單筆帳的修改和刪除會讀回 App。暫停或恢復固定收支時，在 Notion 新增操作列，或在 App 操作。見 [Notion 匯入與同步](notion-sync.md)。
- **不要讓兩支手機連同一個收件匣**：先匯入的那支會把列標成已匯入，另一支就收不到。測試機用的帳本副本要拿掉 Notion 連線設定。
- ChatGPT 只要「新增」列。它不需要查詢資料庫，所以不會用到 Notion 連接工具在免費方案上的查詢額度。

## App 的設定檔（SharedPreferences）

| 檔案 | 內容 |
|---|---|
| `notion` | `token`（Notion 金鑰）、`data_source`、`database`、`title`、`message` 等 |
| `notion_mirror` | 讀回的進度：`since`（已套用到哪個修改時間）、`last_full`（上次完整讀取並套用）、`applied_mapping_version`（完整套用的換算規則版本） |
