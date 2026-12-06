# Linux 部署說明

> 目標機器：MSI GL75 9SCSK（既有的 Linux server）
> 開發與測試環境是 Windows 11，兩者的差異是這份文件存在的理由。

程式碼本身可攜，不需要為 Linux 改任何一行（2026-08-16 查核：`VideoDownloader` 讀取 yt-dlp 輸出時明確指定 `StandardCharsets.UTF_8`、無硬編碼 Windows 路徑、`ClientHints` 的平台字串取自設定的 UA 而非執行環境的 OS，因此在 Linux 上仍正確送出 `"Windows"`，與 Chrome UA 一致）。

需要處理的是**環境**，不是程式。

---

## 1. 前置需求

```bash
java -version     # 需要 17 以上
yt-dlp --version
ffmpeg -version
```

安裝（以 Debian/Ubuntu 為例）：

```bash
sudo apt update
sudo apt install -y openjdk-17-jre-headless ffmpeg

# yt-dlp 用官方 binary 或 pip，不要用 apt 的版本 ——
# B站的播放位址與分流格式變動頻繁，apt 倉庫的版本通常過舊。
sudo curl -L https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp \
     -o /usr/local/bin/yt-dlp
sudo chmod a+rx /usr/local/bin/yt-dlp
```

> **ffmpeg 不是選配。** B站高畫質的影音是分離的流，缺 ffmpeg 只會留下兩個半成品檔案 —— 而 yt-dlp 在這種情況仍回傳結束碼 0。程式會另外偵測並判為 FATAL，但先裝好比較省事。

---

## 2. 建立使用者與目錄

用專屬的非登入使用者，不要用 root 或你自己的帳號跑。

```bash
sudo useradd --system --create-home --home-dir /opt/bilibili-download \
             --shell /usr/sbin/nologin bilibili
sudo -u bilibili mkdir -p /opt/bilibili-download/{data,downloads,logs}
```

---

## 3. 取得並建置

repo 是 private，需要先讓這台機器能存取（SSH key 或 `gh auth login`）。

```bash
git clone https://github.com/Clark1945/bilibili-download.git /tmp/bili-build
cd /tmp/bili-build
./mvnw -o clean package    # 沒有 mvnw 就用系統的 mvn

sudo install -o bilibili -g bilibili -m 644 \
     target/bilibili-download-*.jar /opt/bilibili-download/bilibili-download.jar
```

也可以在 Windows 機上 `mvn package` 後把 jar `scp` 過去 —— jar 是平台無關的。

---

## 4. 設定

監控對象與大部分參數已在 jar 內的 `application.yml`。**機密與機器相關的設定放外部檔案**。

> ⚠️ **`application-local.yml` 不會自動載入。** Spring Boot 只在對應 profile 被啟用時才讀 `application-{profile}.yml`，而這個專案沒有任何地方啟用 `local` profile。2026-08-16 實測：不帶 profile 啟動時檔案內的設定完全沒有生效（`output-dir` 維持預設值），帶 `--spring.profiles.active=local` 才生效。
>
> 這是專案文件從 Phase 1 起就有的錯誤 —— 各處都寫「放 `application-local.yml`」卻沒說要啟用 profile。**照著做會靜默失效**：設定看起來填了，實際上一直用預設值。
>
> 因此 unit 檔的 `ExecStart` 帶了 `--spring.profiles.active=local`。

```bash
sudo -u bilibili tee /opt/bilibili-download/application-local.yml >/dev/null <<'YAML'
monitor:
  download:
    yt-dlp-path: /usr/local/bin/yt-dlp
    ffmpeg-path: ""          # 留空表示讓 yt-dlp 自己從 PATH 找
  alert:
    telegram:
      bot-token: ""          # 填了才會啟用 Telegram 管道
      chat-id: ""
YAML
sudo chmod 600 /opt/bilibili-download/application-local.yml
```

`application-local.yml` 已在 `.gitignore`，不會被提交。

### 要不要把 Windows 上的狀態檔搬過來

| 檔案 | 建議 | 理由 |
|---|---|---|
| `data/known-videos.json` | **可搬可不搬** | 不搬也安全 —— 程式首次見到某個 UP 主時只建立基準線、回傳空清單，不會把整頁舊片當成新片 |
| `data/buvid.json` | **建議搬** | 裝置識別要長期沿用，每次重來一組本身就是可疑特徵。只有備援路徑會用到 |

搬的話記得 `chown bilibili:bilibili`。

---

## 5. 安裝 systemd unit

```bash
sudo install -m 644 deploy/bilibili-download.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now bilibili-download
systemctl status bilibili-download
journalctl -u bilibili-download -f
```

unit 檔裡每個非顯而易見的設定都寫了理由，其中三個最容易被忽略：

- **`WorkingDirectory`** —— 程式用相對路徑（`./data`、`./downloads`），不設就會把狀態檔寫到別的地方
- **`LANG=C.UTF-8` 與 `-Dfile.encoding=UTF-8`** —— Java 17 的檔名編碼跟隨平台預設（UTF-8 預設是 Java 18 才有的），而影片標題含 CJK 與 emoji
- **`Restart=on-failure` 加 `StartLimitBurst=3`** —— 狀態檔毀損時程式會**刻意拒絕啟動**，那需要人來看。無限重啟會讓這個問題看起來像「服務還活著」

---

## 6. 筆電專屬：別讓它睡著

這是把筆電當 server 最實際的殺手。

```bash
sudo tee /etc/systemd/logind.conf.d/nosuspend.conf >/dev/null <<'CONF'
[Login]
HandleLidSwitch=ignore
HandleLidSwitchExternalPower=ignore
HandleLidSwitchDocked=ignore
CONF
sudo systemctl restart systemd-logind
```

另外確認沒有自動休眠：

```bash
sudo systemctl mask sleep.target suspend.target hibernate.target hybrid-sleep.target
```

> GL75 是遊戲筆電，長期闔蓋運作要留意散熱。它的散熱設計本來就不是為了闔蓋長跑，但這個服務的負載極低（45 秒一個 HTTP 請求），實務上不太會是問題。

---

## 7. 看儀表板

`server.address` 預設是 `127.0.0.1`，**在無頭機上等於本機才看得到**。這是刻意的：儀表板沒有任何存取控制，會顯示監控中的 mid、本機路徑與告警內容。

正確做法是從你的筆電開 SSH 通道：

```bash
ssh -L 8090:127.0.0.1:8090 你的帳號@server-ip
```

然後在本機瀏覽器開 <http://127.0.0.1:8090/>。

不建議改成 `0.0.0.0` —— 那等於把上述資訊攤在整個區網上，而且沒有任何驗證。真的需要區網存取，至少放在有驗證的反向代理後面。

---

## 8. 部署後要重量一次基線

**Windows 機上量到的「93 輪零失敗」不能直接套用到這裡。** 依測試報告 §6，B站的限流綁的是 **IP** 而非裝置識別，換機器就是換 IP。

現在有儀表板，驗證很簡單：啟動後掛一小時，確認

- 整體結論維持 `HEALTHY`
- 輪詢次數穩定遞增、失敗 0 次
- 取得來源是 app 端（若變成 web 端，代表主來源出過問題）
- 佇列沒有積壓

`-Xmx256m` 之下記憶體數字也會變得有意義：實測存活資料約 6 MiB，若堆積用量長期貼近上限才需要細查。

---

## 9. 常見問題

| 症狀 | 原因 |
|---|---|
| 檔名變成 `????` 或亂碼 | `LANG` 不是 UTF-8。檢查 `systemctl show bilibili-download -p Environment` |
| 啟動後立刻失敗且反覆重啟三次後停止 | 多半是 `known-videos.json` 毀損。程式刻意拒絕啟動，看 `journalctl` 的例外訊息，人工確認後再啟動 |
| 下載「成功」卻是兩個檔案（`.f30080.mp4` + `.f30280.m4a`） | 缺 ffmpeg。新版會判為 FATAL 並告警 |
| 寫檔失敗 / Permission denied | `ProtectSystem=strict` 之下只有 `ReadWritePaths` 列出的路徑可寫。改了 `output-dir` 要同步改 unit |
| 儀表板連不上 | 確認 SSH 通道，以及 `server.address` 沒被改動 |
| 服務看起來活著但沒在輪詢 | 開儀表板看倒數條有沒有在動 —— 那正是為此設計的 |

---

## 10. 更新

```bash
cd /tmp/bili-build && git pull && ./mvnw -o clean package
sudo systemctl stop bilibili-download
sudo install -o bilibili -g bilibili -m 644 \
     target/bilibili-download-*.jar /opt/bilibili-download/bilibili-download.jar
sudo systemctl start bilibili-download
```

**停機期間的新投稿會在重啟後被補下載。** `known-videos.json` 裡已經有這個 mid（不是首次執行），所以重啟後第一輪就會把第一頁上任何不在已知清單裡的影片當成新片處理。

唯一的例外是**停機期間投稿超過 20 部**（`PAGE_SIZE`），被擠出第一頁的那些就再也看不到了。以一般投稿頻率來說，這需要停機很久才會發生。

另外，**佇列中未處理的任務會在重啟時遺失**（見系統實作說明 §3.4）。若停機時剛好有影片在排隊，那一部不會自動重來 —— 因為它已經被記進已知清單了。
