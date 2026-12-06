#!/bin/sh
# 沒設定密碼時自動產生，並印在 log 裡，讓「docker compose up」不用先準備任何設定就能登入。
# 公開部署請自行在環境變數設定 DEMO_CASHIER_PASSWORD／DEMO_ADMIN_PASSWORD。
set -e
gen() { tr -dc 'A-Za-z0-9' < /dev/urandom | head -c 16; }
if [ -z "$DEMO_CASHIER_PASSWORD" ] || [ -z "$DEMO_ADMIN_PASSWORD" ]; then
  # 存在資料目錄，重啟容器後密碼不變
  secrets=/app/data/.generated-passwords
  if [ ! -f "$secrets" ]; then
    umask 077
    printf 'DEMO_CASHIER_PASSWORD=%s\nDEMO_ADMIN_PASSWORD=%s\n' "$(gen)" "$(gen)" > "$secrets"
  fi
  . "$secrets"
  export DEMO_CASHIER_PASSWORD DEMO_ADMIN_PASSWORD
  echo "=================================================="
  echo " 已自動產生登入密碼（設定環境變數可改用自己的）"
  echo "   收銀員  cashier / $DEMO_CASHIER_PASSWORD"
  echo "   管理者  admin   / $DEMO_ADMIN_PASSWORD"
  echo "=================================================="
fi
exec java -jar /app/app.jar
