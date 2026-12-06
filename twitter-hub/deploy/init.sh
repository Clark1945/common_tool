#!/usr/bin/env bash
# 第一次部署前在 Ubuntu 上跑一次：建資料夾、設權限、產生 .env。可以重複執行，不會覆蓋已有的設定。
# 用法：cd deploy && ./init.sh
set -euo pipefail
cd "$(dirname "$0")"

if ! command -v docker >/dev/null || ! docker compose version >/dev/null 2>&1; then
  echo "還沒有安裝 Docker 與 Docker Compose 外掛，請先照 DEPLOY.md「Ubuntu 準備」安裝。" >&2
  exit 1
fi

# 後端容器是用 UID 10001 的非 root 使用者執行，掛載進去的資料夾要讓它寫得進去，
# 否則 Linux 上會因為資料夾是 root 建的而啟動失敗(Windows/macOS 的 Docker Desktop 不會有這個問題)
mkdir -p data/db data/media backups
sudo chown -R 10001:10001 data
echo "資料夾已準備好：data/db(資料庫)、data/media(圖片)，擁有者 10001"

if [ ! -f .env ]; then
  cp .env.example .env
  chmod 600 .env
  # 自動填一組亂數 JWT 密鑰；管理者密碼與 Cloudflare token 要你自己填
  secret=$(openssl rand -base64 48 | tr -d '\n/+=' | head -c 48)
  sed -i "s|^TWITTERHUB_JWT_SECRET=.*|TWITTERHUB_JWT_SECRET=$secret|" .env
  echo "已建立 .env(權限 600)並填入亂數 JWT 密鑰。請用 nano 編輯它填上："
  echo "  TWITTERHUB_ADMIN_PASSWORD、CLOUDFLARE_TUNNEL_TOKEN、TWITTERHUB_PUBLIC_URL、TWITTERHUB_ALLOWED_ORIGINS"
  echo "  (密碼與 token 不要含 \$；填完跑 ./check-env.sh 檢查)"
else
  echo ".env 已存在，沒有動它"
fi
