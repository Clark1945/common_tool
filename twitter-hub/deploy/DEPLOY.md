# 部署：家裡常開的機器 + Cloudflare Tunnel

> **你的伺服器已經有 cloudflared 在跑的話**：不用再建新的 Tunnel，也不用起第二個 cloudflared。
> 看「隧道怎麼接」一節，在現有 Tunnel 加一個 Public Hostname 就好。

架構：

```
你的瀏覽器 ──HTTPS──▶ Cloudflare(登入把關 Access) ──Tunnel──▶ cloudflared ─▶ web(nginx) ─▶ backend(Spring Boot)
                                                                                         │
                                                              data/db(資料庫)、data/media(圖片)
```

- **不用對外開任何埠，也不用設定路由器**：cloudflared 是主動連出去 Cloudflare 的，外面的人只能透過 Cloudflare 進來。
- 建議在 Cloudflare 再加一層 **Access**(只有你的 email 通過 OTP 才能打開網頁)，等於有兩道門：Cloudflare 一道、程式自己的登入一道。
- 程式是為「自己一個人用」設計的：註冊與忘記密碼在正式環境是關掉的，管理者密碼由環境變數設定。

## 需求

- 一台常開的機器，裝好 **Docker 與 Docker Compose**(Linux、Windows、macOS、NAS 都可以)。
- 一個 **Cloudflare 帳號**，網域託管在 Cloudflare(免費方案就夠)。
- 磁碟：圖片現在約 1.6 GB，預留 20 GB 以上。記憶體 2 GB 以上。

## 〇、Ubuntu 準備(一次性)

```bash
# 安裝 Docker 與 Compose 外掛(官方安裝腳本；也可以照 docs.docker.com 的 apt 倉庫步驟裝)
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker $USER      # 之後重新登入，才不用每次加 sudo
sudo systemctl enable --now docker # 開機自動啟動 Docker；容器設了 restart: unless-stopped，會跟著起來

sudo apt install -y git rsync      # 取得程式與備份圖片用
git clone https://github.com/Clark1945/twitter-hub.git && cd twitter-hub/deploy
./init.sh                          # 建資料夾、設權限(容器用 UID 10001)、產生 .env 並填入亂數 JWT 密鑰
```

- **不需要對外開任何埠**：Ubuntu 的防火牆(ufw)保持預設就好，cloudflared 是主動連出去的。
- 家裡網路要能連出去 Cloudflare(443)；路由器不用做任何設定、不用固定 IP。
- 這台機器的時區不影響程式(容器內固定 Asia/Taipei)，但建議也設成台北，看記錄比較直覺：`sudo timedatectl set-timezone Asia/Taipei`。
- 如果這台機器會休眠，請關掉休眠(伺服器版 Ubuntu 預設不會)；每天 23:00 要同步。

## 隧道怎麼接(先看這一節)

先看伺服器上現有的 cloudflared 怎麼跑的：

```bash
docker ps --format '{{.Names}}\t{{.Image}}' | grep -i cloudflared     # 有輸出 = 它是容器
docker inspect <那個容器名> --format '{{json .NetworkSettings.Networks}}'   # 看它在哪些網路，記下網路名稱
systemctl status cloudflared                                            # 有跑 = 它是裝在主機上的
```

| 情況 | 接法 |
|---|---|
| **A. 現有 cloudflared 是容器**(最常見) | 讓我們的 `web` 加入它的網路：`.env` 設 `TUNNEL_NETWORK=那個網路名`，啟動時多帶 `-f docker-compose.shared-tunnel.yml`(見下面指令)。Tunnel 的 Public Hostname 的 Service 填 `http://twitterhub-web:80` |
| **B. cloudflared 裝在主機上，或在別的網路** | `.env` 設 `WEB_PORT`(預設 8088，**要沒被別的服務用**)，web 會開在主機的 `127.0.0.1:埠`。Public Hostname 的 Service 填 `http://localhost:8088`(主機上的 cloudflared)。若 cloudflared 是容器又不在同網路，改用接法 A |
| **C. 沒有現成隧道** | 啟動加 `--profile own-tunnel`，填 `.env` 的 `CLOUDFLARE_TUNNEL_TOKEN`，Public Hostname 的 Service 填 `http://web:80`(下面「一」建立 Tunnel) |

啟動指令對照(在 `deploy/` 資料夾)：

```bash
# A. 加入現有 cloudflared 的網路
docker compose -f docker-compose.yml -f docker-compose.shared-tunnel.yml up -d --build
# B. 開在主機的埠
docker compose up -d --build
# C. 自己起一個 cloudflared
docker compose --profile own-tunnel up -d --build
```

**不管哪種，都要在 Cloudflare 後台的 Tunnel 新增一個 Public Hostname**(新的子網域指到我們的 web)，
並替它加 Access 規則(只有你的 email 能打開)。你原本的兩個服務完全不受影響。

**和你現有服務共存要注意**：
- 容器名稱：我們用 compose 專案名 `twitterhub`(`twitterhub-backend-1`、`twitterhub-web-1`)，不太會撞名；網路也是 `twitterhub_default`，互相隔離。
- 主機的埠：只有接法 B 會用到 `WEB_PORT`，用 `ss -ltn | grep 8088` 確認沒被佔用。
- 資源：後端 JVM 限制 512 MB 堆積(`JAVA_OPTS`)，整個後端容器約 1 GB 記憶體；建置映像檔時 Maven 也會吃到 1 GB 以上，建議機器至少 4 GB 記憶體，或建置時暫停別的重服務。
- 磁碟：映像檔約 2 GB，加資料 2 GB，預留 10 GB 以上。

## 一、Cloudflare 設定(一次性；接法 A、B 只要做第 2、3 點)

1. (只有接法 C 需要)Cloudflare 後台 → **Zero Trust** → Networks → **Tunnels** → Create a tunnel → 選 Cloudflared → 取名 → 複製畫面上的 **token**(很長的一串)。
2. 在**要用的 Tunnel**(現有的，或剛建的)的 **Public Hostname** 新增：子網域與網域填你要的(例如 `hub.your-domain.com`)，Service 選 **HTTP**，網址依上一節的接法填(A：`twitterhub-web:80`；B：`localhost:8088`；C：`web:80`)。
3. (強烈建議)Zero Trust → Access → Applications → Add → Self-hosted：網域填同一個，Policy 設 Allow，條件是「Emails — 你的 email」。之後打開網址會先要求 email 驗證碼。

## 二、準備設定檔

`./init.sh` 已經幫你建好 `.env`，用編輯器打開填值：`nano .env`。(不是用 init.sh 的話：`cp .env.example .env && chmod 600 .env`。)

必填：`TWITTERHUB_JWT_SECRET`(至少 32 字元亂數；`init.sh` 已幫你填)、`TWITTERHUB_ADMIN_PASSWORD`、
`TWITTERHUB_PUBLIC_URL`、`TWITTERHUB_ALLOWED_ORIGINS`，以及依接法填 `TUNNEL_NETWORK`(A)、`WEB_PORT`(B)、`CLOUDFLARE_TUNNEL_TOKEN`(C)。
**沒填 JWT 密鑰或管理者密碼，後端會拒絕啟動**。

## 三、搬資料(不用重抓)

1. 在**現在這台電腦**：停掉本機後端。
2. (建議)先清掉資料庫裡的 X 憑證，因為它是用舊的密鑰加密的，到伺服器解不開：
   在本機後端還開著時，到「設定」頁按「清除憑證」；或之後在伺服器的「設定」頁直接重貼新的 `auth_token`。
3. 複製到伺服器的 `deploy/data/` 底下(在**本機**跑，`user@ubuntu-ip` 換成你的；Windows 10/11 內建 `scp`)：

   | 本機 | 伺服器 |
   |---|---|
   | `backend/data/twitterhub.mv.db`(約 13 MB) | `deploy/data/db/twitterhub.mv.db` |
   | `media/collections/`、`media/feeds/`(約 1.6 GB) | `deploy/data/media/collections/`、`deploy/data/media/feeds/` |

   不用搬：`ecdict.csv`(字典已經在資料庫裡)、`media/_removed/`、`twitterhub.lock.db`、`trace.db`。
   ```bash
   scp backend/data/twitterhub.mv.db user@ubuntu-ip:~/twitter-hub/deploy/data/db/
   scp -r media/collections media/feeds user@ubuntu-ip:~/twitter-hub/deploy/data/media/
   ```
   圖片檔很多，中斷了可以改用 `rsync -a --partial`(在 Windows 用 WSL 或 Git Bash 跑)。
   **複製完要回到 Ubuntu 修權限**：`sudo chown -R 10001:10001 ~/twitter-hub/deploy/data`(後端容器用 UID 10001 執行)。
4. **本機與伺服器不要同時跑**：兩邊用同一個 X 帳號同時抓，容易被限流。

## 三之一、啟動前檢查 `.env`

```bash
./check-env.sh
```

只印每一欄的長度與格式提醒，**不會印出任何密鑰、密碼、token**，所以輸出可以安全地貼出來求助。會抓出：欄位是空的、密碼或 token 含 `$`、
token 貼成整行指令或貼到一半。**不要用 `sed` 把 `=` 後面換成 `****` 來檢查**：空的欄位也會顯示成 `****`，看不出有沒有填。

## 四、啟動

```bash
cd deploy
# 依「隧道怎麼接」選對應的指令，A 是：
docker compose -f docker-compose.yml -f docker-compose.shared-tunnel.yml up -d --build   # 第一次要建置映像檔，需要幾分鐘
docker compose ps                # backend、web 是 running(backend 會先 starting 一下)；接法 C 還會有 cloudflared
docker compose logs -f backend   # 看到 Started TwitterHubApplication 就好；Ctrl+C 離開
```

1. 在伺服器上開 `http://localhost:8088` 先確認網頁出得來。
2. 用 Tunnel 的網址開，登入 `admin` 加你在 `.env` 設的密碼。
3. 到「設定」頁貼上 **X 登入憑證(auth_token)**(換密鑰就一定要重貼；用專用小號，取得方式見主 README)。
4. 看「相簿」「追蹤組」的圖片與資料是否都在；圖片現在要登入才看得到。

(映像檔在本機實際建置並驗證過：後端容器內 cjxl 0.7、ffmpeg 6.1、gallery-dl 1.32.14，JPG→JXL、PNG→無損 WebP 都能用。Cloudflare Tunnel 那一段需要你的帳號與 token，沒有在本機測過。)

## 五、日常維護

| 事情 | 指令 |
|---|---|
| 看記錄 | `docker compose logs -f backend` |
| 更新程式 | `git pull`，再用和啟動時**同一條**指令加 `--build`(接法 A 要帶兩個 `-f`) |
| 重啟 | `docker compose restart backend` |
| 停掉全部 | `docker compose down`(資料在 `deploy/data/`，不會消失) |
| 換 token | 設定頁貼新的；X 帳號被要求驗證或登出時會失效，會寄告警信 |

更新 gallery-dl：`backend/Dockerfile` 裡固定了版本，X 改版時要升級，先在本機測過再改這個版本號。

## 疑難排解(實際部署時踩過的)

| 現象 | 原因與處理 |
|---|---|
| `docker compose` 印出 `The "xxx" variable is not set` | `.env` 的值裡有 `$`，Compose 把 `$xxx` 當變數代換成空字串，實際生效的值就少了一段(例如密碼變短)。密碼與 token 不要用 `$`，或整個值用**單引號**包起來。跑 `./check-env.sh` 檢查 |
| cloudflared 一直重啟，記錄是 `"cloudflared tunnel run" requires the ID or name of the tunnel` | `CLOUDFLARE_TUNNEL_TOKEN` 是空的。到 Cloudflare Tunnel 頁選 Docker 分頁，複製 `--token` 後面那一串，用 nano 填進 `.env`，再 `docker compose --profile own-tunnel up -d --force-recreate cloudflared` |
| Tunnel 頁面一直是 Down / Inactive | 容器沒連上；看 `docker compose --profile own-tunnel logs cloudflared`。成功時會有 4 行 `Registered tunnel connection` |
| 網站時好時壞 | 同一個 Tunnel 有兩個連線端：例如你手動跑過 `docker run ... --token ...`，那個容器不在 compose 網路裡，找不到 `web`，Cloudflare 會把一半的請求丟給它。把它停掉 |
| 登入一直失敗 | **帳號是 `admin`**，不是你設的密碼；密碼是 `.env` 的 `TWITTERHUB_ADMIN_PASSWORD`。改了 `.env` 要 `docker compose --profile own-tunnel up -d --force-recreate backend` 才會套用。可以用 `curl` 單獨測後端：回 200 = 後端沒問題 |
| `scp` 回 `Permission denied` | `init.sh` 把 `data/` 設成給容器用的 UID 10001，你的帳號寫不進去。搬資料前 `sudo chown -R $USER:$USER data`，搬完再 `sudo chown -R 10001:10001 data` |
| `scp` 只有幾 KB/s | Wi-Fi 加 Windows 時 SSH 的 QoS 標記可能被亂處理，加 `-o IPQoS=none`；圖片很多時改用 WSL 的 `rsync -a --partial`(Windows 的命令提示字元沒有 rsync) |
| 搬完多了幾個以 `.` 開頭的檔案 | 傳輸中斷時 rsync 留下的暫存檔，確認真檔案大小一致後刪除：`find data/media -type f -name '.*' -delete` |
| 本機後端還開著，`scp` 讀不到資料庫檔案(`Domain error`) | 資料庫檔案被本機後端鎖住，先停掉本機後端再複製 |

**Token 外洩處理**：Cloudflare 的 token 等於這個 Tunnel 的鑰匙。只要貼到聊天、截圖或終端機輸出被別人看到過，就到 Tunnel 頁面按 **Refresh token → Rotate token** 作廢重發，
再用 nano 填進 `.env`。**不要**在終端機執行任何帶著 token 的指令(像 `docker run ... --token xxx`、`cloudflared service install xxx`)，指令本身就會留在歷史紀錄裡。
也**不要**照提示跑 `cloudflared service uninstall`：如果伺服器上本來就有別的服務用主機的 cloudflared，會讓它們斷線。

## 六、備份(務必做)

目前資料庫只有一份，壞了就全沒了。

- **資料庫**(13 MB)：`./backup.sh`，會短暫停後端、打包 `data/db`、保留最近 14 份。用 crontab 每天排一次，例如凌晨 4 點
  (`crontab -e`，加這一行；路徑換成你的)：
  `0 4 * * * cd /home/你的帳號/twitter-hub/deploy && DEST=/mnt/disk2/twh ./backup.sh >> backup.log 2>&1`。
  `DEST` 請指到**另一顆磁碟**(同一顆壞了備份就跟著沒了)。要先手動跑一次確認沒問題。
- **圖片**：寫入後不會改，用 `rsync -a deploy/data/media/ /mnt/disk2/twh-media/` 增量同步就好，每週一次。
- **一定要試著還原一次**：把備份解開放到別的資料夾，開一個測試環境確認能啟動、資料在。沒還原過的備份不算備份。

## 七、安全檢查清單

- [ ] `deploy/.env` 沒進版控(已被 `.gitignore` 排除)，權限只有你自己可讀。
- [ ] JWT 密鑰是亂數、不是預設值；管理者密碼夠長。
- [ ] Cloudflare Access 已設定(只有你的 email 能打開網頁)。
- [ ] 註冊與忘記密碼是關的(prod 設定預設就是關的)。
- [ ] 圖片網址不登入打不開：登出後直接貼一張圖片網址，應該回 401。
- [ ] `/h2-console` 打不開(prod 設定預設關閉)。
- [ ] 後端沒有對外開埠(`docker compose ps` 看 backend 沒有 `0.0.0.0:` 的埠)。

## 八、已知限制與風險

- **X 的使用條款不允許自動化抓取**，風險落在你提供憑證的小號上；住宅 IP 比資料中心 IP 安全，但不是保證。
- 本機與伺服器同時用同一個憑證會互相影響額度。
- 沒有外部心跳監控：機器整個關機或斷網時，程式自己寄不出信。可以之後加 healthchecks.io(TODO)。
- H2 是單一檔案資料庫，只適合一個後端程序使用，不要開兩個後端指向同一份資料。
