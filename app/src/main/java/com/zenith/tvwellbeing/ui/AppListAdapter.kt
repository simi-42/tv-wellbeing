package com.zenith.tvwellbeing.ui

import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.zenith.tvwellbeing.R
import com.zenith.tvwellbeing.data.WellbeingStore
import com.zenith.tvwellbeing.utils.InstalledTvApp

class AppListAdapter(
    private val context: Context,
    private var items: List<InstalledTvApp>,
    private val onClick: (InstalledTvApp) -> Unit
) : RecyclerView.Adapter<AppListAdapter.AppViewHolder>() {

    private val grayscaleFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })

    class AppViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.ivAppIcon)
        val name: TextView = view.findViewById(R.id.tvAppName)
        val pkg: TextView = view.findViewById(R.id.tvAppPackage)
        val usage: TextView = view.findViewById(R.id.tvAppUsage)
        val status: TextView = view.findViewById(R.id.tvAppStatus)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_tv_app, parent, false)
        return AppViewHolder(v)
    }

    override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
        val app = items[position]
        val rule = WellbeingStore.getRule(context, app.packageName)
        val isLocked = rule?.isLockedNow() == true

        holder.icon.setImageDrawable(app.icon)
        // Turn expired app icon grayscale inside the TV app list
        if (isLocked) {
            holder.icon.colorFilter = grayscaleFilter
            holder.icon.alpha = 0.5f
        } else {
            holder.icon.colorFilter = null
            holder.icon.alpha = 1.0f
        }

        holder.name.text = app.label
        holder.pkg.text = app.packageName

        val usedMins = (rule?.usedSecondsToday ?: 0) / 60
        val limitMins = rule?.dailyLimitMinutes ?: 0

        if (limitMins > 0) {
            holder.usage.text = "${usedMins}m / ${limitMins}m"
            when {
                rule?.unlockedForToday == true -> {
                    holder.status.text = "Unlocked for today"
                    holder.status.setTextColor(ContextCompat.getColor(context, R.color.tv_accent_green))
                }
                isLocked -> {
                    holder.status.text = "PAUSED · Limit reached"
                    holder.status.setTextColor(ContextCompat.getColor(context, R.color.tv_accent_red))
                }
                else -> {
                    val leftMins = maxOf(1, (rule?.remainingSeconds() ?: 0) / 60)
                    holder.status.text = "${leftMins}m left today"
                    holder.status.setTextColor(ContextCompat.getColor(context, R.color.tv_accent_green))
                }
            }
        } else {
            holder.usage.text = "${usedMins}m used"
            holder.status.text = "No daily timer"
            holder.status.setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
        }

        holder.itemView.setOnClickListener { onClick(app) }
    }

    override fun getItemCount(): Int = items.size

    fun updateItems(newItems: List<InstalledTvApp>) {
        items = newItems
        notifyDataSetChanged()
    }
}
