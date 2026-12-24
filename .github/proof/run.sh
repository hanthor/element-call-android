#!/usr/bin/env bash
# Runs the hang-up tests on the connected emulator, each run in a fresh process, and prints a table.
set -u
P=io.element.android.call.sample
RUNNER=$P.test/androidx.test.runner.AndroidJUnitRunner
OUT=$RUNNER_TEMP/proof; mkdir -p "$OUT"
one() { # name, class#method, extra args
  adb logcat -c
  timeout 90 adb shell am instrument -w -e class "$P.$2" "${@:3}" "$RUNNER" > "$OUT/$1.txt" 2>&1
  adb logcat -d > "$OUT/$1.log"
  local crash; crash=$(grep -c "ForegroundServiceDidNotStartInTimeException" "$OUT/$1.log")
  local verdict="other"; grep -q "^OK (" "$OUT/$1.txt" && verdict="passed"
  [ "$crash" -gt 0 ] && verdict="app ended: ForegroundServiceDidNotStartInTimeException"
  echo "PROOF $VARIANT api$API $1: $verdict $(grep -oh 'RESULT delay.*' "$OUT/$1.log" | head -1) $(grep -c 'no stack alive' "$OUT/$1.log") starts found no stack"
  if [ "$verdict" = other ]; then tail -25 "$OUT/$1.txt"; fi
}
adb shell settings put secure immersive_mode_confirmations confirmed
for i in 1 2 3 4 5; do one "at-once-$i" "HangUpAtOnceTest#hangingUpBeforeTheServiceIsUpDoesNotEndTheApp"; done
for i in 1 2 3 4 5; do one "stack-closed-$i" "HangUpAtOnceTest#closingTheStackBeforeTheServiceIsUpDoesNotEndTheApp"; done
for i in 1 2 3 4 5; do one "window-$i" "HangUpWindowProbeTest" -e delay -1; done
for d in 0 25 50 100 200; do for i in 1 2 3 4 5; do one "delay-$d-$i" "HangUpWindowProbeTest" -e delay $d; done; done
grep -h -A6 "FATAL EXCEPTION" "$OUT"/at-once-1.log | head -12
exit 0
