# SunionNFCTool 版本更新記錄

> 本文件是對外（品保、產線）的更新說明。NFC 讀寫的防護與寫壞自動寫回屬內部改動，記錄在
> [nfc-write-failures.md](nfc-write-failures.md) 與 [implementation.md](implementation.md)，不對外公告；
> 等品保或韌體回報 NFC 讀寫狀況需要修正時再一併說明（使用者 2026-12-11 決定）。

## v1.0.3（2026-12-11）

### 提示音與震動

- 讀取或寫入**完成後**才發出提示（舊版是標籤一靠近就嗶），聽到提示再移開手機；手機靜音時仍有震動，聲音跟媒體音量。

| 提示 | 意思 |
|---|---|
| 短嗶＋震一下 | 讀取完成 |
| 雙嗶＋長震 | 寫入成功 |
| 錯誤音＋震三下 | 寫入失敗、標籤格式不符 |

### 產品清單

- 產品 JSON 的 `detail` 同時支援**字串與陣列**（新舊格式可混用），陣列顯示成 `[X72808-1、X72808-1-2]`，字太多自動換行。
- JSON 缺少必要欄位時顯示 `Json format error.`，不再閃退。

### 穩定性

- 修正以下情況會閃退：標籤只有一筆資料、record1 格式不符、含 SmartPoster／URI 類資料的標籤。
- App 開著時從快速設定開啟 NFC，可直接感應（不需重開 App）。
- 網路錯誤訊息不再顯示伺服器位址。

### 畫面

版面、配色與 v1.0.2 相同（操作手冊截圖不需重拍），只有右下角版號改為 **Ver. 1.0.3**；**Time** 改為顯示感應標籤的時間（舊版會隨畫面更新變動）。

### 安裝

- 從 v1.0.2 正式版升級：直接覆蓋安裝。
- 手機上若裝的是開發測試版（debug）：需先移除再安裝（會清掉 App 資料）。

### 內部改動（工程師參考，不對外公告）

- NFC 寫入防護與寫壞自動寫回（見 [nfc-write-failures.md](nfc-write-failures.md)）。
- 讀寫流程改為 ViewModel＋StateFlow，NFC 改用 Reader Mode；寫入在主執行緒進行。
- 移除未使用的套件（Hilt、Retrofit、Navigation、Compose M2），release 版只輸出錯誤 log。
- 新增單元測試 35 項；文件：`docs/implementation.md`、`docs/user-guide.md`、`docs/nfc-write-failures.md`。
