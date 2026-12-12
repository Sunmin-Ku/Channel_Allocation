#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/tool-env.sh"
cd "$PROJECT_ROOT"
mkdir -p .local
if [ ! -f backend/target/workbench-0.1.0-SNAPSHOT.jar ]; then
  mvn -B -f backend/pom.xml -Dmaven.repo.local="$PROJECT_ROOT/.tools/m2" package
fi
(cd backend && exec java -jar target/workbench-0.1.0-SNAPSHOT.jar) > .local/backend.log 2>&1 &
backend_pid=$!
cleanup() { kill "$backend_pid" 2>/dev/null || true; }
trap cleanup EXIT INT TERM
printf 'Backend: http://127.0.0.1:8080 (log: .local/backend.log)\nFrontend: http://127.0.0.1:3000\n'
cd frontend
if [ ! -d node_modules ]; then npm ci --no-audit --no-fund; fi
npm run dev
