# bilibili-download

B站 UP 主投稿監控 + 自動下載保存服務。在指定 UP 主上傳新影片的第一時間偵測到，自動下載存到本機，降低影片被下架前來不及備份的風險。

Spring Boot（Java 17）單一服務，內建一個即時儀表板，運行狀態一目了然。

```
PollingScheduler ──▶ UploaderPoller（每個 UP 主一個） ──▶ FallbackVideoSource（app 端主 / web 端備援）
        │                                                          │
        ▼                                                          ▼
  KnownVideoStore（已知 bvid）                              ResponseValidator（風控偵測）
        │
        ▼
  DownloadQueue ──▶ DownloadWorker ──▶ VideoDownloader（yt-dlp） ──▶ downloads/{UP 主}/
```

完整架構與各模組的設計理由見 [`docs/系統實作說明.md`](docs/系統實作說明.md)；Linux 部署步驟見 [`docs/linux-部署.md`](docs/linux-部署.md)。

## 快速開始

需要 Java 17+、[yt-dlp](https://github.com/yt-dlp/yt-dlp)、ffmpeg。

```bash
# 編輯 application.yml 的 monitor.uploaders，或直接在儀表板上新增追蹤（見下方）
mvn spring-boot:run
```

啟動後開 <http://127.0.0.1:8090/> 看儀表板。`server.address` 預設只綁本機，理由見下方〈安全性〉。

## 下載：yt-dlp 與 API 備援

每個新偵測到的影片會先用 **yt-dlp** 下載，最多試 3 次（間隔 1、2 分鐘）。3 次都失敗後，**立刻改走 API 備援**再試 2 次（間隔 1 分鐘）；備援也失敗才放棄並發出告警。

為什麼需要備援：yt-dlp 要先解析影片網頁裡的初始資料，而 B站會對它回傳沒填內容的空模板（2026-10 起發生，見 [yt-dlp #17894](https://github.com/yt-dlp/yt-dlp/issues/17894)）。那時偵測端仍然正常，但每一部新投稿都會下載失敗，影片就一部一部悄悄漏掉。API 備援完全不碰影片網頁，所以不受影響。

API 備援的流程：取影片資訊（cid、分P）→ 取播放位址 → 下載最佳影片流與音訊流 → ffmpeg 合併（`-c copy`，不重新編碼）→ 放進歸檔位置。

- **不需要登入。** 實測不登入、只帶 buvid 即可取得 **1080P**（取播放位址刻意用舊端點 `x/player/playurl` 加 `try_look=1`，新的 wbi 端點未登入只給 480P）。若在 `application-local.yml` 設了 `monitor.api.cookie`（含 SESSDATA），會自動帶上並拿到帳號權限內的更高畫質。
- **輸出與 yt-dlp 完全一致。** 同樣是 `{output-dir}/{UP主}/{投稿日}_{bvid}_{標題}.mp4`，已存在就跳過；多P 影片每一P 各自一個檔案（`..._P1 第一章.mp4`）。標題過長時依 UTF-8 位元組截斷，避免超過 Linux 的 255 位元組檔名上限。
- **畫質選擇：** 取最高畫質；同畫質偏好 H.264（相容性最好）；除非沒有別的選擇，否則避開 HDR 與杜比視界。
- **暫存檔** 放在歸檔目錄底下以 `.tmp-` 開頭的資料夾，合併完成後清除；影片庫會略過這類隱藏路徑。
- **需要 ffmpeg**（與 yt-dlp 相同，`monitor.download.ffmpeg-path` 可填執行檔或其所在目錄）。缺 ffmpeg 視為環境問題，不重試、直接告警。
- 儀表板「最近結果」會標出這一次是「改用 API 備援」或備援下載成功（說明以「API 備援：」開頭）。放棄下載的影片會標成「無法恢復」，整體狀態轉為「需要處理」。

**限制：** 備援走的是 B站未公開的端點，隨時可能調整，哪天失效時錯誤訊息會一併帶進告警。它不是長期替代 yt-dlp，yt-dlp 修好後仍是主要路徑。

手動驗證備援（不經過 yt-dlp、會真的下載）：

```bash
mvn test -Dtest=ApiDownloadDiagnosticTest -DfailIfNoSpecifiedTests=false -Ddiagnostic.apibvid=BV1xx411c7mD
```

## 儀表板功能

儀表板原本是純唯讀的運行狀態快照（輪詢是否正常、下載佇列、告警紀錄），現在額外提供以下**手動操作**：

### 1. 已下載的檔案 —— 瀏覽 / 播放 / 下載 / 刪除

「已下載的檔案」面板列出 `output-dir`（預設 `./downloads`）底下所有已保存的影片，每筆顯示 UP 主、檔名、大小、修改時間，並提供：

- **開啟** —— 在新分頁播放（走 HTTP Range，可拖動進度）
- **下載** —— 存一份到操作這台電腦
- **刪除** —— 二次確認後刪除該檔案；刪光某 UP 主最後一部影片後會順手清掉空目錄

API：

| Method | Path | 說明 |
|---|---|---|
| GET | `/api/files` | 檔案清單（JSON） |
| GET | `/api/files/media/{相對路徑}` | 串流／下載單一檔案，支援 Range |
| DELETE | `/api/files?path={相對路徑}` | 刪除單一檔案 |

刪除前會把傳入的相對路徑限制在 `output-dir` 之內（`DownloadedFileService#resolve`），擋掉 `path=../../etc/passwd` 這類跳脫嘗試。

### 2. 追蹤中的 UP 主 —— 新增 / 移除

換一個要備份的實況主／UP 主不必再改 `application.yml`、重新編譯、重啟服務。「追蹤清單」是一張表格，每列一位 UP 主（狀態、下次輪詢倒數、已知／輪詢／失敗／新片數量）；要新增就在表格最下面的新增列輸入 mid（`space.bilibili.com/<mid>` 那串數字）與名稱（選填），按「新增追蹤」，可以一位接一位加入多位；要移除就按該列右邊的「停止追蹤」。

- 新增後立即開始輪詢（不像啟動時那樣錯開間隔，因為只有一個新請求，不需要分散）
- 移除只停止輪詢，**不清除已知影片清單**——之後重新加回來時，既有基準線能避免把整頁舊片當成新片重新下載一次
- 名單落盤在 `data/uploaders.json`，重啟後仍記得；檔案不存在時以 `application.yml` 的 `monitor.uploaders` 當初始值，舊的設定檔用法完全不受影響

API：

| Method | Path | Body / 參數 | 說明 |
|---|---|---|---|
| POST | `/api/uploaders` | `{"mid":"123456","name":"選填"}` | 新增追蹤；mid 已存在回 409 |
| DELETE | `/api/uploaders/{mid}` | — | 移除追蹤；不存在回 404 |

### 3. 手動下載單一影片 —— MP4 / MP3

「手動下載」區塊貼上單一影片的網址或 BV 號，選 **MP4 影片** 或 **MP3 音訊**，按「加入下載」。會排進下載佇列，完成後出現在影片庫，可以直接播放或下載。

- **網址形式不拘。** `bilibili.com/video/BV…` 的網址（含 `?spm_id_from=…` 之類的參數、手機版網址）、或直接貼 BV 號都可以，也可以整段分享文字一起貼，會抓出裡面的 BV 號。`b23.tv` 短網址與 av 號不支援，請先在瀏覽器開啟再複製網址列。
- **先查影片資訊才入列。** 影片不存在、無權限、被風控這類問題當下就會在表單下方看到原因，不必等到佇列處理完才在結果列裡發現失敗。
- **直接走 API，不先試 yt-dlp。** 手動要的是「現在就下載這一部」；yt-dlp 先試 3 次是為了自動偵測的影片不能漏。失敗會在 1 分鐘後重試 1 次，仍失敗才放棄並告警。
- **MP3 只下載聲音。** 取最高位元率的音訊流，用 ffmpeg 轉成 MP3（LAME VBR 品質 2，約 190 kbps），不下載影片流，比 MP4 快得多、檔案也小得多。標題與 UP 主會寫入 ID3 標籤，播放器顯示得出歌名。需要 ffmpeg 支援 `libmp3lame`（一般發行版的 ffmpeg 都有）。
- **歸檔位置與自動下載一致。** `{UP主}/{投稿日}_{bvid}_{標題}.mp4` 或 `.mp3`。這位 UP 主若在追蹤清單裡，會用清單上的名稱當資料夾，不會因為「清單暱稱」與「B站名稱」不同而散在兩個資料夾。同一部影片的 MP4 與 MP3 可以並存；已存在的格式會直接跳過。

API：

| Method | Path | Body | 說明 |
|---|---|---|---|
| POST | `/api/downloads` | `{"input":"BV1xx411c7mD 或網址","format":"MP4"}`（`format` 為 `MP4` 或 `MP3`，不分大小寫） | 回 202 與 `{bvid,title,uploaderName,format}`；輸入有誤 400、查詢影片失敗 502、佇列已滿 503，失敗時回 `{"message":"…"}` |

### 4. app 端 appKey —— 手動查看 / 更新 / 重設

`AppApiClient` 用的 appkey / appsec 是社群逆向而來的公開常數，B站隨時可能停用（停用時 `FallbackVideoSource` 會自動冷卻主來源 30 分鐘並改走 web 端備援、發出告警）。現在停用發生時能立刻換一組新的，**不必重新編譯部署整個服務**：

「手動操作」面板的 appKey 區塊會顯示目前是否為手動設定過的值，可直接更新或一鍵重設回內建預設值。更新後會**立即清除主來源的冷卻狀態**，不必乾等 30 分鐘冷卻期滿。

API：

| Method | Path | Body | 說明 |
|---|---|---|---|
| GET | `/api/appkey` | — | 目前的 appkey / appsec / 是否自訂 / 更新時間 |
| PUT | `/api/appkey` | `{"appkey":"...","appsec":"..."}` | 更新並落盤，清除主來源冷卻 |
| POST | `/api/appkey/reset` | — | 重設為內建預設值 |

落盤在 `data/app-key.json`；檔案不存在或內容不完整時退回內建預設值，與原本硬編碼常數時的行為一致。

### 5. 運行紀錄 —— 手動匯出

不必開 SSH 通道或 `journalctl` 就能把 log 抓下來看：「手動操作」面板顯示目前的 log 檔案數與總大小，點「匯出 log（zip）」把所有 log 檔（含輪替後的舊檔）打包下載。

log 落地成檔案由 `application.yml` 的 `logging.file.name`（`./logs/bilibili-download.log`）+ rolling policy 控制（單檔上限 20 MB、保留 14 個檔、總量上限 200 MB），journalctl／console 輸出不受影響，兩條路徑並行。

API：

| Method | Path | 說明 |
|---|---|---|
| GET | `/api/logs` | log 檔清單（JSON） |
| GET | `/api/logs/export` | 打包成 zip 直接下載 |

## 安全性提醒

`server.address` 預設 `127.0.0.1`——**這比以前更重要**：儀表板現在不只是唯讀展示，還能刪除檔案、更換 appkey、增減追蹤名單。它沒有任何登入或存取控制，不該因為換了個網路環境就改成 `0.0.0.0` 對外開放。

需要從其他機器操作時，走 SSH 通道：

```bash
ssh -L 8090:127.0.0.1:8090 你的帳號@server-ip
```

再於本機瀏覽器開 <http://127.0.0.1:8090/>。真的需要區網存取，至少放在有驗證的反向代理後面。

## 測試

```bash
mvn test
```

新功能的測試涵蓋：

| 類別 | 測試 |
|---|---|
| `DownloadedFileService` | 列表、UP 主歸屬、排序、路徑跳脫防護、刪除、空目錄清理 |
| `FileController` | 清單／刪除的 HTTP 契約（成功／404／400） |
| `UploaderStore` | 落盤、重啟後還原、重複新增擋下、移除持久化 |
| `PollingScheduler` | 新增／移除對排程與追蹤名單快照的影響 |
| `UploaderController` | 新增／移除的 HTTP 契約（含 mid 格式驗證） |
| `AppKeyStore` | 落盤、重啟還原、trim、重設、毀損檔案退回預設值 |
| `AppKeyController` | 更新／重設會清除主來源冷卻 |
| `LogExportService` | 列表、zip 打包內容正確性 |
| `LogController` | 匯出的 HTTP 契約與檔頭 |

其餘既有模組（WBI／app 端簽名、風控偵測、輪詢退避、下載佇列與 yt-dlp 整合、告警節流……）的測試與設計理由見 [`docs/系統實作說明.md`](docs/系統實作說明.md)。

## 已知限制

延續既有限制（見 [`docs/系統實作說明.md`](docs/系統實作說明.md) §7）之外：

- 檔案清單與 log 清單都是即時掃描檔案系統／目錄，檔案數量很大時（數千筆）會有明顯延遲，目前沒有分頁
- 移除追蹤中的 UP 主不會清掉它在 `known-videos.json` 裡的已知影片紀錄，長期增減名單會讓這個檔案持續變大（與既有的「已知 bvid 集合只增不減」限制同源）
- appKey／追蹤名單／log 都沒有版本歷史，改錯了只能手動改回來或刪掉對應的 `data/*.json` 檔重建
