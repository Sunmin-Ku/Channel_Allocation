#!/usr/bin/env bash
# Run on the Compose host, between review sessions. There is no public reset endpoint.
set -euo pipefail
umask 077
if [[ $# != 3 || $1 != --apply || ! $2 =~ ^[a-z0-9][a-z0-9_-]*$ || $3 != /* ]]; then
  echo "Usage: reset-reviewer.sh --apply COMPOSE_PROJECT /absolute/backup-directory" >&2
  exit 2
fi
project=$2
backups=$3
mkdir -p "$backups"
exec 9>"/var/lock/channel-allocation-reset-$project.lock"
flock -n 9 || { echo "Another reset is running." >&2; exit 1; }
container() {
  local ids
  ids=$(docker ps -q --filter "label=com.docker.compose.project=$project" --filter "label=com.docker.compose.service=$1")
  [[ $ids =~ ^[a-f0-9]+$ ]] || { echo "Expected one running $1 in $project." >&2; return 1; }
  echo "$ids"
}
db=$(container db)
backend=$(container backend)
sql() {
  docker exec -i "$db" sh -c 'exec psql -XAtq -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d allocation'
}
starter=f32fdace46c146f8759db7c7e12cdeb5f6936aabf4e28891e34e5dbf47d14689
check_state() {
  sql <<SQL
SELECT CASE
 WHEN (SELECT count(*) FROM data_snapshot) <> 1
   OR (SELECT count(*) FROM rule_head WHERE snapshot_id='$starter' AND revision>=1) <> 1
   OR (SELECT count(*) FROM operational_message WHERE revision=1) <> 240
   THEN 'unexpected'
 WHEN EXISTS (SELECT 1 FROM approved_allocation) OR EXISTS (SELECT 1 FROM planner_draft)
   OR EXISTS (SELECT 1 FROM rule_head WHERE revision<>1)
   OR EXISTS (SELECT 1 FROM operational_message WHERE revision<>1)
   OR EXISTS (SELECT 1 FROM rule_extraction x WHERE NOT EXISTS
     (SELECT 1 FROM operational_message m WHERE m.body_hash=x.body_hash AND m.extractor=x.extractor))
   THEN 'used'
 ELSE 'clean' END;
SQL
}
state=$(check_state)
case "$state" in
  unexpected) echo "Expected the packaged starter snapshot and 240 original messages. Aborting." >&2; exit 1 ;;
  clean) echo "Already at starter state. No downtime or backup required."; exit 0 ;;
  used) ;;
  *) exit 1 ;;
esac

# Drain the sole application writer before taking the archive. Restart also clears Java's policy cache.
trap 'docker start "$backend" >/dev/null' EXIT
docker stop -t 45 "$backend" >/dev/null
[[ $(check_state) == used ]]
archive=$(mktemp -d "$backups/reviewer-$(date -u +%Y%m%dT%H%M%SZ)-XXXXXX")/allocation.dump
docker exec "$db" sh -c 'exec pg_dump -Fc -U "$POSTGRES_USER" -d allocation' > "$archive.partial"
docker exec -i "$db" pg_restore --list < "$archive.partial" > /dev/null
mv "$archive.partial" "$archive"
echo "Pre-reset PostgreSQL archive: $archive"
sql <<'SQL'
BEGIN;
DELETE FROM approved_allocation;
DELETE FROM planner_draft;
DELETE FROM operational_message WHERE revision>1;
DELETE FROM rule_extraction x WHERE NOT EXISTS
  (SELECT 1 FROM operational_message m WHERE m.body_hash=x.body_hash AND m.extractor=x.extractor);
UPDATE rule_head SET revision=1;
COMMIT;
SQL
[[ $(check_state) == clean ]]
docker start "$backend" >/dev/null
trap - EXIT
for attempt in {1..90}; do
  if [[ $(docker inspect --format '{{.State.Health.Status}}' "$backend") == healthy ]]; then
    echo "Starter revision 1, 240 original messages, zero drafts and approvals. Backend healthy."
    exit 0
  fi
  sleep 2
done
echo "Backend did not become healthy. Retain the pre-reset archive at $archive." >&2
exit 1
