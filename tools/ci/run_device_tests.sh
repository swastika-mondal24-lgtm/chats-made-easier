#!/usr/bin/env bash
# Runs the encrypted-storage and app device tests on the running emulator.
#
# Why a script: Gradle downloads the Android test runner's own libraries
# (UTP, JUnit Platform) only when connected tests start, so the dependency
# cache restored earlier does not hold them, and Maven Central sometimes
# answers HTTP 429 (rate limited) to busy GitHub runner addresses. That is
# retried here, up to 3 times, but only when no test has failed: a real test
# failure is never re-run to get green.
#
# On any other failure: print the app's log and fail.
set -uo pipefail
export JAVA_HOME="$JAVA_HOME_17_X64"

results="core/storage/build/outputs/androidTest-results app/build/outputs/androidTest-results"

for attempt in 1 2 3; do
  timeout 1500 ./gradlew --no-daemon --continue \
    :core:storage:connectedDebugAndroidTest :app:connectedDebugAndroidTest 2>&1 | tee device-tests.log
  status=${PIPESTATUS[0]}
  if [ "$status" -eq 0 ]; then
    adb logcat -d -s SpeedTest | tail -40
    exit 0
  fi
  # shellcheck disable=SC2086 # $results is a list of folders
  failed_tests="$(grep -rlE 'failures="[1-9]|errors="[1-9]' $results 2>/dev/null || true)"
  if [ "$attempt" -lt 3 ] && [ -z "$failed_tests" ] && grep -q "status code 429" device-tests.log; then
    echo "Rate limited by a repository (attempt $attempt), no test failed; waiting 90 s"
    sleep 90
    continue
  fi
  break
done

adb logcat -d -s SQLiteConnection SQLiteDatabase SQLiteLog EncryptedStorageTest TestRunner AndroidRuntime \
  MainWatch SpeedTest ImportFlowTree | tail -400
adb logcat -d "*:W" | tail -300
exit 1
