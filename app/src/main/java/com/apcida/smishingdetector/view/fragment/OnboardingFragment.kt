package com.apcida.smishingdetector.view.fragment

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.apcida.smishingdetector.R
import com.apcida.smishingdetector.backend.consent.AiProtectionConsentStore
import com.apcida.smishingdetector.backend.network.RemoteTransportGate
import com.apcida.smishingdetector.backend.remote.ProductionRemoteRuntime
import com.apcida.smishingdetector.databinding.ActivityOnboardingBinding
import com.apcida.smishingdetector.util.AppearanceSettings
import com.apcida.smishingdetector.util.PermissionHelper

class OnboardingFragment : Fragment() {

    private var _binding: ActivityOnboardingBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = ActivityOnboardingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        applyAppearance()
        if (RemoteTransportGate.PRODUCTION_READY) {
            binding.textPrivacyBody.text = "Local keyword checks run on this device. AI Protection can send each new SMS text, sender, receipt time and request ID to a remote service, but only after you separately consent. Research contribution is a separate choice."
            binding.textVerifiedDescription.text = "Local keyword warnings are available now. With your consent, AI Protection can also analyze new SMS remotely. You can turn it off later in Settings. Android may ask permission to show warning notifications."
        }
        setupButtons()
        if (PermissionHelper.hasSmsPermissions(requireContext())) showVerifiedState()
    }

    private fun applyAppearance() {
        val light = AppearanceSettings.isLight(requireContext())
        fun color(id: Int) = ContextCompat.getColor(requireContext(), id)
        val background = color(if (light) R.color.messages_light_bg else R.color.messages_bg)
        val surface = color(if (light) R.color.white else R.color.messages_surface)
        val border = color(if (light) R.color.messages_light_divider else R.color.messages_border)
        val primary = color(if (light) R.color.messages_light_text else R.color.messages_text)
        val secondary = color(if (light) R.color.messages_light_muted else R.color.messages_text_secondary)
        val muted = color(if (light) R.color.messages_light_muted else R.color.messages_text_muted)
        val orange = color(R.color.messages_orange)

        binding.root.setBackgroundColor(background)
        binding.onboardingActions.setBackgroundColor(background)
        binding.cardShield.setCardBackgroundColor(color(if (light)
            R.color.messages_light_avatar else R.color.messages_surface_raised))
        binding.cardShield.strokeColor = border
        binding.imgShield.imageTintList = ColorStateList.valueOf(orange)
        binding.cardPrivacy.setCardBackgroundColor(surface)
        binding.cardPrivacy.strokeColor = border
        binding.cardVerified.setCardBackgroundColor(surface)
        binding.cardVerifiedIcon.setCardBackgroundColor(orange)
        binding.textTitle.setTextColor(primary)
        binding.textDescription.setTextColor(secondary)
        binding.textPrivacyTitle.setTextColor(primary)
        binding.textPrivacyBody.setTextColor(secondary)
        binding.textOptional.setTextColor(muted)
        binding.textSkip.setTextColor(muted)
        binding.textVerifiedTitle.setTextColor(primary)
        binding.textVerifiedDescription.setTextColor(secondary)
        binding.checkAiConsent.setTextColor(primary)
        binding.checkAiConsent.buttonTintList = ColorStateList.valueOf(orange)
        binding.textLimitedProtection.setTextColor(muted)
        binding.btnGrantPermission.backgroundTintList = ColorStateList.valueOf(orange)
        binding.btnDone.backgroundTintList = ColorStateList.valueOf(orange)
    }

    private fun setupButtons() {
        binding.apply {

            // Grant permission button
            btnGrantPermission.setOnClickListener {
                PermissionHelper.requestSmsPermissions(requireActivity())
            }

            // Skip button
            textSkip.setOnClickListener { continueLocally() }
            textLimitedProtection.setOnClickListener { continueLocally() }

            // Done button (shown after verification)
            btnDone.setOnClickListener {
                if (!RemoteTransportGate.PRODUCTION_READY) {
                    continueLocally()
                    return@setOnClickListener
                }
                if (!checkAiConsent.isChecked) {
                    Toast.makeText(requireContext(), "Check the consent box to enable AI Protection.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (!PermissionHelper.hasSmsPermissions(requireContext())) {
                    Toast.makeText(requireContext(), "SMS permission is required first.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (!ProductionRemoteRuntime.isConfigured(requireContext())) {
                    Toast.makeText(requireContext(), "Set up this phone with an invite in Settings first.",
                        Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                AiProtectionConsentStore(requireContext()).grant()
                navigateToMessages()
            }
        }
    }

    /**
     * Called when user grants permission.
     * Shows the verification complete state.
     */
    fun onPermissionGranted() {
        showVerifiedState()
    }

    private fun showVerifiedState() {
        binding.apply {
            textTitle.text = "SMS access is ready"
            textDescription.text = "Local keyword checks can now warn you about suspicious messages on this device."
            textOptional.visibility = View.GONE
            onboardingActions.visibility = View.GONE
            layoutVerified.visibility = View.VISIBLE
            if (!RemoteTransportGate.PRODUCTION_READY) {
                textVerifiedTitle.text = "Keyword protection is ready"
                checkAiConsent.visibility = View.GONE
                textLimitedProtection.visibility = View.GONE
                btnDone.text = "Continue with keyword-only protection"
                btnDone.textSize = 13f
            }
        }
    }

    private fun continueLocally() {
        AiProtectionConsentStore(requireContext()).markDisclosureSeen()
        navigateToMessages()
    }

    private fun navigateToMessages() {
        findNavController().navigate(R.id.messagesFragment)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
