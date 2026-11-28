package com.zenith.tvwellbeing.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.zenith.tvwellbeing.R
import com.zenith.tvwellbeing.data.WellbeingStore
import com.zenith.tvwellbeing.service.LocalCompanionServer
import com.zenith.tvwellbeing.utils.DaltonizerHelper
import com.zenith.tvwellbeing.utils.InstalledAppsHelper

class TvMainActivity : AppCompatActivity() {

    private lateinit var adapter: AppListAdapter
    private lateinit var tvStatusBanner: TextView
    private lateinit var tvSummarySubtitle: TextView
    private lateinit var btnCompanionToggle: Button
    private var companionServer: LocalCompanionServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tv_main)
        WellbeingStore.init(this)

        tvStatusBanner = findViewById(R.id.tvStatusBanner)
        tvSummarySubtitle = findViewById(R.id.tvSummarySubtitle)
        btnCompanionToggle = findViewById(R.id.btnCompanionToggle)

        val rv = findViewById<RecyclerView>(R.id.rvInstalledApps)
        rv.layoutManager = LinearLayoutManager(this)

        adapter = AppListAdapter(this, emptyList()) { clickedApp ->
            AppTimerDialog.show(this, clickedApp) { refreshUi() }
        }
        rv.adapter = adapter

        findViewById<Button>(R.id.btnOpenSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        btnCompanionToggle.setOnClickListener {
            toggleCompanionServer()
        }
    }

    override fun onResume() {
        super.onResume()
        WellbeingStore.ensureMidnightReset(this)
        refreshUi()
    }

    override fun onDestroy() {
        companionServer?.stop()
        companionServer = null
        super.onDestroy()
    }

    private fun toggleCompanionServer() {
        val current = companionServer
        if (current != null && current.isRunning()) {
            current.stop()
            companionServer = null
            btnCompanionToggle.text = "Phone Setup: OFF"
        } else {
            val server = LocalCompanionServer(applicationContext)
            if (server.start()) {
                companionServer = server
                btnCompanionToggle.text = "Phone Setup: ON"
            }
        }
        refreshStatusBanner()
    }

    private fun refreshUi() {
        val installed = InstalledAppsHelper.loadLaunchableApps(this)
        adapter.updateItems(installed)

        val totalSecs = WellbeingStore.getAllRules(this).sumOf { it.usedSecondsToday }
        val hrs = totalSecs / 3600
        val mins = (totalSecs % 3600) / 60
        val cfg = WellbeingStore.getGlobalConfig(this)
        tvSummarySubtitle.text =
            "Today: ${hrs}h ${mins}m · Stage 1: ${cfg.stage1Minutes}m toast · Stage 2: ${cfg.stage2Minutes}m ${cfg.stage2Action.name.lowercase().replace('_', ' ')}"

        refreshStatusBanner()
    }

    private fun refreshStatusBanner() {
        val server = companionServer
        if (server != null && server.isRunning()) {
            tvStatusBanner.text =
                "Phone Companion Active · Open ${server.getLanAddress()} on your phone · Pairing Code: ${server.pairingCode}"
            tvStatusBanner.setTextColor(ContextCompat.getColor(this, R.color.tv_accent_green))
            return
        }

        val overlayOk = Settings.canDrawOverlays(this)
        val grayscaleOk = DaltonizerHelper.canControlGrayscale(contentResolver)
        val accessEnabled = isAccessibilityServiceEnabled()

        val missing = mutableListOf<String>()
        if (!accessEnabled) missing.add("Accessibility Service")
        if (!overlayOk) missing.add("Display Overlay")
        if (!grayscaleOk) missing.add("Grayscale Permission (ADB)")

        if (missing.isEmpty()) {
            tvStatusBanner.text = "All Android TV permissions active · 2-stage warnings, grayscale, and lockouts ready."
            tvStatusBanner.setTextColor(ContextCompat.getColor(this, R.color.tv_accent_green))
        } else {
            tvStatusBanner.text = "Setup needed via Wi-Fi ADB: ${missing.joinToString(", ")}"
            tvStatusBanner.setTextColor(ContextCompat.getColor(this, R.color.tv_accent_amber))
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.contains(packageName)
    }
}
