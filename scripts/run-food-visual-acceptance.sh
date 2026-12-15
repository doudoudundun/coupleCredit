#!/usr/bin/env bash
# Host-side crash-safe companion to FoodVisualAcceptanceTest.
# It touches only api_config.xml, never login/session/identity preferences.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
SERIAL="${ANDROID_SERIAL:-emulator-5554}"
PACKAGE="com.example.couplecredit"
EVIDENCE_DIR="${HOST_EVIDENCE_DIR:-$ROOT/output/food-visual-fixes-20261026/host-acceptance}"
BEFORE="$EVIDENCE_DIR/api_config.before.xml"
AFTER="$EVIDENCE_DIR/api_config.after-test.xml"
RESTORED="$EVIDENCE_DIR/api_config.restored.xml"
REPORT="$EVIDENCE_DIR/api-config-host-restore.json"
mkdir -p "$EVIDENCE_DIR"
rm -f "$AFTER" "$RESTORED" "$REPORT"

if ! "$ADB" -s "$SERIAL" get-state >/dev/null 2>&1; then
  echo "Device unavailable: $SERIAL" >&2
  exit 2
fi

original_present=false
if "$ADB" -s "$SERIAL" shell run-as "$PACKAGE" test -f shared_prefs/api_config.xml; then
  original_present=true
  "$ADB" -s "$SERIAL" shell run-as "$PACKAGE" cat shared_prefs/api_config.xml > "$BEFORE"
else
  rm -f "$BEFORE"
fi

restore_api_config() {
  local test_status=$?
  trap - EXIT
  set +e
  # Stop the app so an in-memory test URL cannot rewrite the restored file.
  "$ADB" -s "$SERIAL" shell am force-stop "$PACKAGE" >/dev/null 2>&1
  if "$ADB" -s "$SERIAL" shell run-as "$PACKAGE" test -f shared_prefs/api_config.xml; then
    "$ADB" -s "$SERIAL" shell run-as "$PACKAGE" cat shared_prefs/api_config.xml > "$AFTER"
  else
    rm -f "$AFTER"
  fi

  local restore_status=0
  if [[ "$original_present" == true ]]; then
    "$ADB" -s "$SERIAL" shell run-as "$PACKAGE" sh -c 'cat > shared_prefs/api_config.xml' < "$BEFORE"
    restore_status=$?
    "$ADB" -s "$SERIAL" shell run-as "$PACKAGE" cat shared_prefs/api_config.xml > "$RESTORED"
    cmp -s "$BEFORE" "$RESTORED"
    restore_status=$((restore_status | $?))
  else
    # The test creates only custom_base_url in this file. If no api_config file
    # existed beforehand, restore that exact absence; no other preference file is touched.
    "$ADB" -s "$SERIAL" shell run-as "$PACKAGE" rm -f shared_prefs/api_config.xml
    restore_status=$?
    if "$ADB" -s "$SERIAL" shell run-as "$PACKAGE" test -f shared_prefs/api_config.xml; then
      restore_status=1
    fi
  fi

  ORIGINAL_PRESENT="$original_present" RESTORE_STATUS="$restore_status" TEST_STATUS="$test_status" \
    BEFORE="$BEFORE" RESTORED="$RESTORED" REPORT="$REPORT" python3 - <<'PY'
import hashlib
import json
import os
from pathlib import Path

before = Path(os.environ["BEFORE"])
restored = Path(os.environ["RESTORED"])
def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest() if path.is_file() else None
report = {
    "scope": "api_config.xml only; no identity/session preference accessed or changed",
    "originalFilePresent": os.environ["ORIGINAL_PRESENT"] == "true",
    "beforeSha256": sha(before),
    "restoredSha256": sha(restored),
    "exactRestore": int(os.environ["RESTORE_STATUS"]) == 0,
    "testExitStatus": int(os.environ["TEST_STATUS"]),
    "restoreExitStatus": int(os.environ["RESTORE_STATUS"]),
}
Path(os.environ["REPORT"]).write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
PY

  if [[ "$test_status" -ne 0 ]]; then
    exit "$test_status"
  fi
  exit "$restore_status"
}

trap restore_api_config EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

if [[ $# -eq 0 ]]; then
  set -- "$ROOT/gradlew" :app:connectedDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class=com.example.couplecredit.FoodVisualAcceptanceTest
fi
"$@"
