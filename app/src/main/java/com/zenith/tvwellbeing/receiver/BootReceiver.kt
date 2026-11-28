package com.zenith.tvwellbeing.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.zenith.tvwellbeing.data.WellbeingStore
import com.zenith.tvwellbeing.utils.DaltonizerHelper

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            // Ensure TV always boots back in full color and checks daily rollover
            DaltonizerHelper.setGrayscaleEnabled(context.contentResolver, false)
            WellbeingStore.init(context)
            WellbeingStore.ensureMidnightReset(context)
        }
    }
}
