#!/usr/bin/env bash
# Kullanım: tests/run.sh   (kotlinc ve org.json kuruluysa uçtan uca testler de çalışır)
set -euo pipefail
cd "$(dirname "$0")/.."
build="$(mktemp -d)"
trap 'rm -rf "$build"' EXIT
core=../android/app/src/main/java/com/muhammedapps/connect/core
json="${ORG_JSON_JAR:-/usr/share/java/json.jar}"
if command -v kotlinc >/dev/null && [ -f "$json" ]; then
  kotlinc "$core"/*.kt tests/Harness.kt -cp "$json" -include-runtime -d "$build/harness.jar"
  export CONNECT_HARNESS_CP="$build/harness.jar:$json${KOTLIN_STDLIB:+:$KOTLIN_STDLIB}"
else
  echo "kotlinc veya org.json bulunamadı: uçtan uca testler atlanacak"
fi
python -m pytest tests -q "$@"
