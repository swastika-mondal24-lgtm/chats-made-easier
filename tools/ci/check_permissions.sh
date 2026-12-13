#!/usr/bin/env bash
# Fails if an APK requests any permission beyond the two allowed ones
# (ADR 0007, ADR 0024).
#
# - android.permission.INTERNET (step 14a, ADR 0024): for the optional cloud
#   AI, off by default, HTTPS only, to the chosen provider's host only.
# - AndroidX Core adds
# "<applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION". It is a
# signature-level permission that only this app itself holds, used to keep
# internal broadcast receivers private. It grants no access to the network,
# storage, contacts or anything else.
#
# Usage: tools/ci/check_permissions.sh APP_ID APK [APK...]
set -euo pipefail

app_id="$1"; shift
apkanalyzer="${ANDROID_HOME:?ANDROID_HOME is not set}/cmdline-tools/latest/bin/apkanalyzer"
allowed="${app_id}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
internet="android.permission.INTERNET"
status=0

for apk in "$@"; do
  echo "Permissions requested by $apk:"
  perms="$("$apkanalyzer" manifest permissions "$apk" || true)"
  echo "${perms:-  (none)}" | sed 's/^/  /'
  unexpected="$(printf '%s\n' "$perms" | grep -v -x -F -e "$allowed" -e "$internet" | grep -v '^$' || true)"
  if [ -n "$unexpected" ]; then
    echo "::error::$apk requests permissions that need an ADR: $unexpected"
    status=1
  fi
done

exit "$status"
