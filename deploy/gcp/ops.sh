#!/usr/bin/env bash
# PG Control day-2 operations on GCP.  Usage: PROJECT_ID=... ./deploy/gcp/ops.sh <command> [args]
#
#   status                     service URL, revisions, instance health
#   logs [n]                   last n log lines (default 100)
#   owner-pin-reset <mobile>   owner forgot PIN: prints a one-day set-PIN link (verify the owner first!)
#   run-invoices               run this month's invoice generation now (idempotent)
#   backup-now                 on-demand Cloud SQL backup
#   backups                    list backups
#   revisions                  list revisions
#   rollback <revision>        send 100% of traffic to an earlier revision
#   scale <min> <max>          change instance limits
set -euo pipefail
: "${PROJECT_ID:?Set PROJECT_ID}"
REGION=${REGION:-asia-south1}
SERVICE=${SERVICE:-pgcontrol-api}
DB_INSTANCE=${DB_INSTANCE:-pgcontrol-db}
gcloud config set project "$PROJECT_ID" >/dev/null 2>&1
# With a custom domain (domain.sh) Cloud Run only accepts traffic from the load balancer.
url() { if [ -n "${DOMAIN:-}" ]; then echo "https://${DOMAIN}"; else gcloud run services describe "$SERVICE" --region="$REGION" --format='value(status.url)'; fi; }

case "${1:-help}" in
  status)
    echo "URL: $(url)"
    gcloud run services describe "$SERVICE" --region="$REGION" --format='table(status.conditions[].type, status.conditions[].status)'
    curl -fsS "$(url)/actuator/health/readiness"; echo ;;
  logs)
    gcloud run services logs read "$SERVICE" --region="$REGION" --limit="${2:-100}" ;;
  owner-pin-reset)
    [ -n "${2:-}" ] || { echo "usage: ops.sh owner-pin-reset <10-digit mobile>"; exit 1; }
    TOKEN=$(gcloud secrets versions access latest --secret=pgcontrol-admin-token)
    curl -fsS -X POST "$(url)/internal/admin/owner-pin-reset" -H "X-Admin-Token: ${TOKEN}" \
      -H 'Content-Type: application/json' -d "{\"mobile\":\"$2\"}"; echo ;;
  run-invoices)
    TOKEN=$(gcloud secrets versions access latest --secret=pgcontrol-jobs-token)
    curl -fsS -X POST "$(url)/internal/jobs/generate-invoices" -H "X-Jobs-Token: ${TOKEN}"; echo ;;
  backup-now)
    gcloud sql backups create --instance="$DB_INSTANCE" --description="manual $(date +%F-%H%M)" ;;
  backups)
    gcloud sql backups list --instance="$DB_INSTANCE" --limit=20 ;;
  revisions)
    gcloud run revisions list --service="$SERVICE" --region="$REGION" --limit=10 ;;
  rollback)
    [ -n "${2:-}" ] || { echo "usage: ops.sh rollback <revision-name>  (see: ops.sh revisions)"; exit 1; }
    gcloud run services update-traffic "$SERVICE" --region="$REGION" --to-revisions="$2=100" ;;
  scale)
    gcloud run services update "$SERVICE" --region="$REGION" --min-instances="${2:?min}" --max-instances="${3:?max}" ;;
  *)
    sed -n '2,15p' "$0" ;;
esac
