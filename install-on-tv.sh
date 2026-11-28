#!/usr/bin/env bash
# Zenith TV Digital Wellbeing - Wi-Fi ADB Installer (Mac / Linux)
# Usage: bash install-on-tv.sh <TV_IP_ADDRESS> [APK_FILE]

set -euo pipefail

TV_IP="${1:-}"
APK_FILE="${2:-ZenithTvWellbeing.apk}"

if ! command -v adb >/dev/null 2>&1; then
    echo "Error: 'adb' (Android Platform Tools) is not installed."
    exit 1
fi

if [[ ! "$TV_IP" =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}$ ]]; then
    echo "Usage: bash install-on-tv.sh <TV_IP_ADDRESS> [APK_FILE]"
    echo "Example: bash install-on-tv.sh 192.168.1.45 ZenithTvWellbeing.apk"
    exit 1
fi

if [ ! -f "$APK_FILE" ]; then
    echo "Error: APK file not found at '$APK_FILE'."
    exit 1
fi

echo "==> Connecting to Android TV at $TV_IP:5555 (approve popup on TV if shown)..."
adb connect "$TV_IP:5555"

echo "==> Installing $APK_FILE..."
adb -s "$TV_IP:5555" install -r "$APK_FILE"

echo "==> Granting Android TV permissions..."
adb -s "$TV_IP:5555" shell appops set com.zenith.tvwellbeing GET_USAGE_STATS allow
adb -s "$TV_IP:5555" shell appops set com.zenith.tvwellbeing SYSTEM_ALERT_WINDOW allow
adb -s "$TV_IP:5555" shell pm grant com.zenith.tvwellbeing android.permission.WRITE_SECURE_SETTINGS

EXISTING=$(adb -s "$TV_IP:5555" shell settings get secure enabled_accessibility_services | tr -d '\r')
TARGET="com.zenith.tvwellbeing/.service.TvWellbeingAccessibilityService"
if [[ "$EXISTING" != *"$TARGET"* ]]; then
    if [[ -z "$EXISTING" || "$EXISTING" == "null" ]]; then
        NEW_SERVICES="$TARGET"
    else
        NEW_SERVICES="$EXISTING:$TARGET"
    fi
    adb -s "$TV_IP:5555" shell settings put secure enabled_accessibility_services "$NEW_SERVICES"
fi
adb -s "$TV_IP:5555" shell settings put secure accessibility_enabled 1

echo "SUCCESS: Zenith TV Digital Wellbeing is installed and active!"
