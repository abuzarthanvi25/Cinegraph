#!/usr/bin/env bash
# Build the one-JAR deployment. Optional copy only: does not install or restart VM services.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT/frontend"
npm ci
npm run build
cd "$ROOT/backend"
mkdir -p src/main/resources/static
# Only generated frontend files are managed here.
find src/main/resources/static -mindepth 1 -maxdepth 1 -exec rm -rf {} +
cp -R "$ROOT/frontend/dist/." src/main/resources/static/
./mvnw clean package
JAR="$ROOT/backend/target/cinegraph-0.0.1-SNAPSHOT.jar"
printf 'Built %s\n' "$JAR"
if [[ $# -eq 1 ]]; then
  scp -- "$JAR" "$1"
elif [[ $# -gt 1 ]]; then
  echo 'Usage: build-and-deploy.sh [ssh-user@vm:/path/cinegraph.jar]' >&2
  exit 2
fi
