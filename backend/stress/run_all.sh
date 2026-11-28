#!/bin/bash
# Step-wise stress test of every module, one after another.
# Usage: BASE_URL=http://localhost:8080 ORGS=1000 stress/run_all.sh [module ...]
cd "$(dirname "$0")/.."
export K6_NO_USAGE_REPORT=true
MODULES=${*:-"auth beds tenants rent receipts food expenses requests insights tenantapp mixed"}
mkdir -p stress/results
for m in $MODULES; do
  echo "=== $m ($(date +%T)) ==="
  k6 run -q -e MODULE=$m -e BASE_URL=${BASE_URL:-http://localhost:8080} -e ORGS=${ORGS:-1000} \
     -e STEPS=${STEPS:-10,25,50,100} -e STEP_SECONDS=${STEP_SECONDS:-30} stress/k6/modules.js 2>&1 | grep -v "^Picked up"
done
