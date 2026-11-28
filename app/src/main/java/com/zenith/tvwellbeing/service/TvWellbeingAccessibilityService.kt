package com.zenith.tvwellbeing.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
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
import com.zenith.tvwellbeing.data.Stage2Action
import com.zenith.tvwellbeing.data.WellbeingStore
import com.zenith.tvwellbeing.utils.DaltonizerHelper
import com.zenith.tvwellbeing.utils.InstalledAppsHelper

class TvWellbeingAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var powerManager: PowerManager? = null

    private var currentForegroundPkg: String? = null
    private var lastTickElapsedMs: Long = 0L

    private var bannerView: View? = null
    private var dimOverlayView: View? = null
    private var lockOverlayView: View? = null
    private var isGrayscaleActive: Boolean = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val deltaSeconds = if (lastTickElapsedMs == 0L) 1 else ((now - lastTickElapsedMs) / 1000L).toInt().coerceIn(1, 5)
            lastTickElapsedMs = now

            WellbeingStore.ensureMidnightReset(applicationContext)

            val isScreenOn = powerManager?.isInteractive ?: true
            val pkg = currentForegroundPkg

            if (!isScreenOn) {
                clearWindDownEffects()
            } else if (pkg != null && lockOverlayView == null) {
                val label = InstalledAppsHelper.resolveAppLabel(applicationContext, pkg)
                WellbeingStore.incrementUsage(applicationContext, pkg, label, deltaSeconds)
                evaluatePackage(pkg)
            }

            handler.postDelayed(this, 1000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        WellbeingStore.init(applicationContext)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager

        serviceInfo = AccessibilityServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            notificationTimeout = 100
        }

        // Always start in normal color state
        DaltonizerHelper.setGrayscaleEnabled(contentResolver, false)
        lastTickElapsedMs = SystemClock.elapsedRealtime()
        handler.postDelayed(tickRunnable, 1000L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return

        // Safety guard: never track or lock essential TV system screens or our own UI
        if (pkg == packageName || pkg in InstalledAppsHelper.PROTECTED_SYSTEM_PACKAGES) {
            if (currentForegroundPkg != null) {
                WellbeingStore.flush(applicationContext)
            }
            currentForegroundPkg = null
            clearWindDownEffects()
            removeLockOverlay()
            return
        }

        if (pkg != currentForegroundPkg) {
            WellbeingStore.flush(applicationContext)
            currentForegroundPkg = pkg
            clearWindDownEffects()
            removeLockOverlay()
            evaluatePackage(pkg)
        }
    }

    private fun evaluatePackage(pkg: String) {
        if (pkg == packageName || pkg in InstalledAppsHelper.PROTECTED_SYSTEM_PACKAGES) return

        val rule = WellbeingStore.getRule(applicationContext, pkg) ?: run {
            clearWindDownEffects()
            return
        }

        if (rule.dailyLimitMinutes <= 0 || rule.unlockedForToday) {
            clearWindDownEffects()
            return
        }

        val cfg = WellbeingStore.getGlobalConfig(applicationContext)
        val remaining = rule.remainingSeconds()
        val stage1Secs = cfg.stage1Minutes * 60
        val stage2Secs = cfg.stage2Minutes * 60
        val effectiveStage2Action = rule.customStage2Action ?: cfg.stage2Action

        // Stage 3: Expired -> Hard Lock
        if (remaining <= 0) {
            clearWindDownEffects()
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

        // Not in Stage 2: make sure color & brightness are normal
        clearWindDownEffects()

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

    private fun applyStage2Effect(action: Stage2Action) {
        when (action) {
            Stage2Action.GRAYSCALE -> {
                removeDimOverlay()
                if (!isGrayscaleActive) {
                    val ok = DaltonizerHelper.setGrayscaleEnabled(contentResolver, true)
                    if (ok) {
                        isGrayscaleActive = true
                    } else {
                        // Graceful fallback to screen dimming if WRITE_SECURE_SETTINGS wasn't granted
                        showDimOverlay()
                    }
                }
            }
            Stage2Action.DIM -> {
                restoreNormalColor()
                showDimOverlay()
            }
            Stage2Action.BANNER_ONLY -> {
                clearWindDownEffects()
            }
        }
    }

    private fun clearWindDownEffects() {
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
        val scrim = View(this).apply {
            setBackgroundColor(Color.argb(128, 0, 0, 0))
        }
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
        if (lockOverlayView != null) return

        // If overlay permission is missing, still enforce lockout by sending TV Home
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

        if (pinRequired) {
            etPin.visibility = View.VISIBLE
        }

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
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        runCatching {
            windowManager?.addView(view, params)
            lockOverlayView = view
            btnHome.requestFocus()
        }.onFailure {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    private fun exitToTvHome() {
        removeLockOverlay()
        clearWindDownEffects()
        currentForegroundPkg = null
        val home = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(home)
    }

    private fun removeLockOverlay() {
        lockOverlayView?.let {
            runCatching { windowManager?.removeView(it) }
            lockOverlayView = null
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
        clearWindDownEffects()
        removeFloatingBanner()
        removeLockOverlay()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        WellbeingStore.flush(applicationContext)
        clearWindDownEffects()
        removeFloatingBanner()
        removeLockOverlay()
        super.onDestroy()
    }
}
