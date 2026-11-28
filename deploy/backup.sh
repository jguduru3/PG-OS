#!/bin/bash
# Nightly pg_dump at 02:30 IST, keeps 14 days. Restore:
#   gunzip -c backups/pgcontrol-YYYYMMDD.sql.gz | docker compose exec -T db psql -U pgcontrol -d pgcontrol
set -u
while true; do
  now=$(date +%H%M)
  if [ "$now" = "0230" ]; then
    f=/backups/pgcontrol-$(date +%Y%m%d).sql.gz
    pg_dump -h db -U pgcontrol pgcontrol | gzip > "$f.tmp" && mv "$f.tmp" "$f" && echo "backup ok $f"
    find /backups -name 'pgcontrol-*.sql.gz' -mtime +14 -delete
    sleep 61
  fi
  sleep 30
done
