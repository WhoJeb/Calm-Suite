#!/bin/sh
# Nightly pg_dump at ~03:00 (container local time), keeping 14 days.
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
  file="/backups/calm-$(date +%Y-%m-%d_%H%M).dump"
  if pg_dump -Fc -f "$file.part" && mv "$file.part" "$file"; then
    echo "backup ok: $file"
  else
    echo "backup FAILED" >&2
    rm -f "$file.part"
  fi
  find /backups -name 'calm-*.dump' -mtime +"$KEEP_DAYS" -delete
done
