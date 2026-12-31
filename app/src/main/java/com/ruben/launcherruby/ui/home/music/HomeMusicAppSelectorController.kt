package com.ruben.launcherruby.ui.home.music

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.util.Log
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.common.AppSelectionDialog
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

// FIX BUG 4: profilePrefs recibido por constructor en lugar de crear una instancia propia.
// La instancia única vive en HomeActivity y se comparte con todos los controllers.
class HomeMusicAppSelectorController @JvmOverloads constructor(
    private val activity: AppCompatActivity,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val musicManager: MusicManager,
    @Suppress("UNUSED_PARAMETER") profilePrefs: ProfilePrefsManager,
    private val discoveryDispatcher: CoroutineDispatcher = DispatcherProvider.telemetry,
    private val freeformSelectorWidth: () -> Int? = { null }
) {
    private var selectorDialog: AlertDialog? = null
    private var selectionJob: Job? = null
    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onPause(owner: LifecycleOwner) = dismiss()
        override fun onStop(owner: LifecycleOwner) = dismiss()
    }

    init {
        activity.lifecycle.addObserver(lifecycleObserver)
    }

    fun openActiveOrSelector(anchor: View) {
        val packageName = musicManager.getPaqueteActivo()
        if (packageName == null || !musicManager.abrirAppManualmente(packageName)) {
            showSelector(anchor)
        }
    }

    fun showSelector(anchor: View) {
        dismiss()
        selectionJob = lifecycleScope.launch {
            try {
                val activePackage = musicManager.getPaqueteActivo()
                val apps = try {
                    withContext(discoveryDispatcher) { getMusicApps(activePackage) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "No se pudieron consultar las apps de música", e)
                    return@launch
                }
                if (!canShowSelector(anchor)) return@launch
                showDialog(apps, anchor)
            } finally {
                if (selectionJob === coroutineContext[Job]) selectionJob = null
            }
        }.takeUnless { it.isCompleted }
    }

    fun dismiss() {
        selectionJob?.cancel()
        selectionJob = null
        selectorDialog?.dismiss()
        selectorDialog = null
    }

    fun destroy() {
        dismiss()
        activity.lifecycle.removeObserver(lifecycleObserver)
    }

    internal fun canShowSelector(anchor: View): Boolean {
        if (activity.isFinishing || activity.isDestroyed || !anchor.isShown || anchor.windowToken == null) return false
        if (DrivingActionSignals.currentState() == DrivingState.MOVING) return false
        val state = activity.lifecycle.currentState
        return state.isAtLeast(Lifecycle.State.RESUMED) ||
            (freeformSelectorWidth() != null && state.isAtLeast(Lifecycle.State.STARTED))
    }

    private fun showDialog(apps: List<Pair<String, String>>, anchor: View) {
        selectorDialog = AppSelectionDialog.show(
            activity = activity,
            title = activity.getString(R.string.music_select_app),
            options = apps,
            freeformWidth = freeformSelectorWidth(),
            onSelect = { _, packageName ->
                if (canShowSelector(anchor)) musicManager.abrirAppManualmente(packageName)
            },
            onDismiss = { dismissed -> if (selectorDialog === dismissed) selectorDialog = null }
        )
    }

    private fun getMusicApps(activePackage: String?): List<Pair<String, String>> {
        val pm = activity.packageManager
        val selfPackage = activity.packageName
        val labelsByPackage = LinkedHashMap<String, String>()

        fun addPackage(pkg: String?, appInfo: ApplicationInfo? = null) {
            if (pkg.isNullOrBlank() || pkg == selfPackage || pkg in labelsByPackage) return
            runCatching {
                val info = if (appInfo != null && appInfo.packageName == pkg) {
                    appInfo
                } else {
                    pm.getApplicationInfo(pkg, 0)
                }
                pm.getApplicationLabel(info).toString()
            }.getOrNull()?.let { labelsByPackage[pkg] = it }
        }

        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC), 0)
            .forEach { addPackage(it.activityInfo?.packageName, it.activityInfo?.applicationInfo) }
        pm.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)
            .forEach { addPackage(it.activityInfo?.packageName, it.activityInfo?.applicationInfo) }
        addPackage(activePackage)
        MUSIC_APP_FALLBACKS.forEach { addPackage(it) }

        return labelsByPackage.entries
            .map { (pkg, label) -> label to pkg }
            .sortedBy { it.first.lowercase(Locale.getDefault()) }
    }

    private companion object {
        private const val TAG = "HomeMusicAppSelector"
        private val MUSIC_APP_FALLBACKS = listOf(
            "com.spotify.music", "deezer.android.app", "fm.rockfm.radio", "com.google.android.music",
            "com.android.car.radio", "com.ivoox.app.android", "es.cope.android", "com.onda.android",
            "es.cadenaser.android", "com.mytuner.radio", "com.ilv.vradio", "com.radio.fmradio", "com.jancar.radio", "com.jancar.radio_v2",
            "com.xyauto.radio", "com.android.fmradio", "com.jancar.bluetooth", "com.jancar.music"
        )
    }
}
