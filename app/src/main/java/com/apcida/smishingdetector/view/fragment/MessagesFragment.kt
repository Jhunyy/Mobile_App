package com.apcida.smishingdetector.view.fragment

import android.Manifest
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.view.LayoutInflater
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.apcida.smishingdetector.R
import com.apcida.smishingdetector.BuildConfig
import com.apcida.smishingdetector.backend.consent.AiProtectionConsentStore
import com.apcida.smishingdetector.backend.database.AppDatabase
import com.apcida.smishingdetector.backend.remote.ProductionRemoteRuntime
import com.apcida.smishingdetector.backend.repository.MessageRepository
import com.apcida.smishingdetector.backend.worker.HistoricalSmsBatchStore
import com.apcida.smishingdetector.backend.worker.HistoricalSmsBatchWorker
import com.apcida.smishingdetector.backend.worker.SmsInboxSyncWorker
import com.apcida.smishingdetector.databinding.FragmentMessagesBinding
import com.apcida.smishingdetector.model.entity.Message
import com.apcida.smishingdetector.util.ContactNameResolver
import com.apcida.smishingdetector.util.Constants
import com.apcida.smishingdetector.util.AppearanceSettings
import com.apcida.smishingdetector.view.adapter.MessageListAdapter
import com.apcida.smishingdetector.view.presentation.DetectionPresentation
import com.apcida.smishingdetector.view.widget.PullToRefreshLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

class MessagesFragment : Fragment() {

    private enum class InboxFilter { ALL, SCAM, SAFE, UNREAD }

    private var _binding: FragmentMessagesBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: MessageListAdapter
    private lateinit var messageRepository: MessageRepository
    private lateinit var pullToRefresh: PullToRefreshLayout
    private var allMessages: List<Message> = emptyList()
    private var syncInProgress = false
    private var selectedFilter = InboxFilter.ALL
    private var newestFirst = true
    private val readMessageIds = mutableSetOf<String>()
    private var contactNames: Map<String, String> = emptyMap()
    private var contactLookupJob: Job? = null
    private var observingContacts = false
    private val contactsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshContactNames()
        }
    }
    private val requestContactsPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        requireContext().getSharedPreferences(Constants.PREFS_NAME, 0).edit()
            .putBoolean(Constants.PREF_CONTACT_NAMES_ENABLED, granted).apply()
        updateContactsObserver()
        refreshContactNames()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMessagesBinding.inflate(inflater, container, false)
        pullToRefresh = PullToRefreshLayout(requireContext()).apply {
            setIndicatorColor(ContextCompat.getColor(requireContext(), R.color.messages_orange))
            setContent(binding.root)
        }
        return pullToRefresh
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        applyAppearance()
        setupRepository()
        loadReadState()
        setupRecyclerView()
        setupInboxControls()
        observeMessages()
        observeInboxSync()
        observeHistoricalBatch()
        setupPullToRefresh()
        offerContactNamesOnce()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) applyAppearance()
        if (::adapter.isInitialized) {
            if (com.apcida.smishingdetector.util.PermissionHelper.hasReadSmsPermission(requireContext())) {
                SmsInboxSyncWorker.enqueue(requireContext().applicationContext)
            }
            updateContactsObserver()
            refreshContactNames()
        }
    }

    override fun onPause() {
        stopContactsObserver()
        super.onPause()
    }

    override fun onDestroyView() {
        contactLookupJob?.cancel()
        super.onDestroyView()
        _binding = null
    }

    private fun setupRepository() {
        val database = AppDatabase.getInstance(requireContext())
        messageRepository = MessageRepository(database.messageDao())
    }

    private fun popupTheme(): Int = if (AppearanceSettings.isLight(requireContext()))
        R.style.Theme_ApCiDa_MessagesPopup_Light else R.style.Theme_ApCiDa_MessagesPopup

    private fun alertBuilder(): AlertDialog.Builder = AlertDialog.Builder(requireContext(),
        if (AppearanceSettings.isLight(requireContext())) R.style.Theme_ApCiDa_LightAlert
        else R.style.Theme_ApCiDa_DarkAlert)

    private fun applyAppearance() {
        val light = AppearanceSettings.isLight(requireContext())
        fun tint(id: Int) = ColorStateList.valueOf(ContextCompat.getColor(requireContext(), id))
        val primary = if (light) R.color.messages_light_text else R.color.messages_text
        val muted = if (light) R.color.messages_light_muted else R.color.messages_text_muted
        binding.root.setBackgroundColor(ContextCompat.getColor(requireContext(),
            if (light) R.color.messages_light_bg else R.color.messages_bg))
        binding.textMessagesTitle.setTextColor(ContextCompat.getColor(requireContext(), primary))
        binding.btnFilter.setBackgroundResource(if (light) R.drawable.bg_messages_light_search
            else R.drawable.bg_messages_control)
        binding.btnFilter.imageTintList = tint(primary)
        binding.btnMore.imageTintList = tint(muted)
        binding.searchContainer.setBackgroundResource(if (light)
            R.drawable.bg_messages_light_search else R.drawable.bg_messages_search)
        binding.iconSearch.imageTintList = tint(muted)
        binding.inputSearch.setTextColor(ContextCompat.getColor(requireContext(), primary))
        binding.inputSearch.setHintTextColor(ContextCompat.getColor(requireContext(), muted))
        binding.textHistoricalBatchStatus.setTextColor(ContextCompat.getColor(requireContext(), muted))
        binding.textEmptyTitle.setTextColor(ContextCompat.getColor(requireContext(), primary))
        binding.textEmptyDescription.setTextColor(ContextCompat.getColor(requireContext(), muted))
        if (::adapter.isInitialized) adapter.setLightMode(light)
    }

    private fun setupRecyclerView() {
        adapter = MessageListAdapter(
            onMessageClick = { message ->
                markRead(message.messageId)
                findNavController().navigate(
                    R.id.action_messages_to_detail,
                    bundleOf("messageId" to message.messageId)
                )
            },
            isUnread = { message -> message.messageId.toString() !in readMessageIds },
            light = AppearanceSettings.isLight(requireContext())
        )

        binding.recyclerMessages.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@MessagesFragment.adapter
            setHasFixedSize(true)
        }
    }

    private fun loadReadState() {
        val saved = requireContext().getSharedPreferences(Constants.PREFS_NAME, 0)
            .getStringSet("read_message_ids", emptySet()).orEmpty()
        readMessageIds.clear()
        readMessageIds.addAll(saved)
    }

    private fun saveReadState() {
        requireContext().getSharedPreferences(Constants.PREFS_NAME, 0)
            .edit().putStringSet("read_message_ids", readMessageIds.toSet()).apply()
    }

    private fun markRead(messageId: Long) {
        if (readMessageIds.add(messageId.toString())) {
            saveReadState()
            renderMessages()
            adapter.notifyDataSetChanged()
        }
    }

    private fun setupInboxControls() {
        binding.inputSearch.doAfterTextChanged { renderMessages() }
        binding.btnFilter.setOnClickListener { anchor -> showFilterMenu(anchor) }

        binding.btnMore.setOnClickListener { anchor ->
            PopupMenu(ContextThemeWrapper(requireContext(), popupTheme()),
                anchor).apply {
                menu.add(if (ContactNameResolver.isEnabled(requireContext()))
                    getString(R.string.hide_contact_names)
                else getString(R.string.show_contact_names)).setOnMenuItemClickListener {
                    toggleContactNames()
                    true
                }
                menu.add("Mark all as read").setOnMenuItemClickListener {
                    readMessageIds.addAll(allMessages.map { it.messageId.toString() })
                    saveReadState()
                    renderMessages()
                    adapter.notifyDataSetChanged()
                    true
                }
                menu.add("Mark all as unread").setOnMenuItemClickListener {
                    readMessageIds.clear()
                    saveReadState()
                    renderMessages()
                    adapter.notifyDataSetChanged()
                    true
                }
                if (BuildConfig.REAL_SMS_PILOT_ENABLED) {
                    val active = HistoricalSmsBatchStore(requireContext()).active()
                    menu.add(if (active == null) "Analyze up to 3 older SMS with AI"
                        else "Stop older SMS analysis").setOnMenuItemClickListener {
                        if (active == null) prepareHistoricalBatch() else stopHistoricalBatch(active)
                        true
                    }
                }
                show()
            }
        }
        updateFilterDescription()
    }

    private fun showFilterMenu(anchor: View) {
        PopupMenu(ContextThemeWrapper(requireContext(), popupTheme()),
            anchor).apply {
            val filters = listOf(
                InboxFilter.ALL to "All",
                InboxFilter.SCAM to "Scam",
                InboxFilter.SAFE to "Safe",
                InboxFilter.UNREAD to "Unread"
            )
            filters.forEachIndexed { index, (filter, label) ->
                menu.add(1, index + 1, index, label).apply {
                    isCheckable = true
                    isChecked = selectedFilter == filter
                    setOnMenuItemClickListener {
                        selectedFilter = filter
                        updateFilterDescription()
                        renderMessages()
                        true
                    }
                }
            }
            menu.setGroupCheckable(1, true, true)
            listOf(true to "Latest", false to "Oldest").forEachIndexed { index, (latest, label) ->
                menu.add(2, index + 5, index + 4, label).apply {
                    isCheckable = true
                    isChecked = newestFirst == latest
                    setOnMenuItemClickListener {
                        newestFirst = latest
                        updateFilterDescription()
                        renderMessages()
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
        if (_binding == null) return
        val name = when (selectedFilter) {
            InboxFilter.ALL -> "All messages"
            InboxFilter.SCAM -> "Scam"
            InboxFilter.SAFE -> "Verified safe"
            InboxFilter.UNREAD -> "Unread"
        }
        binding.btnFilter.contentDescription = "$name, " +
            if (newestFirst) "latest first. Filter messages" else "oldest first. Filter messages"
    }

    private fun prepareHistoricalBatch() {
        val app = requireContext().applicationContext
        val consent = AiProtectionConsentStore(app).snapshot()
        if (!consent.enabled || !ProductionRemoteRuntime.canSchedule(app, consent)) {
            Toast.makeText(requireContext(), "Turn on AI Protection and set up this phone first.",
                Toast.LENGTH_LONG).show()
            return
        }
        if (syncInProgress) {
            Toast.makeText(requireContext(), "Wait for the inbox scan to finish.", Toast.LENGTH_SHORT).show()
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val dao = AppDatabase.getInstance(app).messageDao()
            if (HistoricalSmsBatchStore(app).active() == null) {
                dao.getPendingHistoricalMessageIds(consent.grantedAt)
                    .forEach { id -> dao.failPendingRemoteAnalysis(id,
                        dao.getMessageById(id)?.consentGeneration ?: 0) }
            }
            val ids = dao.getHistoricalBatchCandidates(consent.grantedAt, 3)
            val messages = ids.mapNotNull { dao.getMessageById(it) }
            if (messages.isEmpty()) {
                Toast.makeText(requireContext(), "No older messages need AI analysis.",
                    Toast.LENGTH_SHORT).show()
                return@launch
            }
            val dateFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            val previews = messages.mapIndexed { index, message ->
                val preview = message.content.replace('\n', ' ').take(120)
                "${index + 1}. ${message.senderAddress ?: "Unknown"} · " +
                    "${dateFormat.format(Date(message.receivedAt))}\n$preview" +
                    if (message.content.length > 120) "…" else ""
            }.joinToString("\n\n")
            alertBuilder()
                .setTitle("Analyze these ${messages.size} older messages?")
                .setMessage("deText will send the full SMS text, sender and date of each message " +
                    "shown below to your private AI server. Only this batch is authorized. " +
                    "It will process one at a time, up to three. You can stop it from this menu.\n\n$previews")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Analyze these messages") { _, _ ->
                    val current = AiProtectionConsentStore(app).snapshot()
                    if (!current.enabled || current.generation != consent.generation ||
                        !ProductionRemoteRuntime.canSchedule(app, current)) {
                        Toast.makeText(requireContext(), "AI Protection changed. Try again.",
                            Toast.LENGTH_SHORT).show()
                    } else {
                        val batch = HistoricalSmsBatchStore(app).start(messages.map { it.messageId },
                            current.generation)
                        if (batch == null) {
                            Toast.makeText(requireContext(), "An older-message batch is already running.",
                                Toast.LENGTH_SHORT).show()
                        } else HistoricalSmsBatchWorker.enqueue(app, batch.id)
                    }
                }.show()
        }
    }

    private fun stopHistoricalBatch(batch: HistoricalSmsBatchStore.Batch) {
        val app = requireContext().applicationContext
        if (HistoricalSmsBatchStore(app).clear(batch.id) == null) return
        WorkManager.getInstance(app).cancelUniqueWork(HistoricalSmsBatchWorker.WORK_NAME)
        viewLifecycleOwner.lifecycleScope.launch {
            val dao = AppDatabase.getInstance(app).messageDao()
            batch.messageIds.forEach { dao.failPendingRemoteAnalysis(it, batch.generation) }
        }
        Toast.makeText(requireContext(), "Older-message batch stopped.", Toast.LENGTH_SHORT).show()
    }

    private fun observeHistoricalBatch() {
        if (!BuildConfig.REAL_SMS_PILOT_ENABLED) return
        WorkManager.getInstance(requireContext())
            .getWorkInfosForUniqueWorkLiveData(HistoricalSmsBatchWorker.WORK_NAME)
            .observe(viewLifecycleOwner) { infos ->
                if (_binding == null) return@observe
                val info = infos?.lastOrNull()
                val active = HistoricalSmsBatchStore(requireContext()).active()
                val label = when {
                    active != null -> {
                        val done = info?.progress?.getInt(HistoricalSmsBatchWorker.DONE, 0) ?: 0
                        "Older SMS AI analysis: $done of ${active.messageIds.size} finished. " +
                            "Use More to stop the batch."
                    }
                    info?.state == WorkInfo.State.SUCCEEDED -> {
                        val done = info.outputData.getInt(HistoricalSmsBatchWorker.DONE, 0)
                        val verified = info.outputData.getInt(HistoricalSmsBatchWorker.VERIFIED, 0)
                        "Older SMS AI analysis finished: $verified verified of $done attempted. " +
                            "Check each message for its result."
                    }
                    info?.state == WorkInfo.State.CANCELLED -> "Older SMS AI analysis stopped."
                    info?.state == WorkInfo.State.FAILED -> "Older SMS AI analysis could not finish."
                    else -> null
                }
                binding.textHistoricalBatchStatus.text = label
                binding.textHistoricalBatchStatus.visibility = if (label == null) View.GONE else View.VISIBLE
            }
    }

    private fun observeMessages() {
        viewLifecycleOwner.lifecycleScope.launch {
            messageRepository.getAllMessages().collectLatest { messages ->
                allMessages = messages
                renderMessages()
                refreshContactNames()
            }
        }
    }

    private fun observeInboxSync() {
        WorkManager.getInstance(requireContext())
            .getWorkInfosForUniqueWorkLiveData(SmsInboxSyncWorker.WORK_NAME)
            .observe(viewLifecycleOwner) { work ->
                syncInProgress = work?.any {
                    it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING ||
                        it.state == WorkInfo.State.BLOCKED
                } == true
                renderMessages()
            }
    }

    private fun setupPullToRefresh() {
        pullToRefresh.canChildScrollUp = { binding.recyclerMessages.canScrollVertically(-1) }
        pullToRefresh.setOnRefreshListener {
            val layout = pullToRefresh
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    SmsInboxSyncWorker.enqueue(requireContext().applicationContext)
                    allMessages = messageRepository.getAllMessages().first()
                    loadReadState()
                    renderMessages()
                    refreshContactNames()
                    Toast.makeText(requireContext(), "Checking stored messages.", Toast.LENGTH_SHORT).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Toast.makeText(requireContext(), "Could not refresh messages.", Toast.LENGTH_SHORT).show()
                } finally {
                    layout.isRefreshing = false
                }
            }
        }
    }

    private fun renderMessages() {
        // A Room emission can arrive while Navigation is tearing down this view.
        if (_binding == null) return
        val query = binding.inputSearch.text?.toString().orEmpty().trim()
        val visibleMessages = allMessages.asSequence()
            .filter { message ->
                when (selectedFilter) {
                    InboxFilter.ALL -> true
                    InboxFilter.SCAM -> DetectionPresentation.forMessage(message).verdict == Constants.RISK_SCAM
                    InboxFilter.SAFE -> DetectionPresentation.forMessage(message).isSafeVerified
                    InboxFilter.UNREAD -> message.messageId.toString() !in readMessageIds
                }
            }
            .filter { message -> query.isEmpty() ||
                message.content.contains(query, ignoreCase = true) ||
                message.senderAddress?.contains(query, ignoreCase = true) == true ||
                message.senderAddress?.let(contactNames::get)
                    ?.contains(query, ignoreCase = true) == true
            }
            .sortedWith(if (newestFirst) compareByDescending { it.receivedAt }
                        else compareBy { it.receivedAt })
            .toList()

        adapter.submitList(visibleMessages)
        val isEmpty = visibleMessages.isEmpty()
        binding.emptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
        binding.recyclerMessages.visibility = if (isEmpty) View.GONE else View.VISIBLE
        binding.textEmptyTitle.text = when {
            allMessages.isEmpty() && syncInProgress -> "Scanning stored messages…"
            allMessages.isEmpty() -> "No messages yet"
            else -> "No matching messages"
        }
        binding.textEmptyDescription.text = if (allMessages.isEmpty()) {
            if (syncInProgress) "Messages will appear here as they are detected."
            else "Your messages will appear here once they are detected."
        } else {
            "Try another search or filter."
        }
    }

    private fun toggleContactNames() {
        if (ContactNameResolver.isEnabled(requireContext())) {
            requireContext().getSharedPreferences(Constants.PREFS_NAME, 0).edit()
                .putBoolean(Constants.PREF_CONTACT_NAMES_ENABLED, false).apply()
            updateContactsObserver()
            refreshContactNames()
        } else if (ContactNameResolver.hasPermission(requireContext())) {
            requireContext().getSharedPreferences(Constants.PREFS_NAME, 0).edit()
                .putBoolean(Constants.PREF_CONTACT_NAMES_ENABLED, true).apply()
            updateContactsObserver()
            refreshContactNames()
        } else {
            alertBuilder()
                .setTitle(R.string.contacts_permission_title)
                .setMessage(R.string.contacts_permission_explanation)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.continue_label) { _, _ ->
                    requestContactsPermission.launch(Manifest.permission.READ_CONTACTS)
                }
                .show()
        }
    }

    private fun offerContactNamesOnce() {
        val preferences = requireContext().getSharedPreferences(Constants.PREFS_NAME, 0)
        if (preferences.getBoolean(Constants.PREF_CONTACT_PROMPT_SHOWN, false) ||
            ContactNameResolver.isEnabled(requireContext())) return

        preferences.edit().putBoolean(Constants.PREF_CONTACT_PROMPT_SHOWN, true).apply()
        alertBuilder()
            .setTitle(R.string.contacts_permission_title)
            .setMessage(R.string.contacts_permission_explanation)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.continue_label) { _, _ ->
                if (ContactNameResolver.hasPermission(requireContext())) {
                    preferences.edit().putBoolean(Constants.PREF_CONTACT_NAMES_ENABLED, true).apply()
                    updateContactsObserver()
                    refreshContactNames()
                } else {
                    requestContactsPermission.launch(Manifest.permission.READ_CONTACTS)
                }
            }
            .show()
    }

    private fun updateContactsObserver() {
        val shouldObserve = ContactNameResolver.isEnabled(requireContext())
        if (shouldObserve && !observingContacts) {
            requireContext().contentResolver.registerContentObserver(
                ContactsContract.Contacts.CONTENT_URI, true, contactsObserver
            )
            observingContacts = true
        } else if (!shouldObserve) {
            stopContactsObserver()
        }
    }

    private fun stopContactsObserver() {
        if (observingContacts) {
            requireContext().contentResolver.unregisterContentObserver(contactsObserver)
            observingContacts = false
        }
    }

    private fun refreshContactNames() {
        if (!::adapter.isInitialized || _binding == null) return
        contactLookupJob?.cancel()
        if (!ContactNameResolver.isEnabled(requireContext())) {
            contactNames = emptyMap()
            adapter.setContactNames(contactNames)
            renderMessages()
            return
        }

        val context = requireContext().applicationContext
        val addresses = allMessages.mapNotNull { it.senderAddress }.distinct()
        contactLookupJob = viewLifecycleOwner.lifecycleScope.launch {
            val names = buildMap {
                for (address in addresses) {
                    ContactNameResolver.findName(context, address)?.let { put(address, it) }
                }
            }
            contactNames = names
            adapter.setContactNames(names)
            renderMessages()
        }
    }

}
