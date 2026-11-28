#!/bin/sh
# Runtime configuration for the static web app.
#   PORT          port to listen on (Cloud Run sets 8080)
#   API_URL       public API base URL; empty = same origin (behind a load balancer or API_UPSTREAM)
#   API_UPSTREAM  optional, e.g. http://app:8080 — nginx then proxies /api and /internal to it (office PC / compose)
set -eu
PORT="${PORT:-8080}"
ROOT=/usr/share/nginx/html
# JSON-escape API_URL into config.js
api=$(printf '%s' "${API_URL:-}" | sed 's/\\/\\\\/g; s/"/\\"/g')
printf 'window.__PGC_CONFIG__ = { apiUrl: "%s" };\n' "$api" > "$ROOT/config.js"

PROXY=""
if [ -n "${API_UPSTREAM:-}" ]; then
  PROXY="location ~ ^/(api|internal)/ { proxy_pass ${API_UPSTREAM}; proxy_set_header Host \$http_host; proxy_set_header X-Forwarded-Host \$http_host; proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for; proxy_set_header X-Forwarded-Proto \$scheme; client_max_body_size 6m; proxy_read_timeout 60s; }"
fi
awk -v port="$PORT" -v proxy="$PROXY" '{ gsub(/__PORT__/, port); gsub(/__API_PROXY__/, proxy); print }' \
  /etc/nginx/pgc.conf.tpl > /etc/nginx/conf.d/default.conf
exec nginx -g 'daemon off;'
