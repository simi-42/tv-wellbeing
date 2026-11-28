package com.zenith.tvwellbeing.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.zenith.tvwellbeing.R
import com.zenith.tvwellbeing.data.GlobalWellbeingConfig
import com.zenith.tvwellbeing.data.Stage2Action
import com.zenith.tvwellbeing.data.WellbeingStore
import com.zenith.tvwellbeing.utils.DaltonizerHelper
import com.zenith.tvwellbeing.utils.InstalledAppsHelper
import java.time.LocalTime

class TvWellbeingAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isOwnActivityVisible: Boolean = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var powerManager: PowerManager? = null
    private var usageStatsManager: UsageStatsManager? = null

    private var currentForegroundPkg: String? = null
    private var lockedPackageName: String? = null
    private var lastTickElapsedMs: Long = 0L
    private var lastFallbackEventTimestamp: Long = 0L

    private var bannerView: View? = null
    private var dimOverlayView: View? = null
    private var bedtimeOverlayView: View? = null
    private var lastBedtimeColor: Int = 0
    private var lockOverlayView: View? = null
    private var isGrayscaleActive: Boolean = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val deltaSeconds = if (lastTickElapsedMs == 0L) 1 else ((now - lastTickElapsedMs) / 1000L).toInt().coerceIn(1, 5)
            lastTickElapsedMs = now

            WellbeingStore.ensureMidnightReset(applicationContext)

            val isScreenOn = powerManager?.isInteractive ?: true
            val cfg = WellbeingStore.getGlobalConfig(applicationContext)

            if (!isScreenOn) {
                clearAppWindDownEffects()
                removeBedtimeOverlay()
            } else {
                updateBedtimeFilter(cfg)
                pollForegroundFallback()

                // If user unlocked or added +15m from Phone Companion while lock screen is showing, dismiss immediately
                val lockedPkg = lockedPackageName
                if (lockOverlayView != null && lockedPkg != null) {
                    val lockedRule = WellbeingStore.getRule(applicationContext, lockedPkg)
                    if (lockedRule == null || !lockedRule.isLockedNow()) {
                        removeLockOverlay()
                    }
                }

                val pkg = currentForegroundPkg
                if (pkg != null && lockOverlayView == null) {
                    val label = InstalledAppsHelper.resolveAppLabel(applicationContext, pkg)
                    WellbeingStore.incrementUsage(applicationContext, pkg, label, deltaSeconds)
                    evaluatePackage(pkg, cfg)
                }
            }

            handler.postDelayed(this, 1000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        WellbeingStore.init(applicationContext)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

        serviceInfo = AccessibilityServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            notificationTimeout = 100
        }

        DaltonizerHelper.setGrayscaleEnabled(contentResolver, false)
        lastTickElapsedMs = SystemClock.elapsedRealtime()
        handler.postDelayed(tickRunnable, 1000L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return

        // CRITICAL FIX: Ignore our own floating overlays/banners/lock screens so they never
        // clear grayscale or cause rapid lock-modal flashing!
        if (pkg == packageName) {
            if (isOwnActivityVisible) {
                // User genuinely opened Zenith TV Wellbeing UI
                if (currentForegroundPkg != null) WellbeingStore.flush(applicationContext)
                currentForegroundPkg = null
                clearAppWindDownEffects()
                removeLockOverlay()
            }
            return
        }

        // CRITICAL FIX: Ignore transient overlays (volume HUD, SystemUI, keyboard, voice search)
        if (InstalledAppsHelper.isTransientPackage(pkg)) {
            return
        }

        // User navigated to TV Home Launcher or TV Settings
        if (pkg in InstalledAppsHelper.HOME_AND_SETTINGS_PACKAGES) {
            if (currentForegroundPkg != null) WellbeingStore.flush(applicationContext)
            currentForegroundPkg = null
            lastFallbackEventTimestamp = System.currentTimeMillis()
            clearAppWindDownEffects()
            removeLockOverlay()
            return
        }

        // Lock screen is already protecting this exact app — keep it steady, no flashing
        if (lockOverlayView != null && lockedPackageName == pkg) {
            return
        }

        if (pkg != currentForegroundPkg) {
            WellbeingStore.flush(applicationContext)
            currentForegroundPkg = pkg
            lastFallbackEventTimestamp = System.currentTimeMillis()
            clearAppWindDownEffects()
            removeLockOverlay()
            evaluatePackage(pkg, WellbeingStore.getGlobalConfig(applicationContext))
        }
    }

    /**
     * Secondary foreground check via UsageStatsManager for streaming apps that don't emit
     * standard TYPE_WINDOW_STATE_CHANGED events on resume.
     */
    private fun pollForegroundFallback() {
        val usm = usageStatsManager ?: return
        val end = System.currentTimeMillis()
        val start = maxOf(lastFallbackEventTimestamp + 1L, end - 5000L)
        if (start >= end) return
        val events = runCatching { usm.queryEvents(start, end) }.getOrNull() ?: return
        val ev = UsageEvents.Event()
        var latestPkg: String? = null
        var latestTs: Long = lastFallbackEventTimestamp
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            @Suppress("DEPRECATION")
            val isResumed = ev.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND || ev.eventType == 1
            if (isResumed && !ev.packageName.isNullOrBlank() && ev.timeStamp > latestTs) {
                latestPkg = ev.packageName
                latestTs = ev.timeStamp
            }
        }

        val pkg = latestPkg ?: return
        lastFallbackEventTimestamp = latestTs

        if (pkg == packageName) {
            if (isOwnActivityVisible) {
                currentForegroundPkg = null
                clearAppWindDownEffects()
                removeLockOverlay()
            }
            return
        }
        if (InstalledAppsHelper.isTransientPackage(pkg)) return
        if (pkg in InstalledAppsHelper.HOME_AND_SETTINGS_PACKAGES) {
            if (currentForegroundPkg != null) {
                WellbeingStore.flush(applicationContext)
                currentForegroundPkg = null
                clearAppWindDownEffects()
                removeLockOverlay()
            }
            return
        }

        if (pkg != currentForegroundPkg) {
            currentForegroundPkg = pkg
            clearAppWindDownEffects()
            if (lockedPackageName != pkg) removeLockOverlay()
            evaluatePackage(pkg, WellbeingStore.getGlobalConfig(applicationContext))
        }
    }

    private fun evaluatePackage(pkg: String, cfg: GlobalWellbeingConfig) {
        if (pkg == packageName || pkg in InstalledAppsHelper.PROTECTED_SYSTEM_PACKAGES) return

        val rule = WellbeingStore.getRule(applicationContext, pkg) ?: run {
            clearAppWindDownEffects()
            return
        }

        if (rule.dailyLimitMinutes <= 0 || rule.unlockedForToday) {
            clearAppWindDownEffects()
            return
        }

        val remaining = rule.remainingSeconds()
        val stage1Secs = cfg.stage1Minutes * 60
        val stage2Secs = cfg.stage2Minutes * 60
        val effectiveStage2Action = rule.customStage2Action ?: cfg.stage2Action

        // Stage 3: Expired -> Hard Lock
        if (remaining <= 0) {
            clearAppWindDownEffects()
            showLockOverlay(rule.appName, pkg, rule.dailyLimitMinutes)
            return
        }

        // Stage 2: Wind-down (default 1 min before limit)
        if (remaining <= stage2Secs) {
            applyStage2Effect(effectiveStage2Action)
            if (!rule.stage2NotifiedToday) {
                WellbeingStore.markStage2Notified(applicationContext, pkg)
                val effectDesc = when (effectiveStage2Action) {
                    Stage2Action.GRAYSCALE -> "Black & white mode active"
                    Stage2Action.DIM -> "Screen dimmed"
                    Stage2Action.BANNER_ONLY -> "Final warning"
                }
                showFloatingBanner(
                    title = "${rule.appName} · Wind-down Mode",
                    message = "$effectDesc. ${maxOf(1, (remaining + 59) / 60)} min until app pauses."
                )
                if (cfg.stage1ChimeEnabled) playChime(isUrgent = true)
            }
            return
        }

        clearAppWindDownEffects()

        // Stage 1: Heads-up Toast Banner (default 5 mins before limit)
        if (remaining <= stage1Secs && !rule.stage1NotifiedToday) {
            WellbeingStore.markStage1Notified(applicationContext, pkg)
            val minsLeft = maxOf(1, (remaining + 59) / 60)
            showFloatingBanner(
                title = "${rule.appName} · Screen Time Alert",
                message = "$minsLeft minute${if (minsLeft == 1) "" else "s"} remaining today."
            )
            if (cfg.stage1ChimeEnabled) playChime(isUrgent = false)
        }
    }

    // =========================================================================
    // Whole-TV Bedtime Mode (Warm / Red Blue-Light Filter)
    // =========================================================================
    private fun isBedtimeActiveNow(cfg: GlobalWellbeingConfig): Boolean {
        if (cfg.bedtimeForceNow) return true
        if (!cfg.bedtimeEnabled) return false
        val nowMins = LocalTime.now().let { it.hour * 60 + it.minute }
        val startMins = cfg.bedtimeStartHour * 60 + cfg.bedtimeStartMinute
        val endMins = cfg.bedtimeEndHour * 60 + cfg.bedtimeEndMinute
        return if (startMins <= endMins) {
            nowMins in startMins until endMins
        } else {
            // Overnight window e.g. 21:00 -> 07:00
            nowMins >= startMins || nowMins < endMins
        }
    }

    private fun updateBedtimeFilter(cfg: GlobalWellbeingConfig) {
        if (!isBedtimeActiveNow(cfg) || !Settings.canDrawOverlays(this)) {
            removeBedtimeOverlay()
            return
        }
        val intensity = cfg.bedtimeIntensity.coerceIn(10, 85)
        val alpha = (intensity * 2.15f).toInt().coerceIn(24, 185)
        val green = (145 - intensity * 1.45f).toInt().coerceIn(15, 130)
        val warmColor = Color.argb(alpha, 255, green, 0)

        val existing = bedtimeOverlayView
        if (existing != null) {
            if (warmColor != lastBedtimeColor) {
                existing.setBackgroundColor(warmColor)
                lastBedtimeColor = warmColor
            }
            return
        }

        val view = View(this).apply { setBackgroundColor(warmColor) }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        runCatching {
            windowManager?.addView(view, params)
            bedtimeOverlayView = view
            lastBedtimeColor = warmColor
        }
    }

    private fun removeBedtimeOverlay() {
        bedtimeOverlayView?.let {
            runCatching { windowManager?.removeView(it) }
            bedtimeOverlayView = null
            lastBedtimeColor = 0
        }
    }

    // =========================================================================
    // Stage 2 App Wind-Down Effects
    // =========================================================================
    private fun applyStage2Effect(action: Stage2Action) {
        when (action) {
            Stage2Action.GRAYSCALE -> {
                removeDimOverlay()
                if (!isGrayscaleActive) {
                    val ok = DaltonizerHelper.setGrayscaleEnabled(contentResolver, true)
                    if (ok) {
                        isGrayscaleActive = true
                    } else {
                        showDimOverlay()
                    }
                }
            }
            Stage2Action.DIM -> {
                restoreNormalColor()
                showDimOverlay()
            }
            Stage2Action.BANNER_ONLY -> {
                clearAppWindDownEffects()
            }
        }
    }

    private fun clearAppWindDownEffects() {
        restoreNormalColor()
        removeDimOverlay()
    }

    private fun restoreNormalColor() {
        if (isGrayscaleActive) {
            DaltonizerHelper.setGrayscaleEnabled(contentResolver, false)
            isGrayscaleActive = false
        }
    }

    private fun showDimOverlay() {
        if (dimOverlayView != null || !Settings.canDrawOverlays(this)) return
        val scrim = View(this).apply { setBackgroundColor(Color.argb(128, 0, 0, 0)) }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        runCatching {
            windowManager?.addView(scrim, params)
            dimOverlayView = scrim
        }
    }

    private fun removeDimOverlay() {
        dimOverlayView?.let {
            runCatching { windowManager?.removeView(it) }
            dimOverlayView = null
        }
    }

    private fun showFloatingBanner(title: String, message: String) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "$title — $message", Toast.LENGTH_LONG).show()
            return
        }
        removeFloatingBanner()
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_stage_banner, null)
        view.findViewById<TextView>(R.id.tvBannerTitle).text = title
        view.findViewById<TextView>(R.id.tvBannerMessage).text = message

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 36
            y = 36
        }

        runCatching {
            windowManager?.addView(view, params)
            bannerView = view
            handler.postDelayed({ removeFloatingBanner() }, 6500L)
        }
    }

    private fun removeFloatingBanner() {
        bannerView?.let {
            runCatching { windowManager?.removeView(it) }
            bannerView = null
        }
    }

    private fun showLockOverlay(appName: String, pkg: String, limitMins: Int) {
        if (lockOverlayView != null && lockedPackageName == pkg) return
        removeLockOverlay()

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "$appName is paused for today.", Toast.LENGTH_LONG).show()
            performGlobalAction(GLOBAL_ACTION_HOME)
            return
        }

        val cfg = WellbeingStore.getGlobalConfig(applicationContext)
        val pinRequired = cfg.requirePinForOverride && cfg.pinSha256.isNotBlank()

        val view = LayoutInflater.from(this).inflate(R.layout.overlay_app_locked, null)
        view.isFocusableInTouchMode = true
        view.setOnKeyListener { _, keyCode, keyEvent ->
            if (keyCode == KeyEvent.KEYCODE_BACK && keyEvent.action == KeyEvent.ACTION_UP) {
                exitToTvHome()
                true
            } else {
                false
            }
        }

        view.findViewById<TextView>(R.id.tvLockedMessage).text =
            "Your $appName daily limit of ${limitMins}m has ended. It will unpause tomorrow at 00:00."

        val etPin = view.findViewById<EditText>(R.id.etLockPin)
        val tvPinError = view.findViewById<TextView>(R.id.tvLockPinError)
        val btnHome = view.findViewById<Button>(R.id.btnLockHome)
        val btnOverride = view.findViewById<Button>(R.id.btnLockOverride)

        if (pinRequired) etPin.visibility = View.VISIBLE

        btnHome.setOnClickListener { exitToTvHome() }

        btnOverride.setOnClickListener {
            if (pinRequired) {
                val entered = etPin.text?.toString()?.trim() ?: ""
                if (!WellbeingStore.verifyPin(applicationContext, entered)) {
                    tvPinError.text = "Incorrect PIN. Try again."
                    tvPinError.visibility = View.VISIBLE
                    etPin.setText("")
                    return@setOnClickListener
                }
            }
            WellbeingStore.grantGraceMinutes(applicationContext, pkg, 15)
            removeLockOverlay()
            Toast.makeText(this, "$appName unpaused (+15m grace period)", Toast.LENGTH_LONG).show()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        runCatching {
            windowManager?.addView(view, params)
            lockOverlayView = view
            lockedPackageName = pkg
            btnHome.requestFocus()
        }.onFailure {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    private fun exitToTvHome() {
        removeLockOverlay()
        clearAppWindDownEffects()
        currentForegroundPkg = null
        performGlobalAction(GLOBAL_ACTION_HOME)
        val home = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { startActivity(home) }
    }

    private fun removeLockOverlay() {
        lockOverlayView?.let {
            runCatching { windowManager?.removeView(it) }
            lockOverlayView = null
            lockedPackageName = null
        }
    }

    private fun playChime(isUrgent: Boolean) {
        runCatching {
            val tone = if (isUrgent) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_ACK
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tg.startTone(tone, 280)
            handler.postDelayed({ tg.release() }, 400L)
        }
    }

    override fun onInterrupt() {
        clearAppWindDownEffects()
        removeBedtimeOverlay()
        removeFloatingBanner()
        removeLockOverlay()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        WellbeingStore.flush(applicationContext)
        clearAppWindDownEffects()
        removeBedtimeOverlay()
        removeFloatingBanner()
        removeLockOverlay()
        super.onDestroy()
    }
}
