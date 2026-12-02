# 日常帳本維護指引

## 依任務讀文件

- **介面與流程**修改前讀 [PRODUCT.md](PRODUCT.md)，確認繁體中文用語、操作流程與外觀限制。
- **資料庫與備份**修改前讀 [docs/database.md](docs/database.md)，確認欄位單位、資料來源與設定檔。
- **Notion 匯入或讀回**修改前讀 [docs/notion-sync.md](docs/notion-sync.md)，確認去重、同步範圍、刪除條件與試跑方法。
- **版本行為**需要對照時查 [docs/CHANGELOG.md](docs/CHANGELOG.md)。

## 帳本與同步

- Room schema 變更時，為現有正式帳本提供保留資料的 migration，更新 `app/schemas/`，並用舊版測試資料驗證升級後的讀取結果。
- Notion 的首次匯入和既有帳目更新共用 `InboxMapping`。調整換算時，檢查兩個入口、空白欄位、舊資料與重複同步。測試機使用獨立帳本及 Notion 收件匣。

## 建置與覆蓋安裝

- 驗證 Kotlin 變更用 `./gradlew :app:testDebugUnitTest`。打包用 `./gradlew :app:assembleRelease`，動畫或效能量測用 `./gradlew :app:assembleProfileable`。
- 現有手機版使用維護者的 `~/.android/debug.keystore` 簽章。使用同一把簽章及 `versionCode = 3` 覆蓋安裝，維持現有帳本與退回舊版的能力。顯示用版本取自 `versionName`。
- 安裝前用 `adb devices -l` 找到指定手機，再用 `adb -s <序號>` 執行 [README 的安裝指令](README.md#建置與安裝)。以覆蓋安裝成功、App 能開啟及手機端版本或 APK 雜湊相符為完成條件。Play 安全防護若在手機上詢問，由手機主人處理。

## 本機維護資料

- 舊 APK、帳本備份、效能量測、歷史反編譯檔及舊版 Git bundle 存在同層的 `../DailyLedger-local/`。備份與金鑰等私有檔案保存在 Git 工作區外。
- 自動備份在 `/sdcard/Android/data/tw.dailyledger/files/backups/`，可用 `adb pull` 取出。若需完整私有資料，release 無法用 `run-as`。可用同簽章的 debug 版暫時覆蓋安裝，備份所需資料後裝回 release，再確認帳本可讀。
