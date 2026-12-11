# SunionNFCTool — AI 協作記憶（偏好與踩坑）

> 一條一小節。只放本專案的偏好與踩坑；共通事實寫 [AGENTS.md](../AGENTS.md)，流程細節寫 [implementation.md](implementation.md)。

## 測試標籤是單獨的 NFC 晶片，不接門鎖（2026-12-11）

FI0052 測試用標籤是**單獨的 Type 4 NFC 晶片**，沒有接在門鎖上。分析寫入失敗時曾推測「門鎖 MCU 經 I2C 搶晶片」，經使用者更正為錯。
診斷 NFC 異常時，**涉及另一端裝置行為的假設先問清楚測試硬體配置**，未確認的推測不寫進文件。

## NFC 底層診斷用 snoop log

手機開發人員選項開「NFC NCI 未過濾記錄」（`persist.nfc.snoop_log_mode=full`）後，`adb shell dumpsys nfc` 的
`NFCSNOOP_LOG_SUMMARY` 是 base64＋zlib 的 NCI 封包環狀緩衝（會被新資料覆蓋，重現後要立刻匯出）。
格式：`version:u8 | last_timestamp:u64 | zlib(records)`，record = `length:u16 | delta_ms:u32 | type:u8 | payload`。
App 的 log 只看得到 `IOException: null`，要知道是哪個 APDU 失敗必須看這份。
