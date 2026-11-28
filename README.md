# Zenith TV Digital Wellbeing (Android TV)

Native Android TV screen-time limiter inspired by Google Digital Wellbeing.

## Features
- **Installed TV Apps List**: Set daily screen-time limits per app directly on your TV using your remote.
- **2-Stage Configurable Warnings**:
  - **Stage 1 (Default 5m left)**: Floating TV heads-up toast banner + optional alert chime.
  - **Stage 2 (Default 1m left)**: Hardware Black & White (Grayscale) wind-down mode, 50% screen dimming, or banner-only (configurable globally or per app).
  - **Lockout (0m left)**: Fullscreen "App paused" overlay blocking re-entry until midnight (`00:00`).
- **Failsafe Daily Override**: Grant `+15m` grace (re-locks after 15m) or unlock for the rest of today, optionally protected by a 4-digit PIN.
- **Built-in Wi-Fi Phone Companion**: Toggle **Phone Setup: ON** inside the TV app to configure timers from any phone or laptop on the same Wi-Fi (secured with a fresh 6-digit pairing code shown on the TV).
- **TV Safety Protections**: Essential TV packages (Settings, Launcher, SystemUI) are strictly allowlisted, and grayscale automatically restores to full color whenever you exit an app, return Home, or reboot.

---

## Step 1: Build Your Real `.apk` Automatically on GitHub (No Android Studio Needed)

1. Create a new repository on [GitHub](https://github.com/new) (Public or Private).
2. Unzip this project and upload all files (including the `.github` folder!) to your repository, or push with Git:
   ```bash
   git init
   git add .
   git commit -m "Initial Zenith TV Wellbeing Android TV project"
   git branch -M main
   git remote add origin https://github.com/<YOUR_USER>/<YOUR_REPO>.git
   git push -u origin main
   ```
3. Open the **Actions** tab in your GitHub repo -> click **Build Android TV APK** -> wait ~2 minutes -> download the **ZenithTvWellbeing-APK** artifact and unzip `ZenithTvWellbeing.apk`.

---

## Step 2: Install on Your Android TV Over Wi-Fi (No USB Ports Required)

1. On your TV: **Settings -> System -> About -> Android TV OS build** -> press OK **7 times** to unlock Developer Options.
2. Go to **Settings -> System -> Developer options** -> enable **USB debugging** (and **Network/Wireless debugging** if shown).
3. Find your TV's Wi-Fi IP under **Settings -> Network & Internet**.
4. Install from a PC or Android phone on the same Wi-Fi:
   - **From Mac/Linux**: `bash install-on-tv.sh <TV_IP> ZenithTvWellbeing.apk`
   - **From Windows**: `install-on-tv.bat <TV_IP> ZenithTvWellbeing.apk`
   - **From an Android phone (no PC)**: Install **atvTools** or **Bugjaeger** from Google Play, connect to `<TV_IP>:5555`, install `ZenithTvWellbeing.apk`, then run these 4 commands in its built-in shell:
     ```bash
     appops set com.zenith.tvwellbeing GET_USAGE_STATS allow
     appops set com.zenith.tvwellbeing SYSTEM_ALERT_WINDOW allow
     pm grant com.zenith.tvwellbeing android.permission.WRITE_SECURE_SETTINGS
     settings put secure enabled_accessibility_services com.zenith.tvwellbeing/.service.TvWellbeingAccessibilityService
     settings put secure accessibility_enabled 1
     ```
