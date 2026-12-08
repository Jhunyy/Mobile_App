package com.apcida.smishingdetector.view.fragment

import android.Manifest
import android.content.res.ColorStateList
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.app.NotificationManagerCompat
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.apcida.smishingdetector.R
import com.apcida.smishingdetector.BuildConfig
import com.apcida.smishingdetector.backend.network.ProductionCredentialStore
import com.apcida.smishingdetector.backend.network.CloudflareAccessCredentialStore
import com.apcida.smishingdetector.backend.enrollment.InviteEnrollmentService
import com.apcida.smishingdetector.backend.network.ProductionEndpointPolicy
import com.apcida.smishingdetector.backend.network.RemoteTransportGate
import com.apcida.smishingdetector.backend.remote.ProductionRemoteRuntime
import com.apcida.smishingdetector.util.Constants
import com.apcida.smishingdetector.util.AppearanceSettings
import com.apcida.smishingdetector.view.activity.MainActivity
import com.apcida.smishingdetector.util.ContactNameResolver
import com.apcida.smishingdetector.util.PermissionHelper
import com.apcida.smishingdetector.backend.worker.SmsInboxSyncWorker
import com.apcida.smishingdetector.backend.worker.ProductionRevocationWorker
import com.apcida.smishingdetector.backend.worker.ProductionRenewalWorker
import com.apcida.smishingdetector.backend.consent.AiProtectionConsentStore
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

class SettingsFragment : Fragment() {
    private var lightAppearance = false
    private lateinit var aiSwitch: SwitchCompat
    private lateinit var deletionStatus: TextView
    private lateinit var serviceStatus: TextView
    private lateinit var localStatus: TextView
    private lateinit var credentialStatus: TextView
    private lateinit var aiInfo: TextView
    private lateinit var deviceRegistrationStatus: TextView
    private lateinit var setupStatus: TextView
    private lateinit var consentStatus: TextView
    private lateinit var uploadStatus: TextView
    private lateinit var deletionSummaryStatus: TextView
    private lateinit var advancedRow: LinearLayout
    private lateinit var advancedChevron: ImageView
    private lateinit var advancedDetails: LinearLayout
    private lateinit var smsSwitch: SwitchCompat
    private lateinit var notificationSwitch: SwitchCompat
    private lateinit var namesSwitch: SwitchCompat
    private lateinit var contactsSwitch: SwitchCompat
    private var inviteSetupInProgress = false

    private val requestSms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (PermissionHelper.hasReadSmsPermission(requireContext())) {
            SmsInboxSyncWorker.enqueue(requireContext().applicationContext)
        }
        refreshSwitches()
    }
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!it) preferences().edit().putBoolean(Constants.PREF_ALERTS_ENABLED, false).apply()
        refreshSwitches()
    }
    private val requestContacts = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshSwitches()
    }
    private val requestContactsForNames = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) preferences().edit().putBoolean(Constants.PREF_CONTACT_NAMES_ENABLED, true).apply()
        refreshSwitches()
    }

    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val context = requireContext()
        lightAppearance = AppearanceSettings.isLight(context)
        val scroll = ScrollView(context).apply {
            setBackgroundColor(themeColor(R.color.messages_bg))
            isFillViewport = true
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(36))
        }
        scroll.addView(body)

        body.addView(label("Settings", 30f, true, R.color.messages_text))
        section(body, "Appearance", 30)
        appearanceCard(body)

        section(body, "Protections", 30)
        val protection = card(body)
        aiSwitch = switchRow(protection, R.drawable.settings_ic_ai_protection, "AI Protection") { enabled ->
            val store = AiProtectionConsentStore(requireContext())
            if (!enabled) {
                store.revoke()
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    store.reconcileRevokedPending()
                }
                refreshSwitches()
            } else if (!RemoteTransportGate.PRODUCTION_READY) {
                alert(requireContext())
                    .setMessage("Remote AI is not available in this build. Local keyword warnings remain active; no new SMS is sent to the server automatically.")
                    .setPositiveButton("OK", null).show()
                refreshSwitches()
            } else if (!PermissionHelper.hasSmsPermissions(requireContext())) {
                alert(requireContext())
                    .setMessage("Grant SMS permission before enabling AI Protection.")
                    .setPositiveButton("OK", null).show()
                refreshSwitches()
            } else if (!ProductionRemoteRuntime.isConfigured(requireContext())) {
                alert(requireContext())
                    .setMessage("Set up this phone with an invite before enabling remote AI analysis.")
                    .setPositiveButton("OK", null).show()
                refreshSwitches()
            } else {
                alert(requireContext())
                    .setTitle("Enable AI Protection?")
                    .setMessage("deText will automatically send each newly received SMS text, sender, receipt time and request ID to its remote Gemma 3 12B + RAG service. Local keyword warnings continue if the service is unavailable. You can revoke this in Settings; requests already sent cannot be recalled. Research contribution is separate.")
                    .setNegativeButton("Cancel") { _, _ -> refreshSwitches() }
                    .setPositiveButton("I agree") { _, _ -> store.grant(); refreshSwitches() }
                    .show()
            }
        }
        divider(protection)
        localStatus = compactStatusRow(protection, "On-device screening")
        serviceStatus = compactStatusRow(protection, "Cloud AI analysis")
        aiInfo = infoBanner(protection, "", bottomMargin = 10)
        divider(protection)
        actionRow(protection, "Setup invite-only services") { showInviteSetup() }
        divider(protection)
        actionRow(protection, "Remove this phone’s service access") { showRemoveServiceAccess() }
        divider(protection)
        advancedRow = actionRow(protection, "Advanced details", expandable = true) {
            val expanded = advancedDetails.visibility != View.VISIBLE
            advancedDetails.visibility = if (expanded) View.VISIBLE else View.GONE
            advancedChevron.rotation = if (expanded) 180f else 0f
            advancedRow.contentDescription = if (expanded) "Advanced details, expanded" else "Advanced details, collapsed"
        }
        advancedDetails = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(14), 0, dp(14), dp(12))
        }
        protection.addView(advancedDetails)
        deviceRegistrationStatus = compactStatusRow(advancedDetails, "Device registration")
        setupStatus = compactStatusRow(advancedDetails, "Secure service setup")
        consentStatus = compactStatusRow(advancedDetails, "AI analysis consent")
        uploadStatus = compactStatusRow(advancedDetails, "Automatic SMS upload")
        deletionSummaryStatus = compactStatusRow(advancedDetails, "Remote data deletion")
        credentialStatus = label("", 11f, false, R.color.messages_text_muted).apply {
            setPadding(0, dp(8), 0, 0)
        }
        advancedDetails.addView(credentialStatus)
        deletionStatus = label("", 11f, false, R.color.messages_text_muted).apply {
            setPadding(0, dp(8), 0, 0)
            setOnClickListener {
                ProductionRevocationWorker.enqueueIfPending(requireContext(), replace = true)
                refreshSwitches()
            }
        }
        advancedDetails.addView(deletionStatus)

        section(body, "Permissions", 30)
        val permissions = card(body)
        smsSwitch = switchRow(permissions, R.drawable.settings_ic_sms_access, "SMS access") {
            if (it) requestSms.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS))
            else openAppSettings("Android manages SMS access. Turn off the SMS permissions in App settings.")
        }
        divider(permissions)
        notificationSwitch = switchRow(permissions, R.drawable.settings_ic_notifications, "Notifications") { enabled ->
            preferences().edit().putBoolean(Constants.PREF_ALERTS_ENABLED, enabled).apply()
            if (enabled && Build.VERSION.SDK_INT >= 33 && !PermissionHelper.hasNotificationPermission(requireContext())) {
                requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else if (enabled && !NotificationManagerCompat.from(requireContext()).areNotificationsEnabled()) {
                openAppSettings("Notifications are blocked by Android. Allow deText notifications in App settings.")
            } else refreshSwitches()
        }
        divider(permissions)
        namesSwitch = switchRow(permissions, R.drawable.settings_ic_contact_names, "Show contact names") { enabled ->
            if (enabled && !ContactNameResolver.hasPermission(requireContext())) {
                requestContactsForNames.launch(Manifest.permission.READ_CONTACTS)
            } else {
                preferences().edit().putBoolean(Constants.PREF_CONTACT_NAMES_ENABLED, enabled).apply()
                refreshSwitches()
            }
        }
        divider(permissions)
        contactsSwitch = switchRow(permissions, R.drawable.settings_ic_contacts_access, "Contacts access") { enabled ->
            if (enabled) requestContacts.launch(Manifest.permission.READ_CONTACTS)
            else openAppSettings("Android manages contacts access. Turn it off in App settings.")
        }

        section(body, "Community", 30)
        val community = card(body)
        linkRow(community, R.drawable.settings_ic_community, "Help the community") {
            findNavController().navigate(R.id.communityFragment)
        }
        infoBanner(community,
            "Research sharing is separate from AI Protection. You review and confirm each upload.",
            bottomMargin = 12)

        section(body, "Learn & Protect", 30)
        linkRow(card(body), R.drawable.settings_ic_safety_tips, "Safety tips") {
            findNavController().navigate(R.id.safetyTipsFragment)
        }
        return scroll
    }

    override fun onResume() {
        super.onResume()
        ProductionRenewalWorker.scheduleIfConfigured(requireContext())
        if (::smsSwitch.isInitialized) refreshSwitches()
    }

    private fun refreshSwitches() {
        val context = requireContext()
        val protectionStore = AiProtectionConsentStore(context)
        val consent = protectionStore.snapshot()
        aiSwitch.isChecked = consent.enabled
        val smsAvailable = PermissionHelper.hasSmsPermissions(context)
        val configured = ProductionRemoteRuntime.isConfigured(context)
        val uploadEnabled = smsAvailable && ProductionRemoteRuntime.canSchedule(context, consent)
        localStatus.text = if (smsAvailable) "Active" else "Needs SMS access"
        serviceStatus.text = if (uploadEnabled) "On" else "Off"
        aiInfo.text = when {
            uploadEnabled -> "Cloud AI can analyze new SMS. Current server availability has not been checked."
            !RemoteTransportGate.PRODUCTION_READY || !configured ->
                "Secure setup is pending. No SMS messages are automatically uploaded."
            !consent.enabled -> "AI consent is off. No SMS messages are automatically uploaded."
            else -> "SMS access is needed before automatic analysis can start."
        }
        val credential = ProductionCredentialStore(context)
        val deletionPending = protectionStore.remoteDeletionPending()
        deviceRegistrationStatus.text = when {
            deletionPending -> "Removal pending"
            credential.isQuarantinedForInference() -> "Needs attention"
            credential.hasStoredCredential() -> "Registered"
            else -> "Not registered"
        }
        setupStatus.text = if (configured) "Ready" else "Pending"
        consentStatus.text = if (consent.enabled) "Granted" else "Not granted"
        uploadStatus.text = if (uploadEnabled) "Enabled" else "Disabled"
        val status = protectionStore.remoteDeletionStatus()
        deletionSummaryStatus.text = when (status) {
            AiProtectionConsentStore.RemoteDeletionStatus.NOT_REQUIRED -> "None pending"
            AiProtectionConsentStore.RemoteDeletionStatus.CONFIRMED -> "Confirmed"
            AiProtectionConsentStore.RemoteDeletionStatus.PENDING,
            AiProtectionConsentStore.RemoteDeletionStatus.CONFIGURATION_REQUIRED,
            AiProtectionConsentStore.RemoteDeletionStatus.RETRY_PAUSED -> "Pending"
            AiProtectionConsentStore.RemoteDeletionStatus.CREDENTIAL_UNAVAILABLE,
            AiProtectionConsentStore.RemoteDeletionStatus.AUTH_REJECTED -> "Needs attention"
        }
        val expiresAt = credential.expiresAtMillis()
        credentialStatus.visibility = if (credential.hasStoredCredential() && expiresAt != null &&
            !deletionPending) View.VISIBLE else View.GONE
        credentialStatus.text = when {
            credential.isExpired() ->
                "Credential expired. Ask the owner to retire it before using a new invite."
            expiresAt != null -> "Credential expires ${DateFormat.getDateTimeInstance(
                DateFormat.MEDIUM, DateFormat.SHORT).format(Date(expiresAt))}."
            else -> ""
        }
        deletionStatus.visibility = if (status == AiProtectionConsentStore.RemoteDeletionStatus.NOT_REQUIRED)
            View.GONE else View.VISIBLE
        deletionStatus.text = when (status) {
            AiProtectionConsentStore.RemoteDeletionStatus.NOT_REQUIRED -> ""
            AiProtectionConsentStore.RemoteDeletionStatus.PENDING ->
                "Remote cache deletion pending. Tap to retry."
            AiProtectionConsentStore.RemoteDeletionStatus.CONFIGURATION_REQUIRED ->
                "Remote deletion pending: approved server not configured. Tap after setup to retry."
            AiProtectionConsentStore.RemoteDeletionStatus.RETRY_PAUSED ->
                "Remote deletion pending: server unavailable. Tap to retry."
            AiProtectionConsentStore.RemoteDeletionStatus.CREDENTIAL_UNAVAILABLE ->
                "Remote deletion unconfirmed: credential unavailable. Contact the pilot administrator."
            AiProtectionConsentStore.RemoteDeletionStatus.AUTH_REJECTED ->
                "Remote deletion unconfirmed: authentication rejected. Contact the pilot administrator; tap after correction to retry."
            AiProtectionConsentStore.RemoteDeletionStatus.CONFIRMED ->
                "Remote installation revoked and cached responses deleted."
        }
        deletionStatus.isClickable = deletionPending &&
            status != AiProtectionConsentStore.RemoteDeletionStatus.CREDENTIAL_UNAVAILABLE
        deletionStatus.setTextColor(themeColor(
            if (deletionStatus.isClickable) R.color.reports_nav_orange else R.color.messages_text_muted))
        smsSwitch.isChecked = smsAvailable
        notificationSwitch.isChecked = preferences().getBoolean(Constants.PREF_ALERTS_ENABLED, true) &&
            PermissionHelper.hasNotificationPermission(context) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        contactsSwitch.isChecked = ContactNameResolver.hasPermission(context)
        namesSwitch.isChecked = ContactNameResolver.isEnabled(context)
    }

    private fun alert(context: android.content.Context): AlertDialog.Builder =
        AlertDialog.Builder(context, if (AppearanceSettings.isLight(context))
            R.style.Theme_ApCiDa_LightAlert else R.style.Theme_ApCiDa_DarkAlert)

    private fun openAppSettings(message: String) {
        alert(requireContext()).setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open Settings") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", requireContext().packageName, null)))
            }.show()
        refreshSwitches()
    }

    private fun showInviteSetup() {
        if (inviteSetupInProgress) return
        val context = requireContext()
        val host = BuildConfig.PRODUCTION_APPROVED_HOST
        if (!ProductionEndpointPolicy.isApprovedHttpsOrigin("https://$host", host) ||
            host.endsWith(".trycloudflare.com", ignoreCase = true)) {
            alert(context).setMessage("The approved service address is not configured in this app build.")
                .setPositiveButton("OK", null).show()
            return
        }
        if (AiProtectionConsentStore(context).remoteDeletionPending() ||
            ProductionCredentialStore(context).hasStoredCredential() ||
            CloudflareAccessCredentialStore(context).hasStoredCredential()) {
            val message = if (ProductionCredentialStore(context).isExpired())
                "This phone's service credential has expired. Ask the owner to retire its installation before using a new invite."
            else "This phone already has service credentials or a deletion is pending. Remove its service access before using another invite."
            alert(context).setMessage(message)
                .setPositiveButton("OK", null).show()
            return
        }
        val input = EditText(context).apply {
            hint = "One-time invite code"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setTextColor(themeColor(R.color.messages_text))
            setHintTextColor(themeColor(R.color.messages_text_muted))
            backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.messages_orange))
        }
        val container = LinearLayout(context).apply {
            setPadding(dp(20), 0, dp(20), 0)
            addView(input)
        }
        alert(context)
            .setTitle("Set up this phone")
            .setMessage(if (RemoteTransportGate.PRODUCTION_READY)
                "Enter the private invite from the owner. Remote analysis still needs your separate consent."
                else "Enter the private invite from the owner. This build will not send SMS for remote analysis automatically.")
            .setView(container)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Set up") { _, _ ->
                val code = input.text.toString().trim()
                input.text?.clear()
                if (!Regex("[A-Za-z0-9_-]{43}").matches(code)) {
                    alert(requireContext()).setMessage("Check the invite code and try again.")
                        .setPositiveButton("OK", null).show()
                } else {
                    inviteSetupInProgress = true
                    viewLifecycleOwner.lifecycleScope.launch {
                        val outcome = try {
                            InviteEnrollmentService(context).enroll(host, code)
                        } finally {
                            inviteSetupInProgress = false
                        }
                        if (!isAdded || view == null) return@launch
                        val message = when (outcome) {
                            InviteEnrollmentService.Result.SET_UP ->
                                "This phone has its own service credentials. Automatic SMS analysis remains off in this build."
                            InviteEnrollmentService.Result.ALREADY_CONFIGURED ->
                                "Existing credentials or pending deletion must be resolved first."
                            InviteEnrollmentService.Result.FAILED ->
                                "Setup did not finish. Ask the owner for a new invite if needed."
                            InviteEnrollmentService.Result.OWNER_CLEANUP_REQUIRED ->
                                "Setup is incomplete. Do not use this phone for analysis. Ask the owner to revoke this installation before issuing another invite."
                        }
                        alert(requireContext()).setMessage(message)
                            .setPositiveButton("OK", null).show()
                        refreshSwitches()
                    }
                }
            }
            .create().apply {
                setOnDismissListener { input.text?.clear() }
                show()
            }
    }

    private fun showRemoveServiceAccess() {
        val context = requireContext()
        if (!ProductionCredentialStore(context).hasStoredCredential()) {
            val message = if (CloudflareAccessCredentialStore(context).hasStoredCredential())
                "This phone has incomplete service setup. Ask the owner to revoke its installation."
            else "This phone has no service access to remove."
            alert(context).setMessage(message).setPositiveButton("OK", null).show()
            return
        }
        alert(context)
            .setTitle("Remove service access?")
            .setMessage("deText will stop future remote analysis for this phone and request deletion of its server installation and cached responses. Keep this phone online until Settings confirms deletion.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove access") { _, _ ->
                AiProtectionConsentStore(context).revoke()
                refreshSwitches()
            }.show()
    }

    private fun section(parent: LinearLayout, title: String, top: Int) {
        parent.addView(label(title, 16f, true, R.color.messages_text),
            LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(top), 0, dp(12)) })
    }

    private fun appearanceCard(parent: LinearLayout) {
        val panel = card(parent).apply { setPadding(dp(12), dp(14), dp(12), dp(12)) }
        val options = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        panel.addView(options)
        renderAppearanceOptions(options)
    }

    private fun renderAppearanceOptions(parent: LinearLayout) {
        parent.removeAllViews()
        val mode = AppearanceSettings.mode(requireContext())
        appearanceOption(parent, "System", R.drawable.settings_appearance_system,
            0xFF303030.toInt(), selected = mode == AppearanceSettings.Mode.SYSTEM, enabled = true) {
            selectAppearance(AppearanceSettings.Mode.SYSTEM)
        }
        appearanceOption(parent, "Light", R.drawable.settings_appearance_light,
            Color.WHITE, selected = mode == AppearanceSettings.Mode.LIGHT, enabled = true) {
            selectAppearance(AppearanceSettings.Mode.LIGHT)
        }
        appearanceOption(parent, "Dark", R.drawable.settings_appearance_dark,
            0xFF303030.toInt(), selected = mode == AppearanceSettings.Mode.DARK, enabled = true) {
            selectAppearance(AppearanceSettings.Mode.DARK)
        }
    }

    private fun selectAppearance(mode: AppearanceSettings.Mode) {
        if (AppearanceSettings.mode(requireContext()) == mode) return
        AppearanceSettings.setMode(requireContext(), mode)
        (requireActivity() as MainActivity).animateAppearanceChange()
    }

    private fun appearanceOption(parent: LinearLayout, title: String, image: Int,
                                 backgroundColor: Int, selected: Boolean, enabled: Boolean,
                                 onClick: () -> Unit) {
        val column = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            contentDescription = if (selected) "$title appearance selected"
                else if (enabled) "Select $title appearance" else "$title appearance unavailable"
            isEnabled = enabled
            isClickable = enabled
            if (enabled) setOnClickListener { onClick() }
        }
        parent.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        val tile = FrameLayout(requireContext()).apply {
            background = rounded(backgroundColor,
                if (selected) themeColor(R.color.reports_nav_orange)
                else if (lightAppearance && title == "Light") themeColor(R.color.messages_light_divider)
                else 0, 14)
            clipToOutline = true
        }
        column.addView(tile, LinearLayout.LayoutParams(dp(88), dp(88)))
        if (title == "System") {
            tile.background = rounded(Color.WHITE, 0, 14)
            tile.addView(View(requireContext()).apply { setBackgroundColor(0xFF303030.toInt()) },
                FrameLayout.LayoutParams(dp(44), -1, Gravity.END))
            if (selected) tile.foreground = rounded(Color.TRANSPARENT,
                themeColor(R.color.reports_nav_orange), 14)
        }
        tile.addView(icon(image, dp(42)), FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER))
        column.addView(label(title, 11f, false, R.color.messages_text).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(8), 0, 0) })
    }

    private fun card(parent: LinearLayout): LinearLayout {
        val panel = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(themeColor(R.color.messages_surface),
                if (lightAppearance) themeColor(R.color.messages_light_divider) else 0, 16)
        }
        parent.addView(panel, LinearLayout.LayoutParams(-1, -2))
        return panel
    }

    private fun switchRow(parent: LinearLayout, iconId: Int, title: String,
                          onChange: (Boolean) -> Unit): SwitchCompat {
        val row = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        row.addView(icon(iconId, dp(24)), LinearLayout.LayoutParams(dp(24), dp(24)))
        row.addView(label(title, 14f, true, R.color.messages_text),
            LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(12), 0, dp(4), 0) })
        val toggle = SwitchCompat(requireContext()).apply {
            thumbTintList = if (lightAppearance) ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.WHITE, themeColor(R.color.reports_nav_orange)))
            else ColorStateList.valueOf(Color.WHITE)
            trackTintList = android.content.res.ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(0xFFFF6A39.toInt(),
                    if (lightAppearance) themeColor(R.color.messages_light_surface)
                    else 0xFF383838.toInt()))
            contentDescription = title
            setOnClickListener { onChange(isChecked) }
        }
        row.addView(toggle, LinearLayout.LayoutParams(dp(50), dp(44)))
        parent.addView(row, LinearLayout.LayoutParams(-1, -2))
        return toggle
    }

    private fun linkRow(parent: LinearLayout, iconId: Int, title: String, action: () -> Unit) {
        val row = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            isClickable = true
            isFocusable = true
            contentDescription = title
            setOnClickListener { action() }
        }
        row.addView(icon(iconId, dp(24)), LinearLayout.LayoutParams(dp(24), dp(24)))
        row.addView(label(title, 14f, true, R.color.messages_text),
            LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(12), 0, dp(4), 0) })
        row.addView(icon(R.drawable.settings_ic_chevron_right, dp(24)),
            LinearLayout.LayoutParams(dp(24), dp(24)))
        parent.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun actionRow(parent: LinearLayout, title: String, expandable: Boolean = false,
                          action: () -> Unit): LinearLayout {
        val row = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(50)
            setPadding(dp(14), dp(4), dp(12), dp(4))
            isClickable = true
            isFocusable = true
            contentDescription = title
            setOnClickListener { action() }
        }
        row.addView(label(title, if (expandable) 11f else 13f, !expandable, R.color.messages_text),
            LinearLayout.LayoutParams(0, -2, 1f))
        val arrow = icon(if (expandable) R.drawable.settings_ic_expand_more
            else R.drawable.settings_ic_chevron_right, dp(24))
        row.addView(arrow, LinearLayout.LayoutParams(dp(24), dp(24)))
        if (expandable) advancedChevron = arrow
        parent.addView(row, LinearLayout.LayoutParams(-1, -2))
        return row
    }

    private fun compactStatusRow(parent: LinearLayout, title: String): TextView {
        val row = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(20)
            setPadding(dp(14), 0, dp(14), 0)
        }
        row.addView(label(title, 10f, false, R.color.messages_text_secondary),
            LinearLayout.LayoutParams(0, -2, 1f))
        val value = label("", 10f, false, R.color.messages_text_secondary).apply {
            gravity = Gravity.END
        }
        row.addView(value, LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = dp(8)
        })
        parent.addView(row, LinearLayout.LayoutParams(-1, -2))
        return value
    }

    private fun infoBanner(parent: LinearLayout, text: String, bottomMargin: Int): TextView {
        val banner = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(themeColor(R.color.messages_surface_raised),
                if (lightAppearance) themeColor(R.color.messages_light_divider) else 0, 6)
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        banner.addView(icon(R.drawable.settings_ic_info, dp(14)),
            LinearLayout.LayoutParams(dp(14), dp(14)))
        val copy = label(text, 9f, false, R.color.messages_text_secondary)
        banner.addView(copy, LinearLayout.LayoutParams(0, -2, 1f).apply {
            setMargins(dp(8), 0, 0, 0)
        })
        parent.addView(banner, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(12), dp(4), dp(12), dp(bottomMargin))
        })
        return copy
    }

    private fun divider(parent: LinearLayout) {
        parent.addView(View(requireContext()).apply {
            setBackgroundColor(if (lightAppearance) themeColor(R.color.messages_light_divider)
                else 0xFF5B5B5B.toInt())
        },
            LinearLayout.LayoutParams(-1, dp(1)).apply {
                setMargins(dp(12), 0, dp(12), 0)
            })
    }

    private fun label(value: String, size: Float, bold: Boolean, color: Int): TextView =
        TextView(requireContext()).apply {
            text = value
            textSize = size
            setTextColor(themeColor(color))
            typeface = ResourcesCompat.getFont(requireContext(),
                if (bold) R.font.sora_semibold else R.font.sora_regular)
        }

    private fun icon(id: Int, size: Int): ImageView = ImageView(requireContext()).apply {
        setImageResource(id)
        if (lightAppearance) {
            val tintColor = when (id) {
                R.drawable.settings_appearance_system,
                R.drawable.settings_appearance_light,
                R.drawable.settings_appearance_dark -> null
                R.drawable.settings_ic_chevron_right,
                R.drawable.settings_ic_expand_more -> R.color.messages_light_text
                R.drawable.settings_ic_info -> R.color.messages_light_muted
                else -> R.color.reports_nav_orange
            }
            imageTintList = tintColor?.let { ColorStateList.valueOf(themeColor(it)) }
        }
        layoutParams = LinearLayout.LayoutParams(size, size)
        contentDescription = null
    }

    private fun themeColor(id: Int): Int {
        val resolved = if (lightAppearance) when (id) {
            R.color.messages_bg -> R.color.messages_light_bg
            R.color.messages_surface -> R.color.white
            R.color.messages_surface_raised -> R.color.messages_light_bg
            R.color.messages_text -> R.color.messages_light_text
            R.color.messages_text_secondary, R.color.messages_text_muted -> R.color.messages_light_muted
            else -> id
        } else id
        return ContextCompat.getColor(requireContext(), resolved)
    }

    private fun rounded(fill: Int, stroke: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun preferences() = requireContext().getSharedPreferences(Constants.PREFS_NAME, 0)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}
