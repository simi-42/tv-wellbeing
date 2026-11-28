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

sealed class AppListRow {
    data class SectionHeader(val title: String, val subtitle: String) : AppListRow()
    data class AppItem(val app: InstalledTvApp) : AppListRow()
}

class AppListAdapter(
    private val context: Context,
    private var rows: List<AppListRow>,
    private val onClick: (InstalledTvApp) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_APP = 1
    }

    private val grayscaleFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })

    class HeaderViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.tvSectionTitle)
        val subtitle: TextView = view.findViewById(R.id.tvSectionSubtitle)
    }

    class AppViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.ivAppIcon)
        val name: TextView = view.findViewById(R.id.tvAppName)
        val pkg: TextView = view.findViewById(R.id.tvAppPackage)
        val usage: TextView = view.findViewById(R.id.tvAppUsage)
        val status: TextView = view.findViewById(R.id.tvAppStatus)
    }

    override fun getItemViewType(position: Int): Int {
        return when (rows[position]) {
            is AppListRow.SectionHeader -> VIEW_TYPE_HEADER
            is AppListRow.AppItem -> VIEW_TYPE_APP
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_HEADER) {
            HeaderViewHolder(inflater.inflate(R.layout.item_section_header, parent, false))
        } else {
            AppViewHolder(inflater.inflate(R.layout.item_tv_app, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is AppListRow.SectionHeader -> {
                val h = holder as HeaderViewHolder
                h.title.text = row.title
                h.subtitle.text = row.subtitle
            }
            is AppListRow.AppItem -> {
                val h = holder as AppViewHolder
                val app = row.app
                val rule = WellbeingStore.getRule(context, app.packageName)
                val isLocked = rule?.isLockedNow() == true

                h.icon.setImageDrawable(app.icon)
                if (isLocked) {
                    h.icon.colorFilter = grayscaleFilter
                    h.icon.alpha = 0.5f
                } else {
                    h.icon.colorFilter = null
                    h.icon.alpha = 1.0f
                }

                h.name.text = app.label
                h.pkg.text = if (app.recentUsageMinutes > 0) {
                    "${app.recentUsageMinutes}m in last 14 days · ${app.packageName}"
                } else {
                    app.packageName
                }

                val usedMins = (rule?.usedSecondsToday ?: 0) / 60
                val limitMins = rule?.dailyLimitMinutes ?: 0

                if (limitMins > 0) {
                    h.usage.text = "${usedMins}m / ${limitMins}m"
                    when {
                        rule?.unlockedForToday == true -> {
                            h.status.text = "Unlocked for today"
                            h.status.setTextColor(ContextCompat.getColor(context, R.color.tv_accent_green))
                        }
                        isLocked -> {
                            h.status.text = "PAUSED · Limit reached"
                            h.status.setTextColor(ContextCompat.getColor(context, R.color.tv_accent_red))
                        }
                        else -> {
                            val leftMins = maxOf(1, (rule?.remainingSeconds() ?: 0) / 60)
                            h.status.text = "${leftMins}m left today"
                            h.status.setTextColor(ContextCompat.getColor(context, R.color.tv_accent_green))
                        }
                    }
                } else {
                    h.usage.text = "${usedMins}m used"
                    h.status.text = "No daily timer"
                    h.status.setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
                }

                h.itemView.setOnClickListener { onClick(app) }
            }
        }
    }

    override fun getItemCount(): Int = rows.size

    fun updateGroupedItems(priorityApps: List<InstalledTvApp>, otherApps: List<InstalledTvApp>) {
        val next = mutableListOf<AppListRow>()
        if (priorityApps.isNotEmpty()) {
            next.add(AppListRow.SectionHeader("PRIORITY & TIMED APPS", "Ordered by usage frequency"))
            priorityApps.forEach { next.add(AppListRow.AppItem(it)) }
        }
        if (otherApps.isNotEmpty()) {
            next.add(AppListRow.SectionHeader("OTHER INSTALLED APPS", "Ordered by usage frequency"))
            otherApps.forEach { next.add(AppListRow.AppItem(it)) }
        }
        rows = next
        notifyDataSetChanged()
    }
}
