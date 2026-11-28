#!/usr/bin/env bash
# =============================================================================
# PG Control -> Google Cloud: two Cloud Run services (API + web app) and
# Cloud SQL PostgreSQL 16, all in Mumbai.
#
# Run from Google Cloud Shell, in the unzipped project folder:
#     PROJECT_ID=your-project-id ./deploy/gcp/deploy.sh
#
# Safe to re-run: it creates what is missing, keeps what exists (secrets are never
# rotated), builds a new image and rolls out a new revision. Re-run it to deploy
# a new version.
#
# Optional settings (environment variables):
#   REGION=asia-south1        data stays in India (Mumbai)
#   DOMAIN=app.example.in     public domain (then run deploy/gcp/domain.sh once)
#   CORS_ORIGINS=https://...  web app origin(s), comma-separated
#   DB_TIER=db-custom-1-3840  Cloud SQL size (1 vCPU / 3.75 GB). Bigger: db-custom-2-7680
#   DB_HA=zonal               set to "regional" for a standby replica in another zone
#   BUILD=prebuilt            prebuilt = the tested backend jar and web build in */dist; source = build both from source
#   MIN_INSTANCES=1 MAX_INSTANCES=4
# =============================================================================
set -euo pipefail
cd "$(dirname "$0")/../.."

: "${PROJECT_ID:?Set PROJECT_ID, e.g. PROJECT_ID=my-project ./deploy/gcp/deploy.sh}"
REGION=${REGION:-asia-south1}
API_SERVICE=${API_SERVICE:-pgcontrol-api}
WEB_SERVICE=${WEB_SERVICE:-pgcontrol-web}
DB_INSTANCE=${DB_INSTANCE:-pgcontrol-db}
DB_TIER=${DB_TIER:-db-custom-1-3840}
DB_HA=${DB_HA:-zonal}
NETWORK=${NETWORK:-default}
SUBNET=${SUBNET:-default}
PSA_RANGE=${PSA_RANGE:-pgcontrol-psa-range}
REPO=${REPO:-pgcontrol}
BUCKET=${BUCKET:-${PROJECT_ID}-pgcontrol-uploads}
RUN_SA_NAME=${RUN_SA_NAME:-pgcontrol-run}
WEB_SA_NAME=${WEB_SA_NAME:-pgcontrol-web}
MIN_INSTANCES=${MIN_INSTANCES:-1}
MAX_INSTANCES=${MAX_INSTANCES:-4}
CPU=${CPU:-2}
MEMORY=${MEMORY:-2Gi}
DB_POOL_SIZE=${DB_POOL_SIZE:-15}
DOMAIN=${DOMAIN:-}
CORS_ORIGINS=${CORS_ORIGINS:-}
BUILD=${BUILD:-prebuilt}
VERSION=${VERSION:-1.0.0-$(date +%Y%m%d-%H%M%S)}
INGRESS=${INGRESS:-}

RUN_SA="${RUN_SA_NAME}@${PROJECT_ID}.iam.gserviceaccount.com"
WEB_SA="${WEB_SA_NAME}@${PROJECT_ID}.iam.gserviceaccount.com"
API_IMAGE="${REGION}-docker.pkg.dev/${PROJECT_ID}/${REPO}/api:${VERSION}"
WEB_IMAGE="${REGION}-docker.pkg.dev/${PROJECT_ID}/${REPO}/web:${VERSION}"
JAR="backend/dist/pg-control-1.0.0.jar"

log()  { printf '\n\033[1;32m==> %s\033[0m\n' "$*"; }
warn() { printf '\033[1;33m!!  %s\033[0m\n' "$*"; }
die()  { printf '\033[1;31mxx  %s\033[0m\n' "$*"; exit 1; }
exists() { "$@" >/dev/null 2>&1; }
rand() { openssl rand -base64 "$1" | tr -d '\n'; }
rand_url() { openssl rand -base64 "$1" | tr -d '\n=' | tr '+/' '-_'; }

for tool in gcloud openssl envsubst python3 curl; do command -v "$tool" >/dev/null || die "$tool is required (Cloud Shell has all of these)"; done

log "Project ${PROJECT_ID}, region ${REGION}"
gcloud config set project "$PROJECT_ID" >/dev/null
PROJECT_NUMBER=$(gcloud projects describe "$PROJECT_ID" --format='value(projectNumber)')

log "Enabling APIs (first run takes a minute)"
gcloud services enable run.googleapis.com sqladmin.googleapis.com artifactregistry.googleapis.com \
  cloudbuild.googleapis.com secretmanager.googleapis.com servicenetworking.googleapis.com \
  cloudscheduler.googleapis.com compute.googleapis.com storage.googleapis.com --quiet

# ---------------------------------------------------------------- network
log "Network: ${NETWORK}/${SUBNET} with private services access for Cloud SQL"
exists gcloud compute networks describe "$NETWORK" \
  || die "VPC network '${NETWORK}' not found. Create it (gcloud compute networks create ${NETWORK} --subnet-mode=auto) or set NETWORK=..."
exists gcloud compute networks subnets describe "$SUBNET" --region "$REGION" \
  || die "Subnet '${SUBNET}' not found in ${REGION}. Set SUBNET=... to a subnet in that region."
if ! exists gcloud compute addresses describe "$PSA_RANGE" --global; then
  gcloud compute addresses create "$PSA_RANGE" --global --purpose=VPC_PEERING --prefix-length=20 --network="$NETWORK" --quiet
fi
EXISTING_RANGES=$(gcloud services vpc-peerings list --network="$NETWORK" --service=servicenetworking.googleapis.com \
  --format='value(reservedPeeringRanges)' 2>/dev/null | tr ';' ',' | tr -d ' ')
if [ -z "$EXISTING_RANGES" ]; then
  gcloud services vpc-peerings connect --service=servicenetworking.googleapis.com --ranges="$PSA_RANGE" --network="$NETWORK" --quiet
elif [[ ",$EXISTING_RANGES," != *",$PSA_RANGE,"* ]]; then
  gcloud services vpc-peerings update --service=servicenetworking.googleapis.com --ranges="${EXISTING_RANGES},${PSA_RANGE}" --network="$NETWORK" --force --quiet
fi

# ---------------------------------------------------------------- secrets
ensure_secret() { # name value-generator
  local name=$1 gen=$2
  if ! exists gcloud secrets describe "$name"; then
    $gen | gcloud secrets create "$name" --replication-policy=automatic --data-file=- --quiet >/dev/null
    echo "   created secret ${name}"
  else
    echo "   kept existing secret ${name}"
  fi
}
log "Secrets (generated once, never rotated by this script)"
ensure_secret pgcontrol-db-password "rand_url 24"
ensure_secret pgcontrol-jwt-secret  "rand 48"
ensure_secret pgcontrol-id-key      "rand 32"
ensure_secret pgcontrol-jobs-token  "rand_url 32"
ensure_secret pgcontrol-admin-token "rand_url 32"
DB_PASSWORD=$(gcloud secrets versions access latest --secret=pgcontrol-db-password)

# ---------------------------------------------------------------- Cloud SQL
if ! exists gcloud sql instances describe "$DB_INSTANCE"; then
  log "Creating Cloud SQL PostgreSQL 16 '${DB_INSTANCE}' (${DB_TIER}, private IP only). This takes 5-15 minutes."
  gcloud sql instances create "$DB_INSTANCE" \
    --database-version=POSTGRES_16 --edition=ENTERPRISE --tier="$DB_TIER" --region="$REGION" \
    --network="projects/${PROJECT_ID}/global/networks/${NETWORK}" --no-assign-ip \
    --storage-type=SSD --storage-size=20 --storage-auto-increase \
    --availability-type="$DB_HA" \
    --backup-start-time=20:30 --retained-backups-count=14 \
    --enable-point-in-time-recovery --retained-transaction-log-days=7 \
    --maintenance-window-day=SUN --maintenance-window-hour=21 \
    --database-flags=max_connections=100 \
    --deletion-protection --quiet
else
  log "Cloud SQL instance '${DB_INSTANCE}' exists"
fi
exists gcloud sql databases describe pgcontrol --instance="$DB_INSTANCE" \
  || gcloud sql databases create pgcontrol --instance="$DB_INSTANCE" --quiet
if exists gcloud sql users describe pgcontrol --instance="$DB_INSTANCE"; then
  gcloud sql users set-password pgcontrol --instance="$DB_INSTANCE" --password="$DB_PASSWORD" --quiet >/dev/null
else
  gcloud sql users create pgcontrol --instance="$DB_INSTANCE" --password="$DB_PASSWORD" --quiet
fi
DB_IP=$(gcloud sql instances describe "$DB_INSTANCE" --format=json \
  | python3 -c "import json,sys; print(next(a['ipAddress'] for a in json.load(sys.stdin)['ipAddresses'] if a['type']=='PRIVATE'))")
echo "   database private IP ${DB_IP}"

# ---------------------------------------------------------------- storage, identity, registry
log "Uploads bucket gs://${BUCKET} (private)"
exists gcloud storage buckets describe "gs://${BUCKET}" \
  || gcloud storage buckets create "gs://${BUCKET}" --location="$REGION" --uniform-bucket-level-access --public-access-prevention --quiet

log "Service accounts ${RUN_SA} (API) and ${WEB_SA} (web, no permissions)"
exists gcloud iam service-accounts describe "$RUN_SA" \
  || gcloud iam service-accounts create "$RUN_SA_NAME" --display-name="PG Control API" --quiet
exists gcloud iam service-accounts describe "$WEB_SA" \
  || gcloud iam service-accounts create "$WEB_SA_NAME" --display-name="PG Control web app" --quiet
for s in pgcontrol-db-password pgcontrol-jwt-secret pgcontrol-id-key pgcontrol-jobs-token pgcontrol-admin-token; do
  gcloud secrets add-iam-policy-binding "$s" --member="serviceAccount:${RUN_SA}" --role=roles/secretmanager.secretAccessor --quiet >/dev/null
done
gcloud storage buckets add-iam-policy-binding "gs://${BUCKET}" --member="serviceAccount:${RUN_SA}" --role=roles/storage.objectUser --quiet >/dev/null

exists gcloud artifacts repositories describe "$REPO" --location="$REGION" \
  || gcloud artifacts repositories create "$REPO" --repository-format=docker --location="$REGION" --quiet

# ---------------------------------------------------------------- images
build_push() { # image context
  local image=$1 ctx=$2
  if docker info >/dev/null 2>&1; then
    gcloud auth configure-docker "${REGION}-docker.pkg.dev" --quiet >/dev/null
    docker build -t "$image" "$ctx"
    docker push "$image"
  else
    # Cloud Build's default service account needs to push to Artifact Registry
    gcloud projects add-iam-policy-binding "$PROJECT_ID" --member="serviceAccount:${PROJECT_NUMBER}-compute@developer.gserviceaccount.com" \
      --role=roles/artifactregistry.writer --condition=None --quiet >/dev/null || true
    gcloud builds submit "$ctx" --tag "$image" --region="$REGION" --quiet
  fi
}
log "Building images (${BUILD}): ${API_IMAGE} and ${WEB_IMAGE}"
API_CTX=$(mktemp -d); WEB_CTX=$(mktemp -d)
if [ "$BUILD" = "prebuilt" ]; then
  [ -f "$JAR" ] || die "$JAR not found. Use BUILD=source to build from source."
  (cd backend/dist && sha256sum -c pg-control-1.0.0.jar.sha256 >/dev/null) || die "backend jar checksum mismatch"
  [ -f frontend/dist/index.html ] || die "frontend/dist not found. Use BUILD=source to build from source."
  mkdir -p "$API_CTX/dist" && cp "$JAR" "$API_CTX/dist/" && cp backend/Dockerfile.prebuilt "$API_CTX/Dockerfile"
  cp -r frontend/dist frontend/docker "$WEB_CTX/" && cp frontend/Dockerfile.prebuilt "$WEB_CTX/Dockerfile"
else
  cp -r backend/. "$API_CTX/" && rm -rf "$API_CTX/dist" "$API_CTX/target"
  (cd frontend && tar --exclude=node_modules --exclude=dist --exclude=e2e/screenshots -cf - .) | (cd "$WEB_CTX" && tar -xf -)
fi
build_push "$API_IMAGE" "$API_CTX"
build_push "$WEB_IMAGE" "$WEB_CTX"

# ---------------------------------------------------------------- deploy
# API first (Flyway migrates the database on start), then the web app pointed at it,
# then the API again so WhatsApp links and CORS use the web app's address.
render_and_apply() { # template
  export API_SERVICE WEB_SERVICE REGION INGRESS MIN_INSTANCES MAX_INSTANCES NETWORK SUBNET RUN_SA WEB_SA API_IMAGE WEB_IMAGE CPU MEMORY DB_IP DB_POOL_SIZE PUBLIC_URL CORS_ORIGINS BUCKET WEB_API_URL
  local out; out=$(mktemp --suffix=.yaml)
  envsubst '${API_SERVICE} ${WEB_SERVICE} ${REGION} ${INGRESS} ${MIN_INSTANCES} ${MAX_INSTANCES} ${NETWORK} ${SUBNET} ${RUN_SA} ${WEB_SA} ${API_IMAGE} ${WEB_IMAGE} ${CPU} ${MEMORY} ${DB_IP} ${DB_POOL_SIZE} ${PUBLIC_URL} ${CORS_ORIGINS} ${BUCKET} ${WEB_API_URL}' \
    < "deploy/gcp/$1" > "$out"
  gcloud run services replace "$out" --region="$REGION" --quiet
}
url_of() { gcloud run services describe "$1" --region="$REGION" --format='value(status.url)' 2>/dev/null || true; }

# With a domain and the load balancer from domain.sh, everything is same-origin behind it.
if [ -z "$INGRESS" ]; then
  if [ -n "$DOMAIN" ] && exists gcloud compute forwarding-rules describe pgcontrol-fr --global; then
    INGRESS=internal-and-cloud-load-balancing
  else
    INGRESS=all
  fi
fi
CORS_FROM_USER=$CORS_ORIGINS
if [ -n "$DOMAIN" ]; then
  PUBLIC_URL="https://${DOMAIN}"; WEB_API_URL=""          # same origin through the load balancer
else
  PUBLIC_URL=$(url_of "$WEB_SERVICE"); [ -n "$PUBLIC_URL" ] || PUBLIC_URL="https://pending.invalid"
  WEB_API_URL=$(url_of "$API_SERVICE")
fi
[ -n "$CORS_ORIGINS" ] || CORS_ORIGINS="$PUBLIC_URL"

log "Deploying API service ${API_SERVICE}"
render_and_apply api.service.yaml.tpl
API_URL=$(url_of "$API_SERVICE")
[ -n "$DOMAIN" ] || WEB_API_URL="$API_URL"

log "Deploying web app service ${WEB_SERVICE}"
render_and_apply web.service.yaml.tpl
WEB_URL=$(url_of "$WEB_SERVICE")

if [ -z "$DOMAIN" ] && [ "$PUBLIC_URL" != "$WEB_URL" ]; then
  PUBLIC_URL="$WEB_URL"
  [ -n "$CORS_FROM_USER" ] || CORS_ORIGINS="$WEB_URL"
  log "Pointing API links and CORS at ${WEB_URL}"
  render_and_apply api.service.yaml.tpl
fi

log "Allowing public access (the app does its own login)"
for svc in "$API_SERVICE" "$WEB_SERVICE"; do
  gcloud run services add-iam-policy-binding "$svc" --region="$REGION" --member=allUsers --role=roles/run.invoker --quiet >/dev/null \
    || warn "Could not allow public access to ${svc} (an organisation policy may block allUsers). Ask your GCP admin, or use domain.sh."
done

# Address used by the scheduler and smoke test
if [ "$INGRESS" = "all" ]; then URL="$API_URL"; WEB_CHECK="$WEB_URL"; else URL="https://${DOMAIN}"; WEB_CHECK="https://${DOMAIN}"; fi

# ---------------------------------------------------------------- scheduler
log "Cloud Scheduler: nightly invoice run at 00:05 IST"
JOBS_TOKEN=$(gcloud secrets versions access latest --secret=pgcontrol-jobs-token)
exists gcloud scheduler jobs describe pgcontrol-invoices --location="$REGION" \
  && gcloud scheduler jobs delete pgcontrol-invoices --location="$REGION" --quiet >/dev/null
gcloud scheduler jobs create http pgcontrol-invoices --location="$REGION" \
  --schedule="5 0 * * *" --time-zone="Asia/Kolkata" \
  --uri="${URL}/internal/jobs/generate-invoices" --http-method=POST \
  --headers="X-Jobs-Token=${JOBS_TOKEN}" --attempt-deadline=120s --max-retry-attempts=3 --quiet >/dev/null

# ---------------------------------------------------------------- smoke test
log "Smoke test"
for i in $(seq 1 30); do
  if curl -fsS "${URL}/actuator/health/readiness" | grep -q UP; then echo "   health: UP"; break; fi
  [ "$i" = 30 ] && die "API did not become healthy. Logs: gcloud run services logs read ${API_SERVICE} --region ${REGION} --limit 100"
  sleep 5
done
code=$(curl -s -o /dev/null -w '%{http_code}' "${URL}/api/properties")
[ "$code" = "401" ] && echo "   auth guard: OK (401 without token)" || warn "expected 401 from /api/properties, got ${code}"
if curl -fsS "${WEB_CHECK}/" | grep -q "PG Control"; then echo "   web app: OK"; else warn "web app did not answer at ${WEB_CHECK}"; fi
curl -fsS "${WEB_CHECK}/config.js" | sed 's/^/   /' || true

cat <<EOF

=============================================================================
 PG Control is live
   Open the app: ${PUBLIC_URL}
   API:          ${URL}
   Images:       ${API_IMAGE}
                 ${WEB_IMAGE}
   Database:     Cloud SQL ${DB_INSTANCE} (private IP ${DB_IP}), daily backups + point-in-time recovery
   Uploads:      gs://${BUCKET}

 Open ${PUBLIC_URL} on your phone and tap "New here? Set up your PG".
 Optional demo data:  API=${URL} python3 tools/seed_demo.py

 Next:
   - Custom domain + HTTPS + Cloud Armor:  DOMAIN=app.example.in ./deploy/gcp/domain.sh
   - Support tasks (owner PIN reset, rollback, backups): ./deploy/gcp/ops.sh help
   - Back up the secret 'pgcontrol-id-key' somewhere safe offline.
=============================================================================
EOF
