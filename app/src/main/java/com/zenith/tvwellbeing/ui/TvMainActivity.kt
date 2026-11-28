package com.zenith.tvwellbeing.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.zenith.tvwellbeing.R
import com.zenith.tvwellbeing.data.WellbeingStore
import com.zenith.tvwellbeing.service.LocalCompanionServer
import com.zenith.tvwellbeing.service.TvWellbeingAccessibilityService
import com.zenith.tvwellbeing.utils.DaltonizerHelper
import com.zenith.tvwellbeing.utils.InstalledAppsHelper
import com.zenith.tvwellbeing.utils.QrCodeHelper

class TvMainActivity : AppCompatActivity() {

    private lateinit var adapter: AppListAdapter
    private lateinit var tvStatusBanner: TextView
    private lateinit var tvSummarySubtitle: TextView
    private lateinit var btnCompanionToggle: Button
    private lateinit var layoutQrCard: LinearLayout
    private lateinit var ivCompanionQr: ImageView
    private lateinit var tvQrUrl: TextView
    private lateinit var tvQrCodeText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tv_main)
        WellbeingStore.init(this)

        tvStatusBanner = findViewById(R.id.tvStatusBanner)
        tvSummarySubtitle = findViewById(R.id.tvSummarySubtitle)
        btnCompanionToggle = findViewById(R.id.btnCompanionToggle)
        layoutQrCard = findViewById(R.id.layoutQrCard)
        ivCompanionQr = findViewById(R.id.ivCompanionQr)
        tvQrUrl = findViewById(R.id.tvQrUrl)
        tvQrCodeText = findViewById(R.id.tvQrCodeText)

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
        TvWellbeingAccessibilityService.isOwnActivityVisible = true
        WellbeingStore.ensureMidnightReset(this)
        refreshUi()
    }

    override fun onPause() {
        TvWellbeingAccessibilityService.isOwnActivityVisible = false
        super.onPause()
    }

    private fun toggleCompanionServer() {
        if (LocalCompanionServer.isRunning()) {
            LocalCompanionServer.stop()
        } else {
            LocalCompanionServer.start(applicationContext)
        }
        refreshCompanionUi()
        refreshStatusBanner()
    }

    private fun refreshUi() {
        val installed = InstalledAppsHelper.loadLaunchableApps(this)
        adapter.updateItems(installed)

        val totalSecs = WellbeingStore.getAllRules(this).sumOf { it.usedSecondsToday }
        val hrs = totalSecs / 3600
        val mins = (totalSecs % 3600) / 60
        val cfg = WellbeingStore.getGlobalConfig(this)
        val btLabel = if (cfg.bedtimeForceNow) {
            "Bedtime: ON (${cfg.bedtimeIntensity}%)"
        } else if (cfg.bedtimeEnabled) {
            "Bedtime: %02d:%02d–%02d:%02d".format(cfg.bedtimeStartHour, cfg.bedtimeStartMinute, cfg.bedtimeEndHour, cfg.bedtimeEndMinute)
        } else {
            "Bedtime: OFF"
        }
        tvSummarySubtitle.text =
            "Today: ${hrs}h ${mins}m · Stage 1: ${cfg.stage1Minutes}m · Stage 2: ${cfg.stage2Minutes}m · $btLabel"

        refreshCompanionUi()
        refreshStatusBanner()
    }

    private fun refreshCompanionUi() {
        if (LocalCompanionServer.isRunning()) {
            btnCompanionToggle.text = "Phone Setup: ON"
            layoutQrCard.visibility = View.VISIBLE
            val baseUrl = LocalCompanionServer.getLanBaseUrl()
            val qrUrl = LocalCompanionServer.getQrPairUrl()
            tvQrUrl.text = baseUrl
            tvQrCodeText.text = "Code: ${LocalCompanionServer.pairingCode}"
            ivCompanionQr.setImageBitmap(QrCodeHelper.generate(qrUrl, 360))
        } else {
            btnCompanionToggle.text = "Phone Setup: OFF"
            layoutQrCard.visibility = View.GONE
        }
    }

    private fun refreshStatusBanner() {
        if (LocalCompanionServer.isRunning()) {
            tvStatusBanner.text =
                "Phone Companion Active · Scan the QR code or open ${LocalCompanionServer.getLanBaseUrl()} (Code: ${LocalCompanionServer.pairingCode})"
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
            tvStatusBanner.text = "All Android TV permissions active · Timers, grayscale, bedtime filter, and lockouts ready."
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
