#!/bin/bash
# Build and (re)start calm-server on Tower (Unraid) with plain `docker run`,
# because Unraid has no `docker compose`. Run ON TOWER; deploy/push-to-tower.sh
# copies the source over and runs this for you.
#
# Layout under /mnt/user/appdata/calm:
#   app/       the source this script builds from (replaced on every deploy)
#   assets/    Calm Notes attachments, owned by uid 10001 (the container's user)
#   .env       secrets, made on first run: POSTGRES_PASSWORD, CALM_PAIRING_CODE (chmod 600)
#   postgres/  the Postgres 17 data
#   backups/   nightly pg_dump files, 14 days kept
#
# Containers (network calm-net, restart unless-stopped):
#   calm-db      postgres:17, not published on any host port
#   calm-server  the API, published only on Tower's 127.0.0.1:8787
#   calm-backup  nightly pg_dump at 03:00
# Tailscale then publishes 127.0.0.1:8787 to the tailnet only, over HTTPS:
#   https://<tower's tailscale name>:8787
# (443 is taken by Unraid's own web UI.) Nothing is reachable from the LAN.
set -euo pipefail

BASE=/mnt/user/appdata/calm
ENV_FILE="$BASE/.env"
IMAGE=calm-server:latest
NET=calm-net
PORT=8787

mkdir -p "$BASE/postgres" "$BASE/backups"
chmod 700 "$BASE/backups"
# Calm Notes attachments (images, files). The container runs as uid 10001, so it must own them.
mkdir -p "$BASE/assets"
chown 10001 "$BASE/assets"

if [[ ! -f "$ENV_FILE" ]]; then
  echo "First run: making secrets in $ENV_FILE"
  umask 077
  # Read a fixed amount of randomness so no pipe stage is cut off early (set -o pipefail).
  pw=$(head -c 4096 /dev/urandom | tr -dc 'A-Za-z0-9' | cut -c1-40)
  code=$(head -c 4096 /dev/urandom | tr -dc 'ABCDEFGHJKMNPQRSTUVWXYZ23456789' | cut -c1-8)
  cat >"$ENV_FILE" <<EOF
# calm-server secrets on Tower. Keep private.
POSTGRES_PASSWORD=$pw
# Devices send this once to pair (Settings -> Sync in each app).
CALM_PAIRING_CODE=$code
# Calm Time's home timezone (used when an entry doesn't name one) and the containers' clock.
CALM_TIMEZONE=Australia/Adelaide
TZ=Australia/Adelaide
EOF
  chmod 600 "$ENV_FILE"
fi
set -a; . "$ENV_FILE"; set +a

echo "Building $IMAGE"
docker build -q -t "$IMAGE" "$BASE/app" >/dev/null

docker network inspect "$NET" >/dev/null 2>&1 || docker network create "$NET" >/dev/null

if ! docker container inspect calm-db >/dev/null 2>&1; then
  echo "Creating calm-db"
  docker run -d --name calm-db --network "$NET" --restart unless-stopped \
    -e POSTGRES_USER=calm -e POSTGRES_DB=calm -e POSTGRES_PASSWORD="$POSTGRES_PASSWORD" -e TZ="$TZ" \
    -v "$BASE/postgres:/var/lib/postgresql/data" \
    --health-cmd "pg_isready -U calm -d calm" --health-interval 10s \
    postgres:17 >/dev/null
fi
docker start calm-db >/dev/null
for _ in $(seq 1 60); do
  docker exec calm-db pg_isready -U calm -d calm >/dev/null 2>&1 && break
  sleep 1
done
docker exec calm-db pg_isready -U calm -d calm >/dev/null || { echo "calm-db did not become ready" >&2; exit 1; }

echo "Starting calm-server"
docker rm -f calm-server >/dev/null 2>&1 || true
docker run -d --name calm-server --network "$NET" --restart unless-stopped \
  -e CALM_PAIRING_CODE="$CALM_PAIRING_CODE" \
  -e CALM_DATABASE_URL="postgresql+psycopg://calm:${POSTGRES_PASSWORD}@calm-db:5432/calm" \
  -e CALM_TIMEZONE="$CALM_TIMEZONE" -e TZ="$TZ" \
  -e CALM_ASSETS_DIR=/assets -v "$BASE/assets:/assets" \
  -p "127.0.0.1:$PORT:$PORT" \
  "$IMAGE" >/dev/null

echo "Starting calm-backup"
docker rm -f calm-backup >/dev/null 2>&1 || true
docker run -d --name calm-backup --network "$NET" --restart unless-stopped \
  -e PGHOST=calm-db -e PGUSER=calm -e PGDATABASE=calm -e PGPASSWORD="$POSTGRES_PASSWORD" \
  -e BACKUP_KEEP_DAYS=14 -e TZ="$TZ" \
  -v "$BASE/backups:/backups" -v "$BASE/app/deploy/backup.sh:/backup.sh:ro" \
  --entrypoint /bin/sh postgres:17 /backup.sh >/dev/null

for _ in $(seq 1 30); do
  curl -fsS "http://127.0.0.1:$PORT/v1/health" >/dev/null 2>&1 && break
  sleep 1
done
curl -fsS "http://127.0.0.1:$PORT/v1/health" >/dev/null || { docker logs --tail 30 calm-server >&2; exit 1; }

tailscale serve --bg --https="$PORT" "http://127.0.0.1:$PORT" >/dev/null
name=$(tailscale status --self --json | sed -n 's/.*"DNSName": "\([^"]*\)\.".*/\1/p' | head -n1)
echo "calm-server is up: https://$name:$PORT  (health: /v1/health)"
