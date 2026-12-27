# 開發計畫與系統架構書（`kids-tablet-guard` v1.1 定案版）

> 目標裝置：**Samsung Galaxy Tab S9 FE**（One UI / Android 14–16，支援電源鍵指紋辨識、分割畫面、彈出視窗、畫圈搜尋）  
> 使用對象：**國小五年級學童**（具備一定平板操作能力）＋ **家長偶爾共用／現場放行**  
> 核心場景：**保留原始 Samsung One UI 桌面**，以背景常駐方式守護學習專注力——平日確保 **Joy English 佳音英語**、**Google 翻譯** 等指定學習程式隨時聯網可用；**YouTube、抖音（TikTok）** 可設「預設關閉」或「每日 N 次 × 每次 M 分鐘（含防誤觸確認與冷卻間隔）」；瀏覽器、遊戲與系統設定預設上鎖；學完後家長直接於攔截畫面用**電源鍵指紋／自訂 PIN** 2 秒臨時開放。

---

## 一、 核心設計原則（含壓測補強定案）

1. **無感常駐，不改造桌面（Non-Intrusive Resident Guard）**
   - 不替換 Samsung One UI 桌面，讓平板外觀與日常操作維持原樣。
   - 守護邏輯在背景靜默運行，只有點開未授權或配額耗盡的 App 時才瞬間蓋上覆蓋攔截頁。
2. **維持平板聯網，嚴格白名單優先（Network On, Allowlist First）**
   - Wi-Fi 保持連線，確保《Joy English 佳音英語》、《Google 翻譯》等聯網學習程式不受影響。
   - 未放進「永遠開放」或「每日配額」的一般 App（含 Chrome、Samsung Internet、Play 商店、Galaxy Store、系統設定、檔案管理、Google 搜尋／畫圈搜尋、Bixby、新安裝 App）**一律預設鎖定**。
   - **系統防誤鎖安全白名單（Anti-Brick）**：動態識別並自動放行當前系統主畫面 Launcher、已啟用輸入法（IME）、SystemUI、權限請求彈窗（PermissionController）、生物辨識彈窗、系統文件選擇器與本 App 自身，絕不造成平板當機或打字／錄音／拍照異常。
   - **一鍵放行附屬工具**：在「攔截紀錄」中，每筆攔截記錄均提供家長「一鍵加入永遠開放」快捷按鈕，若學習 App 未來呼叫意外的輔助工具（如特定 PDF 檢視器）可秒解。
3. **針對小五生 × Samsung One UI 的全視窗零延遲攔截**
   - **多視窗＋子母畫面＋畫圈搜尋全掃描**：`AccessibilityService` 啟用 `FLAG_RETRIEVE_INTERACTIVE_WINDOWS`，同步檢查畫面上所有可見視窗（含分割畫面 Split Screen、彈出視窗 Pop-up View、YouTube 子母畫面 PiP、長按導覽列的畫圈搜尋浮層）。
   - **突破 Android 14/15 背景啟動限制（BAL）**：第一時間由無障礙服務直接繪製 `TYPE_ACCESSIBILITY_OVERLAY` 全螢幕遮罩並執行 `GLOBAL_ACTION_HOME` 退回桌面，零延遲且不受 BAL 限制；僅在家長點擊遮罩上的「家長臨時放行」按鈕時才喚起 `UnlockActivity`（支援 Tab S9 FE 電源鍵指紋與自訂 PIN）。
   - **防刪除與防改時間**：整合 `DeviceAdminReceiver` 防止長按直接解除安裝；以 `SystemClock.elapsedRealtime()` 單調時鐘計算倒數與冷卻，防止偷改系統時間作弊；`BOOT_COMPLETED` 開機自動恢復守護。
4. **家長 2 秒流暢日常體驗**
   - **攔截畫面現場指紋放行**：小孩點開 YouTube 被擋 → 平板遞給家長 → 在遮罩按「家長臨時放行」→ 摸一下電源鍵指紋 → 選 10／15／30 分鐘 → 立即放行，到期自動鎖回。同樣流程也適用於家長自己臨時開啟「系統設定」。
   - **大人共用暫停模式（鎖屏自動恢復）**：家長在主控台開啟「大人使用模式」暫停全機守護（支援「螢幕關閉鎖定後自動恢復」或「暫停 30／60 分鐘」），用完關螢幕放回桌上，下次小孩拿起即自動重新上鎖。
   - **配額防誤觸確認彈窗**：點開配額模式 App（如 YouTube）時，若目前無進行中的回合，先跳出確認頁：「要開始使用 YouTube 嗎？（今日剩 N 次，本次 M 分鐘）」，按「開始使用」才正式扣 1 次並啟動計時；按「先不要」不扣次。
   - **螢幕關閉自動暫停計時**：觀看配額 App 期間若平板黑屏休眠，自動暫停倒數，不白白扣光小孩時間。

---

## 二、 App 管制規則模型

| 模式 | 代號 | 行為說明 | 預設歸類範例 |
|---|---|---|---|
| **🟢 永遠開放** | `ALWAYS_ALLOWED` | 不限次數與時間，隨時可點開聯網使用 | Joy English 佳音英語、Google 翻譯 |
| **🟡 每日配額** | `QUOTA` | 每天最多開 `N` 次 × 每次 `M` 分鐘（含可選冷卻間隔分鐘數與防誤觸確認彈窗；`N=0` 即預設關閉）；隔日 `00:00` 重置 | YouTube、TikTok / 抖音 |
| **🔴 完全鎖定** | `LOCKED` | 平常不可點開，須由家長透過指紋／PIN「臨時放行」 | Chrome、Samsung Internet、Play 商店、系統設定、遊戲、未分類／新安裝 App |

### 計次與倒數細節
- **確認後扣次（Anti-Exploit）**：於防誤觸彈窗點「開始使用」即消耗 1 次今日次數（`usedCount + 1`），並配置本次 `M × 60` 秒額度。
- **累計停留倒數（預設）**：只有當螢幕亮起（`isInteractive`）且該 App 位於可見視窗時，才扣除本次剩餘秒數。誤觸 Home 鍵再點回來不重複扣次；剩餘 **60 秒** 時發出頂部倒數通知；歸零立即跳出鎖定遮罩並結束本次回合（若設定冷卻分鐘數，則需待冷卻結束才可開下一輪）。
- **可選「晚間就寢禁區」**：全域可開啟（如 `21:00–07:00`），禁區內所有 `QUOTA` 娛樂 App 一律禁止使用（`ALWAYS_ALLOWED` 學習 App 仍可依設定運作或一併暫停，預設僅鎖娛樂配額 App）。

---

## 三、 系統技術架構（Android 原生）

- **開發語言／UI**：Kotlin 2.0 ＋ Jetpack Compose（Material 3，支援平板大螢幕橫豎屏自適應）
- **SDK 規格**：`minSdk = 29`、`compileSdk = 35`、`targetSdk = 35`（完整相容 Android 14–16，符合 Android 14+ Foreground Service Type `specialUse` 規範）
- **架構分層**：
  - `core/security`：自訂 4–6 碼 PIN（隨機鹽 ＋ `PBKDF2WithHmacSHA256` 雜湊，存於 `EncryptedSharedPreferences`）、連錯 5 次 30 秒冷卻、10 碼離線救援碼、`BiometricPrompt` 指紋認證封裝
  - `core/engine`：純 Kotlin `GuardPolicyEngine`（無 Android 依賴，100% 可單元測試）——判定套件放行／確認彈窗／封鎖原因、管理配額回合狀態機、累計停留秒數、冷卻時間、臨時放行到期、大人暫停模式、就寢禁區與單調時鐘防竄改
  - `data`：`Room` 資料庫（每日使用時數、配額消耗狀態、攔截事件紀錄）＋ `DataStore` 規則與全域偏好設定
  - `service`：
    - `GuardAccessibilityService`：監聽視窗變化＋掃描全可見視窗（含分割畫面／PiP／畫圈搜尋）＋繪製 `TYPE_ACCESSIBILITY_OVERLAY` 零延遲攔截遮罩與防誤觸確認遮罩
    - `GuardForegroundService`：前景保活（`FOREGROUND_SERVICE_TYPE_SPECIAL_USE`）、每秒推動計時器、60 秒到期提醒通知、螢幕開關廣播監聽（黑屏暫停計時＋大人模式鎖屏自動恢復）、`UsageStatsManager` 備援檢查
    - `BootCompletedReceiver`：開機自動啟動前景服務與恢復鎖定狀態
    - `GuardDeviceAdminReceiver`：防止未授權直接解除安裝
  - `ui`：
    - `AuthGateScreen`（指紋／PIN 驗證閘門）
    - `OnboardingScreen`（首次設定 PIN、抄存救援碼、Tab S9 FE 5 項權限即時檢查表與直達按鈕）
    - `DashboardScreen`（守護總開關、大人暫停模式、一鍵臨時放行、就寢禁區開關、今日統計摘要）
    - `AppRulesScreen`（已安裝 App 清單、搜尋、分類篩選、三態規則與配額／冷卻設定對話框）
    - `UsageLogScreen`（今日各 App 使用時數與攔截紀錄＋一鍵改為永遠開放）
    - `UnlockActivity`（由攔截遮罩觸發的輕量透明驗證視窗，支援電源鍵指紋 2 秒現場放行 10/15/30 分鐘或放行系統設定）

---

## 四、 Tab S9 FE 安裝與持續更新策略

- **一致性簽章**：使用專案固定簽章設定，確保日後發布新版 `.apk` 時可於 Tab S9 FE 上直接覆蓋升級，不遺失 PIN 碼、白名單規則與歷史紀錄。
- **安裝文件**：提供 [`docs/TAB_S9_FE_SETUP_GUIDE.md`](TAB_S9_FE_SETUP_GUIDE.md)，一步步說明三星 One UI「自動封鎖程式（Auto Blocker）」暫時關閉、APK 安裝、「受限制的設定」開啟無障礙、電池不受限制與 Device Admin 啟用流程。
