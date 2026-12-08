package com.apcida.smishingdetector.view.fragment

import android.Manifest
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.apcida.smishingdetector.R
import com.apcida.smishingdetector.util.AppearanceSettings
import com.apcida.smishingdetector.backend.community.CommunityPolicy
import com.apcida.smishingdetector.backend.community.CommunityRepository
import com.apcida.smishingdetector.backend.community.CommunityScanner
import com.apcida.smishingdetector.backend.community.CommunityScanResult
import com.apcida.smishingdetector.backend.community.ContributionCandidate
import com.apcida.smishingdetector.backend.community.ContributionItem
import com.apcida.smishingdetector.backend.community.ContributionProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class CommunityFragment : Fragment() {
    private data class ReviewRow(val candidate: ContributionCandidate, val include: CheckBox,
                                 val text: EditText)
    private val rows = mutableListOf<ReviewRow>()
    private lateinit var repository: CommunityRepository
    private lateinit var body: LinearLayout
    private lateinit var progressText: TextView
    private lateinit var percentText: TextView
    private lateinit var totalBar: ProgressBar
    private lateinit var status: TextView
    private lateinit var candidateContainer: LinearLayout
    private lateinit var startButton: Button
    private lateinit var submitButton: Button
    private lateinit var shareStatus: TextView
    private lateinit var retryButton: Button
    private lateinit var discardButton: Button
    private lateinit var busy: ProgressBar
    private var progress = ContributionProgress(0)
    private var scanning = false
    private var lastScanExamined = 0
    private var lastScanOffered = 0
    private var lightAppearance = false

    private val smsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startScan() else status.text = "SMS access was denied. You can return to Settings at any time."
    }

    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val context = requireContext()
        lightAppearance = AppearanceSettings.isLight(context)
        repository = CommunityRepository(context.applicationContext)
        progress = repository.cachedProgress()
        val scroll = ScrollView(context).apply {
            setBackgroundColor(color(R.color.messages_bg))
            isFillViewport = true
        }
        body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(26), dp(22), dp(10))
        }
        scroll.addView(body)

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { findNavController().navigateUp() }
        }
        header.addView(ImageView(context).apply {
            setImageResource(R.drawable.community_ic_back)
            if (lightAppearance) imageTintList = ColorStateList.valueOf(color(R.color.messages_text))
            contentDescription = "Back to Settings"
        }, LinearLayout.LayoutParams(dp(26), dp(26)))
        header.addView(label("Help the community", if (lightAppearance) 24f else 27f,
            true, R.color.messages_text),
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
        body.addView(header)

        val intro = panel(body, 28)
        val introHeading = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        introHeading.addView(ImageView(context).apply {
            setImageResource(R.drawable.settings_ic_community)
            if (lightAppearance) imageTintList = ColorStateList.valueOf(color(R.color.messages_orange))
            contentDescription = null
        }, LinearLayout.LayoutParams(dp(30), dp(30)))
        val introWords = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        introWords.addView(label("Your participation, your choice", 15f, true, R.color.messages_text))
        introWords.addView(label("Contributions help improve and evaluate scam detection research.",
            11f, false, R.color.messages_text), margin(2))
        introHeading.addView(introWords, LinearLayout.LayoutParams(0, -2, 1f).apply {
            leftMargin = dp(12)
        })
        intro.addView(introHeading)
        listOf(
            "Up to 40 messages" to "Review balance\nupload",
            "Withdraw anytime" to "No contact names\nshared"
        ).forEachIndexed { index, pair ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
            }
            row.addView(infoTile(pair.first), LinearLayout.LayoutParams(0, dp(36), 1f))
            row.addView(infoTile(pair.second), LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                leftMargin = dp(12)
            })
            intro.addView(row, margin(if (index == 0) 12 else 8))
        }

        val shared = panel(body, 28)
        shared.addView(label("What is shared?", 16f, true, R.color.messages_text))
        listOf("Edited SMS text", "Local rule suggestion", "Pseudonymous participant ID",
            "Review and submission times").forEachIndexed { index, bullet ->
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            line.addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color(R.color.messages_orange))
                }
            }, LinearLayout.LayoutParams(dp(4), dp(4)))
            line.addView(label(bullet, 11f, false, R.color.messages_text),
                LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4) })
            shared.addView(line, margin(if (index == 0) 8 else 3))
        }
        shared.addView(View(context).apply { setBackgroundColor(color(R.color.messages_status_outline)) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(14) })
        shared.addView(label("Full consent details are shown before your first upload.",
            11f, false, R.color.messages_text_secondary), margin(8))

        body.addView(label("Contribution", 21f, true, R.color.messages_text), margin(22))
        val progressPanel = panel(body, 10)
        progressText = label("", 16f, true, R.color.messages_text)
        progressPanel.addView(progressText)
        progressPanel.addView(label("Messages contributed", 11f, false,
            R.color.messages_text_secondary), margin(2))
        val progressLine = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        totalBar = progressBar(progressLine, 40)
        percentText = label("", 12f, false, R.color.messages_text_secondary)
        progressLine.addView(percentText, LinearLayout.LayoutParams(-2, -2).apply {
            leftMargin = dp(8)
        })
        progressPanel.addView(progressLine, margin(5))

        startButton = button("Start contributing", 20) { askScanConsent() }
        retryButton = button("Retry approved submission", 16) { submitPending() }
        retryButton.visibility = if (repository.hasPending()) View.VISIBLE else View.GONE
        discardButton = button("Discard pending submission", 4, false) {
            alertBuilder()
                .setTitle("Discard approved messages?")
                .setMessage("This removes messages waiting on this device. It cannot undo messages already accepted by the server.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Discard") { _, _ ->
                    repository.discardPending()
                    retryButton.visibility = View.GONE
                    discardButton.visibility = View.GONE
                    status.text = "Pending messages discarded."
                }.show()
        }
        discardButton.visibility = retryButton.visibility
        button("Withdraw contributions", 8, false) {
            alertBuilder()
                .setTitle("Withdraw contributed messages?")
                .setMessage("This requests deletion of your study contributions from the research server and clears pending messages on this phone. It does not revoke AI Protection enrollment.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Withdraw") { _, _ ->
                    lifecycleScope.launch {
                        try {
                            repository.withdraw()
                            progress = ContributionProgress(0)
                            showProgress()
                            retryButton.visibility = View.GONE
                            discardButton.visibility = View.GONE
                            showShareFeedback("Study contributions withdrawn.")
                        } catch (error: Exception) {
                            showShareFeedback(error.message ?: "Withdrawal unavailable. Try again later.")
                        }
                    }
                }.show()
        }
        status = label("", 12f, false, R.color.messages_text_secondary).apply {
            visibility = View.GONE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(R.color.messages_surface_raised, 12)
            doAfterTextChanged { visibility = if (it.isNullOrBlank()) View.GONE else View.VISIBLE }
        }
        body.addView(status, margin(12))
        busy = ProgressBar(context).apply {
            visibility = View.GONE
            indeterminateTintList = ColorStateList.valueOf(color(R.color.messages_orange))
        }
        body.addView(busy, margin(10))
        candidateContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        body.addView(candidateContainer)
        submitButton = button("Review and confirm sharing", 12) { confirmSubmission() }
        submitButton.visibility = View.GONE
        shareStatus = label("", 12f, false, R.color.messages_text_secondary).apply {
            visibility = View.GONE
        }
        body.addView(shareStatus, margin(8, 0))
        body.addView(Space(context), LinearLayout.LayoutParams(1, 0, 1f))
        body.addView(label("Participation is optional.", 12f, false,
            R.color.messages_text_secondary).apply { gravity = Gravity.CENTER }, margin(32, 0))
        showProgress()
        return scroll
    }

    override fun onResume() {
        super.onResume()
        if (::progressText.isInitialized) {
            lifecycleScope.launch {
                try {
                    val refreshed = repository.refresh()
                    if (!scanning) {
                        progress = refreshed
                        showProgress()
                    }
                } catch (_: Exception) {
                    if (!scanning) status.text = "Saved progress shown. Server progress is temporarily unavailable."
                }
            }
        }
    }

    private fun askScanConsent() {
        if (repository.hasPending()) {
            status.text = "Retry or resolve your previous approved submission before scanning again."
            return
        }
        alertBuilder()
            .setTitle("Start local SMS scan?")
            .setMessage("deText will examine accessible SMS received in the last 30 days on this device to find possible research contributions. This scan sends no SMS to the server. You will separately review and confirm any upload.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Start Contributing") { _, _ ->
                if (com.apcida.smishingdetector.util.PermissionHelper.hasReadSmsPermission(requireContext())) startScan()
                else smsPermission.launch(Manifest.permission.READ_SMS)
            }.show()
    }

    private fun startScan() {
        if (scanning) return
        scanning = true
        startButton.isEnabled = false
        busy.visibility = View.VISIBLE
        status.text = "Preparing SMS from the last 30 days…"
        candidateContainer.removeAllViews()
        rows.clear()
        submitButton.visibility = View.GONE
        shareStatus.visibility = View.GONE
        lifecycleScope.launch {
            try {
                progress = withTimeoutOrNull(10_000L) {
                    try {
                        repository.refresh()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                } ?: repository.cachedProgress()
                showProgress()
                if (progress.totalAccepted >= 40) {
                    status.text = "Contribution Complete. Thank you for helping improve deText's scam detection."
                    return@launch
                }
                status.text = "Screening recent SMS with local keyword rules…"
                val result = CommunityScanner(requireContext().applicationContext).scan(
                    CommunityPolicy.remaining(progress.totalAccepted), repository.acceptedIds()
                ) { scanProgress ->
                    withContext(Dispatchers.Main) {
                        status.text = if (scanProgress.analyzing) {
                            "Screening recent SMS ${scanProgress.analyzed + 1} on this device… Checked ${scanProgress.examined}; found ${scanProgress.candidates}."
                        } else {
                            "Checked ${scanProgress.examined} SMS from the last 30 days; screened ${scanProgress.analyzed} locally; found ${scanProgress.candidates} for review…"
                        }
                    }
                }
                status.text = scanResultMessage(result)
                lastScanExamined = result.progress.examined
                lastScanOffered = result.candidates.size
                if (result.candidates.isNotEmpty()) renderCandidates(result.candidates)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status.text = error.message ?: "The local scan could not be completed."
            } finally {
                scanning = false
                startButton.isEnabled = true
                busy.visibility = View.GONE
            }
        }
    }

    private fun scanResultMessage(result: CommunityScanResult): String {
        val summary = "Checked ${result.progress.examined} SMS from the last 30 days and screened ${result.progress.analyzed} locally. "
        val outcome = if (result.candidates.isEmpty()) "No messages qualified in this scan." else
            "Found ${result.candidates.size} for review. Edit or remove any message before sharing."
        val limit = when (result.stopReason) {
            CommunityScanResult.StopReason.FINISHED -> ""
            CommunityScanResult.StopReason.TIME_LIMIT -> " Scan stopped after three minutes."
            CommunityScanResult.StopReason.MESSAGE_LIMIT -> " Scan stopped after checking 1,000 messages."
            CommunityScanResult.StopReason.ANALYSIS_LIMIT -> " Scan stopped after offering 20 messages."
            CommunityScanResult.StopReason.MODEL_FAILURE ->
                " Screening stopped after repeated failures."
        }
        val resume = if (result.willResume) {
            " Start another scan to continue with older SMS from the last 30 days."
        } else ""
        return summary + outcome + limit + resume
    }

    private fun renderCandidates(candidates: List<ContributionCandidate>) {
        candidateContainer.addView(label("Review proposed messages", 19f, true,
            R.color.messages_text), margin(20))
        candidates.forEach { candidate ->
            val panel = panel(candidateContainer)
            val include = CheckBox(requireContext()).apply {
                text = "Include this message"
                isChecked = false
                setTextColor(color(R.color.messages_text))
                buttonTintList = ColorStateList.valueOf(color(R.color.messages_orange))
                typeface = ResourcesCompat.getFont(requireContext(), R.font.sora_regular)
            }
            panel.addView(include)
            val text = EditText(requireContext()).apply {
                setText(candidate.text)
                minLines = 3
                maxLines = 8
                textSize = 14f
                hint = "Edit or redact this SMS before sharing"
                setTextColor(color(R.color.messages_text))
                setHintTextColor(color(R.color.messages_text_muted))
                typeface = ResourcesCompat.getFont(requireContext(), R.font.sora_regular)
                background = rounded(R.color.messages_surface_raised, 10)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            panel.addView(text, margin(8))
            rows += ReviewRow(candidate, include, text)
        }
        submitButton.visibility = View.VISIBLE
        if (!repository.configured()) {
            shareStatus.text = "You can review these messages, but sharing is unavailable in this app build."
            shareStatus.visibility = View.VISIBLE
        }
    }

    private fun confirmSubmission() {
        if (!repository.configured()) {
            val message = "Sharing is unavailable until this phone is enrolled and the research server is enabled. No message has been shared."
            showShareFeedback(message)
            alertBuilder()
                .setTitle("Sharing unavailable")
                .setMessage(message)
                .setPositiveButton("OK", null)
                .show()
            return
        }
        if (repository.hasPending()) {
            showShareFeedback("A previous approved submission is pending. Retry it first.")
            return
        }
        val selected = rows.filter { it.include.isChecked }
        if (selected.isEmpty()) { showShareFeedback("Select at least one message to share."); return }
        if (selected.size > CommunityPolicy.remaining(progress.totalAccepted)) {
            showShareFeedback("Selection exceeds your remaining 40-message limit. Remove messages.")
            return
        }
        val edited = selected.map { row ->
            val text = CommunityPolicy.redact(row.text.text.toString())
            ContributionItem(row.candidate.id, text, row.candidate.localSuggestion,
                System.currentTimeMillis())
        }
        if (edited.any { !CommunityPolicy.eligible(it.text) }) {
            showShareFeedback("A selected message is empty, too long, or contains a code or sensitive term. Edit or remove it.")
            return
        }
        if (edited.map { CommunityPolicy.fingerprint(it.text) }.distinct().size != edited.size) {
            showShareFeedback("Remove duplicate edited messages before sharing.")
            return
        }
        shareStatus.visibility = View.GONE
        alertBuilder()
            .setTitle("Share reviewed messages?")
            .setMessage("Send ${selected.size} edited SMS messages to the research server for thesis evaluation only? Each upload includes the edited SMS text, local rule suggestion, a pseudonymous participant ID, review and submission times, a batch ID, per-message IDs, counts of messages examined and offered, and the selection method and consent scope. Sender numbers and contact names are not sent. A network expert will label the messages independently. Research analysis happens later. Active study records are kept for up to 365 days after your latest upload; you can withdraw them here. This upload requires your separate confirmation.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Confirm and Share") { _, _ ->
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { repository.queue(repository.makeBatch(
                            edited, lastScanExamined, lastScanOffered)) }
                        candidateContainer.removeAllViews()
                        rows.clear()
                        submitButton.visibility = View.GONE
                        retryButton.visibility = View.VISIBLE
                        discardButton.visibility = View.VISIBLE
                        submitPending()
                    } catch (error: Exception) {
                        showShareFeedback(error.message ?: "Unable to save approved submission.")
                    }
                }
            }.show()
    }

    private fun submitPending() {
        retryButton.isEnabled = false
        discardButton.isEnabled = false
        busy.visibility = View.VISIBLE
        showShareFeedback("Sending approved messages…")
        lifecycleScope.launch {
            try {
                progress = repository.submitPending()
                showProgress()
                retryButton.visibility = if (repository.hasPending()) View.VISIBLE else View.GONE
                discardButton.visibility = retryButton.visibility
                showShareFeedback(if (repository.hasPending()) "Some approved messages remain pending. Retry later."
                else "Contribution received. Thank you for helping improve deText."
                )
            } catch (error: Exception) {
                showShareFeedback((error.message ?: "Submission unavailable") + " Approved messages remain pending for retry.")
                retryButton.visibility = View.VISIBLE
                discardButton.visibility = View.VISIBLE
            } finally {
                retryButton.isEnabled = true
                discardButton.isEnabled = true
                busy.visibility = View.GONE
            }
        }
    }

    private fun showShareFeedback(message: String) {
        status.text = message
        shareStatus.text = message
        shareStatus.visibility = View.VISIBLE
    }

    private fun showProgress() {
        val count = progress.totalAccepted
        val complete = count >= 40
        val amount = SpannableString("$count / 40")
        amount.setSpan(ForegroundColorSpan(color(R.color.messages_orange)),
            if (complete) 0 else count.toString().length, amount.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        progressText.text = amount
        totalBar.progress = count.coerceIn(0, 40)
        percentText.text = "${(count.coerceIn(0, 40) * 100) / 40}%"
        startButton.visibility = if (complete) View.GONE else View.VISIBLE
        if (complete) {
            status.text = "Contribution complete. Thank you for helping improve deText's scam detection."
        }
    }

    private fun progressBar(parent: LinearLayout, maximum: Int): ProgressBar =
        ProgressBar(requireContext(), null, android.R.attr.progressBarStyleHorizontal).apply {
            max = maximum
            progressTintList = ColorStateList.valueOf(color(R.color.messages_orange))
            progressBackgroundTintList = ColorStateList.valueOf(
                color(R.color.messages_surface_raised))
            parent.addView(this, LinearLayout.LayoutParams(0, dp(8), 1f))
        }

    private fun panel(parent: LinearLayout = body, top: Int = 10): LinearLayout {
        val panel = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = rounded(R.color.messages_surface, 16).apply {
                if (lightAppearance) setStroke(dp(1), color(R.color.messages_border))
            }
        }
        parent.addView(panel, margin(top))
        return panel
    }

    private fun infoTile(value: String): TextView =
        label(value, 11f, false, R.color.messages_text).apply {
            gravity = Gravity.CENTER
            setPadding(dp(5), 0, dp(5), 0)
            background = rounded(R.color.messages_surface_raised, 8)
        }

    private fun button(text: String, top: Int, primary: Boolean = true,
                       action: () -> Unit): Button {
        val button = Button(requireContext()).apply {
            this.text = text
            isAllCaps = false
            textSize = if (primary) 16f else 14f
            typeface = ResourcesCompat.getFont(requireContext(), R.font.sora_semibold)
            setTextColor(if (primary) ContextCompat.getColor(requireContext(), R.color.white)
                else color(R.color.messages_text_muted))
            backgroundTintList = null
            background = if (primary) rounded(R.color.messages_orange, 24)
                else null
            stateListAnimator = null
            elevation = 0f
            translationZ = 0f
            gravity = Gravity.CENTER
            setOnClickListener { action() }
        }
        body.addView(button, LinearLayout.LayoutParams(-1, dp(if (primary) 44 else 40)).apply {
            topMargin = dp(top)
            leftMargin = dp(if (primary) 10 else 0)
            rightMargin = dp(if (primary) 10 else 0)
        })
        return button
    }

    private fun label(value: String, size: Float, bold: Boolean, colorId: Int) = TextView(requireContext()).apply {
        text = value
        textSize = size
        includeFontPadding = false
        setTextColor(color(colorId))
        typeface = ResourcesCompat.getFont(requireContext(),
            if (bold) R.font.sora_semibold else R.font.sora_regular)
    }

    private fun rounded(fill: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color(fill))
        cornerRadius = dp(radius).toFloat()
    }

    private fun alertBuilder(): AlertDialog.Builder = AlertDialog.Builder(requireContext(),
        if (lightAppearance) R.style.Theme_ApCiDa_LightAlert else R.style.Theme_ApCiDa_DarkAlert)

    private fun color(id: Int): Int {
        val resolved = if (lightAppearance) when (id) {
            R.color.messages_bg -> R.color.messages_light_bg
            R.color.messages_surface -> R.color.white
            R.color.messages_surface_raised -> R.color.messages_light_bg
            R.color.messages_border, R.color.messages_status_outline -> R.color.messages_light_divider
            R.color.messages_text -> R.color.messages_light_text
            R.color.messages_text_secondary -> R.color.messages_light_muted
            R.color.messages_text_muted -> R.color.messages_light_muted
            else -> id
        } else id
        return ContextCompat.getColor(requireContext(), resolved)
    }
    private fun margin(top: Int, bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(0, dp(top), 0, dp(bottom))
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}
