# SunionNFCTool — Claude Code 專屬規則

**共通事實（定位、鐵律、環境與驗證、架構、語言、Git）全部寫在 [AGENTS.md](AGENTS.md)**，
Claude Code 會自動載入它，所以本檔**刻意不寫 `@AGENTS.md`**（避免重複注入），只放 Claude Code 專屬制度。
共通事實要改就改 AGENTS.md，不要在本檔重寫一份。

---

## 1. 文件路由（Claude 專屬）

| 情境 | 讀這個 |
|------|--------|
| 派工／選模型／驗收、判斷完成、commit、Android 驗證工作流、改制度 | skill `android-dev-governance`（SKILL.md 路由表 → rules/00–60） |
| Android 程式寫法（Compose／Coroutines／ProGuard-R8） | skill `android-expert` |

⚠️ **`android-expert` 的 BLE／GATT／MQTT／Room／RxJava 章節在本專案不適用**。仍適用：Compose 生命週期與
recomposition、Coroutines、狀態管理、ProGuard/R8。兩個 skill 與其他 Sunion 專案共用同一份，
改它前先看 `rules/40-maintenance-protocol.md`；**只適用本專案的規範寫進 AGENTS.md／本檔，不要寫進 skill**。

---

## 2. AI 作業規則

- **預設工作模式：Orchestrator**——Android 任務先套用 `android-dev-governance` 與 `android-expert`；
  是否派工與驗收強度依 `rules/10` §6 風險分級，單步且明確的任務直接做，不強制派工。
- **派工時把「怎麼編譯」寫進 prompt**：本機直接跑 `.\gradlew` 必失敗，subagent 不會自己知道，
  要明講脫離腳本與「成敗看 log 不看 exit code」（AGENTS.md §1）。
- **NFC 寫入與標籤相關改動視為高風險**（寫壞即報廢），驗收依 `rules/10` §6 分級，並列出實機驗證清單交付使用者。
- **Skill 白名單**（名稱以 session 的 available-skills 清單為準）：`android-dev-governance`、`android-expert`、
  `code-review`、`run`、`simplify`、`update-config`、`anthropic-skills:skill-creator`、`grilling`、`codebase-design`；
  其他 skill 僅在使用者明確指名時使用。
- **仲裁順序（衝突時）：使用者當下指示 ＞ AGENTS.md／本檔 ＞ skill 通則**。
- **檔案操作用專用工具**（Read/Write/Edit/Grep/Glob），shell 只用來執行程式（git、gradle）。
- **memory 只是快取**：`~/.claude/projects/<slug>/memory/` 不在版控、其他工具讀不到。
  跨工具需要知道的事實放 repo（AGENTS.md 或 `docs/ai-memory.md`）。
