package com.apcida.smishingdetector.view.dialog

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.apcida.smishingdetector.R
import com.apcida.smishingdetector.databinding.DialogReportFormBinding
import com.apcida.smishingdetector.model.data.ProcessingState
import com.apcida.smishingdetector.model.entity.Message
import com.apcida.smishingdetector.util.AppearanceSettings
import com.apcida.smishingdetector.util.Constants

class ReportFormDialog(
    private val context: Context,
    private val message: Message,
    private val onReportSubmitted: (String, String?, Boolean) -> Unit
) {

    fun show() {

        // Inflate your custom XML
        val binding = DialogReportFormBinding.inflate(
            LayoutInflater.from(context)
        )
        val light = AppearanceSettings.isLight(context)
        if (light) applyLightAppearance(binding)

        val reportTypes = listOf(
            Constants.REPORT_NOT_SCANNED,
            Constants.REPORT_ANALYSIS_INCOMPLETE,
            Constants.REPORT_MISSED_SCAM,
            Constants.REPORT_FALSE_ALERT,
            Constants.REPORT_OTHER
        )

        val spinnerAdapter = ArrayAdapter(
            context,
            if (light) R.layout.item_report_spinner_light else R.layout.item_report_spinner,
            reportTypes
        )

        spinnerAdapter.setDropDownViewResource(if (light)
            R.layout.item_report_spinner_dropdown_light else R.layout.item_report_spinner_dropdown)

        binding.spinnerReportType.adapter = spinnerAdapter
        val suggestedType = when {
            message.processingState == ProcessingState.AI_FAILED.name -> Constants.REPORT_ANALYSIS_INCOMPLETE
            message.processingState != ProcessingState.COMPLETED.name -> Constants.REPORT_OTHER
            message.isFlagged -> Constants.REPORT_FALSE_ALERT
            else -> Constants.REPORT_MISSED_SCAM
        }
        binding.spinnerReportType.setSelection(reportTypes.indexOf(suggestedType))
        if (light) {
            binding.spinnerReportType.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    binding.inputRemarks.hint = when (reportTypes[position]) {
                        Constants.REPORT_ANALYSIS_INCOMPLETE ->
                            "Tell us what happened when the analysis failed..."
                        Constants.REPORT_NOT_SCANNED -> "Tell us why this message was not scanned..."
                        Constants.REPORT_MISSED_SCAM -> "Tell us what seemed suspicious..."
                        Constants.REPORT_FALSE_ALERT -> "Tell us why this message is legitimate..."
                        else -> "Tell us what happened..."
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }

        var sheetView: View? = null
        fun resizeSheet() {
            val smsPreviewVisible = binding.textSmsPreview.visibility == View.VISIBLE
            val heightFraction = if (smsPreviewVisible) 0.88f else if (light) 0.70f else 0.76f
            sheetView?.let { sheet ->
                sheet.layoutParams.height =
                    (context.resources.displayMetrics.heightPixels * heightFraction).toInt()
                sheet.requestLayout()
            }
        }

        val canShareSms = message.content.isNotBlank() && message.content.length <= 4000
        binding.checkboxShareSms.isEnabled = canShareSms
        binding.textSmsPreview.text = message.content
        binding.textSmsPreview.visibility = View.GONE
        binding.btnSubmitReport.isEnabled = false
        binding.checkboxShareSms.setOnCheckedChangeListener { _, checked ->
            binding.btnSubmitReport.isEnabled = checked && canShareSms
            binding.textSmsPreview.visibility = if (checked) View.VISIBLE else View.GONE
            resizeSheet()
        }
        if (!canShareSms) {
            binding.checkboxShareSms.text = "This SMS is empty or too long to report (maximum 4,000 characters)."
        }
        binding.layoutReportPrivacyToggle.setOnClickListener {
            val expanded = binding.textReportPrivacyDetails.visibility == View.VISIBLE
            binding.textReportPrivacyDetails.visibility = if (expanded) View.GONE else View.VISIBLE
            binding.iconReportPrivacyChevron.rotation = if (expanded) 0f else 180f
            binding.layoutReportPrivacyToggle.contentDescription =
                if (expanded) "Report privacy details, collapsed" else "Report privacy details, expanded"
        }
        binding.layoutReportPrivacyToggle.contentDescription = "Report privacy details, collapsed"


        val dialog = BottomSheetDialog(context, if (light)
            R.style.ThemeOverlay_ApCiDa_MessagesBottomSheet_Light
        else R.style.ThemeOverlay_ApCiDa_MessagesBottomSheet)
        dialog.setContentView(binding.root)


        // Custom CANCEL button
        binding.btnCancelReport.setOnClickListener {

            dialog.dismiss()
        }


        // Custom SUBMIT button
        binding.btnSubmitReport.setOnClickListener {

            val reportType =
                binding.spinnerReportType
                    .selectedItem
                    ?.toString()
                    ?: Constants.REPORT_OTHER

            val remarksText =
                binding.inputRemarks
                    .text
                    ?.toString()
                    ?.trim()

            val remarks =
                if (remarksText.isNullOrEmpty()) {
                    null
                } else {
                    remarksText
                }

            // Send result back to MessageDetailFragment
            if (!binding.checkboxShareSms.isChecked || !canShareSms) return@setOnClickListener
            onReportSubmitted(reportType, remarks, binding.checkboxShareSms.isChecked)

            dialog.dismiss()
        }


        dialog.show()
        dialog.behavior.setShouldRemoveExpandedCorners(false)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.findViewById<View>(com.google.android.material.R.id.container)
            ?.setBackgroundColor(Color.TRANSPARENT)
        dialog.findViewById<View>(com.google.android.material.R.id.coordinator)
            ?.setBackgroundColor(Color.TRANSPARENT)
        sheetView = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?.apply {
                setBackgroundColor(Color.TRANSPARENT)
                val cornerRadius = 36f * resources.displayMetrics.density
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, cornerRadius)
                    }
                }
                clipToOutline = true
            }
        binding.root.clipToOutline = true
        resizeSheet()
        binding.spinnerReportType.post {
            binding.spinnerReportType.dropDownWidth = binding.spinnerReportType.width
            binding.spinnerReportType.dropDownHorizontalOffset =
                -binding.spinnerReportType.paddingStart
        }
        dialog.window?.let { window ->
            window.isNavigationBarContrastEnforced = false
            WindowInsetsControllerCompat(window, window.decorView)
                .isAppearanceLightNavigationBars = light
        }
    }

    private fun applyLightAppearance(binding: DialogReportFormBinding) {
        fun color(id: Int) = ContextCompat.getColor(context, id)
        val primary = color(R.color.messages_light_text)
        val muted = color(R.color.messages_light_muted)
        binding.apply {
            root.setBackgroundResource(R.drawable.bg_report_light_sheet)
            reportDragHandle.setBackgroundResource(R.drawable.bg_report_light_handle)
            listOf(textReportTitle, textReportDescription, textReportQuestion,
                checkboxShareSms).forEach { it.setTextColor(primary) }
            reportHeaderDivider.setBackgroundColor(color(R.color.messages_light_divider))
            reportReasonContainer.setBackgroundResource(R.drawable.bg_report_light_reason)
            spinnerReportType.setPopupBackgroundResource(R.drawable.bg_report_light_dropdown)
            iconReportReasonChevron.imageTintList = ColorStateList.valueOf(muted)
            val detailsLabel = SpannableString("Additional details (Optional)")
            detailsLabel.setSpan(ForegroundColorSpan(muted),
                detailsLabel.indexOf("(Optional)"), detailsLabel.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            textReportDetailsLabel.text = detailsLabel
            textReportDetailsLabel.setTextColor(primary)
            inputRemarks.setBackgroundResource(R.drawable.bg_report_light_details)
            inputRemarks.setTextColor(primary)
            inputRemarks.setHintTextColor(muted)
            checkboxShareSms.buttonTintList = null
            (checkboxShareSms as? AppCompatCheckBox)?.supportButtonTintList = null
            checkboxShareSms.buttonDrawable = null
            checkboxShareSms.compoundDrawableTintList = null
            checkboxShareSms.setCompoundDrawablesWithIntrinsicBounds(
                ContextCompat.getDrawable(context, R.drawable.bg_report_light_consent_checkbox),
                null, null, null)
            checkboxShareSms.compoundDrawablePadding =
                (6f * context.resources.displayMetrics.density + 0.5f).toInt()
            listOf(textReportConsentDescription, textReportPrivacyDetails,
                btnCancelReport).forEach { it.setTextColor(muted) }
            textReportPrivacyToggle.setTextColor(color(R.color.messages_orange))
            iconReportPrivacyChevron.imageTintList =
                ColorStateList.valueOf(color(R.color.messages_orange))
            textSmsPreview.setBackgroundResource(R.drawable.bg_report_light_details)
            textSmsPreview.setTextColor(primary)
            reportActionsContainer.setBackgroundColor(color(R.color.messages_light_bg))
            btnSubmitReport.setTextColor(color(R.color.messages_text))
            btnSubmitReport.elevation = 0f
            btnSubmitReport.stateListAnimator = null
        }
    }
}
