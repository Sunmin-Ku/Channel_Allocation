#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/tool-env.sh"
cd "$PROJECT_ROOT"
mkdir -p .local
api_port=${PORT:-8080}
for port in 3000 "$api_port"; do
  if (: </dev/tcp/127.0.0.1/"$port") 2>/dev/null; then
    echo "Port $port is already in use. Stop the existing listener before starting the local stack." >&2
    exit 1
  fi
done
mvn -B -f backend/pom.xml -Dmaven.repo.local="$PROJECT_ROOT/.tools/m2" -DskipTests package
(cd backend && exec java -jar target/workbench-0.1.0-SNAPSHOT.jar) > .local/backend.log 2>&1 &
backend_pid=$!
cleanup() { kill "$backend_pid" 2>/dev/null || true; }
trap cleanup EXIT INT TERM
export BACKEND_URL=${BACKEND_URL:-http://127.0.0.1:$api_port}
printf 'Planner: http://127.0.0.1:3000 (Java log: .local/backend.log)\n'
cd frontend
if [ ! -d node_modules ]; then npm ci --no-audit --no-fund; fi
npm run dev
