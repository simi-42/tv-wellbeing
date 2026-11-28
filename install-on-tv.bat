@echo off
REM Zenith TV Digital Wellbeing - Wi-Fi ADB Installer (Windows)
REM Usage: install-on-tv.bat 192.168.1.45 ZenithTvWellbeing.apk

set TV_IP=%1
set APK_FILE=%2
if "%APK_FILE%"=="" set APK_FILE=ZenithTvWellbeing.apk

if "%TV_IP%"=="" (
    echo Usage: install-on-tv.bat ^<TV_IP_ADDRESS^> [APK_FILE]
    exit /b 1
)

if not exist "%APK_FILE%" (
    echo Error: APK file "%APK_FILE%" not found.
    exit /b 1
)

echo ==^> Connecting to Android TV at %TV_IP%:5555...
adb connect %TV_IP%:5555

echo ==^> Installing %APK_FILE%...
adb -s %TV_IP%:5555 install -r "%APK_FILE%"

echo ==^> Granting Android TV permissions...
adb -s %TV_IP%:5555 shell appops set com.zenith.tvwellbeing GET_USAGE_STATS allow
adb -s %TV_IP%:5555 shell appops set com.zenith.tvwellbeing SYSTEM_ALERT_WINDOW allow
adb -s %TV_IP%:5555 shell pm grant com.zenith.tvwellbeing android.permission.WRITE_SECURE_SETTINGS
adb -s %TV_IP%:5555 shell settings put secure enabled_accessibility_services com.zenith.tvwellbeing/.service.TvWellbeingAccessibilityService
adb -s %TV_IP%:5555 shell settings put secure accessibility_enabled 1

echo SUCCESS: Zenith TV Digital Wellbeing installed!
