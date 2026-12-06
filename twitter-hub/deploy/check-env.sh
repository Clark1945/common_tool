#!/usr/bin/env bash
# 檢查 deploy/.env 有沒有填對：只印每一欄的「長度」與格式提醒，不會印出任何密鑰、密碼、token 的內容。
# 用法：cd deploy && ./check-env.sh
cd "$(dirname "$0")"
[ -f .env ] || { echo "找不到 .env，先跑 ./init.sh"; exit 1; }

val() { grep -m1 "^$1=" .env | sed 's/^[^=]*=//'; }
bad=0

check_len() {   # 名稱 最短長度 說明
  local v; v=$(val "$1")
  if [ "${#v}" -lt "$2" ]; then
    echo "✗ $1：長度 ${#v}，至少要 $2($3)"; bad=1
  else
    echo "✓ $1：長度 ${#v}"
  fi
}

check_len TWITTERHUB_JWT_SECRET 32 "亂數密鑰，init.sh 會自動產生；空的後端會拒絕啟動"
check_len TWITTERHUB_ADMIN_PASSWORD 12 "登入密碼；空的後端會拒絕啟動，太短不安全"
check_len TWITTERHUB_PUBLIC_URL 10 "例如 https://hub.你的網域.com"

# 密碼與 token 不能含 $：Docker Compose 會把 $xxx 當變數代換掉，實際生效的值就不是你打的
for k in TWITTERHUB_ADMIN_PASSWORD TWITTERHUB_JWT_SECRET CLOUDFLARE_TUNNEL_TOKEN; do
  if val "$k" | grep -q '\$'; then
    echo "✗ $k 含有 \$：Compose 會吃掉它。改成不含 \$ 的值，或整個值用單引號包起來"; bad=1
  fi
done

# 隧道：自己起 cloudflared(--profile own-tunnel)時才需要 token
t=$(val CLOUDFLARE_TUNNEL_TOKEN)
if [ -z "$t" ]; then
  echo "- CLOUDFLARE_TUNNEL_TOKEN 是空的：用 --profile own-tunnel 啟動就一定要填(cloudflared 會一直報 \"requires the ID or name of the tunnel\")"
elif [ "${t:0:4}" != "eyJh" ]; then
  echo "✗ CLOUDFLARE_TUNNEL_TOKEN 開頭不是 eyJh：可能把整行指令都貼進去了，只能留 --token 後面那一串"; bad=1
elif [ "${#t}" -lt 150 ]; then
  echo "✗ CLOUDFLARE_TUNNEL_TOKEN 長度只有 ${#t}，通常 170 以上，可能貼到一半"; bad=1
else
  echo "✓ CLOUDFLARE_TUNNEL_TOKEN：長度 ${#t}"
fi

# 權限：.env 只有自己能讀
perm=$(stat -c '%a' .env 2>/dev/null)
if [ -n "$perm" ] && [ "$perm" != "600" ]; then
  echo "! .env 權限是 $perm，建議 chmod 600 .env"
fi

[ "$bad" -eq 0 ] && echo "檢查通過" || { echo "有問題，請修正後再啟動"; exit 1; }
