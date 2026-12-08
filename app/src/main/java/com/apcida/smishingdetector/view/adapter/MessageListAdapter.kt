package com.apcida.smishingdetector.view.adapter

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.text.format.DateFormat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.apcida.smishingdetector.R
import com.apcida.smishingdetector.databinding.ItemMessageBinding
import com.apcida.smishingdetector.model.entity.Message
import com.apcida.smishingdetector.view.presentation.DetectionPresentation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class MessageListAdapter(
    private val onMessageClick: (Message) -> Unit,
    private val isUnread: (Message) -> Boolean,
    light: Boolean = false
) : ListAdapter<Message, MessageListAdapter.MessageViewHolder>(MessageDiffCallback()) {

    private var contactNames: Map<String, String> = emptyMap()
    private var lightMode = light

    fun setLightMode(light: Boolean) {
        if (lightMode == light) return
        lightMode = light
        notifyDataSetChanged()
    }

    fun setContactNames(names: Map<String, String>) {
        if (contactNames == names) return
        contactNames = names
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val binding = ItemMessageBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return MessageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class MessageViewHolder(
        private val binding: ItemMessageBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(message: Message) {
            binding.apply {
                val context = root.context
                val unread = isUnread(message)
                val presentation = DetectionPresentation.forMessage(message)

                textSender.text = message.senderAddress?.let { contactNames[it] ?: it }
                    ?: context.getString(R.string.unknown_sender)

                // Message preview — first 100 characters
                textPreview.text = message.content.take(100)

                // Time
                textTime.text = formatTime(message.receivedAt, context)

                val indicatorColor = when (presentation.tone) {
                    DetectionPresentation.Tone.SCAM -> ContextCompat.getColor(context, R.color.messages_scam)
                    DetectionPresentation.Tone.SUSPICIOUS -> ContextCompat.getColor(context, R.color.messages_suspicious)
                    DetectionPresentation.Tone.UNVERIFIED -> ContextCompat.getColor(context, R.color.messages_unverified)
                    DetectionPresentation.Tone.SAFE -> ContextCompat.getColor(context, R.color.messages_safe)
                }

                avatarCircle.setCardBackgroundColor(ContextCompat.getColor(
                    context, if (lightMode) R.color.messages_light_avatar
                    else R.color.messages_surface_raised
                ))
                avatarIcon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(
                    context, if (lightMode) R.color.messages_light_text else R.color.messages_text))
                avatarIcon.setImageResource(if (lightMode) R.drawable.ic_person_outline_light
                    else R.drawable.ic_person)
                unreadDot.visibility = if (unread) View.VISIBLE else View.GONE
                cardMessage.setCardBackgroundColor(ContextCompat.getColor(
                    context, if (lightMode) R.color.messages_light_bg else R.color.messages_bg
                ))
                textSender.setTextColor(ContextCompat.getColor(context,
                    if (lightMode) R.color.messages_light_text else R.color.messages_text))
                textPreview.setTextColor(ContextCompat.getColor(context,
                    if (lightMode) R.color.messages_light_muted else R.color.messages_text_secondary))
                textTime.setTextColor(ContextCompat.getColor(context,
                    if (lightMode) R.color.messages_light_muted else R.color.messages_text_muted))
                rowDivider.setBackgroundColor(ContextCompat.getColor(context,
                    if (lightMode) R.color.messages_light_divider else R.color.messages_row_divider))

                textRiskBadge.visibility = View.VISIBLE
                textRiskBadge.text = presentation.verdict
                textAnalysisSource.text = presentation.aiStatusLabel
                textAnalysisSource.setBackgroundResource(if (lightMode)
                    R.drawable.bg_messages_light_ai_status else R.drawable.bg_messages_ai_status)
                textAnalysisSource.setTextColor(ContextCompat.getColor(context,
                    R.color.messages_orange))
                val badgeBackground = when (presentation.tone) {
                    DetectionPresentation.Tone.SCAM -> R.drawable.bg_messages_badge_scam
                    DetectionPresentation.Tone.SUSPICIOUS -> if (lightMode)
                        R.drawable.bg_messages_light_badge_suspicious
                        else R.drawable.bg_messages_badge_suspicious
                    DetectionPresentation.Tone.UNVERIFIED -> if (lightMode)
                        R.drawable.bg_messages_light_badge_unverified
                        else R.drawable.bg_messages_badge_unverified
                    DetectionPresentation.Tone.SAFE -> R.drawable.bg_messages_badge_safe
                }

                textRiskBadge.setBackgroundResource(badgeBackground)
                textRiskBadge.setTextColor(
                    if (presentation.tone == DetectionPresentation.Tone.SCAM ||
                        presentation.tone == DetectionPresentation.Tone.SAFE) {
                        ContextCompat.getColor(context, R.color.messages_text)
                    } else if (lightMode && presentation.tone == DetectionPresentation.Tone.UNVERIFIED) {
                        ContextCompat.getColor(context, R.color.inbox_pending)
                    } else if (lightMode && presentation.tone == DetectionPresentation.Tone.SUSPICIOUS) {
                        ContextCompat.getColor(context, R.color.inbox_suspicious)
                    } else indicatorColor
                )

                // Click listener
                cardMessage.setOnClickListener {
                    onMessageClick(message)
                }
            }
        }

        private fun formatTime(timestamp: Long, context: android.content.Context): String {
            val received = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault())
            val today = LocalDate.now(received.zone)
            val pattern = when {
                received.toLocalDate() == today ->
                    if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
                received.year == today.year -> "MMM d"
                else -> "MMM d, yyyy"
            }
            return DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).format(received)
        }
    }

    class MessageDiffCallback : DiffUtil.ItemCallback<Message>() {
        override fun areItemsTheSame(oldItem: Message, newItem: Message): Boolean {
            return oldItem.messageId == newItem.messageId
        }

        override fun areContentsTheSame(oldItem: Message, newItem: Message): Boolean {
            return oldItem == newItem
        }
    }
}
