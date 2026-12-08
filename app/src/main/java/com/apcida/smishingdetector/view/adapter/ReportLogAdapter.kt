package com.apcida.smishingdetector.view.adapter

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.apcida.smishingdetector.databinding.ItemReportLogBinding
import com.apcida.smishingdetector.model.entity.Report
import com.apcida.smishingdetector.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ReportLogAdapter(light: Boolean = false) : ListAdapter<Report, ReportLogAdapter.ReportViewHolder>(
    ReportDiffCallback()
) {

    private var lightMode = light

    fun setLightMode(light: Boolean) {
        if (lightMode == light) return
        lightMode = light
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ReportViewHolder {
        val binding = ItemReportLogBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ReportViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ReportViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ReportViewHolder(
        private val binding: ItemReportLogBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(report: Report) {
            binding.apply {
                val context = root.context
                root.setCardBackgroundColor(ContextCompat.getColor(context,
                    if (lightMode) R.color.white else R.color.messages_surface))
                root.strokeColor = ContextCompat.getColor(context,
                    if (lightMode) R.color.messages_light_divider else R.color.messages_surface)
                root.strokeWidth = if (lightMode)
                    (context.resources.displayMetrics.density + 0.5f).toInt() else 0
                val primary = ContextCompat.getColor(context,
                    if (lightMode) R.color.messages_light_text else R.color.messages_text)
                textReportType.setTextColor(primary)
                textReportRemarks.setTextColor(primary)
                textReportTime.setTextColor(ContextCompat.getColor(context,
                    if (lightMode) R.color.messages_light_muted else R.color.messages_text_muted))

                textReportType.text = report.reportType

                textReportStatus.text = if (report.isSent) "UPLOADED" else "PENDING"
                textReportStatus.setBackgroundResource(if (report.isSent)
                    R.drawable.bg_report_status_uploaded else R.drawable.bg_report_status_pending)
                reportStatusDot.backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(root.context,
                        if (report.isSent) R.color.messages_safe else R.color.messages_scam))

                val sdf = SimpleDateFormat(
                    "MMMM dd, yyyy  HH:mm",
                    Locale.getDefault()
                )
                textReportTime.text = sdf.format(Date(report.reportedAt))

                if (!report.remarks.isNullOrBlank()) {
                    textReportRemarks.visibility = View.VISIBLE
                    textReportRemarks.text = report.remarks
                } else {
                    textReportRemarks.visibility = View.GONE
                }
            }
        }
    }

    class ReportDiffCallback : DiffUtil.ItemCallback<Report>() {
        override fun areItemsTheSame(oldItem: Report, newItem: Report): Boolean {
            return oldItem.reportId == newItem.reportId
        }

        override fun areContentsTheSame(oldItem: Report, newItem: Report): Boolean {
            return oldItem == newItem
        }
    }
}
