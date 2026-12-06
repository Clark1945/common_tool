# Twitter匯流排

自用的 X(Twitter) 資訊收藏，只自己用、不公開(收的是官方素材，所有 API 都需要登入)。目前有兩種主題：

- **相簿(手機遊戲)**：從遊戲官方帳號，收集內文符合關鍵字規則的貼文的**圖片原圖**，像相簿一樣瀏覽。已補完歷史資料，之後日常增量。
- **追蹤組(AI、國際金融、國際新聞)**：追蹤一組帳號，**每天台北 23:00 抓一次當天的貼文**，用推特的樣子瀏覽，
  英文貼文可以滑鼠指到單字查中文與發音(離線字典)。

> 2026-10-23 大改：原本「動畫新番追蹤 + 貼文時間線」那一整套(動畫資料、帳號管理、貼文列表、OP/ED、主題分類)已**整個移除**，
> 只留相簿。要找回舊程式，看 git 歷史(移除前的最後一個提交是 `4f0343d`)；來龍去脈見 [`docs/需求釐清與思考轉變.md`](docs/需求釐清與思考轉變.md)。
> 之後還想加別的主題時，在 `FeedSeeder` 多加一個追蹤組即可，見下面「追蹤組」。
> 資料庫(H2)裡舊流程留下的資料表(`ACCOUNT`、`ANIME`、`POST`、`MEDIA` 等)沒有刪，程式已經不會用到它們。

## 架構

```
backend/   Spring Boot (Java 17, Maven)
           - 排程呼叫 gallery-dl 抓取、解析、去重、下載圖片、提供 REST API、登入與告警
frontend/  Vue 3 + Vite
           - 相簿(列表、圖片牆、貼文瀏覽)、追蹤組(推特風格時間線、英文查字)、設定(X 憑證與告警信)、登入/註冊/密碼
media/     下載下來的圖片本體：相簿 media/collections/<相簿代號>/<貼文ID>_<序號>.<副檔名>，
           追蹤組 media/feeds/<組代號>/<帳號>/<貼文ID>_<序號>.<副檔名>
docs/      專案歷史與思考紀錄
```

資料庫是 H2 檔案資料庫，檔案在 `backend/data/twitterhub.*`，不需要另外安裝資料庫服務。
`media/`、`backend/data/`、`.env` 都不進版控。

## 相簿(收藏集)

### 目前的相簿

| 代號 | 名稱 | 來源帳號 | 規則(內文要符合) | 回溯 |
|---|---|---|---|---|
| `stellasora` | 星塔旅人相簿 | `StellaSoraJP` | 含「描き下ろしイラスト」或「お祝いイラスト」或「壁紙配布」 | 2 年 |
| `bluearchive` | 蔚藍檔案相簿 | `Blue_ArchiveJP` | 同上 | 2 年 |
| `endfield` | 明日方舟：終末地相簿 | `AKEndfieldJP` | 同時含「特別スカウト」「開催中」「提供割合がアップ」 | 1 年 |
| `arknights` | 明日方舟相簿 | `ArknightsStaff` | 含「コーデ紹介」 | 4 年 |
| `azurlane` | 碧藍航線相簿 | `azurlane_staff` | 見下面 | **固定從 2019-01-01** |

碧藍航線的規則(一行一條，條與條之間是「或」)：

| 類別 | 說明 |
|---|---|
| `【艦船紹介】::first` | 多張圖只收第一張 |
| `【着せ替え】&&!常設実装&&!復刻販売&&!新規着せ替えはショップにて販売開始&&!販売期間` | 內文含這幾句的貼文除外 |
| `【スポーツの日】\|\|海の日\|\|文化の日\|\|【もうすぐ4周年】\|\|【カウントダウンイラスト】\|\|【カウントダウン】\|\|【改造】` | 這七個算同一類，符合任何一個就收 |
| `【記念イラスト】` | |
| `只今メンテナンスは終了しました！` | |
| `【ケッコン】` | |

(星塔旅人帳號本身 2025 年底才有內容，實際只有近一年；回溯天數是上限，不是保證有那麼多。
碧藍航線用**固定起算日**而不是「往前 N 天」：起點不會隨時間往後滑。)

### 收哪些貼文

- 只收**原創貼文**：轉推、回覆不收。
- 只收**圖片**：影片、GIF 不收；同一則貼文有圖也有影片時只留圖。下載的是原圖(`name=orig`)。
- 內文要符合關鍵字規則；貼文發佈時間要在**回溯範圍**內：`lookbackDays`(從今天往前 N 天，會滑動)，
  或 `fixedSince`(固定起算日，台北時間當天 00:00 起；有設定時優先)。
- 貼文**內文會存**進資料庫(每張圖一份)，「貼文瀏覽」頁會顯示；互動數字與留言沒存。

### 關鍵字規則語法(相簿的 `keywords` 欄位，一行一條)

| 寫法 | 意思 | 例 |
|---|---|---|
| 條與條換行 | **或**：符合任何一條就收 | |
| `A&&B` | **且**：內文要同時含 A 和 B | `特別スカウト&&開催中` |
| `A&&!B` | **排除**：含 A、但不可含 B | `【着せ替え】&&!常設実装` |
| `A\|\|B` | 同一類別的多個選項，符合任何一個；搜尋補抓時合併成一次 X 搜尋(`(A OR B)`)，比分開搜省請求 | `海の日\|\|文化の日` |
| 行尾 `::first` | 命中這條的貼文若有多張圖，只收第一張 | `【艦船紹介】::first` |

「命中的規則」會記在每張圖的 `matchedKeyword`(不含 `::first`)，貼文瀏覽頁可以依它過濾。改規則**不會自動移除**已存、但不再符合的圖。

### 怎麼抓

- 第一次是**完整回補**，之後約每 20 小時**增量更新**(從上次成功往前多看 7 天，已存的靠唯一鍵略過)，失敗後重試。
- 先掃該帳號的**媒體時間線**(`/media`，只有帶媒體的貼文)。但 X 的媒體時間線**有回溯深度上限**(約 800 則貼文，大概只到近一年)，
  沒涵蓋到回溯起點時，改用 **X 搜尋分段補抓**：每 90 天一段、每條規則搜尋一次
  (`from:帳號 "詞" -filter:retweets since:… until:…`)。
  **搜尋語法不能加 `filter:images`**：X 對舊貼文的圖片標記不完整，加了會把一整批其實有圖的舊貼文濾掉；「貼文有圖片」改在入庫時自己檢查。
- 搜尋比時間線**更容易被限流**(實測約每 8~9 次搜尋被擋一次)，所以每次搜尋之間隔 30～60 秒。被限流時已搜完的段落都已入庫，
  **進度寫在資料庫**(`searchFrom` / `searchUntil` / `searchKeywordIndex`，以及指定只搜某一條規則的 `searchOnlyKeywordIndex`)，
  等一段時間後自動從中斷處繼續，不重搜。
- 圖片下載有逾時(120 秒)；連續 3 張失敗就把這一批剩下的先標成失敗、不再逐張等；同步成功後會補下載失敗的圖(每次最多 10 張)。
- 用的是資料庫裡的 X 登入憑證(「設定」頁貼上、AES-GCM 加密存放)；憑證失效時所有相簿同步暫停。
- 相簿頁右上角：「立即同步」(增量)、「完整重新回補」(重掃整個回溯期並清掉搜尋進度，已存的不會重複)。

### 頁面

- `/collections` 相簿列表。
- `/collections/<代號>` 圖片牆(瀑布流)、燈箱、依發文時間排序、下載原圖、連回原貼文。
- `/collections/<代號>/posts` **貼文瀏覽**：一則貼文一個區塊，左邊是圖片、右邊是時間與完整內文，往下捲自動載入下一頁；
  可依「命中規則」過濾。用來對照文字檢查、精化關鍵字。
- `/settings` 設定：X 登入憑證、告警信。
- `/login`、`/register`、`/forgot-password`、`/change-password`。

### 新增一本相簿

目前**沒有管理頁**，兩種做法擇一：

1. 在 `CollectionSeeder.java` 加一行 `ensure("代號", "名稱", "來源帳號", "關鍵字規則", 回溯天數)`
   (要固定起算日改用 `ensureSince(..., LocalDate.of(2026, 1, 1))`)，重啟後端就會建立，約 30 秒後自動開始第一次回補。
2. 直接在資料庫 `PHOTO_COLLECTION` 新增一筆。

改既有相簿的規則：改資料庫 `PHOTO_COLLECTION.KEYWORDS`(`ensure` 只在不存在時建立，不會覆蓋)。

### 相簿的設定(`application.yml` 的 `twitterhub.collection`，都有預設值，沒寫就用預設)

| 設定 | 說明 | 預設值 |
|---|---|---|
| `enabled` | 相簿排程總開關 | `true` |
| `interval-hours` | 完成後多久再增量更新 | 20 |
| `retry-backoff-minutes` | 失敗/限流/回補未完成時多久後重試 | 30(實測 17 分鐘也能接上) |
| `scheduler-tick-ms` | 多久檢查一次有沒有相簿到期 | 600000(10 分鐘) |
| `page-size` | 每個請求向 X 要幾則 | 40 |
| `timeout-seconds` | 單次 gallery-dl 執行逾時 | 1200 |
| `search-delay-min-ms` / `search-delay-max-ms` | 搜尋補抓時，每次搜尋之間的隨機等待 | 30000 / 60000 |
| `search-filter` | 搜尋補抓附加在語法裡的條件；`NONE` = 不加 | `-filter:retweets` |
| `search-quote` | 關鍵字是否加引號(精確比對) | `true` |
| `search-results` | 用 X 搜尋的哪個分頁：`latest` / `top` / `media` | `latest` |

其他設定(`twitterhub.media.root-dir`、`twitterhub.gallerydl.executable`、`twitterhub.alert.*`、`twitterhub.security.*`)見 `application.yml` 內註解。

### 注意

- 圖片檔 `/media/**` 也要登入才讀得到(用登入時發的 HttpOnly cookie)；對外請一定走 Cloudflare Access 之類的第二道把關。
- 相簿資料表：`PHOTO_COLLECTION`(相簿設定與同步狀態)、`COLLECTION_IMAGE`(每張圖一筆，唯一鍵 = 相簿 + 貼文 ID + 圖片序號)。
- 還沒做的(去重、管理頁、圖片壓縮…)見 [`TODO.md`](TODO.md)。

## 追蹤組(推特風格時間線)

追蹤一組 X 帳號，**每天固定時間抓一次當天的貼文**存進來，用推特的樣子瀏覽：頭像、名稱、時間、內文、圖片、被引用的貼文、
回覆/轉推/引用/按讚/觀看數，依日期分段、往下捲自動載入、可只看單一帳號。

### 目前的追蹤組

| 代號 | 名稱 | 帳號 |
|---|---|---|
| `ai-research` | AI 發展研討組 | `karpathy`、`simonw`、`demishassabis`、`OpenAI`、`AnthropicAI`、`ArtificialAnlys` |
| `global-finance` | 國際金融組 | `financialjuice`、`markets`、`KobeissiLetter`、`NickTimiraos`、`jasonfurman`、`federalreserve` |
| `global-news` | 國際新聞組 | `Reuters`、`Liveuamap`、`Cen4infoRes`、`BBCBreaking`、`AP`、`AFP` |

三個組都從建立當天起算(`lookbackDays = 0`)，**不回補歷史**。新增或調整帳號：改 `FeedSeeder.java` 後重啟(不存在才建，已存在的組只會補上缺的帳號)，
或直接在資料庫 `FEED_GROUP` / `FEED_ACCOUNT` 新增。

### 收哪些貼文、怎麼抓

- 只收各帳號自己的**原創貼文與引用推文**；轉推、回覆不收。圖片下載原圖，**影片不下載**，只標示「含影片」並附原貼文連結。
- 用 X 搜尋 `from:帳號 -filter:retweets -filter:replies since_time:… until_time:…`，一個帳號一次搜尋；搜尋之間隔 30～60 秒。
  「當天」是**台北時間**的一天(00:00～24:00)。
- **每天台北 23:00 同步一次**(`twitterhub.feed.daily-hour`)；每次從已涵蓋日往前多看 1 天，補上上次之後才發的貼文並更新互動數字。
  電腦當時沒開，開機後會補跑。失敗或被限流約 30 分鐘後重試，這一輪已完成的帳號不重搜。
- 單次搜尋最多收 300 則(`twitterhub.feed.max-posts-per-search`)：通訊社、快訊類帳號一天可能上百則，設上限保護請求量與儲存空間。
- 引用推文會連同被引用貼文的內容一起存(抓得到才有，抓不到就只留連結)。
- 頁面右上角「立即同步」可手動再抓一次(即使這一輪已抓過)。

### 英文查字(離線字典)

追蹤組貼文是英文時，滑鼠移到單字約 0.2 秒會跳出卡片：音標、🔊 發音、中文意思、原形與詞形變化(running → run)、考試等級；手機點一下單字。

- 字典是 [ECDICT](https://github.com/skywind3000/ECDICT)(MIT 授權)，查字**完全離線**，不連外部服務。
- **字典資料檔不進版控**：把 `ecdict.csv`(約 63 MB)放在 `backend/data/ecdict.csv`，後端啟動時若資料庫沒有字典就會在背景匯入
  (只留單一單字、有中文釋義、且有詞頻或考試標籤的，約 5.8 萬字，幾秒完成)。資料庫已有字典就不再匯入；沒有檔案就只有 AI 術語表可用。
- **AI 術語表**(`backend/src/main/resources/ai-glossary.txt`，約 100 個)優先於一般字典，處理 `agent`、`token`、`model`、`LLM`、`RAG` 這類在 AI 貼文裡意思不同或字典查不到的詞。格式：`術語|音標|中文`，改了重啟生效。
- 發音用瀏覽器內建語音，不連外部服務。
- 每個追蹤組可單獨開關(`FEED_GROUP.WORD_LOOKUP`)，目前三組都開。
- 限制：字典的中文釋義是**簡體字**；多義詞列出全部意思，無法依上下文判斷；專有名詞與縮寫常查不到。

### 追蹤組的設定(`twitterhub.feed`，都有預設值)

| 設定 | 說明 | 預設值 |
|---|---|---|
| `enabled` | 追蹤組排程總開關 | `true` |
| `daily-hour` | 每天幾點(台北時間)同步 | 23 |
| `retry-backoff-minutes` | 失敗/限流後多久重試 | 30 |
| `scheduler-tick-ms` | 多久檢查一次有沒有組到期 | 600000(10 分鐘) |
| `page-size` | 每個請求向 X 要幾則 | 40 |
| `max-posts-per-search` | 單次搜尋最多收幾則 | 300 |
| `search-delay-min-ms` / `search-delay-max-ms` | 搜尋之間的隨機等待 | 30000 / 60000 |
| `timeout-seconds` | 單次 gallery-dl 執行逾時 | 1200 |

追蹤組與相簿共用同一份 X 憑證的額度，所以相簿正在同步時，追蹤組先不跑。

## 抓取方式與限制(務必先讀)

後端以子行程呼叫 [gallery-dl](https://github.com/mikf/gallery-dl)，用你設定的 X 登入憑證(`auth_token`)抓取。
**這種自動化抓取違反 X 的使用條款，風險落在你提供憑證的那個帳號上**，請用專用小號，不要用主帳號。

設定步驟(只需做一次)：

1. `pip install gallery-dl`(需在 PATH，或在 `twitterhub.gallerydl.executable` 填完整路徑)。
2. 用**專用小號**登入 X → F12 → Application → Cookies → x.com → 複製 `auth_token` 的 Value；**貼完關閉分頁，不要登出**。
3. 登入本系統 → 「設定」→ 「X 登入憑證」貼上並儲存。

運作與安全：

- token 以 AES-GCM 加密存資料庫，API 與畫面都不會回傳它；每次抓取才寫成臨時 cookie 檔交給 gallery-dl，用完即刪。
- X 拒絕憑證(過期、登出、被作廢)時：憑證狀態變「已失效」、所有相簿暫停同步，重新貼一次即可恢復。
- 被 X 限流時停下來等，不硬重試；進度已記錄，下次從中斷處繼續。
- 日常(補抓完成後)只做增量：每本相簿約 20 小時一次，只看最近 7 天的時間線，請求量很低。
- 目前沒有備援管道：登入型被擋就無法抓取，已存的圖仍可瀏覽。

## 告警信(抓取壞掉時寄 email)

以下情況會寄信到你設定的收件人，並在頁面最上方顯示警示：

| 情況 | 觸發條件 |
|---|---|
| X 登入憑證失效 | X 拒絕 `auth_token`，所有同步暫停；開機時憑證已是失效狀態也會告警 |
| 疑似被限流/限制 | 連續 3 次被限流且完全沒進度(`failure-threshold`)。**補抓中被限流但有進度，屬預期內的暫停，不告警** |
| 連續同步失敗 | 連續 3 次系統性失敗(gallery-dl 壞了/沒安裝、逾時、輸出格式變了)；帳號不存在、被停權這類只影響單一帳號的錯誤**不計** |
| 默默停擺 | 有啟用的相簿、憑證正常，卻超過 30 小時(`stale-hours`)沒有任何一次成功同步 |
| 回補完成(資訊) | 相簿第一次完整回補完成時寄一封 |

寄信規則：同一個問題只在剛發生時寄一封，沒解決的話每 24 小時提醒一次(`reminder-hours`)；問題解除時會再寄一封「已恢復」。寄信失敗只記 log，不影響同步。

**設定方式**(私人資料不進版控)：

- **收件人**：`backend/config/application.yml`(已 `.gitignore`)：`twitterhub.alert.to`。
- **寄件 SMTP**：`backend/.env`(已 `.gitignore`)：`MAIL_HOST`、`MAIL_PORT`(預設 587)、`MAIL_USERNAME`、`MAIL_PASSWORD`。Gmail 要用「應用程式密碼」，不是登入密碼。範本見 `backend/.env.example`。`MAIL_HOST` 留空就不寄信。
- 不想收信(例如做實驗時)：環境變數 `TWITTERHUB_ALERT_ENABLED=false`。

後端要在 `backend/` 資料夾下啟動才會讀到 `config/` 和 `.env`。設好後重啟，到「設定」頁按「寄測試信」確認。

**這套告警抓不到的情況**：程式整個掛掉、或這台電腦關機/斷網時，程式自己沒辦法寄信。需要外部「心跳」監控(例如 healthchecks.io)，目前還沒做。

## 啟動方式

### 後端

```bash
cd backend
mvn spring-boot:run
```

- 預設監聽 `http://localhost:8080`；若 8080 被別的程式佔用(例如 Docker 容器)，加 `-Dspring-boot.run.arguments=--server.port=8081`，
  同時要把 `frontend/vite.config.js` 的代理位址改成 8081。
- 第一次啟動會自動建立預設相簿(`CollectionSeeder`)、預設追蹤組(`FeedSeeder`)與管理者帳號 `admin`(初始密碼 `admin`，請登入後立刻到 `/change-password` 換掉)。
- H2 Console(除錯用)：`http://localhost:8080/h2-console`，JDBC URL 填 `jdbc:h2:file:./data/twitterhub`。

### 前端

```bash
cd frontend
npm install   # 第一次才需要
npm run dev
```

預設 `http://localhost:5173`，開發模式下會把 `/api`、`/media` 轉發到後端。

## API

全部需要登入(除了登入/註冊/忘記密碼本身，以及目前還沒鎖的 `/media/**`)。

- `GET /api/collections`、`GET /api/collections/{slug}` 相簿列表/單一相簿(張數、封面、規則、同步狀態)。
- `GET /api/collections/{slug}/images?page=&size=&sort=newest|oldest` 圖片(以圖片為單位)。
- `GET /api/collections/{slug}/posts?page=&size=&sort=newest|oldest&keyword=` 貼文瀏覽(以貼文為單位，含該貼文全部圖片與內文；`keyword` 空 = 不限)。
- `POST /api/collections/{slug}/sync?full=false` 立即同步(背景執行，回 202；`full=true` 重掃整個回溯期；已在跑回 409)。
- `GET /api/feeds`、`GET /api/feeds/{slug}` 追蹤組列表/單一組(帳號、貼文數、同步狀態)。
- `GET /api/feeds/{slug}/posts?page=&size=&account=` 貼文(依發文時間新到舊；`account` 空 = 組內全部)。
- `POST /api/feeds/{slug}/sync` 立即同步(背景執行，回 202；已在跑回 409)。
- `GET /api/dict/{word}` 離線英中查字；`GET /api/dict-status` 字典筆數。
- `GET/PUT/DELETE /api/x-credential` X 登入憑證(token 只進不出)。
- `GET /api/alerts`、`POST /api/alerts/test` 告警狀態與寄測試信。

## 部署(家裡常開的機器 + Cloudflare Tunnel)

完整步驟見 [`deploy/DEPLOY.md`](deploy/DEPLOY.md)。重點：

- `deploy/docker-compose.yml` 一次起三個服務：後端(Spring Boot + gallery-dl + ffmpeg + libjxl)、網頁入口(nginx，提供前端並轉 `/api`、`/media`)、cloudflared(Tunnel)。不對外開任何埠。
- 正式環境用 `SPRING_PROFILES_ACTIVE=prod`(映像檔預設)：`/h2-console` 關閉、註冊與忘記密碼關閉、圖片要登入、
  JWT 密鑰與管理者密碼必須用環境變數給(沒給就拒絕啟動)。設定在 `application-prod.yml`。
- 資料搬過去不用重抓：資料庫 `twitterhub.mv.db` 與 `media/collections`、`media/feeds`；X 憑證因為密鑰換了要在「設定」頁重貼。
- **圖片要登入才看得到**：登入時後端另外發一個 HttpOnly cookie(`twh_token`)，瀏覽器載入 `/media/` 圖片時帶它；
  API 只認 Authorization 標頭，不認 cookie。更新前就已登入的人，下次開頁面時 `/api/auth/me` 會補發。

## 登入系統

用 JWT 做無狀態驗證，密碼用 BCrypt 雜湊，不存明文。

- **預設管理者帳號**：`admin`(第一次啟動自動建立；開發時初始密碼 `admin`，正式環境由 `TWITTERHUB_ADMIN_PASSWORD` 決定，每次啟動都會套用)。
- **變更密碼**：登入後點右上角使用者名稱(或 `/change-password`)，先驗證目前密碼才能換。
- **註冊**：需要 email、使用者名稱(3~50字)、年齡、密碼(至少6碼)。
- **忘記密碼**：目前是**開發模式**，輸入 email 後重設連結直接顯示在畫面上(也會寫進後端 log)，不會真的寄信。
  之後要接真的 email，把 `twitterhub.security.dev-mode-password-reset` 關掉，並在 `AuthService.forgotPassword()` 的 TODO 處接上寄信邏輯。

- `POST /api/auth/register` body `{email, username, age, password}`，成功會直接回傳 token
- `POST /api/auth/login` body `{username, password}`
- `GET /api/auth/me` 需要 `Authorization: Bearer <token>`
- `POST /api/auth/forgot-password` body `{email}`；`POST /api/auth/reset-password` body `{token, newPassword}`(連結 30 分鐘內有效、用過即失效)
- `POST /api/auth/change-password` body `{currentPassword, newPassword}`

| 設定(`twitterhub.security`) | 說明 | 預設值 |
|---|---|---|
| `jwt-secret` | JWT 簽章密鑰 | 預設值僅供本機開發，正式使用請換成自己的長亂數 |
| `jwt-expiration-minutes` | 登入憑證有效期 | 10080(7天) |
| `reset-token-expiration-minutes` | 忘記密碼連結有效期 | 30 |
| `dev-mode-password-reset` | true=重設連結直接顯示，false=要自己接寄信邏輯 | true |
| `frontend-base-url` | 重設連結要指向的前端網址 | `http://localhost:5173` |
| `registration-enabled` | 是否開放註冊(正式環境關) | 開發 `true` |
| `password-reset-enabled` | 是否開放忘記/重設密碼(正式環境關，因為沒有寄信功能) | 開發 `true` |
| `admin-password` | 設了就讓 admin 的密碼等於它 | 空(開發用 admin) |
| `cookie-secure` | 圖片用的登入 cookie 只在 HTTPS 才送 | 開發 `false`，正式 `true` |
| `allowed-origins` | 允許跨來源呼叫 API 的來源 | `http://localhost:*` |

## 已知限制 / 尚未實作

- 沒有去重(同一張圖被不同貼文重發會各存一份)。
- 沒有相簿管理頁：新增相簿、改關鍵字要改程式或資料庫；改規則不會自動清掉已存、但不再符合的圖。
- 搜尋補抓的限流窗口沒有確切數字。
- 關鍵字含符號(如 `▼//`)時，X 搜尋可能比對不準；時間線那段是自己比對內文，不受影響。
- 忘記密碼是開發模式，還沒接真的寄信服務。
- 沒有角色/權限分級，所有註冊帳號能力相同。
- 換密碼後，之前發出的 JWT 不會被強制失效，會一直有效到過期(預設 7 天)。
- 追蹤組：引用推文的被引用內容能否抓到、`since_time` 搜尋語法、通訊社類帳號的實際量，都還在觀察中。
- 前端畫面(相簿、追蹤組、查字卡片、同步按鈕)只通過建置，沒有被我(Claude)登入實際操作驗證過。
