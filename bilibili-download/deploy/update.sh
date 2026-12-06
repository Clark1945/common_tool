#!/usr/bin/env bash
# 在 server 上更新並重啟服務：拉最新程式碼 → 編譯 → 停服務 → 換 jar → 啟動。
# 用法：./deploy/update.sh
set -euo pipefail

cd "$(dirname "$0")/.."

git pull
# 先編譯再停服務：編譯失敗時舊版服務仍在運作，不會白白停機
mvn -q clean package -DskipTests

sudo systemctl stop bilibili-download
sudo install -o bilibili -g bilibili -m 644 \
     target/bilibili-download-*.jar /opt/bilibili-download/bilibili-download.jar
sudo systemctl start bilibili-download

sleep 5
systemctl is-active bilibili-download
journalctl -u bilibili-download -n 15 --no-pager
