# common_tool

自己平常會用到的小工具與練習專案集合。每個資料夾是一個獨立專案，各自有自己的啟動方式，沒有共用程式碼。

| 專案 | 做什麼 | 技術 |
| --- | --- | --- |
| [tra-tracker](tra-tracker/) | 每 5 分鐘抓 TDX 台鐵時刻表與即時誤點，網頁可查起訖站車次 | Go、Vue 3、PostgreSQL |
| [media-converter](media-converter/) | 影音工坊（Media Forge）：ffmpeg 轉檔、逐字字幕、Whisper 自動辨識 | Python（FastAPI）、ffmpeg、SQLite |
| [tester-platform](tester-platform/) | 測試機台資料接收服務，主題是可靠性：資料不丟、重送不重複、可對帳驗證 | Go、RabbitMQ、PostgreSQL |
| [bilibili-download](bilibili-download/) | 監控 B站 UP 主投稿，新影片一出現就自動下載保存，附即時儀表板 | Java 17、Spring Boot、yt-dlp |
| [twitter-hub](twitter-hub/) | 自用的 X（Twitter）收藏：相簿收圖與每日追蹤組，英文貼文可查字 | Spring Boot、Vue 3、gallery-dl |

## 各專案簡介

### tra-tracker
Go 後端定時向 [TDX](https://tdx.transportdata.tw) 取得今日時刻表與列車誤點，存進 PostgreSQL；Vue 前端提供起訖站＋時間查詢、車次搜尋與誤點狀態。需要 TDX 的 API 金鑰。詳見 [tra-tracker/README.md](tra-tracker/README.md)。

### media-converter
FastAPI 加 ffmpeg 的本機網頁工具，可轉檔、產生 ASS 逐字字幕，並用 faster-whisper 在 CPU 上自動辨識語音。任務紀錄存在 SQLite。需先安裝 ffmpeg；Windows 可直接執行 `run.bat`（預設 http://127.0.0.1:8800），也附有 `Dockerfile` 與 `docker-compose.yml`。這個資料夾目前沒有自己的 README。

### tester-platform
用 Go 實作的測試機台資料接收系統（API → RabbitMQ → Receiver → PostgreSQL）。採 at-least-once 投遞加冪等寫入，重複由資料庫的 unique constraint 擋掉，並提供 simulator、verify 對帳、metrics、watchdog 與 chaos test。規格見 [SPEC.md](tester-platform/SPEC.md)，說明見 [tester-platform/README.md](tester-platform/README.md)。

### bilibili-download
Spring Boot 單一服務，輪詢指定 UP 主的投稿，偵測到新影片後用 yt-dlp 下載，失敗時改走 API 備援，並有風控偵測與告警。啟動後在 http://127.0.0.1:8090/ 看儀表板。需要 Java 17、yt-dlp、ffmpeg。詳見 [bilibili-download/README.md](bilibili-download/README.md)。

### twitter-hub
個人用的 X 資訊收藏。後端（Spring Boot）排程呼叫 gallery-dl 抓取、去重、下載圖片並提供 REST API，前端（Vue 3 + Vite）有相簿、推特風格的追蹤組時間線與離線查字。詳見 [twitter-hub/README.md](twitter-hub/README.md)。

## 注意

- 各專案的金鑰、帳密都放在自己的 `.env`，不會進版控；請從各自的 `.env.example` 複製後填入。
- 這個儲存庫只保留各專案最新版的原始碼，不含原本各自儲存庫的 git 歷史。
