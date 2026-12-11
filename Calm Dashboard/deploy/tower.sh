#!/bin/bash
# Build and (re)start Calm Dashboard on Tower (Unraid) with plain `docker run`,
# because Unraid has no `docker compose`. Run ON TOWER; deploy/push-to-tower.sh
# copies the source over and runs this for you. Needs calm-server's stack
# (calm-db, calm-server, network calm-net) to be up: deploy that first.
#
# Layout under /mnt/user/appdata/calm-dashboard:
#   app/   the source this script builds from (replaced on every deploy)
#   .env   secrets, made on first run (chmod 600):
#            DASHBOARD_DB_PASSWORD  the calm_dashboard login in calm-db
#            CALM_SERVER_TOKEN      the dashboard's own calm-server device token
#
# Database: its own database `calm_dashboard` (owner: login `calm_dashboard`)
# inside the existing calm-db. calm-backup dumps it nightly with the others.
#
# Container (network calm-net, restart unless-stopped):
#   calm-dashboard  published only on Tower's 127.0.0.1:8788
# Tailscale then publishes it to the tailnet only, over HTTPS:
#   https://<tower's tailscale name>:8788
set -euo pipefail

BASE=/mnt/user/appdata/calm-dashboard
CALM_ENV=/mnt/user/appdata/calm/.env
ENV_FILE="$BASE/.env"
IMAGE=calm-dashboard:latest
NET=calm-net
PORT=8788
DB=calm_dashboard

[[ -f "$CALM_ENV" ]] || { echo "No $CALM_ENV: deploy calm-server first" >&2; exit 1; }
docker container inspect calm-db >/dev/null 2>&1 || { echo "calm-db isn't there: deploy calm-server first" >&2; exit 1; }
docker container inspect calm-server >/dev/null 2>&1 || { echo "calm-server isn't there: deploy it first" >&2; exit 1; }
# calm-server's .env gives TZ (the containers' clock), same as calm-server's.
TZ=$(sed -n 's/^TZ=//p' "$CALM_ENV" | tail -n1)
TZ=${TZ:-Australia/Adelaide}

if [[ ! -f "$ENV_FILE" ]]; then
  echo "First run: making secrets in $ENV_FILE"
  umask 077
  # Read a fixed amount of randomness so no pipe stage is cut off early (set -o pipefail).
  pw=$(head -c 4096 /dev/urandom | tr -dc 'A-Za-z0-9' | cut -c1-40)
  cat >"$ENV_FILE" <<ENVEOF
# Calm Dashboard secrets on Tower. Keep private.
DASHBOARD_DB_PASSWORD=$pw
# The dashboard's calm-server device token (made below with calm-admin).
CALM_SERVER_TOKEN=
ENVEOF
  chmod 600 "$ENV_FILE"
fi
set -a; . "$ENV_FILE"; set +a

if [[ -z "${CALM_SERVER_TOKEN:-}" ]]; then
  echo "Making a calm-server device token for the dashboard"
  token=$(docker exec calm-server /app/.venv/bin/calm-admin add-device --name calm-dashboard | tail -n1)
  [[ -n "$token" ]] || { echo "calm-admin gave no token" >&2; exit 1; }
  sed -i "s/^CALM_SERVER_TOKEN=.*/CALM_SERVER_TOKEN=$token/" "$ENV_FILE"
  CALM_SERVER_TOKEN=$token
fi

echo "Building $IMAGE"
docker build -q -t "$IMAGE" "$BASE/app" >/dev/null

docker start calm-db >/dev/null
for _ in $(seq 1 60); do
  docker exec calm-db pg_isready -U calm -d calm >/dev/null 2>&1 && break
  sleep 1
done
docker exec calm-db pg_isready -U calm -d calm >/dev/null || { echo "calm-db did not become ready" >&2; exit 1; }

# The login and database, if missing. The password is (re)set every run, so
# .env stays the one source of truth. psql variables (:'pw') quote it safely.
psql_calm() { docker exec -i calm-db psql -v ON_ERROR_STOP=1 -qtA -U calm -d calm "$@"; }
if [[ -z "$(psql_calm -c "SELECT 1 FROM pg_roles WHERE rolname = '$DB'")" ]]; then
  echo "Creating login $DB"
  psql_calm -c "CREATE ROLE $DB LOGIN"
fi
psql_calm -v pw="$DASHBOARD_DB_PASSWORD" >/dev/null <<'SQL'
ALTER ROLE calm_dashboard WITH LOGIN PASSWORD :'pw';
SQL
if [[ -z "$(psql_calm -c "SELECT 1 FROM pg_database WHERE datname = '$DB'")" ]]; then
  echo "Creating database $DB"
  psql_calm -c "CREATE DATABASE $DB OWNER $DB"
fi

# Tower's tailnet name, for the address the dashboard is reached at.
name=$(tailscale status --self --json | sed -n 's/.*"DNSName": "\([^"]*\)\.".*/\1/p' | head -n1)
URL="https://$name:$PORT/"

echo "Starting calm-dashboard"
docker rm -f calm-dashboard >/dev/null 2>&1 || true
# The two net.unraid.docker.* labels give the container a WebUI button and an
# icon on Unraid's Docker tab. The icon is served by the dashboard itself, so
# Unraid fetches it over Tower's own loopback and nothing leaves the machine.
docker run -d --name calm-dashboard --network "$NET" --restart unless-stopped \
  --label "net.unraid.docker.webui=$URL" \
  --label "net.unraid.docker.icon=http://127.0.0.1:$PORT/icon.png" \
  -e CALM_SERVER_URL=http://calm-server:8787 \
  -e CALM_SERVER_TOKEN="$CALM_SERVER_TOKEN" \
  -e DASHBOARD_DATABASE_URL="postgresql+psycopg://$DB:${DASHBOARD_DB_PASSWORD}@calm-db:5432/$DB" \
  -e TZ="$TZ" \
  -p "127.0.0.1:$PORT:$PORT" \
  "$IMAGE" >/dev/null

for _ in $(seq 1 30); do
  curl -fsS "http://127.0.0.1:$PORT/api/health" >/dev/null 2>&1 && break
  sleep 1
done
curl -fsS "http://127.0.0.1:$PORT/api/health" >/dev/null || { docker logs --tail 30 calm-dashboard >&2; exit 1; }

tailscale serve --bg --https="$PORT" "http://127.0.0.1:$PORT" >/dev/null
echo "Calm Dashboard is up: $URL  (health: /api/health)"
if ! docker exec calm-backup grep -q 'pg_database' /backup.sh 2>/dev/null; then
  echo "Note: calm-backup still runs the old backup.sh (calm only). Redeploy calm-server" \
       "(calm-server/deploy/push-to-tower.sh) so the nightly dump includes $DB." >&2
fi
