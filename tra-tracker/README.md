# tra-tracker　台鐵時刻與誤點

每 5 分鐘向 [TDX 運輸資料流通服務](https://tdx.transportdata.tw) 取得台鐵「今日時刻表」與「列車即時誤點」，存進 PostgreSQL，並用 Vue 網頁查詢。

- **後端**：Go（標準函式庫 + pgx）
- **前端**：Vue 3 + Vite
- **資料庫**：PostgreSQL 16（Docker）

## 功能

- 起訖站查詢：出發、抵達、時間與查詢在同一行完成。車站用雙層選單挑選（左欄縣市、右欄該縣市車站），也可以直接輸入站名搜尋；列出該時間之後的直達車次、發車／抵達時間、預計時間與誤點狀態，可一鍵對調起訖站
- 全部車次：以車次或站名搜尋，可只看誤點，點開看各站時刻
- 頁面每 60 秒自動更新，頂端顯示最後抓取時間與統計

狀態標籤：

| 標籤 | 意思 |
| --- | --- |
| 準點（綠） | 有即時資料且誤點 0 分；**或 TDX 目前沒有這班車的即時資料**（通常是還沒發車），依時刻表視為準點 |
| 誤點 N 分（琥珀／紅） | 有即時資料，誤點 N 分鐘（6 分以上為紅色）；時間下方會標出「預計」時間 |

## 架構

```
TDX API ──每 5 分鐘──▶ Go fetcher ──▶ PostgreSQL ◀── Go REST API ◀── Vue（Vite）
```

- 今日時刻表（v3 `DailyTrainTimetable/Today`）每天只在表是空的時候抓一次
- 即時誤點（v2 `LiveTrainDelay`）每次都抓並覆寫最新值
- 車站與縣市對照（v3 `Station`，由站址取縣市）只在 `station` 表是空的時候抓一次，供縣市分組選單使用
- 資料表：`train_timetable`（時刻表，各站時刻存成 jsonb）、`train_delay`（最新誤點）、`station`（車站與縣市）、`fetch_log`（每次抓取結果）；後端啟動時自動建表

## 啟動

需求：Go 1.22+、Node 18+、Docker。

1. 到 TDX 註冊並在「會員中心 → 資料服務 → API 金鑰」取得 Client ID / Secret，複製 `.env.example` 為 `.env` 並填入（`.env` 已被 `.gitignore` 排除，請勿提交）

   ```powershell
   copy .env.example .env
   ```

2. 啟動資料庫（對外 port 5436）

   ```powershell
   docker compose up -d
   ```

3. 啟動後端（API 在 `:8900`，啟動後立刻抓一次）

   ```powershell
   cd backend
   go run .
   ```

4. 啟動前端

   ```powershell
   cd frontend
   npm install
   npm run dev
   ```

   開啟 http://localhost:5173（port 被占用時 Vite 會自動換，看終端機輸出）。開發模式下 `/api` 會代理到 `:8900`。

## 設定（`.env`）

| 變數 | 預設 | 說明 |
| --- | --- | --- |
| `TDX_CLIENT_ID` / `TDX_CLIENT_SECRET` | 無 | TDX API 金鑰（必填） |
| `DATABASE_URL` | `postgres://tra:tra@localhost:5436/tra` | 資料庫連線 |
| `PORT` | `8900` | 後端 port |
| `INTERVAL` | `5m` | 抓取間隔（Go duration 格式） |

## API

| 路徑 | 說明 |
| --- | --- |
| `GET /api/trains?q=臺北&delayed=1` | 今日車次；`q` 可為車次、起訖站或停靠站，`delayed=1` 只看誤點（最多 300 筆） |
| `GET /api/trains/{no}` | 單一車次，含各站時刻 |
| `GET /api/trip?from=臺北&to=臺中&after=14:30` | 起訖站查詢：先停起站、後停訖站，且起站發車時間不早於 `after` |
| `GET /api/stations` | 今日有停靠的車站，依縣市分組（北到南）：`[{county, stations[]}]` |
| `GET /api/status` | 最後一次抓取結果與統計 |

站名請用 TDX 的寫法（例如「臺北」而非「台北」）。

## 已知限制

- 只比對同一天內的時間，跨午夜的車次沒特別處理
- 只列直達車次，不含轉乘
- 誤點資料只涵蓋 TDX 有回報的列車；沒有即時資料的車次目前也顯示「準點」，無法和確認準點的車次區分（要區分可改回 `App.vue` 的 `st()` 中 `delayMin == null` 的分支）
