#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/tool-env.sh"
cd "$PROJECT_ROOT"
mvn -B -f backend/pom.xml -Dmaven.repo.local="$PROJECT_ROOT/.tools/m2" verify
cd frontend
npm ci --no-audit --no-fund
npm run typecheck
npm run build
