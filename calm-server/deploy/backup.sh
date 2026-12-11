#!/bin/sh
# Nightly pg_dump of every database in calm-db at ~03:00 (container local time), keeping 14 days.
# Runs inside the postgres:17 image, which already has pg_dump.
set -eu
umask 077  # dumps hold the whole database: owner-only
KEEP_DAYS="${BACKUP_KEEP_DAYS:-14}"
mkdir -p /backups
while true; do
  now=$(date +%s)
  next=$(date -d "tomorrow 03:00" +%s 2>/dev/null || echo $((now + 86400)))
  today=$(date -d "today 03:00" +%s 2>/dev/null || echo 0)
  [ "$today" -gt "$now" ] && next=$today
  sleep $((next - now))
  stamp=$(date +%Y-%m-%d_%H%M)
  # $PGDATABASE (calm) as calm-<stamp>.dump, plus every other database in
  # calm-db (e.g. calm_dashboard) as <name>-<stamp>.dump.
  dbs="$PGDATABASE $(psql -qtA -c "SELECT datname FROM pg_database WHERE NOT datistemplate AND datname NOT IN ('postgres', '$PGDATABASE') ORDER BY 1" || true)"
  for db in $dbs; do
    if [ "$db" = "$PGDATABASE" ]; then file="/backups/calm-$stamp.dump"; else file="/backups/$db-$stamp.dump"; fi
    if pg_dump -Fc -d "$db" -f "$file.part" && mv "$file.part" "$file"; then
      echo "backup ok: $file"
    else
      echo "backup FAILED: $db" >&2
      rm -f "$file.part"
    fi
  done
  find /backups -name '*.dump' -mtime +"$KEEP_DAYS" -delete
done
