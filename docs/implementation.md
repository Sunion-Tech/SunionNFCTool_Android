# SunionNFCTool 實作文件

> 對象：維護本專案的工程師與 AI agent。內容依 v1.0.3.0 的程式碼整理（2026-12-11）。
> 操作流程請看 [操作說明](user-guide.md)；開發規則與紅線請看 [AGENTS.md](../AGENTS.md)。

## 1. 功能概要

產線用的 NFC 標籤寫入工具。流程：

1. 感應標籤 → 讀出 NDEF Text record。
2. 依 record[0] 組出產品 JSON 的路徑，向後端 GET 該 JSON。
3. 作業員從 JSON 的產品清單選 Name／Version。
4. 按 **Write Data** 後再感應一次標籤，把 record[1] 換成 `<type>|:|<version>` 寫回。
5. 寫入成功後再感應一次，畫面會比對標籤的 record[1] 是否等於剛才寫入的值。

## 2. 專案結構

| 檔案 | 職責 |
|---|---|
| `MainActivity.kt` | NFC Reader Mode、依 `MainViewModel.actionFor()` 執行讀或寫（NFC I/O 只在這裡）、完成提示音與震動、全部 Compose 畫面 |
| `MainViewModel.kt` | `StateFlow<UiState>`：讀寫流程狀態轉移、選擇、寫入前 UID 核對、觸發 JSON 下載。純 Kotlin（不碰 `android.nfc`），由 `MainViewModelTest` 驗證 |
| `data/NfcManager.kt` | 讀標籤、寫標籤（只換 record[1]）、空白標籤寫回備份、判斷可寫、未知標籤資訊 dump |
| `data/NdefMessageStorage.kt` | 以 SharedPreferences（`NdefStorage`，key `tag_<UID hex>`）Base64 儲存每張標籤最後一份正確內容 |
| `data/NdefText.kt` | 純函式：Text record payload 編解碼（`decodeTextPayload`／`encodeTextPayload`／`textLanguageOf`）、由 record[0] 推 JSON 路徑（`jsonFileNameOf`）、Sunion 格式判斷（`isSunionRecords`） |
| `data/Type4Tag.kt` | 純函式：Type 4 APDU 組裝、CC 解析（`parseType4Cc`）、長度欄位是否壞掉（`type4NeedsRestore`），由 `Type4TagTest` 驗證 |
| `data/NdefMessageParser.kt`、`data/record/` | 把 NDEF record 解析成顯示字串（Text／URI／SmartPoster／其他） |
| `data/api/ProductionModel.kt` | 產品 JSON 的 Gson model（受 `proguard-rules.pro` keep 保護） |
| `data/api/ProductionApi.kt` | OkHttp 下載產品 JSON（`fetchProductionModel`），錯誤以 `LoadError` 回報；log 只記檔名不記 URL |
| `NfcToolApplication.kt` | 種 Timber tree（debug 全印；release 只印 ERROR） |
| `tools/dump-nfc-backup.ps1` | 從 debug 版手機匯出標籤備份（見 §6.1） |

主題（**凍結**，操作手冊依此截圖）：Compose 端不包 `MaterialTheme`，用 Material 3 預設值；XML 視窗主題
`Theme.MaterialComponents.Light.NoActionBar`，按鈕與文字顏色取 `res/values/colors.xml`（`primary`、`secondary_variant`、
`success`、`error`、`black`）。畫面字串都在 `res/values/strings.xml`。M3 原生主題的改版在 `feature/m3-ui-refresh` 分支。

## 3. NFC 資料格式（與產線／韌體的契約）

標籤內容是一個 NDEF message，由多筆 **Text record**（`TNF_WELL_KNOWN` ＋ `RTD_TEXT`）組成，欄位分隔符為 `|:|`。

| Record | 格式 | 用途 |
|---|---|---|
| record[0] | `<model>|:|<ver>|:|…` | 決定 JSON 路徑：`<model>/<model>_<ver>.json` |
| record[1] | `<type>|:|<version>` | **寫入目標**；也是「上次寫入值」比對的對象 |
| 其餘 | 任意 | 原樣寫回 |

範例：record[0] = `FI0052|:|0|:|3001,3003,…` → 下載 `FI0052/FI0052_0.json`。

寫入時以讀取當下的整份 NDEF bytes 重建 message，**只換掉第 2 筆 Text record**（以 Text record 計數，與讀取時同一個判斷）：
新 payload 用 `encodeTextPayload`（UTF-8）、語言碼沿用**該筆原本的語言碼**（`textLanguageOf`）；
其他 record 原物件保留，不受手機語系影響、非 Text record 也不會被改成 Text。

實機範例（語系 zh，record[1] = `3003|:|0`）：

```
02 7A 68 33 30 30 33 7C 3A 7C 30
│  └─zh─┘ └──── "3003|:|0" ────┘
└ status：UTF-8、語言碼長度 2
```

`NdefTextTest` 以實機 logcat 擷取的標籤原始 bytes 驗證解碼結果，並驗證重新編碼後與標籤 bytes 完全一致。

## 4. 產品 JSON

- URL：`BuildConfig.API_GATEWAY_ENDPOINT` ＋ `<model>/<model>_<ver>.json`，HTTP GET，無驗證 header。
  endpoint 來自 `../Config/SunionNFCTool/secure.properties`，不入版控。
- 結構（Gson → `ProductionModel`）：

```json
{
  "model": "FI0047",
  "productionList": [
    { "name": "X11111", "detail": "說明文字", "type": "7A", "version": ["100", "101"] },
    { "name": "X22222", "detail": ["說明一", "說明二"], "type": "7B", "version": ["0"] }
  ]
}
```

- `model` 空白、`productionList` 為空，或任一項目缺 `name`／`type`／`version`（`isComplete()`）→ 整份視為格式錯誤。
- record[0] 的 model、ver 只接受英數、`_`、`-`（`jsonFileNameOf`）：標籤內容會拼進下載網址，擋掉 `../`、`?` 等改變路徑的字元。
- `detail` **接受字串或字串陣列**（正式環境舊 JSON 為字串、新 JSON 為陣列，同一份檔案可混用，例：`FI0052_0.json`）。
  model 以 Gson `JsonElement` 承載，由 `ProductionItem.detailText` 轉成顯示字串：字串原樣；陣列顯示成 `[字串1、字串2]`（略過 null，
  過長時由 `Text` 自動換行）；空陣列、缺欄位或 null 為空字串。單元測試 `ProductionModelTest` 以正式環境實檔逐型號驗證顯示結果
  （`app/src/test/resources/`）：`FI0052_200.json`（原本，全為字串）與 `FI0052_0.json`（新，字串與陣列混用）。
- JSON 內的其他欄位（如 `board`）App 不讀取，不影響解析。
- 寫入值 = 選定 Name 那一筆的 `type` ＋ `|:|` ＋ 選定的 version。

## 5. 流程細節

### 5.1 生命週期與執行緒

| 時機 | 行為 |
|---|---|
| `onCreate` | 裝置沒有 NFC → 顯示「NFC isn't supported on this device」對話框，只能關閉 App |
| `onResume` | NFC 關閉 → 開啟系統 NFC 設定（Android 10+ 為設定面板）；啟用 **Reader Mode**（NFC-A／B／F／V、`FLAG_READER_NO_PLATFORM_SOUNDS`、存在檢查間隔 500ms）；App 開著時 NFC 被打開，以 `ACTION_ADAPTER_STATE_CHANGED` 重新註冊 |
| `onPause` | 停用 Reader Mode |
| `onTagDiscovered`（binder 執行緒） | `viewModel.actionFor(tag.id)`：不在等待感應 → 讀取；在等待且是同一張 → 寫入；在等待但不是同一張 → 不寫。讀取在此執行緒做；整段 try/catch（binder 會靜默吞掉例外），寫入分支出錯一律回報失敗 |
| `writeOnMainThread` | 所有寫標籤的動作（Write Data、空白標籤寫回）：偵測到就**立刻**回**主執行緒** → 已不在前景（離開 App）就不寫；按下 Write Data 後又改了選擇也不寫 → 寫入。log 記「偵測後幾 ms 開寫」 |

- **寫入在主執行緒**是使用者刻意的設計：離開 App 就不寫；寫入進行中 `onPause` 排不進來，按 Home／來電會等寫完才暫停，不會寫到一半切斷 RF。
- **寫入前不能等待**：FI0052 標籤會在感應後的任意時間點暫時不回應（見 §8），寫入要越早做完越好。
- **Reader Mode**：關掉系統「偵測到標籤就嗶」的聲音（那時寫入才剛開始），改由 App 在**讀／寫完成後**才發聲＋震動（聲音走媒體音量，靜音模式仍有震動）：

| 提示 | 情況 |
|---|---|
| 短嗶＋震一下 | 讀到有效的 Sunion 標籤 |
| 雙嗶（`TONE_PROP_ACK`）＋長震 | 寫入成功 |
| 提示音（`TONE_PROP_PROMPT`）＋震兩下 | 空白標籤已寫回備份，請再感應確認（**不可與寫入成功相同**：寫入失敗後直接再感應會走到寫回，寫回的是舊值） |
| 錯誤音＋震三下 | 寫入／寫回失敗、別張標籤、格式不符 |

### 5.2 讀取（`UiState.waitingForTag == false`）

1. `NfcManager.readFromTag()` 回傳 `ReadResult(message, textRecords, backup)`。讀取本身**不連線、不寫入**，
   只用感應當下系統讀到的 `cachedNdefMessage`：
   - 標籤不支援 NDEF → 空結果。
   - 有 NDEF message → 回傳其 Text record；符合 Sunion 格式（`isSunionRecords`）時才存成**這張標籤**的備份，
     格式不符的內容不會蓋掉好的備份。
   - NDEF message 為空（空白標籤，多半是上次寫入中斷）→ 有這張標籤的 Sunion 格式備份就放在 `backup`；沒有備份 → 空結果。
   - 系統偵測不到 NDEF（`Ndef.get()` 為 null）、但是 Type 4（IsoDep）且有這張標籤的 Sunion 備份 → 也放在 `backup`，
     由寫回時判斷是否真的壞掉；其他 → 空結果。
   任一 Text record payload 損毀 → 整份當成看不懂（不閃退）。
2. **壞標籤自動寫回備份**（使用者 2026-12-10、12-11 決定，鐵律「讀取不寫入」的唯一例外）：`backup` 非 null → `NfcManager.restoreBackup()`：
   - 系統認得 NDEF（空白）：檢查可寫後用 Ndef API 整份寫回（與 Write Data 共用 `writeMessage`）。
   - 系統偵測不到 NDEF：`restoreByIsoDep()` 用 Type 4 APDU 選 NDEF App → 讀 CC（檔案 ID、大小、可寫、單次讀寫上限）→ 選 NDEF 檔 →
     讀長度欄位（各讀一次：標籤可通訊時間很短，不多讀，使用者 2026-12-11 決定）。
     **長度為 0 或超出檔案大小才寫回**（長度設 0 → 分段寫資料 → 補長度 → 讀回比對）；長度合法代表內容可能正常、
     只是系統那次偵測逾時，回 `SKIPPED` **不寫**，畫面照看不懂的標籤顯示並發錯誤音，請作業員重新感應。
   寫回結果是成功或失敗時都呼叫 `MainViewModel.onBackupRestored()`：回到起始畫面（不顯示 record、不能寫），
   並**清掉 `lastWriteData`**——標籤內容是備份、不是上次寫入的結果，重新感應時不顯示 Last Write Data（使用者 2026-12-11 決定），
   Toast 請使用者**重新感應**：
   - 成功：「NFC tag was empty. Restored its last backup, please tap the tag again to check.」＋提示音震兩下。
   - 失敗：「NFC tag is empty and restoring its backup failed. Hold the tag steady and tap again.」＋錯誤音。
   寫回中斷 → 標籤仍空白，下次感應會再寫回一次。備份存在手機檔案裡，App 被滑掉或重開機後一樣能寫回。
3. `MainViewModel.onTagRead()`：清掉上次的選擇與寫入結果（保留 `lastWriteData`），記下感應時間、UID 與整份 NDEF bytes，
   `fileName` 由 record[0] 推得、`typeContent` = record[1]，觸發 JSON 下載（同一個 JSON 已載入就沿用）。
   **格式不符**（只有一筆 Text record、record[1] 不含 `|:|`、record[0] 推不出路徑）→ 不記 UID、不下載、不能寫，
   畫面顯示「Data format error.」。
4. 沒有 Text record → 畫面列出 `dumpTagData()` 的序號、支援技術、Mifare 資訊，並顯示「Data format error.」。
5. Toast「Read NFC tag Success」（原版行為，格式不符也顯示；提示音會區分）。

### 5.3 寫入（`UiState.waitingForTag == true`）

1. 按下 Write Data：`pendingText` = 寫入值，`waitingForTag = true`，按鈕顯示「Wait NFC tag...」。
   等待感應期間改選 Name／Version 會取消這次等待（寫入值在按下 Write Data 時就固定）。
2. 下一次感應：`actionFor()` 先核對標籤 UID 必須等於讀取時的 UID；不同就跳 Toast「Not the same NFC tag…」、顯示「Write Fail」、
   **不寫入**。相同才以讀取時的整份 NDEF bytes 呼叫 `NfcManager.writeToTag(tag, original, 1, pendingText)`。
3. `writeToTag()`：重建 message、只換第 2 筆 Text record（見 §3）→ 檢查無 `TNF_EMPTY` → 連線寫入 → 以 `ndef.ndefMessage` 讀回比對，
   回傳 `WriteResult`：
   - `VERIFIED`：讀回相符 → 更新這張標籤的備份。
   - `UNVERIFIED`：寫入沒有例外，但讀回例外或 `null`（讀回時標籤不回應；或感應當下是空白標籤，AOSP 不重新偵測長度，讀回一定是 null）。
     不更新備份（下次讀取會存）。
   - `FAILED`：寫入過程例外，或讀得到但內容不同。
   log 記寫入大小／標籤容量／標籤類型；失敗時記例外**類別**（通訊層 I/O 失敗的 `IOException` 沒有訊息）。
   例外時**不寫回備份**（失敗多半是斷線，馬上再寫只會多一次寫成半套的機會）。
4. `VERIFIED` 與 `UNVERIFIED` 都當成功（使用者 2026-12-11 決定：實測讀回逾時的寫入，重新感應內容都是新值）：
   `writeSuccess = true`、`lastWriteData` = 寫入值，畫面顯示綠色「Write Success & Re-sensing NFC」，按鈕停用，雙嗶＋長震。
   `FAILED`：顯示紅色「Write Fail」，按鈕恢復可按，錯誤音震三下。
5. 寫入後回到讀取模式。再感應一次會顯示「Last Write Data」（同原版）：標籤 record[1] 等於 `lastWriteData` 時綠色，不等時紅色；
   標籤剛被自動寫回備份後 `lastWriteData` 已清空，**不顯示**。
   注意：`lastWriteData` 是**最後一次成功**寫入的值；某次寫入失敗、標籤沒被動到時，重新感應仍會顯示上一次成功的值（綠色）。

### 5.4 可寫判斷（`isTagWritable`）

依序：`Ndef.isWritable` → Mifare Classic（連線測試）→ Mifare Ultralight（連線測試）→ 其餘一律不可寫。
「NFC Writable: No」時 Write Data 按鈕不會啟用。

### 5.5 Write Data 按鈕啟用條件

標籤可寫 **且** 已選 Name **且** 已選 Version **且** 尚未寫入成功 **且** 不在等待感應中。

## 6. 畫面組成

```
NfcTagScreen
├─ 標題「Sunion NFC Tool」
├─ 未讀到標籤：「Start to tag NFC.」
├─ 讀到標籤（LazyColumn 可捲動）
│   ├─ TagSummary：Time（感應當下時間）、NFC Writable、Record 0..n（顯示成 `Text(content=…)`，沿用原版）
│   └─ ProductSection
│        ├─ 格式不符「Data format error.」／下載中「Loading...」（黑字）／錯誤訊息（紅字）
│        ├─ Last Write Data（綠／紅，僅在有上次寫入值、且未選 Name／Version 時顯示；自動寫回後不顯示）
│        ├─ File Name、Name、Detail、Type、Version、Write Data
│        ├─ 「Filter Select Name」輸入框：篩選 Name 清單（不分大小寫、包含即符合），不影響已選的值
│        ├─ Select Name／Select Version：DropdownMenuBox（`Name`／`Version` 按鈕＋DropdownMenu，最寬 180dp）；
│        │   換 Name 會清空 Version
│        ├─ Write Data 按鈕
│        └─ 寫入結果文字
└─ 右下角版號「Ver. x.y.z」（`VERSION_NAME` 去掉最後一段）
```

錯誤訊息一覽：

| 訊息 | 原因 |
|---|---|
| `Data format error.` | 標籤不是 NDEF Text 格式、Text record 損毀、只有一筆 Text record、record[0] 推不出 JSON 路徑、record[1] 不含 `|:|`、或空白標籤但沒有備份 |
| `Json format error.` | JSON 解析失敗，缺 `model`／`productionList`，或有項目缺 `name`／`type`／`version` |
| `Error file name: <path>.json` ＋ `Http error: <code>` | 伺服器回非 2xx（多半是 404：該型號版本的 JSON 不存在） |
| `Error fetching json: <例外類別>` | 網路錯誤（`UnknownHostException`＝無網路／DNS、`SocketTimeoutException`＝逾時等）；只顯示類別名，不帶 host |
| `Write Fail` | 寫入時發生例外（標籤不回應、移開、唯讀、容量不足等）、讀回比對不符，或感應到的不是剛才讀取的標籤 |

## 6.1 標籤備份與資料消失時的處理

- 每次讀到 Sunion 格式的標籤、或寫入並讀回確認後，App 會把整份 NDEF 存成**這張標籤**的備份
  （SharedPreferences `NdefStorage`，key `tag_<UID hex>`，值為 NDEF bytes 的 Base64）。只存在這支手機的這個 App 裡；
  清除資料、重裝或換手機就沒有。
- 查看備份（手機需裝 **debug 版**，release 版無法 `run-as`）：

  ```powershell
  .\tools\dump-nfc-backup.ps1
  ```

- **record0、record1 都消失時**：
  1. 用同一支手機感應並貼穩。出現「NFC tag was empty. Restored its last backup…」＋提示音震兩下 → 已自動寫回備份，
     再感應一次應看到原本的 record0／record1；出現「…restoring its backup failed…」＋錯誤音 → 貼穩再感應，會再寫回一次。
  2. 若只顯示「Data format error.」→ 先跑 `.\tools\dump-nfc-backup.ps1 -OutDir <資料夾>` 保存備份與當下 logcat，
     再用 ST NFC Tap 讀標籤的 CC 與 NDEF 長度，判斷是 NDEF 無法辨識還是被鎖（見 §8），之後再決定修正方式。

## 7. 建置與發佈

- Groovy DSL、無 flavor；`debug`／`release` 兩個 build type。release 用 `../Config/SunionNFCTool/` 的 release key 簽章；
  debug 實際用 Android 預設 debug key（雖然 `defaultConfig` 設了 signingConfig）。兩者簽章不同，**debug 版不能直接被 release 版覆蓋安裝**，
  要先移除（會清掉 App 資料與標籤備份）。
- release 開啟 R8（`minifyEnabled true`、`shrinkResources true`）。
- APK 檔名：`SunionNFCTool-<variant>-<versionCode>-<versionName>.apk`。
- 版號在 `app/build.gradle` 的 `ext`：`versionCode = major*10000 + minor*1000 + patch*100 + build`。
- 本機編譯指令與驗證方式見 [AGENTS.md](../AGENTS.md) §1。

## 8. 已知問題與風險

寫入失敗、寫壞、已寫入卻沒收到成功的各種情況與對應做法，整理在 [nfc-write-failures.md](nfc-write-failures.md)。

| 項目 | 影響 |
|---|---|
| **FI0052 標籤會在隨機時間點暫時不回應**（2026-12-11，單獨的 NFC 晶片，未接門鎖；NFC snoop log） | 標籤為 Type 4（NDEF 檔最大 8190 bytes）。感應後 30ms～1 秒之間的任意時間點會停止回應 APDU（NCI `60 08 02 b2 00` 逾時），約 90ms 後在同位置又能重新偵測；連系統的 NDEF 偵測也偶爾逾時（App 沒有反應）。打斷在哪一步決定結果：讀回時 → 實際已寫入（`UNVERIFIED`，當成功）；寫入前 → 未寫、標籤完好；寫資料時 → NDEF 長度已設 0、標籤變空白 → 下次感應自動寫回備份。寫壞變空白時，標籤回報的容量曾是 2046 bytes（平常 8190）。原因未確認 |
| 寫入是整份重寫（`Ndef.writeNdefMessage`：先把 NDEF 長度設 0、寫資料、再補長度） | 資料那一步（約 60ms）最容易被打斷而變空白。若要再降低：Type 4 標籤可改成只更新 record[1] 有差異的 bytes、不動長度欄位（未實作） |
| `UNVERIFIED` 當成功 | NFC service 在寫入中崩潰時 framework 會吞掉寫入例外，也會落在 `UNVERIFIED` 而顯示成功；重新感應時 Last Write Data 顯示紅色即代表內容不同 |
| Last Write Data | `lastWriteData` 只存在記憶體（重開 App 就清掉）、不綁 UID；同批寫同一個值時，拿錯標籤去確認也會顯示綠色 |
| 自動寫回的是「最後一次讀到或確認寫入」的內容 | 寫入失敗後寫回的是舊值，不是剛才要寫的新值，要重新寫入；`UNVERIFIED` 的寫入不更新備份，要等下次讀取才存 |
| 標籤寫入中斷後 NDEF 無法被辨識（系統不給 `Ndef`） | Type 4 且長度欄位壞掉（例：`0xFEFE`）＋有備份 → 用 IsoDep 寫回（**未實機驗證**，見 [nfc-write-failures.md](nfc-write-failures.md) #C）。其他類型（Type 2 等）或沒有備份 → 只能顯示 `Data format error.`，用外部工具（ST NFC Tap 等）重寫 |
| NFA 認為合法但 Android 解析不了的 NDEF（例如其他工具寫入的 NLEN 大於實際訊息） | 系統同樣給 `cachedNdefMessage == null`，與空白無法區分，會被自動寫回同 UID 的備份；本 App 自己寫壞不會產生這種狀態 |
| 用外部工具刻意清空、而本機有備份的標籤 | 感應時會被自動寫回（設計如此）；要保持空白請換一支沒讀過它的手機或清除 App 資料 |
| 從未在本機讀過的空白標籤（換手機、清資料、重裝） | 沒有備份可寫回，無法用 App 修復 |
| 舊版遺留的 SharedPreferences key `myTag` | 已不再使用，留在裝置上無影響 |
| `data/record/` 的 SmartPoster／URI 解析器對部分內容會丟例外（含既有的 `!!`） | 讀取時已退回只顯示 Text record，不閃退；解析器本身未修 |
| Filter 欄位文字經 StateFlow 回傳 | 理論上組字輸入法（注音）快速輸入可能掉字；型號為英數，未實測 |
| 單元測試涵蓋純函式與 `MainViewModel` 狀態轉移 | `android.nfc` 的實際讀寫仍只能實機驗證 |
