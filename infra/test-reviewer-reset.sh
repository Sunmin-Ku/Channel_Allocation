#!/usr/bin/env bash
# CI-only disposable PostgreSQL 16 stack. Exercise the same operator command as SSM.
set -euo pipefail
root=$(pwd)
temp=$(mktemp -d)
project=reset-test-${GITHUB_RUN_ID:?CI only}-${GITHUB_RUN_ATTEMPT:?}
export DATABASE_PASSWORD=test-only
cat > "$temp/compose.yml" <<'YAML'
services:
  backend:
    image: eclipse-temurin:21-jre
    volumes:
      - ${RESET_TEST_ROOT}/backend/target/workbench-0.1.0-SNAPSHOT.jar:/test/workbench.jar:ro
      - ${RESET_TEST_ROOT}/data/starter:/app/data:ro
    entrypoint: ["java", "-jar", "/test/workbench.jar"]
YAML
export RESET_TEST_ROOT=$root
stack=(docker compose -p "$project" -f compose.yml -f "$temp/compose.yml")
trap '"${stack[@]}" down -v >&2' EXIT
"${stack[@]}" up -d --no-build --wait db backend
db=$("${stack[@]}" ps -q db)
psql_db() { docker exec -i "$db" psql -XAtq -v ON_ERROR_STOP=1 -U workbench -d "$1"; }
# Create real draft and approval through Java so the archive includes a valid signed audit.
backend=$("${stack[@]}" ps -q backend)
api() { docker exec "$backend" curl -fsS -H 'Content-Type: application/json' "$@"; }
base=http://localhost:8080/api
snapshot=$(api "$base/portfolio" | jq -r .snapshotId)
draft=00000000-0000-4000-8000-000000000001
api -X PUT "$base/drafts/$draft" -d "{\"snapshotId\":\"$snapshot\",\"expectedVersion\":0,\"actions\":[{\"type\":\"TRANSFER\",\"sku\":\"AP-RF01\",\"fromDc\":\"West\",\"toDc\":\"Northeast\",\"mode\":\"Standard_LTL\",\"week\":34,\"units\":20}]}" >/dev/null
api "$base/drafts/$draft/approvals" -d '{"requestId":"00000000-0000-4000-8000-000000000002","draftVersion":1,"ruleVersion":1,"reviewer":"CI reviewer","signOff":"Checked freight and stock."}' >/dev/null
# A cached starter body exercises the real publish endpoint without sending a provider request.
body=$(psql_db allocation <<<"SELECT body FROM operational_message WHERE source_id='MSG-168'")
api "$base/ops-messages" -d "$(jq -n --arg body "$body" '{requestId:"00000000-0000-4000-8000-000000000003",body:$body}')" | jq -e '.ruleVersion == 2' >/dev/null
sudo bash infra/reset-reviewer.sh --apply "$project" "$temp/backups"
api "$base/approvals" | jq -e 'length==0'
api "$base/ops-messages/rules" | jq -e '.ruleVersion==1 and (.conflicts | length)==0'
api "$base/portfolio" | jq -e '.baseline.totalCost==7608017'
test "$(psql_db allocation <<< 'select count(*) from planner_draft')" = 0
sudo bash infra/reset-reviewer.sh --apply "$project" "$temp/backups" | grep -F 'Already at starter state'
# Prove the archive can actually restore the pre-reset review in a third database.
docker exec "$db" createdb -U workbench archive_check
archive=$(sudo find "$temp/backups" -name allocation.dump -type f)
sudo cat "$archive" | docker exec -i "$db" pg_restore --exit-on-error -U workbench -d archive_check
test "$(psql_db archive_check <<< 'select revision from rule_head')" = 2
test "$(psql_db archive_check <<< 'select count(*) from planner_draft')" = 1
test "$(psql_db archive_check <<< 'select reviewer from approved_allocation')" = 'CI reviewer'
