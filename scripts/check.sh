#!/usr/bin/env bash
set -euo pipefail
project_root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$project_root/backend"
mvn test
cd "$project_root/frontend"
npm ci --no-audit --no-fund
npm run build
