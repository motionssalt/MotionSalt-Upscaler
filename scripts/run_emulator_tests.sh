#!/usr/bin/env bash
set -uo pipefail
mkdir -p emulator-artifacts
extra_args=()
if [ -n "${ANDROID_TEST_CLASS:-}" ]; then
  extra_args+=("-Pandroid.testInstrumentationRunnerArguments.class=${ANDROID_TEST_CLASS}")
fi
gradle -p app --no-daemon --console=plain "${extra_args[@]}" :app:connectedDebugAndroidTest 2>&1 | tee emulator-artifacts/emulator.log
status=${PIPESTATUS[0]}
{
  echo ""
  echo "=== ANDROID TEST XML ==="
  find app/app/build/reports/androidTests -name 'TEST-*.xml' -print -exec cat {} + 2>/dev/null || true
  echo ""
  echo "=== LOGCAT ==="
  adb logcat -d -s COLAB_KEEPALIVE_METRICS:* SessionService:* ColabProfileEngine:* ColabHost:* ActivityManager:W NotificationService:W TestRunner:* PICKER_DUMP:* System.err:* AndroidRuntime:* 2>/dev/null | tee emulator-artifacts/logcat.txt | tail -n 200 || true
  echo ""
  echo "=== METRICS JSON ==="
  adb shell run-as com.motionsalt.upscaler cat files/colab_keepalive_metrics.json > emulator-artifacts/colab_keepalive_metrics.json 2>/dev/null || true
  if [ ! -s emulator-artifacts/colab_keepalive_metrics.json ]; then
    python3 -c 'import json, re
for line in open("emulator-artifacts/logcat.txt", errors="replace"):
    m = re.search(r"COLAB_KEEPALIVE_METRICS:\s*(\{.*\})", line)
    if m:
        obj = json.loads(m.group(1))
        with open("emulator-artifacts/colab_keepalive_metrics.json", "w") as f:
            json.dump(obj, f, indent=2)
            f.write("\n")
        break' || true
  fi
  cat emulator-artifacts/colab_keepalive_metrics.json 2>/dev/null || true
} >> emulator-artifacts/emulator.log
cp -r app/app/build/reports/androidTests emulator-artifacts/ 2>/dev/null || true
exit "$status"
