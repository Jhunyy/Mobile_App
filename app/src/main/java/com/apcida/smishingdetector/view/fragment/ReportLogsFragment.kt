package com.apcida.smishingdetector.view.fragment

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ContextThemeWrapper
import android.widget.PopupMenu
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.apcida.smishingdetector.backend.database.AppDatabase
import com.apcida.smishingdetector.R
import com.apcida.smishingdetector.backend.network.ReportUploadManager
import com.apcida.smishingdetector.backend.repository.ReportRepository
import com.apcida.smishingdetector.backend.worker.ReportUploadWorker
import com.apcida.smishingdetector.databinding.FragmentReportLogsBinding
import com.apcida.smishingdetector.view.adapter.ReportLogAdapter
import com.apcida.smishingdetector.view.widget.PullToRefreshLayout
import com.apcida.smishingdetector.model.entity.Report
import com.apcida.smishingdetector.util.AppearanceSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ReportLogsFragment : Fragment() {

    private enum class UploadFilter { ALL, PENDING, UPLOADED }

    private var _binding: FragmentReportLogsBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: ReportLogAdapter
    private lateinit var reportRepository: ReportRepository
    private lateinit var pullToRefresh: PullToRefreshLayout
    private var allReports: List<Report> = emptyList()
    private var selectedFilter = UploadFilter.ALL
    private var newestFirst = true

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentReportLogsBinding.inflate(inflater, container, false)
        pullToRefresh = PullToRefreshLayout(requireContext()).apply { setContent(binding.root) }
        return pullToRefresh
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        applyAppearance()
        setupRepository()
        setupRecyclerView()
        setupFilter()
        observeReports()
        setupPullToRefresh()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) applyAppearance()
        ReportUploadWorker.enqueue(requireContext().applicationContext)
    }

    private fun applyAppearance() {
        val light = AppearanceSettings.isLight(requireContext())
        val primary = if (light) R.color.messages_light_text else R.color.messages_text
        val muted = if (light) R.color.messages_light_muted else R.color.messages_text_muted
        binding.root.setBackgroundColor(ContextCompat.getColor(requireContext(),
            if (light) R.color.messages_light_bg else R.color.messages_bg))
        binding.textReportTitle.setTextColor(ContextCompat.getColor(requireContext(), primary))
        binding.btnFilter.setBackgroundResource(if (light)
            R.drawable.bg_messages_light_search else R.drawable.bg_reports_filter_control)
        binding.btnFilter.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(requireContext(), primary))
        binding.textEmptyTitle.setTextColor(ContextCompat.getColor(requireContext(), primary))
        binding.textEmptyDescription.setTextColor(ContextCompat.getColor(requireContext(), muted))
        if (::adapter.isInitialized) adapter.setLightMode(light)
    }

    private fun setupRepository() {
        val database = AppDatabase.getInstance(requireContext())
        reportRepository = ReportRepository(database.reportDao())
    }

    private fun setupRecyclerView() {
        adapter = ReportLogAdapter(AppearanceSettings.isLight(requireContext()))
        binding.recyclerReports.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@ReportLogsFragment.adapter
        }
    }

    private fun observeReports() {
        viewLifecycleOwner.lifecycleScope.launch {
            reportRepository.getAllReports().collectLatest { reports ->
                renderReports(reports)
            }
        }
    }

    private fun setupPullToRefresh() {
        pullToRefresh.canChildScrollUp = { binding.recyclerReports.canScrollVertically(-1) }
        pullToRefresh.setOnRefreshListener {
            val layout = pullToRefresh
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val uploaded = ReportUploadManager(requireContext().applicationContext)
                        .uploadPendingReports()
                    if (!uploaded) ReportUploadWorker.enqueue(requireContext().applicationContext)
                    renderReports(reportRepository.getAllReports().first())
                    Toast.makeText(requireContext(),
                        if (uploaded) "Reports refreshed." else "Still pending; will retry automatically.",
                        Toast.LENGTH_SHORT).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Toast.makeText(requireContext(), "Could not refresh reports.", Toast.LENGTH_SHORT).show()
                } finally {
                    layout.isRefreshing = false
                }
            }
        }
    }

    private fun renderReports(reports: List<Report>) {
        allReports = reports
        displayReports()
    }

    private fun displayReports() {
        val visibleReports = allReports
            .filter { report -> when (selectedFilter) {
                UploadFilter.ALL -> true
                UploadFilter.PENDING -> !report.isSent
                UploadFilter.UPLOADED -> report.isSent
            } }
            .sortedWith(if (newestFirst) compareByDescending { it.reportedAt }
                else compareBy { it.reportedAt })
        adapter.submitList(visibleReports)
        val empty = visibleReports.isEmpty()
        binding.emptyState.visibility = if (empty) View.VISIBLE else View.GONE
        binding.recyclerReports.visibility = if (empty) View.GONE else View.VISIBLE
        binding.textEmptyTitle.text = if (allReports.isEmpty()) "No reports yet"
            else "No matching reports"
        binding.textEmptyDescription.text = if (allReports.isEmpty())
            "Messages you report will appear here." else "Try another filter."
    }

    private fun setupFilter() {
        binding.btnFilter.setOnClickListener { anchor -> showFilterMenu(anchor) }
        updateFilterDescription()
    }

    private fun showFilterMenu(anchor: View) {
        val popupTheme = if (AppearanceSettings.isLight(requireContext()))
            R.style.Theme_ApCiDa_MessagesPopup_Light else R.style.Theme_ApCiDa_MessagesPopup
        PopupMenu(ContextThemeWrapper(requireContext(), popupTheme),
            anchor).apply {
            listOf(
                UploadFilter.ALL to "All",
                UploadFilter.PENDING to "Pending",
                UploadFilter.UPLOADED to "Uploaded"
            ).forEachIndexed { index, (filter, label) ->
                menu.add(1, index + 1, index, label).apply {
                    isCheckable = true
                    isChecked = selectedFilter == filter
                    setOnMenuItemClickListener {
                        selectedFilter = filter
                        updateFilterDescription()
                        displayReports()
                        true
                    }
                }
            }
            menu.setGroupCheckable(1, true, true)
            listOf(true to "Latest", false to "Oldest").forEachIndexed { index, (latest, label) ->
                menu.add(2, index + 4, index + 3, label).apply {
                    isCheckable = true
                    isChecked = newestFirst == latest
                    setOnMenuItemClickListener {
                        newestFirst = latest
                        updateFilterDescription()
                        displayReports()
                        true
                    }
                }
            }
            menu.setGroupCheckable(2, true, true)
            menu.setGroupDividerEnabled(true)
            show()
        }
    }

    private fun updateFilterDescription() {
        val filterName = when (selectedFilter) {
            UploadFilter.ALL -> "All reports"
            UploadFilter.PENDING -> "Pending reports"
            UploadFilter.UPLOADED -> "Uploaded reports"
        }
        binding.btnFilter.contentDescription = "$filterName, " +
            if (newestFirst) "latest first. Filter reports" else "oldest first. Filter reports"
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
