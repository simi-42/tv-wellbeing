package com.zenith.tvwellbeing.ui

import android.app.AlertDialog
import android.content.Context
import android.view.LayoutInflater
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.zenith.tvwellbeing.R
import com.zenith.tvwellbeing.data.Stage2Action
import com.zenith.tvwellbeing.data.WellbeingStore
import com.zenith.tvwellbeing.service.TvWellbeingAccessibilityService
import com.zenith.tvwellbeing.utils.InstalledTvApp

object AppTimerDialog {

    fun show(context: Context, app: InstalledTvApp, onUpdated: () -> Unit) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_app_timer, null)
        val existing = WellbeingStore.getRule(context, app.packageName)
        var selectedLimit = existing?.dailyLimitMinutes ?: 0

        val tvTitle = view.findViewById<TextView>(R.id.tvDialogAppTitle)
        val tvUsage = view.findViewById<TextView>(R.id.tvDialogUsageInfo)
        val tvLimitLabel = view.findViewById<TextView>(R.id.tvDialogLimitLabel)
        val spinner = view.findViewById<Spinner>(R.id.spinnerAppStage2Action)
        val btnTogglePriority = view.findViewById<Button>(R.id.btnTogglePriority)

        tvTitle.text = app.label
        val usedMins = (existing?.usedSecondsToday ?: 0) / 60
        tvUsage.text = "Used today: ${usedMins}m · 14-day usage: ${app.recentUsageMinutes}m"

        btnTogglePriority.text = if (app.isPriority) {
            "Remove from Priority Group"
        } else {
            "Pin to Priority Group"
        }

        fun refreshLimitText() {
            tvLimitLabel.text = if (selectedLimit <= 0) {
                "Daily Limit: No limit"
            } else {
                "Daily Limit: $selectedLimit minute${if (selectedLimit == 1) "" else "s"}"
            }
        }
        refreshLimitText()

        val options = listOf(
            "Use Global Default",
            "Black & White (Grayscale)",
            "50% Screen Dimming",
            "Warning Banner Only"
        )
        spinner.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options)
        spinner.setSelection(
            when (existing?.customStage2Action) {
                null -> 0
                Stage2Action.GRAYSCALE -> 1
                Stage2Action.DIM -> 2
                Stage2Action.BANNER_ONLY -> 3
            }
        )

        val dialog = AlertDialog.Builder(context)
            .setView(view)
            .create()

        fun adjust(delta: Int) {
            selectedLimit = (selectedLimit + delta).coerceIn(0, 480)
            refreshLimitText()
        }

        view.findViewById<Button>(R.id.btnLimitMinus15).setOnClickListener { adjust(-15) }
        view.findViewById<Button>(R.id.btnLimitMinus5).setOnClickListener { adjust(-5) }
        view.findViewById<Button>(R.id.btnLimitMinus1).setOnClickListener { adjust(-1) }
        view.findViewById<Button>(R.id.btnLimitPlus1).setOnClickListener { adjust(1) }
        view.findViewById<Button>(R.id.btnLimitPlus5).setOnClickListener { adjust(5) }
        view.findViewById<Button>(R.id.btnLimitPlus15).setOnClickListener { adjust(15) }
        view.findViewById<Button>(R.id.btnLimitClear).setOnClickListener {
            selectedLimit = 0
            refreshLimitText()
        }

        btnTogglePriority.setOnClickListener {
            val nextPinned = !app.isPriority
            WellbeingStore.setPriorityOverride(context, app.packageName, nextPinned)
            Toast.makeText(
                context,
                if (nextPinned) "${app.label} pinned to Priority group" else "${app.label} moved to Other Apps",
                Toast.LENGTH_SHORT
            ).show()
            onUpdated()
            dialog.dismiss()
        }

        view.findViewById<Button>(R.id.btnGrace15).setOnClickListener {
            WellbeingStore.grantGraceMinutes(context, app.packageName, 15)
            TvWellbeingAccessibilityService.requestImmediateRefresh()
            Toast.makeText(context, "Added +15m grace for ${app.label}", Toast.LENGTH_SHORT).show()
            onUpdated()
            dialog.dismiss()
        }

        view.findViewById<Button>(R.id.btnUnlockToday).setOnClickListener {
            WellbeingStore.unlockForRestOfToday(context, app.packageName)
            TvWellbeingAccessibilityService.requestImmediateRefresh()
            Toast.makeText(context, "${app.label} unlocked for today", Toast.LENGTH_SHORT).show()
            onUpdated()
            dialog.dismiss()
        }

        view.findViewById<Button>(R.id.btnDialogCancel).setOnClickListener { dialog.dismiss() }

        view.findViewById<Button>(R.id.btnDialogSave).setOnClickListener {
            val customAction = when (spinner.selectedItemPosition) {
                1 -> Stage2Action.GRAYSCALE
                2 -> Stage2Action.DIM
                3 -> Stage2Action.BANNER_ONLY
                else -> null
            }
            WellbeingStore.upsertRule(context, app.packageName, app.label, selectedLimit, customAction)
            TvWellbeingAccessibilityService.requestImmediateRefresh()
            Toast.makeText(
                context,
                if (selectedLimit > 0) "${app.label} set to ${selectedLimit}m/day" else "${app.label} limit removed",
                Toast.LENGTH_SHORT
            ).show()
            onUpdated()
            dialog.dismiss()
        }

        dialog.show()
    }
}
