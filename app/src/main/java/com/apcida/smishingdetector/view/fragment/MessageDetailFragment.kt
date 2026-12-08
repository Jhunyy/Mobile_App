package com.apcida.smishingdetector.view.fragment

import android.content.res.ColorStateList
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.apcida.smishingdetector.backend.database.AppDatabase
import com.apcida.smishingdetector.R
import com.apcida.smishingdetector.BuildConfig
import com.apcida.smishingdetector.backend.reporting.ReportSnapshotFactory
import com.apcida.smishingdetector.backend.worker.ReportUploadWorker
import com.apcida.smishingdetector.backend.repository.MessageRepository
import com.apcida.smishingdetector.backend.repository.ReportRepository
import com.apcida.smishingdetector.databinding.FragmentMessageDetailBinding
import com.apcida.smishingdetector.model.entity.Message
import com.apcida.smishingdetector.view.presentation.DetectionPresentation
import com.apcida.smishingdetector.util.AppearanceSettings
import com.apcida.smishingdetector.util.ContactNameResolver
import com.apcida.smishingdetector.view.dialog.ReportFormDialog
import com.apcida.smishingdetector.view.widget.PullToRefreshLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MessageDetailFragment : Fragment() {

    private var _binding: FragmentMessageDetailBinding? = null
    private val binding get() = _binding!!

    private lateinit var messageRepository: MessageRepository
    private lateinit var reportRepository: ReportRepository
    private lateinit var pullToRefresh: PullToRefreshLayout

    private var currentMessage: Message? = null
    private var technicalExpanded = false
    private var senderName: String? = null
    private var senderLookupJob: Job? = null
    private var lastResolvedAddress: String? = null
    private var lastNamesEnabled = false
    private var observingContacts = false
    private val contactsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshSenderName(force = true)
        }
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            applyAppearance()
            if (ContactNameResolver.isEnabled(requireContext()) && !observingContacts) {
                requireContext().contentResolver.registerContentObserver(
                    ContactsContract.Contacts.CONTENT_URI, true, contactsObserver
                )
                observingContacts = true
            }
            refreshSenderName(force = true)
        }
    }

    override fun onPause() {
        senderLookupJob?.cancel()
        if (observingContacts) {
            requireContext().contentResolver.unregisterContentObserver(contactsObserver)
            observingContacts = false
        }
        super.onPause()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {

        _binding = FragmentMessageDetailBinding.inflate(
            inflater,
            container,
            false
        )
        pullToRefresh = PullToRefreshLayout(requireContext()).apply {
            setIndicatorColor(ContextCompat.getColor(requireContext(), R.color.messages_orange))
            setContent(binding.root)
        }
        return pullToRefresh
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?
    ) {
        super.onViewCreated(view, savedInstanceState)

        applyAppearance()
        setupRepositories()
        setupBackButton()
        setupActionButtons()

        // Get the message ID passed from MessagesFragment
        val messageId = arguments?.getLong("messageId") ?: return

        observeMessage(messageId)
        setupPullToRefresh(messageId)
    }

    /**
     * Initialize repositories used by this screen.
     */
    private fun setupRepositories() {

        val database = AppDatabase.getInstance(
            requireContext()
        )

        messageRepository = MessageRepository(
            database.messageDao()
        )

        reportRepository = ReportRepository(
            database.reportDao()
        )

    }

    private fun applyAppearance() {
        val light = AppearanceSettings.isLight(requireContext())
        fun color(id: Int) = ContextCompat.getColor(requireContext(), id)
        fun tint(id: Int) = ColorStateList.valueOf(color(id))
        val primary = if (light) R.color.messages_light_text else R.color.messages_text
        val muted = if (light) R.color.messages_light_muted else R.color.messages_text_muted

        binding.apply {
            root.setBackgroundColor(color(if (light) R.color.messages_light_bg else R.color.messages_bg))
            btnBack.setBackgroundResource(if (light) R.drawable.bg_messages_light_search
                else R.drawable.bg_messages_control)
            btnBack.imageTintList = tint(primary)
            cardSenderAvatar.setCardBackgroundColor(color(if (light) R.color.messages_light_avatar
                else R.color.messages_surface_raised))
            iconSenderAvatar.setImageResource(if (light) R.drawable.ic_person_outline_light
                else R.drawable.ic_person)
            iconSenderAvatar.imageTintList = tint(primary)
            listOf(textSenderValue, textMessageContentTitle, textMessageContent,
                textAnalysisResultTitle, textAnalysisHeadline, textAnalysisSummary,
                textWhyResultTitle, textGemmaRationale, textRiskScore,
                textGemmaRawReason).forEach { it.setTextColor(color(primary)) }
            listOf(textReceivedAt, textAiAssisted, btnDelete, btnIgnore)
                .forEach { it.setTextColor(color(muted)) }
            listOf(textSenderAddress, textRiskBreakdown, textGemmaClassification,
                textGemmaConfidence).forEach { it.setTextColor(color(if (light)
                    R.color.messages_light_muted else R.color.messages_text_secondary)) }
            textRecentSenderHistory.setTextColor(color(if (light) R.color.messages_orange
                else R.color.messages_suspicious))

            cardRiskStatus.setCardBackgroundColor(color(if (light) R.color.white
                else R.color.messages_surface))
            cardRiskStatus.strokeColor = color(if (light) R.color.messages_light_divider
                else R.color.messages_surface)
            cardRiskStatus.strokeWidth = if (light) (resources.displayMetrics.density + 0.5f).toInt() else 0
            cardGemmaAnalysis.setCardBackgroundColor(color(if (light) R.color.messages_light_bg
                else R.color.messages_bg))
            textAnalysisSource.setBackgroundResource(if (light)
                R.drawable.bg_messages_light_ai_status else R.drawable.bg_messages_ai_status)
            btnToggleAnalysisDetails.setBackgroundResource(if (light)
                R.drawable.bg_messages_light_technical else R.drawable.bg_messages_technical)
            textTechnicalAnalysisTitle.setTextColor(color(if (light) R.color.messages_light_muted
                else R.color.messages_text))
            iconAnalysisChevron.imageTintList = tint(primary)
            layoutAnalysisDetails.setBackgroundResource(if (light)
                R.drawable.bg_messages_light_detail_panel else R.drawable.bg_messages_input)
            btnReport.setTextColor(color(R.color.messages_text))
            if (light) {
                btnReport.elevation = 0f
                btnReport.stateListAnimator = null
            }
        }
        currentMessage?.let { displayMessage(it) }
    }

    /**
     * Back arrow in the Message Details header.
     */
    private fun setupBackButton() {

        binding.btnBack.setOnClickListener {
            findNavController().navigateUp()
        }
    }

    /**
     * Keep the details current while Gemma updates the saved message.
     */
    private fun observeMessage(messageId: Long) {
        viewLifecycleOwner.lifecycleScope.launch {
            messageRepository.observeMessageById(messageId).collectLatest { message ->
                if (message == null) return@collectLatest
                if (message.senderAddress != lastResolvedAddress) senderName = null
                currentMessage = message
                displayMessage(message)
                refreshSenderName()
            }
        }
    }

    private fun setupPullToRefresh(messageId: Long) {
        pullToRefresh.canChildScrollUp = { binding.root.canScrollVertically(-1) }
        pullToRefresh.setOnRefreshListener {
            val layout = pullToRefresh
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val message = messageRepository.getMessageById(messageId)
                    if (message == null) {
                        Toast.makeText(requireContext(), "Message is no longer available.", Toast.LENGTH_SHORT).show()
                        findNavController().navigateUp()
                    } else {
                        currentMessage = message
                        displayMessage(message)
                        refreshSenderName(force = true)
                        Toast.makeText(requireContext(), "Message details refreshed.", Toast.LENGTH_SHORT).show()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Toast.makeText(requireContext(), "Could not refresh message details.", Toast.LENGTH_SHORT).show()
                } finally {
                    layout.isRefreshing = false
                }
            }
        }
    }

    /**
     * Display message information and risk result.
     */
    private fun displayMessage(message: Message) {

        binding.apply {
            val presentation = DetectionPresentation.forMessage(message)

            showSender(message)
            textReceivedAt.text = SimpleDateFormat(
                "MMM d, yyyy     h:mm a", Locale.getDefault()
            ).format(Date(message.receivedAt))

            // ---------------------------------
            // Message content
            // ---------------------------------

            textMessageContent.text = message.content

            // ---------------------------------
            // Risk status
            // ---------------------------------

            textRiskStatus.text = presentation.verdict
            textAnalysisHeadline.text = when (presentation.tone) {
                DetectionPresentation.Tone.SCAM -> "Potential scam detected"
                DetectionPresentation.Tone.SUSPICIOUS -> "Suspicious indicators found"
                DetectionPresentation.Tone.SAFE -> "Remote analysis marked this safe"
                DetectionPresentation.Tone.UNVERIFIED -> "Result not verified"
            }
            textAnalysisSummary.text = when (presentation.tone) {
                DetectionPresentation.Tone.SCAM -> if (presentation.aiVerified)
                    "Remote AI classified this message as a scam. Avoid payments or sharing personal information."
                else "Local screening found scam indicators. Remote AI has not verified this result."
                DetectionPresentation.Tone.SUSPICIOUS -> if (presentation.aiVerified)
                    "Remote AI found suspicious content. Check the sender and any links before acting."
                else "Local screening found suspicious indicators. This result is not AI verified."
                DetectionPresentation.Tone.SAFE ->
                    "Remote AI found no concerning signals in this message. Stay cautious with unfamiliar senders."
                DetectionPresentation.Tone.UNVERIFIED ->
                    "No verified AI result is available for this message. Review its content and sender before acting."
            }
            textAnalysisSource.text = presentation.aiStatusLabel
            textAiAssisted.visibility = if (presentation.aiVerified) View.VISIBLE else View.GONE

            if (message.combinedRiskScore == null) {
                textRiskScore.text = "Rule risk score: ${message.riskScore.toInt()}"
                textRiskBreakdown.visibility = View.GONE
            } else {
                textRiskScore.text = "Local rule score: ${message.riskScore.toInt()}"
                val reasons = buildList {
                    if (message.ruleRiskPoints > 0) add("Message signals +${message.ruleRiskPoints}")
                    if (message.aiRiskPoints > 0) add("Gemma +${message.aiRiskPoints}")
                    if (message.historyRiskPoints > 0) add("Recent sender history +${message.historyRiskPoints}")
                    if (message.senderRiskPoints > 0) add("Sender mismatch +${message.senderRiskPoints}")
                }
                textRiskBreakdown.text = if (reasons.isEmpty()) {
                    "No scored risk signals found. This is not a guarantee of safety."
                } else reasons.joinToString(" · ")
                textRiskBreakdown.visibility = View.VISIBLE
            }

            // ---------------------------------
            // Risk badge and sender avatar
            // ---------------------------------

            val light = AppearanceSettings.isLight(requireContext())
            val (statusColor, badgeBackground) = when (presentation.tone) {
                DetectionPresentation.Tone.SCAM ->
                    R.color.messages_scam to R.drawable.bg_messages_badge_scam
                DetectionPresentation.Tone.SUSPICIOUS ->
                    R.color.messages_suspicious to if (light)
                        R.drawable.bg_messages_light_badge_suspicious
                    else R.drawable.bg_messages_badge_suspicious
                DetectionPresentation.Tone.UNVERIFIED ->
                    R.color.messages_unverified to if (light)
                        R.drawable.bg_messages_light_badge_unverified
                    else R.drawable.bg_messages_badge_unverified
                DetectionPresentation.Tone.SAFE ->
                    R.color.messages_safe to R.drawable.bg_messages_badge_safe
            }

            textRiskStatus.setBackgroundResource(badgeBackground)
            textRiskStatus.setTextColor(ContextCompat.getColor(requireContext(),
                if (presentation.tone == DetectionPresentation.Tone.SCAM ||
                    presentation.tone == DetectionPresentation.Tone.SAFE) R.color.messages_text
                else if (light && presentation.tone == DetectionPresentation.Tone.UNVERIFIED)
                    R.color.inbox_pending
                else if (light && presentation.tone == DetectionPresentation.Tone.SUSPICIOUS)
                    R.color.inbox_suspicious
                else statusColor))
            val dotTint = ColorStateList.valueOf(ContextCompat.getColor(requireContext(), statusColor))
            analysisRiskDot.backgroundTintList = dotTint
            whyRiskDot.backgroundTintList = dotTint

            // ---------------------------------
            // Gemma AI Analysis
            // ---------------------------------

            textRecentSenderHistory.visibility =
                if (message.historyRiskPoints == 25) View.VISIBLE else View.GONE
            cardGemmaAnalysis.visibility = View.VISIBLE
            btnRetryAi.visibility = View.GONE
            btnToggleAnalysisDetails.visibility = View.VISIBLE
            iconAnalysisChevron.rotation = if (technicalExpanded) 180f else 0f
            btnToggleAnalysisDetails.contentDescription =
                if (technicalExpanded) "Technical analysis, expanded" else "Technical analysis, collapsed"
            layoutAnalysisDetails.visibility = if (technicalExpanded) View.VISIBLE else View.GONE
            val olderExplanation = if (message.verdictSource == "LEGACY_ON_DEVICE" &&
                !message.gemmaRationale.isNullOrBlank()) {
                " Earlier app reason: ${message.gemmaRationale}"
            } else ""
            val localWarning = !presentation.aiVerified &&
                presentation.tone in setOf(DetectionPresentation.Tone.SCAM,
                    DetectionPresentation.Tone.SUSPICIOUS)
            textGemmaRationale.text =
                (if (localWarning) "Local screening flagged this message. " else "") +
                    presentation.explanation + olderExplanation
            textGemmaClassification.text = if (presentation.aiVerified) {
                "Remote AI result: ${presentation.verdict}"
            } else {
                "Displayed result: ${presentation.verdict} (not AI verified)"
            }
            textGemmaConfidence.text = "Model confidence: ${presentation.confidence ?: "N/A"} (self-reported)"
            textGemmaRawReason.visibility = View.GONE

            // ---------------------------------
            // Report button
            // ---------------------------------

            btnReport.visibility = View.VISIBLE
        }
    }

    /**
     * Set up Report, Delete, and Ignore buttons.
     */
    private fun setupActionButtons() {

        binding.apply {
            btnToggleAnalysisDetails.setOnClickListener {
                technicalExpanded = !technicalExpanded
                layoutAnalysisDetails.visibility =
                    if (technicalExpanded) View.VISIBLE else View.GONE
                iconAnalysisChevron.rotation = if (technicalExpanded) 180f else 0f
                btnToggleAnalysisDetails.contentDescription =
                    if (technicalExpanded) "Technical analysis, expanded" else "Technical analysis, collapsed"
            }

            // ----------------------------
            // REPORT
            // ----------------------------

            btnReport.setOnClickListener {

                currentMessage?.let { message ->
                    showReportDialog(message)
                }
            }

            // ----------------------------
            // DELETE
            // ----------------------------

            btnDelete.setOnClickListener {

                currentMessage?.let { message ->

                    viewLifecycleOwner.lifecycleScope.launch {

                        messageRepository.deleteMessage(
                            message
                        )

                        Toast.makeText(
                            requireContext(),
                            "Message deleted",
                            Toast.LENGTH_SHORT
                        ).show()

                        findNavController().navigateUp()
                    }
                }
            }

            // ----------------------------
            // IGNORE
            // ----------------------------

            btnIgnore.setOnClickListener {
                findNavController().navigateUp()
            }
        }
    }

    /**
     * Open the custom Report Message dialog.
     */
    private fun showReportDialog(message: Message) {

        val dialog = ReportFormDialog(
            context = requireContext(),
            message = message,

            onReportSubmitted = {
                    reportType,
                    remarks,
                    consentGranted ->

                submitReport(
                    message = message,
                    reportType = reportType,
                    remarks = remarks,
                    consentGranted = consentGranted
                )
            }
        )

        dialog.show()
    }

    /**
     * Save the report locally, then attempt upload.
     */
    private fun submitReport(
        message: Message,
        reportType: String,
        remarks: String?,
        consentGranted: Boolean
    ) {

        viewLifecycleOwner.lifecycleScope.launch {

            val report = ReportSnapshotFactory.create(
                message = message,
                reportType = reportType,
                remarks = remarks,
                consentGranted = consentGranted,
                appVersion = BuildConfig.VERSION_NAME
            )

            reportRepository.insertReport(report)
            ReportUploadWorker.enqueue(requireContext().applicationContext)

            Toast.makeText(
                requireContext(),
                "Report saved. Check Reports for its upload status.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun showSender(message: Message) {
        if (_binding == null) return
        binding.textSenderValue.text = senderName ?: message.senderAddress
            ?: getString(R.string.unknown_sender)
        val showAddress = senderName != null && !AppearanceSettings.isLight(requireContext())
        binding.textSenderAddress.text = if (showAddress) message.senderAddress else null
        binding.textSenderAddress.visibility = if (showAddress) View.VISIBLE else View.GONE
    }

    private fun refreshSenderName(force: Boolean = false) {
        if (_binding == null) return
        val message = currentMessage ?: return
        val enabled = ContactNameResolver.isEnabled(requireContext())
        if (!force && message.senderAddress == lastResolvedAddress && enabled == lastNamesEnabled) {
            return
        }

        lastResolvedAddress = message.senderAddress
        lastNamesEnabled = enabled
        senderLookupJob?.cancel()
        senderName = null
        showSender(message)
        val address = message.senderAddress ?: return
        if (!enabled) return

        val context = requireContext().applicationContext
        senderLookupJob = viewLifecycleOwner.lifecycleScope.launch {
            senderName = ContactNameResolver.findName(context, address)
            if (currentMessage?.senderAddress == address) showSender(message)
        }
    }

    override fun onDestroyView() {
        senderLookupJob?.cancel()
        super.onDestroyView()

        _binding = null
    }
}
