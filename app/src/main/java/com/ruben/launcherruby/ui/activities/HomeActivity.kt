package com.ruben.launcherruby.ui.activities

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.diagnostics.performance.StartupMilestone
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.startup.ProfileSessionCoordinator
import com.ruben.launcherruby.core.startup.SharedPreferencesProfileSessionStore
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.home.HomeViewModel
import com.ruben.launcherruby.ui.home.dashboard.HomeDashboardCoordinator
import com.ruben.launcherruby.ui.home.music.HomeMediaCoordinator
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryCoordinator
import com.ruben.launcherruby.ui.home.startup.HomeAutoLaunchController
import com.ruben.launcherruby.ui.home.startup.StartupPermissionFollowUpGate
import com.ruben.launcherruby.ui.legal.LegalNoticeController
import com.ruben.launcherruby.ui.main.profile.MainProfileLaunchPolicy
import com.ruben.launcherruby.ui.main.profile.MainProfileLaunchTarget

class HomeActivity : AppCompatActivity() {
    internal val views = HomeViews()

    internal val prefs: SharedPreferences by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }

    internal val profilePrefs by lazy { ProfilePrefsManager(this) }

    internal val profileSessionCoordinator by lazy {
        ProfileSessionCoordinator(SharedPreferencesProfileSessionStore(prefs))
    }

    internal val autoLaunchController by lazy {
        HomeAutoLaunchController(
            applicationContext,
            profilePrefs,
            lifecycleScope,
            isActivityUnavailable = { isDestroyed || isFinishing },
            isPackagePlaybackActive = musicManager::isPackagePlaybackActive,
            isAlreadyPlaying = { pkg ->
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                musicManager.isPackagePlayingOrActive(pkg, audioManager?.isMusicActive == true)
            },
            tryResumeInBackground = { pkg ->
                musicManager.tryResumePackageInBackground(pkg)
            },
            onPackageLaunched = { pkg -> musicManager.markStartupAutoLaunch(pkg) },
            // No lanzar apps de arranque encima de otra app (p.ej. Ajustes): solo con Home visible.
            isLauncherForeground = {
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            },
            // No devolver al dashboard mientras el usuario está en los Ajustes del launcher.
            isUserBusyInSettings = { SettingsActivity.enPrimerPlano }
        )
    }

    internal val viewModel: HomeViewModel by lazy {
        ViewModelProvider(this)[HomeViewModel::class.java]
    }

    internal val startupPermissionFollowUpGate = StartupPermissionFollowUpGate()

    internal val telemetryCoordinator = HomeTelemetryCoordinator()

    internal val prefsCache by lazy { HomePrefsCache(profilePrefs, prefs) }

    internal val mediaCoordinator = HomeMediaCoordinator()
    private val musicManager: MusicManager get() = viewModel.musicManager
    internal val dashboardCoordinator = HomeDashboardCoordinator()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PerfProbe.startupMilestone(StartupMilestone.HOME_STARTED)
        if (LegalNoticeController(this).shouldShowOnFirstInstall(prefs)) {
            startActivity(MainActivity.profileSelectorIntent(this))
            finish()
            return
        }
        if (routeSystemEntry(initialCreate = true)) return
        dashboardCoordinator.attach(this)
        dashboardCoordinator.onCreate(savedInstanceState)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeSystemEntry(initialCreate = false)
    }

    private fun routeSystemEntry(initialCreate: Boolean): Boolean {
        val launchIntent = intent ?: return false
        if (launchIntent.action != Intent.ACTION_MAIN) return false

        val hasHomeCategory = launchIntent.hasCategory(Intent.CATEGORY_HOME)
        val openedFromDrawer = launchIntent.hasCategory(Intent.CATEGORY_LAUNCHER) && !hasHomeCategory
        if (!hasHomeCategory && !openedFromDrawer) return false

        when (
            val action = profileSessionCoordinator.resolveStartup(
                openedFromDrawer = openedFromDrawer,
                hasHomeCategory = hasHomeCategory,
                defaultProfile = prefs.getString(
                    Prefs.Key.PERFIL_POR_DEFECTO,
                    Prefs.Default.PERFIL_POR_DEFECTO
                ).orEmpty()
            )
        ) {
            ProfileSessionCoordinator.StartupAction.ShowSelector -> {
                startActivity(MainActivity.profileSelectorIntent(this))
                finish()
                return true
            }
            is ProfileSessionCoordinator.StartupAction.LaunchProfile -> {
                val configuredPackage = prefs.getString(
                    MainProfileLaunchPolicy.packagePreferenceKey(action.profile),
                    null
                )
                if (
                    action.profile != profilePrefs.activeProfile ||
                    MainProfileLaunchPolicy.resolveTarget(configuredPackage, packageName) is
                    MainProfileLaunchTarget.ExternalApp
                ) {
                    startActivity(MainActivity.launchProfileIntent(this, action.profile))
                    finish()
                    return true
                }
                if (!initialCreate) {
                    dashboardCoordinator.markProfileRefreshPending()
                }
            }
        }
        return false
    }

    override fun onStart() {
        super.onStart()
        dashboardCoordinator.onStart()
    }

    override fun onResume() {
        super.onResume()
        dashboardCoordinator.onResume()
    }

    override fun onPause() {
        dashboardCoordinator.onPause()
        super.onPause()
        dashboardCoordinator.afterPause()
    }

    override fun onStop() {
        dashboardCoordinator.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        if (!dashboardCoordinator.isAttached) PerfProbe.cancelStartupMapTrace()
        dashboardCoordinator.prepareDestroy()
        super.onDestroy()
        dashboardCoordinator.destroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        dashboardCoordinator.onSaveInstanceState(outState)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        dashboardCoordinator.onTrimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        dashboardCoordinator.onLowMemory()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        dashboardCoordinator.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        dashboardCoordinator.onWindowFocusChanged(hasFocus)
    }

    companion object {
        internal const val REQ_RECORD_AUDIO = 1001
    }
}
