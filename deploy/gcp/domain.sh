#!/usr/bin/env bash
# Your own domain for PG Control: one HTTPS address for the web app and the API.
#
#   PROJECT_ID=... DOMAIN=app.example.in ./deploy/gcp/domain.sh
#
# Creates a global HTTPS load balancer with a Google-managed certificate:
#   /api/*, /internal/*, /actuator/*  -> API service (Cloud Run)
#   everything else                    -> web app service (Cloud Run)
# plus Cloud Armor (login rate limit, SQL-injection and XSS rules), and then makes
# both Cloud Run services reachable only through the load balancer.
#
# After it prints the IP: add an A record  app.example.in -> <IP>  at your DNS provider.
# The certificate turns ACTIVE 15-60 minutes after DNS points at the IP.
set -euo pipefail
: "${PROJECT_ID:?Set PROJECT_ID}"
: "${DOMAIN:?Set DOMAIN, e.g. DOMAIN=app.example.in}"
REGION=${REGION:-asia-south1}
API_SERVICE=${API_SERVICE:-pgcontrol-api}
WEB_SERVICE=${WEB_SERVICE:-pgcontrol-web}
N=pgcontrol
BS="https://www.googleapis.com/compute/v1/projects/${PROJECT_ID}/global/backendServices"
gcloud config set project "$PROJECT_ID" >/dev/null
exists() { "$@" >/dev/null 2>&1; }

exists gcloud compute addresses describe $N-ip --global || gcloud compute addresses create $N-ip --global --ip-version=IPV4
IP=$(gcloud compute addresses describe $N-ip --global --format='value(address)')

# one serverless NEG + backend service per Cloud Run service
for pair in "api:${API_SERVICE}" "web:${WEB_SERVICE}"; do
  kind=${pair%%:*}; svc=${pair#*:}
  exists gcloud compute network-endpoint-groups describe "$N-$kind-neg" --region="$REGION" \
    || gcloud compute network-endpoint-groups create "$N-$kind-neg" --region="$REGION" --network-endpoint-type=serverless --cloud-run-service="$svc"
  if ! exists gcloud compute backend-services describe "$N-$kind-backend" --global; then
    gcloud compute backend-services create "$N-$kind-backend" --global --load-balancing-scheme=EXTERNAL_MANAGED
    gcloud compute backend-services add-backend "$N-$kind-backend" --global --network-endpoint-group="$N-$kind-neg" --network-endpoint-group-region="$REGION"
  fi
done

# Cloud Armor: throttle login/magic-link endpoints per client IP, block common attacks
if ! exists gcloud compute security-policies describe $N-armor; then
  gcloud compute security-policies create $N-armor --description="PG Control edge protection"
  gcloud compute security-policies rules create 1000 --security-policy=$N-armor \
    --expression="request.path.startsWith('/api/auth/')" \
    --action=throttle --rate-limit-threshold-count=20 --rate-limit-threshold-interval-sec=60 \
    --conform-action=allow --exceed-action=deny-429 --enforce-on-key=IP
  gcloud compute security-policies rules create 2000 --security-policy=$N-armor \
    --expression="evaluatePreconfiguredWaf('sqli-v33-stable', {'sensitivity': 1}) || evaluatePreconfiguredWaf('xss-v33-stable', {'sensitivity': 1})" \
    --action=deny-403
fi
gcloud compute backend-services update $N-api-backend --global --security-policy=$N-armor

# path routing: API paths to the API, the rest to the web app (imported, so re-runs update it)
gcloud compute url-maps import $N-lb --global --quiet --source=/dev/stdin <<EOF
name: $N-lb
defaultService: ${BS}/$N-web-backend
hostRules:
  - hosts: ["*"]
    pathMatcher: main
pathMatchers:
  - name: main
    defaultService: ${BS}/$N-web-backend
    pathRules:
      - paths: ["/api/*", "/internal/*", "/actuator/*"]
        service: ${BS}/$N-api-backend
EOF

exists gcloud compute ssl-certificates describe $N-cert --global \
  || gcloud compute ssl-certificates create $N-cert --domains="$DOMAIN" --global
exists gcloud compute target-https-proxies describe $N-https --global \
  || gcloud compute target-https-proxies create $N-https --url-map=$N-lb --ssl-certificates=$N-cert --global
exists gcloud compute forwarding-rules describe $N-fr --global \
  || gcloud compute forwarding-rules create $N-fr --global --load-balancing-scheme=EXTERNAL_MANAGED \
       --address=$N-ip --target-https-proxy=$N-https --ports=443

# HTTP -> HTTPS redirect
if ! exists gcloud compute url-maps describe $N-redirect --global; then
  gcloud compute url-maps import $N-redirect --global --quiet --source=/dev/stdin <<EOF
name: $N-redirect
defaultUrlRedirect:
  httpsRedirect: true
  redirectResponseCode: MOVED_PERMANENTLY_DEFAULT
EOF
  gcloud compute target-http-proxies create $N-http --url-map=$N-redirect --global
  gcloud compute forwarding-rules create $N-fr-http --global --load-balancing-scheme=EXTERNAL_MANAGED \
    --address=$N-ip --target-http-proxy=$N-http --ports=80
fi

# Only the load balancer may reach Cloud Run; the web app calls the API on the same origin.
gcloud run services update "$API_SERVICE" --region="$REGION" --ingress=internal-and-cloud-load-balancing \
  --update-env-vars="APP_PUBLIC_BASE_URL=https://${DOMAIN},APP_CORS_ORIGINS=https://${DOMAIN}" --quiet
gcloud run services update "$WEB_SERVICE" --region="$REGION" --ingress=internal-and-cloud-load-balancing \
  --update-env-vars="API_URL=" --quiet

# Re-point the nightly job at the domain (the run.app URL is now internal-only)
JOBS_TOKEN=$(gcloud secrets versions access latest --secret=pgcontrol-jobs-token)
gcloud scheduler jobs delete pgcontrol-invoices --location="$REGION" --quiet >/dev/null 2>&1 || true
gcloud scheduler jobs create http pgcontrol-invoices --location="$REGION" --schedule="5 0 * * *" --time-zone="Asia/Kolkata" \
  --uri="https://${DOMAIN}/internal/jobs/generate-invoices" --http-method=POST --headers="X-Jobs-Token=${JOBS_TOKEN}" \
  --attempt-deadline=120s --max-retry-attempts=3 --quiet >/dev/null

cat <<EOF

Load balancer IP: ${IP}
1. At your DNS provider add:   A   ${DOMAIN}   ${IP}
2. Wait for the certificate:   gcloud compute ssl-certificates describe ${N}-cert --global --format='value(managed.status)'   (ACTIVE)
3. Open https://${DOMAIN} on your phone.
4. From now on deploy with:    DOMAIN=${DOMAIN} PROJECT_ID=${PROJECT_ID} ./deploy/gcp/deploy.sh
   and run support tasks with:  DOMAIN=${DOMAIN} PROJECT_ID=${PROJECT_ID} ./deploy/gcp/ops.sh help
EOF
