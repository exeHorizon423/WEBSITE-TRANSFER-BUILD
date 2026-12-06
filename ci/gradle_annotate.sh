#!/usr/bin/env bash
# Runs gradle, keeps the full log, and on failure republishes compiler/test errors as
# GitHub annotations so they are visible without opening the raw log.
set -u
LOG="$(mktemp)"
./gradlew --no-daemon --stacktrace "$@" 2>&1 | tee "$LOG"
STATUS=${PIPESTATUS[0]}
if [ "$STATUS" -ne 0 ]; then
  n=0
  while IFS= read -r line; do
    n=$((n+1)); [ $n -gt 9 ] && break
    msg=$(printf '%s' "$line" | sed 's/%/%25/g; s/\r//g' | cut -c1-900)
    echo "::error title=Gradle error::$msg"
  done < <(grep -E '^e: |error: |FAILED$|AssertionError|What went wrong|Execution failed|Could not (resolve|find)|Unresolved|Caused by:' "$LOG" | head -9)
  # first lines after "What went wrong"
  W=$(grep -A6 'What went wrong' "$LOG" | head -8 | tr '\n' ' ' | sed 's/%/%25/g' | cut -c1-900)
  [ -n "$W" ] && echo "::error title=What went wrong::$W"
fi
exit "$STATUS"
