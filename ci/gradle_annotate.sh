#!/usr/bin/env bash
# Runs gradle, keeps the full log, and on failure republishes compiler/test errors as
# GitHub annotations so they are visible without opening the raw log.
set -u
LOG="$(mktemp)"
./gradlew --no-daemon --stacktrace "$@" 2>&1 | tee "$LOG"
STATUS=${PIPESTATUS[0]}
if [ "$STATUS" -ne 0 ]; then
  # Kotlin compiler errors first (GitHub shows at most ~10 annotations per step)
  grep -E '^e: ' "$LOG" | sed 's|file:///home/runner/work/[^/]*/[^/]*/app/src/main/java/com/exehorizon/websitetransfer/||' | sort -u | head -9 | while IFS= read -r line; do
    msg=$(printf '%s' "$line" | sed 's/%/%25/g; s/\r//g' | cut -c1-700)
    echo "::error title=Kotlin::$msg"
  done
  if ! grep -qE '^e: ' "$LOG"; then
    W=$(grep -A8 'What went wrong' "$LOG" | head -10 | tr '\n' ' ' | sed 's/%/%25/g' | cut -c1-900)
    echo "::error title=Gradle::$W"
    grep -E 'FAILED$|AssertionError|expected:' "$LOG" | head -5 | while IFS= read -r line; do
      echo "::error title=Test::$(printf '%s' "$line" | cut -c1-500)"
    done
  fi
fi
exit "$STATUS"
