# Phase 1 實作說明 — Poller + 風控偵測 + 本地狀態記錄

> 狀態：**已完成並對真實 API 驗證通過**（2026-08-15）
> 對應 commit：`d65de42`（主體）、`527b535`（免登入打通 + 裝置識別持久化）、
> 之後再加一筆依限流實測調整節流策略（見 §4、§7.2）

---

## 1. Phase 1 要解決什麼

開發計畫裡 Phase 1 的驗收標準是一句話：**「能穩定偵測新影片，不觸發封鎖」**。

拆開來是三件事：

1. 定期問 B站「這位 UP 主最新的投稿是哪些」，並問得到答案
2. 比對出「上次還沒有、這次出現了」的影片
3. 問的方式要夠像人，被擋下來時要退得夠遠，且能自己恢復

**下載不在 Phase 1 範圍內**——偵測到新片目前只寫一行 log，掛下載器是 Phase 2 的事。這樣切是因為「穩定偵測不被封」本身就有足夠多的未知數，先把它單獨壓穩，再疊功能。

### 為什麼 Phase 1 花了兩個 commit

`d65de42` 寫完了完整的輪詢骨架，但**當時從未對真實 API 驗證過**。實際打過去才發現 space 端點在未登入下完全不通，`527b535` 才真正讓它可用。

這中間的排查過程（412 → -352 → 200）另有完整記錄，見
[`2026-08-15-免登入存取空間端點.md`](./2026-08-15-免登入存取空間端點.md)。本文只摘要結論。

---

## 2. 執行時的資料流

```
ApplicationReadyEvent
        │
        ▼
PollingScheduler ──── 每個 UP 主建一個 UploaderPoller，首次執行時間隨機錯開
        │
        ▼
UploaderPoller.run()
        │
        ▼
BilibiliApiClient.fetchLatestVideos(mid)
        │
        ├── WbiKeyProvider ─────── 取 mixin_key（快取 6 小時）
        ├── BrowserFingerprint ─── 產生 dm_* WebGL 參數
        ├── WbiSigner ──────────── 排序 + 過濾 + 編碼 + md5 簽名
        ├── BuvidProvider ──────── 經 RestClient interceptor 掛上 Cookie
        │       └── DeviceIdentityStore（落盤沿用）
        │
        ▼
   GET /x/space/wbi/arc/search
        │
        ▼
ResponseValidator.validate(httpStatus, rawBody, parsed)
        │
        ├── OK ──────────────► KnownVideoStore.recordAndReturnNew() ─► log 新片
        ├── RATE_LIMITED ────► 失敗計數++，指數退避
        └── NEEDS_ATTENTION ─► 失敗計數++，記 error log
        │
        ▼
UploaderPoller.nextDelay() ──► PollingScheduler 重新排程下一輪
```

關鍵特徵是**整條鏈不丟例外**。`BilibiliApiClient` 把所有失敗（含連線逾時、簽名失敗、非 2xx）都轉成
`SpaceVideoFetch`，由 Poller 決定退避與否；`UploaderPoller.run()` 再用 try-catch 兜底。
理由是排程鏈一旦讓例外逸出，那個 UP 主就永遠不會被重新排程——服務看起來還活著，但已經悄悄停止監控。

---

## 3. 模組逐一說明

### 3.1 `api` — B站 API 存取層

#### `WbiSigner`（純函式，無狀態）

B站 space 系列端點要求 WBI 簽名，缺了直接回 `-403`。演算法：

1. `img_key + sub_key` 串接後依 64 位置換表重排，取前 32 字元得 `mixin_key`
2. 參數加上 `wts`（秒級時間戳），依 key 字典序排序
3. 值過濾掉 `!'()*` 後 URL 編碼（空白要編成 `%20` 而非 `+`）
4. `w_rid = md5(query + mixin_key)`

有個容易踩的坑寫在 javadoc 裡：**回傳的字串必須原樣送出**，不能讓 HTTP client 再編碼一次，
否則簽名對不上。這也是為什麼 `BilibiliApiClient` 用 `URI.create(baseUrl + path + "?" + signedQuery)`
自己拼 URL，而不是用 RestClient 的 `uriBuilder`。

#### `WbiKeyProvider`

`img_key` / `sub_key` 從 `/x/web-interface/nav` 取得，B站每日更換，因此快取 6 小時就主動重拉，
不等到簽名失敗才處理。

一個反直覺的地方：**未登入時 nav 會回 `code: -101`（帳號未登入），但 `wbi_img` 仍然有值**。
所以這裡刻意不檢查 `code`，只檢查 `wbi_img` 在不在。當成錯誤處理的話就永遠拿不到 key。

#### `BrowserFingerprint`（常數集中處）

WebGL 身分的單一來源。這組值有兩個出口：

- 啟用 buvid 時送出的指紋 payload（`6bc5` 欄位）
- space 端點請求的 `dm_cover_img_str` / `dm_img_str` 參數

**兩邊必須完全一致**，對不上等於自報「我不是瀏覽器」。所以刻意集中定義，不允許各自寫死——
這是那種寫的當下覺得多餘、改壞了卻極難查的東西，用型別系統擋掉最省事。

#### `BuvidProvider`

取得並**啟用**裝置識別，分兩步且缺一不可：

| 步驟 | 端點 | 作用 |
|---|---|---|
| 1 | `/x/frontend/finger/spi` | 換一組 buvid3 / buvid4 |
| 2 | `/x/internal/gaia-gateway/ExClimbWuzhi` | 送瀏覽器指紋，把 buvid3 標記為有效裝置 |

只做第一步的話 buvid3 是「未激活」狀態，帶去打 space 端點會在 WAF 就被擋掉回 **HTTP 412**。

除了 buvid3/buvid4，還要帶兩個 cookie：

- **`b_nut`**——buvid3 的產生時間戳，兩者對不上會被判為異常裝置
- **`_uuid`**——web 前端自產的識別，格式 `8-4-4-4-12` 十六進位段 + 5 位毫秒數 + `infoc` 字尾

用的是獨立的 `bootstrapClient`，不能複用主 `RestClient`——後者的 interceptor 會回頭呼叫
`BuvidProvider.cookieFragment()`，形成循環依賴。

#### `BilibiliApiClient`

組簽名參數並發出請求。取第一頁 30 筆、依 `pubdate` 排序，新片一定在最前面。

`dm_img_list` / `dm_img_str` / `dm_cover_img_str` / `dm_img_inter` 四個 WebGL 指紋參數
**必須一起參與 WBI 簽名**，少了就是 `-352 风控校验失败`，回應會附一個 `v_voucher`
（人機驗證憑據）——對無人值守服務等於死路，所以必須從源頭避免觸發。

---

### 3.2 `guard` — 風控偵測

`ResponseValidator` 把回應收斂成三種結論，因為**這三種的正確處置完全不同**：

| 結論 | 意義 | 處置 |
|---|---|---|
| `OK` | 正常資料 | 比對新片，重置退避 |
| `RATE_LIMITED` | 疑似限流／風控 | 指數退避後重試 |
| `NEEDS_ATTENTION` | 憑證失效／權限不足／API 改版 | 退避無用，要發告警 |

判斷依據刻意用三層，因為**B站不一定老實回 429**：

1. **HTTP 狀態碼**——429/412 → 限流；401/403 → 需注意；其他非 2xx → 當限流保守處理
2. **內容關鍵字**——`验证码`、`captcha`、`geetest`、`风控`、`安全验证` 等；另外回應以 `<` 開頭
   （HTML 而非 JSON）通常是被導到驗證頁
3. **JSON 業務碼與 schema**——`-352/-412/-509/-799` 歸限流；`-101/-111/-403/-404` 歸需注意；
   未知非 0 碼一律歸需注意（不猜）

最後還有一道：**`code=0` 但缺 `data.list.vlist`** → 判 `NEEDS_ATTENTION`。
這代表 API 結構變了，靜默當成「沒有新片」會讓監控無聲失效，是最危險的失敗模式。

---

### 3.3 `poller` — 排程與輪詢

#### `PollingScheduler`

在 `ApplicationReadyEvent` 時為每個 UP 主建立獨立的 `UploaderPoller`。

首次執行時間在 `[0, baseInterval]` 內隨機——避免啟動瞬間同時打出多個請求。
`@PreDestroy` 會把 `running` 設 false，停止重排程，避免 shutdown 期間往已關閉的 scheduler 丟任務。

`SchedulingConfig` 的執行緒池大小是 `max(2, UP主數量)`。預設的單執行緒排程器會讓一個 UP 主的
請求逾時卡住其他所有人——10 秒 timeout × 多個 UP 主，足以讓輪詢間隔失真。

#### `UploaderPoller`

**刻意不用 `@Scheduled`**。固定週期做不到「間隔 ± jitter」與「觸發風控後拉長間隔」這兩件事，
所以改成每輪結束後自行回報 `nextDelay()`，由 scheduler 重新排程。

退避策略（每個 UP 主獨立持有，互不影響）：

- 正常：`baseInterval ± jitter`，最低 1 秒
- 失敗：`initialInterval` → `× multiplier` → 上限 `maxInterval`（預設 1 分 → 2 分 → 4 分 … → 30 分）
- 退避中的每次延遲另外套 **±20% 抖動**，避免被擋之後反而變成最規律的請求樣式
- 恢復：任何一次 `OK` 就重置計數與退避
- 連續失敗達 `failureThreshold`（預設 5）記 error log —— Phase 3 改接 Telegram/Email

`NEEDS_ATTENTION` 也會退避。退避解決不了憑證或 API 改版的問題，但至少避免持續打空。

---

### 3.4 `state` — 本地狀態

#### `KnownVideoStore`

記錄 `mid → 已知 bvid 集合`，比對出新片。單一 JSON 檔，要換 SQLite 只需替換這個類別。

兩個關鍵設計：

- **首次見到某 UP 主時只建立基準線、回傳空清單**。否則第一次輪詢就會把整頁舊片全報成新片，
  Phase 2 接上下載器後那會是一次性把整個頻道拖下來。
- **狀態檔毀損時拋例外拒絕啟動**，不清空重來。清空的後果是所有舊片重新被當成新片。
  寧可停在這裡要求人工確認。

#### `DeviceIdentityStore`

裝置識別落盤，重啟後沿用。**毀損處置與 `KnownVideoStore` 恰好相反**——這裡選擇重新註冊一組，
因為弄丟裝置識別只是退回到第一次造訪的狀態，代價遠小於弄丟已知影片清單。

另設 30 天 `MAX_AGE`：真實瀏覽器的 buvid 可以活好幾年，設 30 天純粹是留一條自動脫困的路——
萬一這組識別被標記了，不必靠人工刪檔才能恢復。

#### `JsonFileStore`

共用的原子寫檔（寫暫存檔 → `ATOMIC_MOVE` 換名，不支援時退回一般 move）。
避免寫到一半被中斷留下半截 JSON——而半截 JSON 正好會觸發上面那條「拒絕啟動」。

---

## 4. 一併修掉的自我惡化缺陷

原本 `BilibiliApiClient` 每次判定 `RATE_LIMITED` 都會呼叫 `buvidProvider.invalidate()`。

效果是：**被擋 → 丟掉裝置識別 → 註冊一組新的 → 再被擋**。同一個 IP 短時間內不斷註冊新裝置，
比單純的高頻請求更像機器人，等於自己把風控踩得更深。

第一版的修法是給 `invalidate()` 加 30 分鐘最短存活時間保護，太新的識別留著不換。
但被擋當下的實測（見 §7.2）顯示問題比那更根本：

- 換上一組**剛註冊並啟用的全新識別**，兩分鐘內同樣被擋
- 沒換識別的那一次，退避一分鐘後照樣恢復

也就是說**限流看的是 IP，不是裝置**。換識別在恢復上完全無效，代價卻是多打兩個註冊請求
（更像機器人）、而且丟掉長期累積的「這台裝置行為正常」——那正是最該保護的資產。

所以現在**沒有 `invalidate()` 這個東西**：識別一旦取得就長期沿用，恢復完全交給退避。
識別的長期失效由 `DeviceIdentityStore` 的 30 天 `MAX_AGE` 在啟動時處理，那是自動脫困用的
保險絲，不是重試手段。

既然恢復只靠退避，退避本身就不能是精準的固定週期——那會讓「被擋之後」變成請求樣式
最規律的時段。`nextDelay()` 因此在退避間隔上也套了 ±20% 抖動。

這幾個缺陷的共通點是：**單看一次請求完全正常，只有在時間軸上展開才看得出問題**。

---

## 5. 設定項

`application.yml` 的 `monitor.*` 區塊，對應 `MonitorProperties`：

| 設定 | 預設 | 說明 |
|---|---|---|
| `uploaders` | `[]` | 要監控的 UP 主（`mid` + `name`）。空的話輪詢不啟動，只 warn |
| `api.user-agent` | Chrome 131 | 必須與指紋 payload 內的 UA 一致 |
| `api.referer` | `bilibili.com` | 標頭不像瀏覽器很容易直接被風控 |
| `api.cookie` | `""` | 選填。設在 `application-local.yml`，已 gitignore |
| `api.timeout` | `10s` | 連線與讀取逾時 |
| `poll.base-interval` | `3m` | 已由 45s 調保守，理由見 §7.2 |
| `poll.jitter` | `45s` | 避免固定週期被識別 |
| `backoff.*` | 1m / ×2 / 30m / 5 次 | 初始間隔、倍率、上限、告警門檻 |
| `state.file` | `./data/known-videos.json` | 已知影片清單 |
| `state.buvid-file` | `./data/buvid.json` | 裝置識別。**刪掉等於換一台新電腦** |

`data/` 與 `application-local.yml` 都已在 `.gitignore` 中，裝置識別不會誤入版控。

---

## 6. 測試覆蓋

`mvn test` → **40 項通過，1 項跳過**（`ApiDiagnosticsTest` 預設不執行）。

| 測試類別 | 項數 | 覆蓋重點 |
|---|---|---|
| `WbiSignerTest` | 5 | 用官方文件範例驗 mixin_key 與 w_rid；字元過濾、`%20` 編碼、參數排序 |
| `ResponseValidatorTest` | 9 | 四類風控碼、四類憑證碼、HTTP 429/403、HTTP 200 的驗證碼頁、schema 改版 |
| `UploaderPollerTest` | 9 | 退避遞增與封頂、退避抖動、恢復重置、例外不逸出（排程鏈不斷） |
| `KnownVideoStoreTest` | 6 | 首輪基準線、去重、UP 主互相隔離、重啟不重播 |
| `DeviceIdentityStoreTest` | 6 | round-trip、建目錄、超齡丟棄、毀損回空、cookie 片段格式 |
| `BrowserFingerprintTest` | 3 | base64 去 padding、指紋與 `dm_*` 描述同一張顯示卡 |
| `BilibiliDownloadApplicationTests` | 2 | context 啟動、設定綁定 |
| `ApiDiagnosticsTest` | 1 | **預設跳過**，需 `-Ddiagnostic.mid=` 才發真實請求 |

`ApiDiagnosticsTest` 走的是正式的 `BilibiliApiClient`，所以 cookie、標頭、簽名都是實際上線時那一套，
不是另寫一份「測試用」的請求邏輯——否則測過了也不代表線上會過。

```bash
mvn test -Dtest=ApiDiagnosticsTest -DfailIfNoSpecifiedTests=false -Ddiagnostic.mid=<mid>
```

報告寫到 `target/api-diagnostics.txt`（UTF-8）。用檔案而非 console 是因為 Windows console
的 codepage 會把中文回應變成亂碼。

---

## 7. 實測結果（2026-08-15）

### 7.1 免登入流程打通

在 `data/` 不存在的乾淨狀態下，對 mid `3546900271729398` 連跑兩次：

**第一次（冷啟動）**——完整走完免登入流程：

```
已取得 buvid3 裝置識別
buvid3 已啟用
裝置識別已存入 D:\Code\bilibili-download\data\buvid.json
已更新 WBI 簽名 key（img=7cd08494..., sub=4932caff...）
```

```
mid=3546900271729398
判定=OK
原因=正常
取得影片=1 部
  BV1xJgM6ZEoa 《「硯に棲む白」上傳功能測試》
```

**第二次（一分鐘後重跑）**——log 顯示「沿用先前的 buvid3 裝置識別」，**未重新註冊**，結果同樣 `OK`。

這第二次順帶驗掉了免登入文件裡「落盤與沿用的實際行為需要在冷卻後補驗」那條待辦：
落盤、沿用、不重複註冊三個行為都符合預期。

### 7.2 被擋時的行為：限流綁 IP，不綁裝置

密集測試（十幾分鐘約十次請求）後 IP 被暫時擋下，正好用來驗「換識別能不能解圍」：

| 處置 | 結果 |
|---|---|
| 刪掉 `data/buvid.json`，重新註冊並啟用一組全新識別 | 兩分鐘內同樣被擋 |
| 不動識別，只等退避 | 一分鐘後恢復正常 |

結論有兩層，都直接影響了實作：

1. **限流認的是 IP**。換裝置識別對恢復毫無幫助，還要多打兩個註冊請求，是純粹的減分項——
   因此 §4 把 `invalidate()` 整個拿掉。
2. **45 秒對未登入身分太快**。十幾分鐘就撞到限流，`base-interval` 因此調成 3 分鐘 / jitter 45 秒。
   對「搶救即將下架的影片」這個目標，3 分鐘與 45 秒的差距，遠小於「被封鎖完全抓不到」的代價。

---

## 8. 已知限制

這些都是清楚知道、但判斷 Phase 1 不必解決的：

- ~~**風控關鍵字比對的是整包 body**。若影片標題本身含「风控」「验证码」等字，整次輪詢會被誤判成
  `RATE_LIMITED`。目前 UP 主的標題不太可能踩到，但這是真實存在的誤判路徑。~~
  **已修正**（2026-08-16）：關鍵字改為只掃「解析失敗的原始回應」與頂層 `message`，見
  [`系統實作說明.md`](./系統實作說明.md) §3.2。
- **已知 bvid 集合只增不減**。長期監控下 `known-videos.json` 會持續變大。以單一 UP 主的投稿量級
  來說多年內都不成問題，但換 SQLite 時該一併處理。
- **`ExClimbWuzhi` 是逆向自 web 前端的非官方流程**，B站改版就會失效。所以啟用失敗只記 log
  不中斷啟動，讓風控偵測去反映真實狀況——Phase 3 的告警必須涵蓋這條路徑。
- **新片偵測未經端到端實測**。目前該頻道只有 1 部投稿，比對邏輯有單元測試覆蓋，
  但「真的有人投了新片 → 真的被抓到」這條路要等實際投稿才驗得到。

---

## 9. 給 Phase 2 的接點

- **掛下載器的位置**：`UploaderPoller.onSuccess()` 內標了 `// Phase 2：這裡改成推入下載佇列` 的那行。
  目前是 `log.info` 印出新片，改成推 queue 即可，其餘邏輯不動。
- **告警的位置**：`UploaderPoller.registerFailure()` 內標了 `// Phase 3：改接 Telegram/Email 告警`。
- **輪詢間隔已調成 3 分鐘**（見 §7.2）。建議先照這個值跑一兩天觀察穩定度，確認不再撞限流之後
  再考慮往下調；反過來說，若仍偶爾出現 `-352`，往上調比加任何重試機制都有效。
- **下載端可能仍需登入**：未登入透過 yt-dlp 只能取得 480P。若備份對畫質有要求，cookie 在 Phase 2
  會重新成為議題——但那是下載時才需要，與偵測解耦，影響範圍小得多。