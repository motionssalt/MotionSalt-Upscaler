#!/usr/bin/env bash
set -uo pipefail

mkdir -p emulator-artifacts
gradle -p app --no-daemon --console=plain :app:connectedDebugAndroidTest 2>&1 | tee emulator-artifacts/emulator.log
status=${PIPESTATUS[0]}

{
  echo ""
  echo "=== ANDROID TEST XML ==="
  find app/app/build/reports/androidTests -name 'TEST-*.xml' -print -exec cat {} + 2>/dev/null || true
  echo ""
  echo "=== METRICS JSON ==="
  (adb shell run-as com.motionsalt.upscaler cat files/colab_keepalive_metrics.json 2>/dev/null || adb shell cat /sdcard/Android/data/com.motionsalt.upscaler/files/colab_keepalive_metrics.json 2>/dev/null) | tee emulator-artifacts/colab_keepalive_metrics.json || true
  echo ""
  echo "=== LOGCAT ==="
  adb logcat -d -s COLAB_KEEPALIVE_METRICS:* SessionService:* ColabProfileEngine:* ColabHost:* ActivityManager:W NotificationService:W TestRunner:* System.err:* AndroidRuntime:* 2>/dev/null | tee emulator-artifacts/logcat.txt | tail -n 200 || true
} >> emulator-artifacts/emulator.log

cp -r app/app/build/reports/androidTests emulator-artifacts/ 2>/dev/null || true
exit "$status"
