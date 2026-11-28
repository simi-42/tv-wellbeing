package com.zenith.tvwellbeing.ui

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.zenith.tvwellbeing.R
import com.zenith.tvwellbeing.data.Stage2Action
import com.zenith.tvwellbeing.data.WellbeingStore

class SettingsActivity : AppCompatActivity() {

    private var stage1Mins = 5
    private var stage2Mins = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val current = WellbeingStore.getGlobalConfig(this)
        stage1Mins = current.stage1Minutes
        stage2Mins = current.stage2Minutes

        val tvStage1 = findViewById<TextView>(R.id.tvStage1Title)
        val tvStage2 = findViewById<TextView>(R.id.tvStage2Title)
        val switchChime = findViewById<Switch>(R.id.switchStage1Chime)
        val spinnerAction = findViewById<Spinner>(R.id.spinnerGlobalStage2Action)
        val switchPin = findViewById<Switch>(R.id.switchRequirePin)
        val etPin = findViewById<EditText>(R.id.etOverridePin)

        switchChime.isChecked = current.stage1ChimeEnabled
        switchPin.isChecked = current.requirePinForOverride

        val actions = listOf("Black & White (Grayscale)", "50% Screen Dimming", "Warning Banner Only")
        spinnerAction.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, actions)
        spinnerAction.setSelection(
            when (current.stage2Action) {
                Stage2Action.GRAYSCALE -> 0
                Stage2Action.DIM -> 1
                Stage2Action.BANNER_ONLY -> 2
            }
        )

        fun refreshLabels() {
            tvStage1.text = "Stage 1 Warning Toast: $stage1Mins minutes before limit"
            tvStage2.text = "Stage 2 Wind-Down: $stage2Mins minute${if (stage2Mins == 1) "" else "s"} before limit"
        }
        refreshLabels()

        findViewById<Button>(R.id.btnStage1Minus).setOnClickListener {
            stage1Mins = (stage1Mins - 1).coerceAtLeast(2)
            if (stage2Mins >= stage1Mins) stage2Mins = stage1Mins - 1
            refreshLabels()
        }
        findViewById<Button>(R.id.btnStage1Plus).setOnClickListener {
            stage1Mins = (stage1Mins + 1).coerceAtMost(30)
            refreshLabels()
        }
        findViewById<Button>(R.id.btnStage2Minus).setOnClickListener {
            stage2Mins = (stage2Mins - 1).coerceAtLeast(1)
            refreshLabels()
        }
        findViewById<Button>(R.id.btnStage2Plus).setOnClickListener {
            stage2Mins = (stage2Mins + 1).coerceAtMost(15)
            if (stage1Mins <= stage2Mins) stage1Mins = stage2Mins + 1
            refreshLabels()
        }

        findViewById<Button>(R.id.btnResetTodayUsage).setOnClickListener {
            WellbeingStore.resetAllUsageToday(this)
            Toast.makeText(this, "All screen time counters reset for today.", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnBackSettings).setOnClickListener { finish() }

        findViewById<Button>(R.id.btnSaveSettings).setOnClickListener {
            val action = when (spinnerAction.selectedItemPosition) {
                1 -> Stage2Action.DIM
                2 -> Stage2Action.BANNER_ONLY
                else -> Stage2Action.GRAYSCALE
            }

            val typedPin = etPin.text?.toString()?.trim() ?: ""
            val wantPin = switchPin.isChecked
            val newPinHash = if (!wantPin) {
                ""
            } else if (typedPin.length == 4 && typedPin.all { it.isDigit() }) {
                WellbeingStore.hashPin(typedPin)
            } else if (current.pinSha256.isNotBlank()) {
                current.pinSha256
            } else {
                Toast.makeText(this, "Enter a 4-digit PIN to enable PIN protection.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            WellbeingStore.saveGlobalConfig(
                this,
                current.copy(
                    stage1Minutes = stage1Mins,
                    stage1ChimeEnabled = switchChime.isChecked,
                    stage2Minutes = stage2Mins,
                    stage2Action = action,
                    requirePinForOverride = wantPin,
                    pinSha256 = newPinHash
                )
            )
            Toast.makeText(this, "Settings saved.", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
