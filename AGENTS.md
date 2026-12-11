# SunionNFCTool（Android）— AI agent 指引

**本檔是工具中立的共通事實**，任何 AI coding agent（Claude Code、Codex、Antigravity…）都以本檔為入口。
Claude Code 專屬制度（skill、派工模式）另寫在 [CLAUDE.md](CLAUDE.md)——**共通事實只寫在這裡，不要兩處各寫一份**。

**產線 NFC 寫入工具**：作業員感應 Sunion NFC 標籤 → App 讀出 NDEF Text record → 依內容向後端抓對應的產品 JSON →
選 Name／Version → 按 Write Data 再感應一次寫回標籤；寫入成功後再感應，會比對標籤內容是否等於上次寫入值。
單一 `MainActivity` ＋ Jetpack Compose（Material 3）、OkHttp ＋ Gson、Timber。
**本專案不含藍牙**——沒有 BLE、MQTT、Room、submodule。

> **版本矩陣以 `gradle/libs.versions.toml` 與 `app/build.gradle` 為唯一真相**，本檔不抄版本號。
> 定性事實：**Groovy DSL**（`.gradle`，非 Kotlin DSL）、Kotlin 2.x、**無 product flavor**、
> minSdk 26（`java.time` 可直接用）、`resConfigs "en", "zh-rTW"`。

> **定位**：獨立的小型內部工具，**不在**五專案共通規則同步名冊內（`android-dev-governance` `rules/40` §5），
> 本檔改動不連動其他專案，反之亦然。⚠️ 唯一例外是共用 skill：`android-dev-governance`／`android-expert`
> 與其他 Sunion 專案共用同一份，**只適用本專案的規範寫進本檔，不要寫進 skill**。

---

## 0. 鐵律（違反任一條 = 改動直接打回）

1. **NFC 資料格式是與產線／韌體的契約，未經使用者明確同意不得改動**：
   - 只處理 NDEF **Text record**（`TNF_WELL_KNOWN` ＋ `RTD_TEXT`），欄位分隔符為 `|:|`。
   - record[0] 形如 `<model>|:|<ver>|:|…`，決定 JSON 路徑 `<model>/<model>_<ver>.json`（`jsonFileNameOf`）。
   - 寫入**只替換第 2 筆 Text record** 為 `<type>|:|<version>`（沿用該筆原語言碼），其餘 record 以讀取時的原物件寫回，
     不得改成依手機語系重新編碼。
2. **寫入防護不可移除**（標籤寫壞就是產線報廢；細節見 [docs/implementation.md](docs/implementation.md) §5.2–5.3）：
   - 讀取路徑**不連線、不寫入**；只有使用者按 Write Data 後才寫。
     **唯一例外**（使用者 2026-12-10、12-11 決定）：有**同 UID、Sunion 格式**的備份，且標籤確定已壞時，
     自動把備份整份寫回（`NfcManager.restoreBackup`），不顯示 record，提示重新感應確認。「確定已壞」只有兩種：
     ① 系統認得 NDEF 但長度為 0（空白）；② Type 4 標籤系統偵測不到 NDEF，且用 IsoDep **實際讀到**長度欄位為 0 或超出檔案大小
     （例：`0xFEFE`）。長度欄位合法（多半是系統偵測逾時）**不可寫**，否則會用舊備份蓋掉新內容。不得擴大到其他情況。
   - 寫入前核對 UID 與讀取的是同一張；寫完讀回比對 bytes，**內容不同或寫入過程例外才算失敗**。
     讀回時標籤不回應（`WriteResult.UNVERIFIED`）依使用者 2026-12-11 決定當成功顯示。
   - 寫入例外時**不可**立即用同一連線寫回備份（斷線時只會多一次寫成半套）。
   - 備份依標籤 UID 分開存（`tag_<UID hex>`），空白標籤只寫回同 UID 的備份。
3. **UI 與主題色凍結**（品保的操作手冊以目前畫面截圖，改畫面就要重出手冊）：版面、文字、配色、元件
   維持原樣（不包 `MaterialTheme`、XML `Theme.MaterialComponents.Light` ＋ `res/values/colors.xml`）。
   不影響畫面的重構與修正可以做；要動畫面先問使用者。M3 原生主題＋可輸入下拉選單的改版
   保留在 `feature/m3-ui-refresh` 分支，等有 UI 新需求再合併。**不要引入 M2**（`androidx.compose.material`）。
   Compose 執行期版本也屬凍結範圍：`composeFrozenUi`（libs.versions.toml）把 foundation／material-ripple 固定在
   原版實際打包的 1.7.6（material3 維持 BOM 的 1.2.1）；升 BOM 或拿掉它都會改變渲染，視同改畫面。
4. 禁止 Force Unwrap `!!`（除非緊鄰上方已明確判斷非 null）。
5. Endpoint 只從 `BuildConfig.API_GATEWAY_ENDPOINT` 取；**不得**把 endpoint、key、簽章密碼實值寫進 repo
   任何檔案（含文件、註解、測試、log）。`../Config/` 不在版控。
6. Gson 解析的 model 放在 `data/api/`，`proguard-rules.pro` 以 `-keep class com.example.sunionnfctool.data.api.**`
   保住欄位名。**搬 package 或新增 Gson model 到別處要同步改 keep rule，並跑 release 驗證**——debug 全綠、release 才炸。
7. **`applicationId` 維持 `com.example.sunionnfctool`**：改了就無法覆蓋安裝現場已裝的版本。
8. **小改動沿用現有寫法**；引入 Hilt／Retrofit／Navigation 等架構變更前先經使用者同意（現況見 §4）。
9. **未收到明確指示不得 commit／push**。
10. 沒實際執行過的驗證不得聲稱「已驗證」；**NFC 讀寫只能實機驗證**，單元測試與編譯通過不等於能寫標籤。

---

## 1. 環境限制與驗證方式（動手前先讀）

**編譯前置條件**：`app/build.gradle` 在 configuration 階段讀 repo 外的檔案，缺檔連 `clean` 都跑不了——**這不是 bug**：

| 檔案 | 用途 |
|---|---|
| `../Config/SunionNFCTool/keystore.properties` ＋ `SunionNFCTool.jks` | 簽章（keyAlias／keyPassword／storeFile／storePassword） |
| `../Config/SunionNFCTool/secure.properties` | `API_GATEWAY_ENDPOINT` → `BuildConfig` |

- ⚠️ `signingConfig` 雖掛在 `defaultConfig`，**debug build type 實際仍用 Android 預設 debug key 簽**（2026-12-11 用 apksigner 確認兩者憑證不同）。
  手機上裝過 debug 版就**不能直接覆蓋安裝 release 版**（`INSTALL_FAILED_UPDATE_INCOMPATIBLE`），必須先移除；移除會清掉 App 資料（含標籤備份）。
- `../Config/SunionNFCTool/` 另有一份範例產品 JSON，可對照 `ProductionModel` 結構；換機／新 clone 要先擺好整個目錄。
- 任何文件都**不記錄** key、密碼、endpoint 實值。

**本機編譯（Claude Code 桌面版）**：直接跑 `.\gradlew` 會因 MSIX 容器 loopback 失敗，改用脫離腳本
（Sunion 各專案共用，2026-12-10 實測本專案 `:app:compileDebugKotlin` BUILD SUCCESSFUL；
**判定成敗看輸出的 `BUILD SUCCESSFUL/FAILED` 或 `EXITCODE=`，不看呼叫端 exit code**）：

```
& "$HOME\.claude\tools\gradle-detached.ps1" :app:compileDebugKotlin
& "$HOME\.claude\tools\gradle-detached.ps1" -TimeoutSec 900 :app:assembleRelease
```

其他 agent 工具若不在 MSIX 容器內，直接跑 `.\gradlew`；先跑一次真實 task 探測（`--version` 不起 daemon，不能當探測）。

**驗證指令**：

```
:app:compileDebugKotlin     # 改程式碼的機械驗證底線
:app:assembleDebug          # 要裝到手機上時
:app:assembleRelease        # 改 proguard、data/api model、依賴時必跑（R8 開啟）
:app:testDebugUnitTest      # 改 data/api model 必跑，加 --rerun-tasks 才算真的跑過
```

**驗證工作流**：編譯先行 → 失敗自癒 → 實機收尾（需人工上機感應標籤的項目累積成一份清單一次交付）。
細則見 skill `android-dev-governance` `rules/50-android-workflow.md`。

**檔案讀寫用工具內建的檔案編輯功能**，shell 只用來執行程式（git、gradle）——Windows PowerShell 5.1
會以 cp950 讀無 BOM 檔案，破壞中文內容。

---

## 2. 架構速覽（現況）

```
MainActivity（ComponentActivity，NFC I/O 只在這裡）
  ├─ NFC：Reader Mode（onResume 啟用／onPause 停用，關系統嗶聲）→ onTagDiscovered（binder 執行緒讀；寫入經 writeOnMainThread 立刻回主執行緒）
  │     viewModel.actionFor(tag.id) → Read：NfcManager.readFromTag → viewModel.onTagRead
  │                                         （壞標籤＋有備份 → NfcManager.restoreBackup → viewModel.onBackupRestored）
  │                                   Write：NfcManager.writeToTag → viewModel.onWriteFinished
  │                                   DifferentTag：Toast、不寫
  └─ Compose：NfcTagScreen(state) → TagSummary／ProductSection → DropdownMenuBox（原版按鈕＋DropdownMenu）
MainViewModel（StateFlow<UiState>，純 Kotlin，不碰 android.nfc）
  └─ 讀寫狀態轉移、選擇、UID 核對；viewModelScope 呼叫 data/api/fetchProductionModel（OkHttp ＋ Gson）
```

| 我要找 | 位置 |
|---|---|
| 畫面、NFC Reader Mode 與讀寫分派、完成提示音 | `MainActivity.kt` |
| 讀寫流程狀態、選擇、寫入前 UID 核對 | `MainViewModel.kt`（測試：`MainViewModelTest`） |
| 產品 JSON 下載 | `data/api/ProductionApi.kt` |
| 標籤讀／寫／可寫判斷／未知標籤 dump、壞標籤寫回 | `data/NfcManager.kt` |
| Type 4 APDU 組裝、CC 解析、長度欄位是否壞掉 | `data/Type4Tag.kt`（測試：`Type4TagTest`） |
| 寫入前備份（SharedPreferences `NdefStorage`） | `data/NdefMessageStorage.kt` |
| NDEF record 解析 | `data/NdefMessageParser.kt`、`data/record/` |
| 產品 JSON model（Gson，受 proguard keep） | `data/api/ProductionModel.kt` |
| 主題（凍結） | `res/values/themes.xml`、`res/values/colors.xml`；Compose 端不包 `MaterialTheme`，用預設值 |

---

## 3. 語言規則

- 對話與文件：**繁體中文**。程式碼、識別字、log、技術名詞維持原文。
- 識別字一律英文。
- 畫面文字為英文，全部放 `res/values/strings.xml`；**新增的使用者可見字串也放這裡**，不要硬編在 Composable。

---

## 4. 現況誠實註記（這些是缺口，不是慣例，別照抄）

- **只有 ViewModel、沒有 DI／Repository**：`MainViewModel` 以建構子預設參數注入 `loadProduct`（測試換成假資料），
  `by viewModels()` 走無參數建構子。要加 Hilt 等先經同意（鐵律 8）。
- 狀態只放 `MainViewModel` 的 `UiState`；Composable 不做副作用寫入，只呼叫 ViewModel 的事件函式。
- release 版只輸出 ERROR 級 log（`ReleaseTree` 直接寫 `android.util.Log`）。**Tree 內不可呼叫 `Timber.*`**，會遞迴回自己。
- NFC 用 **Reader Mode**、不用 foreground dispatch：系統嗶聲在「偵測到標籤」時就響（寫入才剛開始），
  改由 App 在讀／寫**完成後**才發聲＋震動，讓作業員知道何時可以拿開；不要改回在完成前發聲。
  回呼在 binder 執行緒：**讀取**留在回呼裡；**寫入（Write Data、空白標籤寫回）一律走 `writeOnMainThread`**：
  偵測到就立刻回**主執行緒**、確認仍在前景才寫。寫在主執行緒是使用者刻意的設計（離開 App 就不寫；寫入中 onPause
  排不進來，不會寫到一半被切斷 RF），**不要改成背景寫入**；也**不要在寫入前加等待**（FI0052 標籤會在感應後任意時間點
  暫時不回應，見 docs/implementation.md §8）。Toast／聲音用 `runOnUiThread`。
- 寫入內容來自讀取時的 record（以 UID 核對確保是同一張）；NDEF 無法辨識的壞標籤 App 無法修復；
  其餘閃退風險見 [docs/implementation.md](docs/implementation.md) §8。
- 單元測試：`ProductionModelTest`（產品 JSON 解析，以正式環境實檔 `FI0052_200.json`（舊）／`FI0052_0.json`（新）逐型號比對）、
  `NdefTextTest`（以實機標籤原始 bytes 驗證 Text record 編解碼與 JSON 路徑；**改 `data/NdefText.kt` 必須維持全過**）、
  `MainViewModelTest`（讀寫流程狀態轉移：格式不符不可寫、換標籤不寫、等待中改選擇取消寫入；**改 `MainViewModel` 必須維持全過**）；
  🔴 `detail` 必須同時接受字串與陣列（正式環境舊 JSON 不可改），改 `ProductionModel` 時這組測試要維持全過。

---

## 5. Git

- 分支只有 `master`，remote `origin` 為 GitHub `Sunion-Tech/SunionNFCTool_Android`。
- 既有 commit 格式：`[Add] <英文摘要>`；通用規則見 skill `android-dev-governance` `rules/60-commit.md`。
- **未經使用者明確指示不得 commit，不 push 除非明確要求。**
- commit 訊息含中文時不要用 PowerShell 傳 `-m`（cp950 亂碼），改用 `git commit -F <UTF-8 檔>`。
- `.gitignore` 已擋 `.claude/settings.local.json`；`../Config/` 本來就在 repo 外，新增檔案時別帶進 key 或簽章。

---

## 6. 去哪看

| 想知道 | 看這裡 |
|---|---|
| 讀寫流程、資料格式、錯誤訊息、已知風險 | [docs/implementation.md](docs/implementation.md)（改程式碼時同步更新） |
| 查看手機上的標籤備份、資料消失時怎麼處理 | [docs/implementation.md](docs/implementation.md) §6.1、`tools/dump-nfc-backup.ps1` |
| 寫入失敗／寫壞／沒收到成功的情況與對應 | [docs/nfc-write-failures.md](docs/nfc-write-failures.md)（改寫入流程時同步更新） |
| 作業員操作說明 | [docs/user-guide.md](docs/user-guide.md)（改畫面文字或流程時同步更新） |
| 專案簡介 | [README.md](README.md) |
| 本專案的偏好與踩坑 | [docs/ai-memory.md](docs/ai-memory.md)（格式見 `rules/40` §2） |
| 過去改了什麼 | `git log` |
