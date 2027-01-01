#!/usr/bin/env bash
# Build the one-JAR deployment. Optional copy only: does not install or restart VM services.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
if [[ $# -gt 1 ]]; then
  echo 'Usage: build-and-deploy.sh [ssh-user@vm:/path/cinegraph.jar]' >&2
  exit 2
fi
cd "$ROOT/frontend"
npm ci
npm run lint
npm test
npm run build
cd "$ROOT/backend"
# Abort rather than overwrite any future tracked static source assets.
if [[ -n "$(git -C "$ROOT" ls-files backend/src/main/resources/static)" ]]; then
  echo "Tracked static assets found; review before replacing them." >&2
  exit 1
fi
mkdir -p src/main/resources/static
# Only generated frontend files are managed here.
find src/main/resources/static -mindepth 1 -maxdepth 1 -exec rm -rf {} +
# Verify Java with no generated welcome page on its classpath.
./mvnw -B clean test
# The same tests already passed; package the frontend without rerunning them.
cp -R "$ROOT/frontend/dist/." src/main/resources/static/
./mvnw -B package -DskipTests
JAR="$ROOT/backend/target/cinegraph-0.0.1-SNAPSHOT.jar"
printf 'Built %s\n' "$JAR"
if [[ $# -eq 1 ]]; then
  scp -- "$JAR" "$1"
fi
