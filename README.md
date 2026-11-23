# 日常帳本（tw.dailyledger）

個人記帳 App，Kotlin + Jetpack Compose，資料存在手機裡（Room）。ChatGPT 把帳目寫進 Notion 的「記帳收件匣」，App 定時匯入；之後在 Notion 上的修改和刪除也會同步回 App。

## 建置

需要：

- JDK 17 以上，用 `JAVA_HOME` 指定。
- Android SDK，用 `ANDROID_HOME` 指定。缺少的平台（android-35）和 build-tools，第一次建置時 Gradle 會自動下載。

```bash
./gradlew assembleRelease testDebugUnitTest
```

成品是 `app/build/outputs/apk/release/app-release.apk`。`./gradlew assembleProfileable` 會建出另一個版本，可以用 Perfetto、`dumpsys gfxinfo` 分析效能，其他和 release 相同。

### 簽章與版本號

- release 用這台 Mac 的 `~/.android/debug.keystore` 簽章。手機上的版本從 v3.3 起都是這把金鑰簽的，換金鑰就不能覆蓋安裝。
- `versionCode` 一直是 3，所以每個版本都能互相覆蓋安裝。不要調高：之後想裝回舊版時不能降版，只能解除安裝，帳本會被清掉。`versionName` 才是給人看的版本號。

## 安裝到手機

```bash
adb install -r --no-incremental app/build/outputs/apk/release/app-release.apk
```

```bash
adb shell cmd package compile -m speed -f tw.dailyledger
```

```bash
adb shell am start -n tw.dailyledger/.MainActivity
```

- 一定要加 `--no-incremental`：增量安裝時，系統不會使用預先編譯的機器碼。
- 裝完執行一次 `compile -m speed`，動畫才會順。
- 裝完開一次 App，背景同步（`NotionWorker`、`DailyWorker`）才會重新排程。
- Play 安全防護可能會在手機上問「要傳送應用程式進行安全檢查嗎？」，要由手機主人決定。就算中斷 adb，手機上的安裝也不會取消：沒人回答時，最多等一小時就照預設裝上。

## 備份與還原

release 版不可偵錯，不能用 `run-as` 讀寫 App 的私有資料。

- **App 的自動備份**：放在 `/sdcard/Android/data/tw.dailyledger/files/backups/auto-*.zip`，裡面是 `ledger.db` 和 `settings.xml`。App 每天自動備份一次，保留最近 7 份；也可以在「更多 → 備份與匯出 → 立即備份」手動做一份。用 `adb pull` 就能複製出來。
- **完整私有資料**：先覆蓋安裝 debug 版（`./gradlew assembleDebug`，同一把金鑰、可偵錯），用 `adb exec-out run-as tw.dailyledger tar …` 打包 `databases files no_backup shared_prefs`，再裝回 release。
- **還原**：把備份 zip 放到手機的「下載」資料夾，在「更多 → 備份與匯出 → 從備份檔回復」選它。回復會取代目前所有資料；回復前 App 會先另存一份本機備份。

備份裡有完整帳本，也可能有 Notion 金鑰，不要放進這個倉庫。

## 文件

- [docs/CHANGELOG.md](docs/CHANGELOG.md)：版本紀錄
- [docs/notion-sync.md](docs/notion-sync.md)：Notion 匯入，以及修改與刪除的同步
- [docs/database.md](docs/database.md)：資料庫與設定檔

## 不在這個倉庫的東西

都在同一層的 `DailyLedger-local/`，只放在本機：

- `apk/`：建置過的各版 APK。
- `backups/`：帳本備份（含 Notion 金鑰）。
- `reviews/`：動畫與報表的量測報告、錄影。
- `decompiled/`：反組譯的舊版 APK。
- git bundle：2026-11-23 以前的補丁專案（直接修改編譯後 APK 的版本）和它的舊紀錄。
