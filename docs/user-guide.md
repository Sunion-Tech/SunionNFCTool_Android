# Sunion NFC Tool 操作說明

> 適用版本：Ver. 1.0.3　｜　對象：產線作業員、QA

## 1. 使用前準備

- 手機需支援 NFC，並**開啟 NFC**（App 偵測到 NFC 關閉時會自動帶你到 NFC 設定頁）。
- 手機需能連上網路（App 要下載產品清單）。
- 手機的 NFC 感應區通常在背面中間偏上，標籤貼近該處 1～2 秒即可。

## 2. 開啟 App

開啟後看到「Start to tag NFC.」，表示可以開始感應。右下角是 App 版本。

<img src="images/01-start.png" width="280" alt="開啟 App 的畫面">

> 若出現「NFC isn't supported on this device」，代表這支手機沒有 NFC，請換手機。

## 3. 寫入標籤（標準流程）

### 步驟 1：感應標籤，讀出內容

把標籤貼近手機。成功時會跳出「Read NFC tag Success」，畫面顯示：

| 欄位 | 說明 |
|---|---|
| Time | 讀取時間 |
| NFC Writable | `Yes` 才能寫入；`No` 代表這張標籤無法寫入，請換標籤 |
| Record 0、Record 1… | 標籤內的資料，顯示成 `Text(content=…)` |

接著畫面會顯示「Loading...」下載產品清單，完成後出現選單。

### 步驟 2：選擇產品

| 操作 | 說明 |
|---|---|
| Filter Select Name | （選用）輸入關鍵字，下方 Name 清單只留下名稱含這幾個字的項目（不分大小寫） |
| Select Name（`Name` 按鈕） | 點一下展開名稱清單並選擇；換選 Name 時，Version 會清空要重選 |
| Select Version（`Version` 按鈕） | 點一下展開版本清單並選擇 |

選好後畫面上方會顯示 Name、Detail、Type、Version，以及即將寫入的內容 **Write Data**。
Detail 有多筆時會顯示成 `[X72808-1、X72808-1-2]`，字太多會自動換行。

<img src="images/02-detail-array.png" width="280" alt="選好 Name 與 Version 後的畫面">

**請確認 Write Data 正確再進行下一步。**

### 步驟 3：寫入

1. 按下 **Write Data** 按鈕，按鈕文字會變成「Wait NFC tag...」。
2. **再感應同一張標籤**，貼穩不要動，直到聽到提示音、畫面出現結果。
   等待期間若改了 Name 或 Version，這次寫入會取消，按鈕變回「Write Data」，確認後再按一次即可。

| 結果 | 意思 | 下一步 |
|---|---|---|
| 綠字「Write Success & Re-sensing NFC」 | 寫入成功 | 進行步驟 4 確認 |
| 紅字「Write Fail」 | 寫入失敗 | 標籤貼穩後再按一次 Write Data 重試 |

> ⚠️ **按下 Write Data 後，請感應剛才讀取的同一張標籤。**
> 感應到別張標籤時 App 不會寫入，會提示「Not the same NFC tag…」並顯示 Write Fail；換回原本那張，再按一次 Write Data 即可。

### 步驟 4：確認寫入結果

寫入成功後**再感應一次同一張標籤**，畫面上方會出現「Last Write Data」：

| 顏色 | 意思 |
|---|---|
| 綠色 | 標籤內容與剛才寫入的一致，這張標籤完成 |
| 紅色 | 標籤內容與剛才寫入的不同，請重新從步驟 2 寫入 |
| 沒有出現 | 標籤剛被自動寫回原本的資料（見第 5 節），請看 Record 1，從步驟 2 重新寫入 |

> Last Write Data 顯示的是**最後一次寫入成功**的值。若剛才那次是 Write Fail，請以 Record 1 為準確認是否需要重寫。

完成後直接感應下一張標籤，從步驟 1 開始。

## 4. 畫面訊息與處理方式

| 訊息 | 原因 | 處理方式 |
|---|---|---|
| NFC Writable: No | 標籤被鎖定或不支援寫入 | 換一張標籤 |
| Data format error. | 標籤不是 Sunion 格式、資料不完整（例如只有一筆資料）或已損毀 | 先把標籤貼穩重新感應；仍出現就交給工程人員 |
| Json format error. | 伺服器上的產品清單內容有誤 | 回報工程人員 |
| Error file name: …json／Http error: 404 | 伺服器上找不到這個型號版本的產品清單 | 回報工程人員，並提供畫面上的檔名 |
| Error fetching json: … | 手機沒有網路或網路不穩 | 確認網路後重新感應標籤 |
| Write Fail | 寫入時標籤暫時沒回應、被移開，或感應到的不是剛才讀取的標籤 | 拿剛才那張標籤，貼穩後再按 Write Data 重試 |
| 感應後沒有任何聲音、震動或畫面變化 | 標籤暫時沒回應，手機沒讀到 | 拿開再貼一次 |
| NFC tag was empty. Restored its last backup… | 標籤是空的（多半是上次寫入中斷），App 已自動把這張標籤原本的資料寫回去 | **再感應一次**，確認 Record 0／Record 1 恢復，再照常寫入 |
| NFC tag is empty and restoring its backup failed… | 標籤是空的，自動寫回時又被中斷 | 標籤貼穩、等提示音後再拿開，重新感應即會再寫回一次 |

## 5. 注意事項

- 寫入時標籤要**保持貼近不要移動**，**聽到提示音或感到震動**、畫面出現結果後再拿開。感應後馬上切出 App 的話，這次不會寫入。
  提示是讀取或寫入**完成**後才發出（聲音跟著**媒體音量**，媒體音量關掉時只有震動）：

  | 提示 | 意思 |
  |---|---|
  | 短嗶＋震一下 | 讀取完成（可以選 Name／Version） |
  | 雙嗶＋長震一次 | 寫入成功 |
  | 提示音＋震兩下 | 標籤是空的，已自動寫回**原本**的資料（不是剛才要寫的新值），**請再感應一次**確認後重新寫入 |
  | 錯誤音＋震三下 | 寫入失敗、感應到別張標籤、空白標籤寫回失敗、或標籤不是 Sunion 格式，請看畫面訊息 |
- 寫入失敗（Write Fail）後標籤可能變成空白。這支手機之前讀過這張標籤的話，再感應時 App 會**自動把原本的資料寫回去**
  （「NFC tag was empty. Restored its last backup…」＋提示音、震兩下），請**再感應一次**確認恢復後，照常選 Name、Version 寫入。
  注意：寫回的是標籤**原本**的資料，剛才失敗的那次寫入**沒有**生效，一定要重新寫入。
  中途關掉 App 也沒關係，重開後感應一樣會自動寫回。
  若只顯示「Data format error.」，請把標籤交給工程人員。
- 每次感應新標籤，畫面上的選擇都會清空，需要重新選 Name 與 Version。
