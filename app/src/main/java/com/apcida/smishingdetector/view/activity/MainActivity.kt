package com.apcida.smishingdetector.view.activity

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.WindowInsetsControllerCompat
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavOptions
import androidx.navigation.fragment.NavHostFragment
import com.apcida.smishingdetector.R
import com.apcida.smishingdetector.backend.database.AppDatabase
import com.apcida.smishingdetector.backend.database.DatabaseSeeder
import com.apcida.smishingdetector.backend.consent.AiProtectionConsentStore
import com.apcida.smishingdetector.backend.worker.ReportUploadWorker
import com.apcida.smishingdetector.backend.worker.ProductionRevocationWorker
import com.apcida.smishingdetector.backend.worker.SmsProcessingWorker
import com.apcida.smishingdetector.backend.worker.SmsInboxSyncWorker
import com.apcida.smishingdetector.databinding.ActivityMainBinding
import com.apcida.smishingdetector.util.PermissionHelper
import com.apcida.smishingdetector.util.Constants
import com.apcida.smishingdetector.util.AppearanceSettings
import com.apcida.smishingdetector.view.fragment.OnboardingFragment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "MainActivity"
        private const val APPEARANCE_FADE_MS = 240L
        private var pendingAppearanceSnapshot: Bitmap? = null
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var navController: NavController
    private var resolvedLightAppearance = false
    private var appearanceChangePending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        resolvedLightAppearance = AppearanceSettings.isLight(this)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        pendingAppearanceSnapshot?.let { snapshot ->
            pendingAppearanceSnapshot = null
            showAppearanceCrossfade(snapshot)
        }

        setupNavigation()
        seedDatabase()
        showConsentOnboardingIfNeeded()
        recoverOrphanedAiWork()
        ProductionRevocationWorker.enqueueIfPending(applicationContext)
        com.apcida.smishingdetector.backend.reporting.ReportUploadEligibility.initialize(applicationContext)
        ReportUploadWorker.enqueue(applicationContext)
        requestRequiredPermissions()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.mode(this) == AppearanceSettings.Mode.SYSTEM &&
            resolvedLightAppearance != AppearanceSettings.isLight(this)) {
            animateAppearanceChange()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (AppearanceSettings.mode(this) == AppearanceSettings.Mode.SYSTEM &&
            resolvedLightAppearance != AppearanceSettings.isLight(this)) {
            animateAppearanceChange()
        }
    }

    fun animateAppearanceChange() {
        if (appearanceChangePending) return
        appearanceChangePending = true
        pendingAppearanceSnapshot = if (binding.root.width > 0 && binding.root.height > 0) {
            try {
                Bitmap.createBitmap(binding.root.width, binding.root.height,
                    Bitmap.Config.ARGB_8888).also { binding.root.draw(Canvas(it)) }
            } catch (_: OutOfMemoryError) {
                null
            }
        } else null
        recreate()
    }

    private fun showAppearanceCrossfade(snapshot: Bitmap) {
        binding.root.doOnPreDraw {
            val oldScreen = BitmapDrawable(resources, snapshot).apply {
                setBounds(0, 0, binding.root.width, binding.root.height)
            }
            binding.root.overlay.add(oldScreen)
            ValueAnimator.ofInt(255, 0).apply {
                duration = APPEARANCE_FADE_MS
                addUpdateListener { oldScreen.alpha = it.animatedValue as Int }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        binding.root.overlay.remove(oldScreen)
                        snapshot.recycle()
                    }
                })
                start()
            }
        }
    }

    /**
     * Sets up bottom navigation without transition animations.
     */
    private fun setupNavigation() {
        val navHostFragment = supportFragmentManager
            .findFragmentById(R.id.nav_host_fragment) as NavHostFragment

        navController = navHostFragment.navController
        navController.addOnDestinationChangedListener { _, destination, _ ->
            styleBottomBar(destination.id)
        }

        binding.bottomNavigation.setOnItemSelectedListener { item ->

            // Don't navigate again if already on this destination.
            if (navController.currentDestination?.id == item.itemId) {
                return@setOnItemSelectedListener true
            }

            val navOptions = NavOptions.Builder()
                .setLaunchSingleTop(true)
                .setRestoreState(true)

                // Keep each bottom navigation destination state.
                .setPopUpTo(
                    navController.graph.findStartDestination().id,
                    inclusive = false,
                    saveState = true
                )

                // Remove all transition animations.
                .setEnterAnim(0)
                .setExitAnim(0)
                .setPopEnterAnim(0)
                .setPopExitAnim(0)
                .build()

            try {
                navController.navigate(
                    item.itemId,
                    null,
                    navOptions
                )

                true
            } catch (e: IllegalArgumentException) {
                Log.e(
                    TAG,
                    "Navigation failed for destination ${item.itemId}: ${e.message}"
                )
                false
            }
        }

        // Do nothing when the currently selected tab is tapped again.
        binding.bottomNavigation.setOnItemReselectedListener {
            // Intentionally empty.
        }

        binding.messagesTabButton.setOnClickListener {
            binding.bottomNavigation.selectedItemId = R.id.messagesFragment
        }
        binding.reportsTabButton.setOnClickListener {
            binding.bottomNavigation.selectedItemId = R.id.reportLogsFragment
        }
        binding.settingsTabButton.setOnClickListener {
            when (navController.currentDestination?.id) {
                R.id.communityFragment, R.id.safetyTipsFragment -> {
                    if (!navController.popBackStack(R.id.settingsFragment, false)) {
                        navController.navigate(R.id.settingsFragment)
                    }
                }
                else -> binding.bottomNavigation.selectedItemId = R.id.settingsFragment
            }
        }
    }

    private fun styleBottomBar(destinationId: Int) {
        val messagesFlow = destinationId == R.id.messagesFragment ||
            destinationId == R.id.messageDetailFragment
        val lightMessages = messagesFlow &&
            AppearanceSettings.isLight(this)
        val reportsFlow = destinationId == R.id.reportLogsFragment
        val lightReports = reportsFlow && AppearanceSettings.isLight(this)
        val settingsFlow = destinationId == R.id.settingsFragment ||
            destinationId == R.id.communityFragment ||
            destinationId == R.id.safetyTipsFragment
        val lightSettings = settingsFlow && AppearanceSettings.isLight(this)
        val onboardingFlow = destinationId == R.id.onboardingFragment
        val lightOnboarding = onboardingFlow && AppearanceSettings.isLight(this)
        val lightCustomBar = lightMessages || lightReports || lightSettings
        val customBar = messagesFlow || reportsFlow || settingsFlow
        val lightSurface = lightCustomBar || lightOnboarding
        val darkBar = (customBar || onboardingFlow) && !lightSurface
        val barHeight = if (customBar) 104 else 72
        binding.bottomBarContainer.visibility = if (onboardingFlow) View.GONE else View.VISIBLE
        binding.bottomBarContainer.layoutParams =
            (binding.bottomBarContainer.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams)
                .apply { height = dp(barHeight) }
        binding.bottomBarContainer.setBackgroundColor(ContextCompat.getColor(this,
            if (lightSurface) R.color.messages_light_bg else if (darkBar) R.color.messages_bg
            else R.color.white))
        binding.messagesNavLogo.visibility = if (customBar) View.VISIBLE else View.GONE
        binding.messagesCustomNav.visibility = if (customBar) View.VISIBLE else View.GONE
        binding.bottomNavigation.visibility = if (customBar) View.GONE else View.VISIBLE
        binding.messagesCustomNav.setBackgroundResource(if (lightCustomBar)
            R.drawable.bg_messages_light_nav_pill else R.drawable.bg_messages_nav_pill)
        binding.messagesTabButton.setBackgroundResource(
            if (lightMessages) R.drawable.bg_messages_light_nav_selected
            else if (messagesFlow) R.drawable.bg_messages_nav_selected else 0
        )
        binding.reportsTabButton.setBackgroundResource(
            if (lightReports) R.drawable.bg_messages_light_nav_selected
            else if (reportsFlow) R.drawable.bg_messages_nav_selected else 0
        )
        binding.settingsTabButton.setBackgroundResource(
            if (lightSettings) R.drawable.bg_messages_light_nav_selected
            else if (settingsFlow) R.drawable.bg_messages_nav_selected else 0
        )
        binding.messagesTabIcon.setImageResource(
            if (messagesFlow) R.drawable.messages_tab_icon else R.drawable.messages_tab_icon_white
        )
        binding.reportsTabIcon.setImageResource(
            if (reportsFlow) R.drawable.reports_tab_icon_orange else R.drawable.reports_tab_icon
        )
        binding.settingsTabIcon.setImageResource(
            if (settingsFlow) R.drawable.settings_tab_icon_orange else R.drawable.settings_tab_icon
        )
        val inactiveTint = if (lightCustomBar) ColorStateList.valueOf(
            ContextCompat.getColor(this, R.color.messages_light_muted)) else null
        binding.messagesTabIcon.imageTintList = if (lightReports || lightSettings) inactiveTint else null
        binding.reportsTabIcon.imageTintList = if (reportsFlow) null else inactiveTint
        binding.settingsTabIcon.imageTintList = if (settingsFlow) null else inactiveTint
        binding.messagesTabLabel.setTextColor(ContextCompat.getColor(this,
            if (messagesFlow) R.color.messages_orange else if (lightReports || lightSettings)
                R.color.messages_light_muted else R.color.reports_nav_inactive))
        binding.messagesTabLabel.typeface = ResourcesCompat.getFont(this,
            if (messagesFlow) R.font.sora_semibold else R.font.sora_regular)
        binding.reportsTabLabel.setTextColor(ContextCompat.getColor(this,
            if (reportsFlow) R.color.reports_nav_orange else if (lightCustomBar)
                R.color.messages_light_muted else R.color.messages_text_muted))
        binding.reportsTabLabel.typeface = ResourcesCompat.getFont(this,
            if (reportsFlow) R.font.sora_semibold else R.font.sora_regular)
        binding.settingsTabLabel.setTextColor(ContextCompat.getColor(this,
            if (settingsFlow) R.color.reports_nav_orange else if (lightCustomBar)
                R.color.messages_light_muted else R.color.messages_text_muted))
        binding.settingsTabLabel.typeface = ResourcesCompat.getFont(this,
            if (settingsFlow) R.font.sora_semibold else R.font.sora_regular)
        binding.bottomNavigation.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(72),
            Gravity.CENTER_VERTICAL
        )
        binding.bottomNavigation.setBackgroundColor(ContextCompat.getColor(this, R.color.white))
        binding.bottomNavigation.itemBackgroundResource = R.drawable.bg_inbox_nav_item
        val tint = ContextCompat.getColorStateList(this, R.color.inbox_nav_tint)
        binding.bottomNavigation.itemIconTintList = tint
        binding.bottomNavigation.itemTextColor = tint

        window.statusBarColor = ContextCompat.getColor(this,
            if (lightSurface) R.color.messages_light_bg else if (darkBar)
                R.color.messages_bg else R.color.background)
        window.navigationBarColor = ContextCompat.getColor(this,
            if (lightSurface) R.color.messages_light_bg else if (darkBar)
                R.color.messages_bg else R.color.white)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkBar
            isAppearanceLightNavigationBars = !darkBar
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun seedDatabase() {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val database = AppDatabase.getInstance(applicationContext)
                val seeder = DatabaseSeeder(applicationContext, database)

                seeder.seedIfFirstLaunch()

                Log.d(TAG, "Database seeding completed.")
            } catch (e: Exception) {
                Log.e(
                    TAG,
                    "Database seeding failed: ${e.message}"
                )
            }
        }
    }

    private fun showConsentOnboardingIfNeeded() {
        if (!AiProtectionConsentStore(this).hasSeenDisclosure() &&
            navController.currentDestination?.id != R.id.onboardingFragment) {
            navController.navigate(R.id.onboardingFragment)
        }
    }

    private fun recoverOrphanedAiWork() {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                AiProtectionConsentStore(applicationContext).reconcileRevokedPending()
                SmsProcessingWorker.recoverOrphaned(applicationContext)
            } catch (e: Exception) {
                Log.e(TAG, "Unable to recover pending AI analysis.", e)
            }
        }
    }

    private fun requestRequiredPermissions() {
        if (!PermissionHelper.hasSmsPermissions(this)) {
            // Explain SMS permission and remote consent in onboarding before requesting either.
        } else {

            Log.d(TAG, "SMS permissions already granted.")

            SmsInboxSyncWorker.enqueue(applicationContext)

            requestNotificationPermissionIfNeeded()
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (!getSharedPreferences(Constants.PREFS_NAME, MODE_PRIVATE)
                .getBoolean(Constants.PREF_ALERTS_ENABLED, true)) return
        if (!PermissionHelper.hasNotificationPermission(this)) {

            PermissionHelper.requestNotificationPermission(this)

        } else {

            Log.d(
                TAG,
                "Notification permission already granted or not required."
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (
            requestCode ==
            PermissionHelper.SMS_PERMISSION_REQUEST_CODE
        ) {

            if (
                PermissionHelper
                    .allPermissionsGranted(grantResults)
            ) {

                Log.d(
                    TAG,
                    "All SMS permissions granted."
                )

                SmsInboxSyncWorker.enqueue(applicationContext)

                val navHostFragment =
                    supportFragmentManager
                        .findFragmentById(
                            R.id.nav_host_fragment
                        )

                val currentFragment =
                    navHostFragment
                        ?.childFragmentManager
                        ?.primaryNavigationFragment

                if (
                    currentFragment
                            is OnboardingFragment
                ) {

                    currentFragment
                        .onPermissionGranted()
                }

                requestNotificationPermissionIfNeeded()

            } else {

                Log.w(
                    TAG,
                    "SMS permissions denied."
                )

                if (
                    !PermissionHelper
                        .hasSmsPermissions(this)
                ) {

                    navController.navigate(
                        R.id.onboardingFragment
                    )
                }
            }

        } else if (
            requestCode ==
            PermissionHelper
                .NOTIFICATION_PERMISSION_REQUEST_CODE
        ) {

            if (
                PermissionHelper
                    .allPermissionsGranted(grantResults)
            ) {

                Log.d(
                    TAG,
                    "Notification permission granted."
                )

            } else {

                Log.w(
                    TAG,
                    "Notification permission denied."
                )
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        return navController.navigateUp() ||
                super.onSupportNavigateUp()
    }
}
