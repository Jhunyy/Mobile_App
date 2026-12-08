package com.apcida.smishingdetector.view.fragment

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.apcida.smishingdetector.R
import com.apcida.smishingdetector.backend.database.AppDatabase
import com.apcida.smishingdetector.backend.repository.SafetyTipRepository
import com.apcida.smishingdetector.databinding.FragmentSafetyTipsBinding
import com.apcida.smishingdetector.model.entity.SafetyTip
import com.apcida.smishingdetector.util.AppearanceSettings
import com.apcida.smishingdetector.view.adapter.SafetyCategory
import com.apcida.smishingdetector.view.adapter.SafetyCategoryAdapter
import com.apcida.smishingdetector.view.adapter.SafetyTipAdapter
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class SafetyTipsFragment : Fragment() {

    companion object {
        private const val STATE_CATEGORY = "selected_safety_category"
    }

    private var _binding: FragmentSafetyTipsBinding? = null
    private val binding get() = _binding!!

    private lateinit var safetyTipAdapter: SafetyTipAdapter
    private lateinit var categoryAdapter: SafetyCategoryAdapter
    private lateinit var safetyTipRepository: SafetyTipRepository

    // Keep the complete list so we can filter it locally.
    private var allTips: List<SafetyTip> = emptyList()

    // Null means we are currently viewing categories.
    private var selectedCategory: String? = null

    private lateinit var backPressedCallback: OnBackPressedCallback

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {

        _binding = FragmentSafetyTipsBinding.inflate(
            inflater,
            container,
            false
        )

        return binding.root
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?
    ) {
        super.onViewCreated(view, savedInstanceState)

        selectedCategory = savedInstanceState?.getString(STATE_CATEGORY)
        applyAppearance()
        setupRepository()
        setupAdapters()
        setupBackButton()
        setupSystemBackButton()
        observeTips()
    }

    private fun applyAppearance() {
        val light = AppearanceSettings.isLight(requireContext())
        fun color(id: Int) = ContextCompat.getColor(requireContext(), id)
        binding.root.setBackgroundColor(color(if (light) R.color.messages_light_bg
            else R.color.messages_bg))
        binding.btnBack.imageTintList = ColorStateList.valueOf(color(if (light)
            R.color.messages_light_text else R.color.messages_text))
        binding.textSafetyTitle.setTextColor(color(if (light) R.color.messages_light_text
            else R.color.messages_text))
        val secondary = color(if (light) R.color.messages_light_muted
            else R.color.messages_text_secondary)
        binding.textSafetySubtitle.setTextColor(secondary)
        binding.textEmpty.setTextColor(secondary)
    }

    private fun setupRepository() {
        val database =
            AppDatabase.getInstance(requireContext())

        safetyTipRepository =
            SafetyTipRepository(
                database.safetyTipDao()
            )
    }

    private fun setupAdapters() {

        val light = AppearanceSettings.isLight(requireContext())
        safetyTipAdapter = SafetyTipAdapter(light)

        categoryAdapter =
            SafetyCategoryAdapter(light) { category ->
                showCategory(category.name)
            }

        selectedCategory?.let(::showCategory) ?: showCategories()
    }

    private fun observeTips() {

        viewLifecycleOwner.lifecycleScope.launch {

            safetyTipRepository
                .getAllActiveTips()
                .collectLatest { tips ->

                    allTips = tips

                    if (selectedCategory == null) {
                        showCategories()
                    } else {
                        showCategory(selectedCategory!!)
                    }
                }
        }
    }

    /**
     * Main Safety Tips screen.
     *
     * Shows category cards instead of individual tips.
     */
    private fun showCategories() {

        selectedCategory = null

        binding.textSafetyTitle.text = "Safety Tips"
        binding.textSafetySubtitle.text = "Practical ways to recognize suspicious messages."
        binding.btnBack.contentDescription = "Back to Settings"

        val categories = allTips
            .groupBy { tip ->
                normalizeCategory(tip.category)
            }
            .map { entry ->
                SafetyCategory(
                    name = entry.key,
                    count = entry.value.size
                )
            }
            .sortedBy { category ->
                category.name
            }

        categoryAdapter.submitList(categories)
        binding.textEmpty.text = "Safety tips are being prepared."
        binding.textEmpty.visibility = if (categories.isEmpty()) View.VISIBLE else View.GONE

        binding.recyclerTips.apply {

            layoutManager = LinearLayoutManager(requireContext())

            adapter = categoryAdapter
        }

        updateBackButtonState()
    }

    /**
     * Opens one category and displays only
     * the tips belonging to it.
     */
    private fun showCategory(category: String) {

        val normalizedCategory =
            normalizeCategory(category)

        selectedCategory = normalizedCategory

        binding.textSafetyTitle.text =
            formatCategoryName(normalizedCategory)
        binding.btnBack.contentDescription = "Back to Safety Tips"

        val filteredTips = allTips.filter { tip ->
            normalizeCategory(tip.category)
                .equals(
                    normalizedCategory,
                    ignoreCase = true
                )
        }

        safetyTipAdapter.submitList(filteredTips)
        binding.textSafetySubtitle.text = if (filteredTips.size == 1) "1 safety tip"
            else "${filteredTips.size} safety tips"
        binding.textEmpty.text = "No tips in this category yet."
        binding.textEmpty.visibility = if (filteredTips.isEmpty()) View.VISIBLE else View.GONE

        binding.recyclerTips.apply {

            layoutManager =
                LinearLayoutManager(
                    requireContext()
                )

            adapter = safetyTipAdapter
        }

        // Return to top whenever a category opens.
        binding.recyclerTips.scrollToPosition(0)

        updateBackButtonState()
    }

    private fun setupBackButton() {

        binding.btnBack.setOnClickListener {

            if (selectedCategory != null) {
                showCategories()
            } else {
                findNavController().navigateUp()
            }
        }
    }

    /**
     * Makes Android's physical/system back button
     * return to categories instead of leaving the tab.
     */
    private fun setupSystemBackButton() {

        backPressedCallback =
            object : OnBackPressedCallback(false) {

                override fun handleOnBackPressed() {
                    showCategories()
                }
            }

        requireActivity()
            .onBackPressedDispatcher
            .addCallback(
                viewLifecycleOwner,
                backPressedCallback
            )
    }

    private fun updateBackButtonState() {

        if (::backPressedCallback.isInitialized) {
            backPressedCallback.isEnabled =
                selectedCategory != null
        }
    }

    /**
     * Converts null/blank categories to GENERAL
     * and keeps database categories consistent.
     */
    private fun normalizeCategory(
        category: String?
    ): String {

        return if (category.isNullOrBlank()) {
            "GENERAL"
        } else {
            category.trim().uppercase()
        }
    }

    /**
     * Example:
     *
     * GENERAL       -> General
     * URL_SAFETY    -> URL Safety
     * BANKING_SCAM  -> Banking Scam
     */
    private fun formatCategoryName(
        category: String
    ): String {

        return category
            .lowercase()
            .split("_")
            .joinToString(" ") { word ->

                if (word == "url") {
                    "URL"
                } else {
                    word.replaceFirstChar {
                        it.uppercase()
                    }
                }
            }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_CATEGORY, selectedCategory)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
