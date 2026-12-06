#!/usr/bin/env bash
# 備份資料庫(Linux / macOS / NAS)。用法：在 deploy/ 資料夾執行 ./backup.sh，建議每天排一次(crontab)。
#
# 做法：先把後端停幾秒，確保資料庫檔案是完整的(H2 是單一檔案，邊寫邊複製可能壞掉)，複製完再啟動。
# 停機期間同步會暫停，而同步都能從中斷處繼續，所以不會掉資料。
# 圖片(data/media)檔案很多又很大，而且寫入後不會改，用 rsync 增量同步到別的磁碟最划算，見 DEPLOY.md「備份」。
set -euo pipefail
cd "$(dirname "$0")"

KEEP=${KEEP:-14}                       # 保留幾份
DEST=${DEST:-./backups}                # 備份放哪裡；建議指到另一顆磁碟
STAMP=$(date +%Y%m%d-%H%M%S)

mkdir -p "$DEST"   # 備份由你自己的帳號執行；資料庫檔案是 UID 10001 的，但預設就是所有人可讀(644)，tar 讀得到
docker compose stop backend
trap 'docker compose start backend' EXIT   # 不管複製成功與否，最後一定要把後端啟動回來

tar -czf "$DEST/db-$STAMP.tar.gz" -C ./data/db .
echo "已備份資料庫：$DEST/db-$STAMP.tar.gz"

# 只留最近 $KEEP 份
ls -1t "$DEST"/db-*.tar.gz | tail -n +$((KEEP + 1)) | xargs -r rm -f
