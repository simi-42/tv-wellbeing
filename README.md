# Zenith TV Digital Wellbeing v2.0 (Android TV)

## What's New in v2.0
- **Fixed Grayscale & Lockout Stability**: Our own floating banners/lock screens and transient TV overlays (volume HUD, SystemUI, keyboard) are now ignored so grayscale stays locked in and the "App paused" screen never flashes or disappears. Added `UsageStatsManager` fallback tracking so streaming apps always lock reliably.
- **Whole-TV Bedtime Mode (Warm / Red Blue-Light Filter)**: Schedule a local start/end time (e.g., 21:00–07:00) with adjustable warmth/red intensity (10%–85%) plus a live preview toggle, configurable on both the TV and Phone Companion.
- **QR Code Phone Setup + Remembered Refresh Session**: Displays a scannable QR code on TV that opens the Phone Companion, pre-fills and auto-submits the 6-digit code, and saves an `HttpOnly` cookie so refreshing never asks for the code again.
- **Grayscale Icons for Expired Apps & Granular TV Controls**: Expired apps turn grayscale in the TV app list, and TV timer setup now includes `-15m / -5m / -1m / +1m / +5m / +15m` buttons.
