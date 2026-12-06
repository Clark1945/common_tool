# B站 UP主影片監控 + 自動下載服務 — 開發計畫

## 1. 目標
在指定 UP 主上傳新影片的第一時間偵測到，並自動觸發下載保存，降低影片被下架前來不及保存的風險。

## 2. 系統架構總覽

```
┌─────────────┐     ┌──────────────┐     ┌─────────────┐     ┌──────────────┐
│  Scheduler   │───▶│ Poller Service│───▶│  Queue      │───▶│ Downloader   │
│ (@Scheduled) │     │ (呼叫B站API)  │     │ (內存/MQ)    │     │ (yt-dlp包裝) │
└─────────────┘     └──────────────┘     └─────────────┘     └──────────────┘
                            │                                        │
                            ▼                                        ▼
                     ┌──────────────┐                        ┌──────────────┐
                     │ 狀態儲存      │                        │ 儲存後端      │
                     │ (已知bvid清單)│                        │(本地/S3/NAS) │
                     └──────────────┘                        └──────────────┘
```

## 3. 模組拆解

### 3.1 Poller Service（輪詢模組）
- **職責**：定期呼叫 UP 主個人空間影片列表 API，取得最新影片清單，比對本地已知 bvid 集合，找出新增項目。
- **技術**：Spring `@Scheduled`（初期夠用）；未來要監控多個 UP 主時可換 Quartz 做動態排程。
- **關鍵設計**：
  - 輪詢間隔採「基礎間隔 ± jitter」，例如基礎 45 秒，抖動 ±15 秒。
  - 每個 UP 主獨立排程實例，避免互相阻塞。
  - 呼叫前後記錄延遲、狀態碼，供後續調參。

### 3.2 風控偵測模組（Response Validator）
- **職責**：判斷 API 回應是否為正常資料，還是風控/異常頁面。
- **判斷依據**：
  - HTTP status code（雖然B站不一定老實回 429）
  - JSON 結構是否符合預期 schema（欄位缺失、code 欄位非 0 都視為異常）
  - 回應內容是否包含驗證碼relevant 關鍵字
- **輸出**：正常 / 疑似限流 / 需要人工介入（例如 cookie 失效）三種狀態，供 Retry 模組決策。

### 3.3 Retry / Backoff 模組
- 使用 Resilience4j `Retry` + `RateLimiter`。
- 指數退避：初始 1 分鐘，倍率 2，上限 30 分鐘。
- 連續失敗達到門檻（例如 5 次）時發出告警通知（可先用 log + email/telegram bot 通知自己）。

### 3.4 Queue（任務佇列）
- 初期用 in-memory queue（例如 `LinkedBlockingQueue` 包成 Spring Bean）即可，避免過度設計。
- 若未來要監控多個 UP 主、任務量變大，再升級成 RabbitMQ。
- Queue 內容：`{ bvid, upName, detectedAt }`。

### 3.5 Downloader（下載模組）
- 用 `ProcessBuilder` 呼叫 `yt-dlp`，或用 Java `Process` API 包裝 CLI。
- 下載成功/失敗都要記錄，失敗時進入獨立重試佇列（下載失敗跟輪詢限流是不同問題，分開處理）。
- 檔名/路徑規則：`{upName}/{uploadDate}_{bvid}_{title}.mp4`，方便之後歸檔查找。

### 3.6 狀態儲存
- 初期可用簡單的 SQLite 或本地 JSON 檔記錄「已知 bvid 清單 + 下載狀態」，不需要一開始就上正式資料庫。
- 之後有需要再遷移到 PostgreSQL / MySQL。

### 3.7 儲存後端
- 本地磁碟 / NAS 起步最簡單。
- 若空間不夠，可接 S3 / 對象儲存，Downloader 下載完成後上傳並清本地暫存。

## 4. 開發階段規劃

| 階段 | 內容 | 產出 |
|---|---|---|
| Phase 1 | Poller + 風控偵測 + 本地狀態記錄 | 能穩定偵測新影片，不觸發封鎖 |
| Phase 2 | Queue + Downloader（yt-dlp 整合） | 偵測到新影片後自動下載成功 |
| Phase 3 | Retry/Backoff 完整化 + 告警通知 | 系統能自我恢復，異常時通知你 |
| Phase 4 | 多 UP 主支援 + 儀表板（可選） | 可視化監控狀態，方便擴充 |

## 5. 技術棧總結
- Spring Boot（排程、REST client、依賴注入）
- Resilience4j（Retry / RateLimiter）
- yt-dlp（下載引擎，透過 CLI 呼叫）
- SQLite/本地檔案（初期狀態儲存）→ 未來可換正式 DB
- Log 監控 + Telegram/Email 通知（異常告警）

## 6. 風險與注意事項
- B站的 API 端點與簽名機制可能不定期變動，需預留維護時間。
- 過於頻繁的輪詢仍有被暫時封鎖 IP 的風險，務必先以保守參數起步，再依實際觀察調整。
- 下載內容僅建議個人備份使用，避免公開再散布造成版權爭議。

## 7. 下一步
建議從 Phase 1 開始寫最小可行版本：一個 Spring Boot 專案，內含 Poller + 風控判斷 + 本地 bvid 清單比對，先確保「穩定偵測不被封」，再疊加下載功能。
