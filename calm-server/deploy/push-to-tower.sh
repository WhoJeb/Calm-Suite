#!/usr/bin/env bash
# From the Mac: copy calm-server's source to Tower and (re)deploy it there.
# Your data on Tower (database, backups, .env) is never touched by this.
#   deploy/push-to-tower.sh            # default host: root@unraid-server (Tailscale SSH)
#   CALM_TOWER=root@100.91.12.20 deploy/push-to-tower.sh
set -euo pipefail
cd "$(dirname "$0")/.."
HOST="${CALM_TOWER:-root@unraid-server}"

ssh "$HOST" "mkdir -p /mnt/user/appdata/calm/app"
rsync -a --no-owner --no-group --delete \
  --exclude .venv --exclude data --exclude .env --exclude __pycache__ \
  --exclude .pytest_cache --exclude tests \
  ./ "$HOST:/mnt/user/appdata/calm/app/"
ssh "$HOST" 'bash /mnt/user/appdata/calm/app/deploy/tower.sh'
