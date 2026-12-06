<p align="center">
  <img src="docs/assets/dailyledger-icon.png" alt="日常帳本圖示" width="88" height="88">
</p>

<h1 align="center">日常帳本</h1>

<p align="center"><strong>為台灣日常生活設計的 Android 個人記帳 App</strong></p>

<p align="center">
  <a href="#功能">功能</a> ·
  <a href="#用-chatgpt-記帳">用 ChatGPT 記帳</a> ·
  <a href="#建置與安裝">建置與安裝</a> ·
  <a href="#備份與還原">備份與還原</a>
</p>

帳本存在手機上，手動記帳無需註冊。從一筆午餐開始，到月底核對帳單、預算和淨資產，都可以在同一個 App 裡完成。

## 功能

| 想做什麼 | 日常帳本怎麼幫忙 |
| --- | --- |
| 記錄收支 | 管理多個帳本與帳戶，記錄轉帳、信用卡消費，並加上分類、標籤和收據照片。 |
| 管理固定支出 | 到期自動記錄固定收支、信用卡繳款、分期與貸款。每月起始日可配合發薪日及假日調整。 |
| 回顧花費與資產 | 從日曆和報表查看收支、預算、分類明細與淨資產，並追蹤股票和外幣帳戶。 |
| 掃描電子發票 | 用相機讀取台灣電子發票 QR Code，將發票連結到帳目。 |
| 用一句話記帳 | 讓 ChatGPT 把帳目寫進自己的 Notion 收件匣，再由 App 自動匯入。 |

## 用 ChatGPT 記帳

1. 在 App 開啟「更多 → ChatGPT 記帳（Notion）」，依畫面指引連結自己的 Notion 記帳收件匣。
2. 讓 ChatGPT 存取同一個收件匣，貼上 App 提供的指令，然後試說「記帳：今天午餐 120 現金」。
3. 等待 App 自動匯入，或按「立即同步」。之後在 Notion 修改或刪除單筆帳，也會同步到手機。

要設定固定收支，可先按「立即同步」補上收件匣欄位，並重新複製 App 的 ChatGPT 說明。接著可說「每月 5 日記停車月費 1,500，用信用卡」。同步後到「更多 → 固定收支」查看或調整排程。

也可以說「暫停固定收支『停車月費』」或「恢復固定收支『停車月費』」。同步結果會寫回收件匣，已產生的帳目會保留。

## 建置與安裝

專案使用 Kotlin、Jetpack Compose 和 Room，支援 Android 8.0 以上。從原始碼建置需要 JDK 17 或 21 和 Android SDK（平台 API 35）。以 `JAVA_HOME` 和 `ANDROID_HOME` 指向本機安裝位置。

```bash
./gradlew assembleRelease testDebugUnitTest
```

APK 位於 `app/build/outputs/apk/release/app-release.apk`。手機連上電腦並開啟 USB 偵錯後，執行以下指令安裝、預先編譯並開啟 App。覆蓋安裝需要與手機上原有版本相同的簽章。

```bash
adb install -r --no-incremental app/build/outputs/apk/release/app-release.apk
adb shell cmd package compile -m speed -f tw.dailyledger
adb shell am start -n tw.dailyledger/.MainActivity
```

電腦連了多部裝置時，先用 `adb devices -l` 找到手機，再在每個 `adb` 指令後加上 `-s <序號>`。

## 備份與還原

在「更多 → 備份與匯出」可以開啟每日自動備份（保留最近七份），也能手動建立備份檔或匯出 CSV。

- **換手機**時，用「建立備份檔」將 ZIP 存到 App 以外的位置，再到新手機選「從備份檔回復」。
- **回復備份**會取代目前的帳本資料。App 會先另存一份本機備份。

## 專案文件

- [版本紀錄](docs/CHANGELOG.md)
- [Notion 匯入與同步](docs/notion-sync.md)
- [資料庫與設定檔](docs/database.md)
- [AI 維護指引](AGENTS.md)
