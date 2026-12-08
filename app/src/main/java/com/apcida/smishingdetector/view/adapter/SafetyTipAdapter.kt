package com.apcida.smishingdetector.view.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.apcida.smishingdetector.R
import com.apcida.smishingdetector.databinding.ItemSafetyTipBinding
import com.apcida.smishingdetector.model.entity.SafetyTip

class SafetyTipAdapter(private val light: Boolean) : ListAdapter<SafetyTip, SafetyTipAdapter.TipViewHolder>(
    TipDiffCallback()
) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TipViewHolder {
        val binding = ItemSafetyTipBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return TipViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TipViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class TipViewHolder(
        private val binding: ItemSafetyTipBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            val context = binding.root.context
            fun color(id: Int) = ContextCompat.getColor(context, id)
            binding.root.setCardBackgroundColor(color(if (light) R.color.white
                else R.color.messages_surface))
            binding.root.strokeColor = color(if (light) R.color.messages_light_divider
                else R.color.messages_border)
            binding.textTipTitle.setTextColor(color(if (light) R.color.messages_light_text
                else R.color.messages_text))
            binding.textTipContent.setTextColor(color(if (light) R.color.messages_light_muted
                else R.color.messages_text_secondary))
            binding.textTipCategory.setTextColor(color(R.color.messages_orange))
            binding.textTipCategory.setBackgroundResource(if (light) R.drawable.bg_tip_chip_light
                else R.drawable.bg_tip_chip)
        }

        fun bind(tip: SafetyTip) {
            binding.apply {
                textTipTitle.text = tip.title
                textTipContent.text = tip.content
                textTipCategory.text = tip.category?.replace('_', ' ') ?: "GENERAL"
            }
        }
    }

    class TipDiffCallback : DiffUtil.ItemCallback<SafetyTip>() {
        override fun areItemsTheSame(oldItem: SafetyTip, newItem: SafetyTip): Boolean {
            return oldItem.tipId == newItem.tipId
        }

        override fun areContentsTheSame(oldItem: SafetyTip, newItem: SafetyTip): Boolean {
            return oldItem == newItem
        }
    }
}
