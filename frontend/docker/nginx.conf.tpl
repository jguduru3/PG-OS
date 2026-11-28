server {
    listen __PORT__;
    server_name _;
    root /usr/share/nginx/html;

    gzip on;
    gzip_types text/css application/javascript application/json image/svg+xml application/manifest+json;
    server_tokens off;

    # nginx drops server-level add_header in locations that set their own, so every location includes these
    include /etc/nginx/pgc-headers.conf;

    __API_PROXY__

    # hashed build files: cache for a year
    location /assets/ { include /etc/nginx/pgc-headers.conf; add_header Cache-Control "public, max-age=31536000, immutable"; try_files $uri =404; }
    # never cache these, so new releases and runtime config apply immediately
    location = /config.js { include /etc/nginx/pgc-headers.conf; add_header Cache-Control "no-store"; }
    location = /sw.js { include /etc/nginx/pgc-headers.conf; add_header Cache-Control "no-cache"; }
    location = /healthz { access_log off; return 200 "ok\n"; }
    # single-page app: unknown paths serve index.html (/t/<token>, /join, /receipts/<id> ...)
    location / { include /etc/nginx/pgc-headers.conf; add_header Cache-Control "no-cache"; try_files $uri /index.html; }
}
