package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.diagnostics.crash.AppErrorLog
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.updater.OtaState
import com.ruben.launcherruby.core.updater.OtaStationaryGps
import com.ruben.launcherruby.core.updater.OtaUpdater
import com.ruben.launcherruby.core.updater.OtaChannel
import com.ruben.launcherruby.core.updater.OtaNotesFormatter
import com.ruben.launcherruby.core.updater.OtaUpdateNotifications
import com.ruben.launcherruby.databinding.TabGeneralAboutBinding
import com.ruben.launcherruby.databinding.TabGeneralExitBinding
import com.ruben.launcherruby.databinding.TabGeneralRadioBinding
import com.ruben.launcherruby.databinding.TabGeneralUpdateBinding
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.features.music.session.NativeRadioContinuityProcess
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.legal.LegalNoticeController
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

class SettingsGeneralController(
    private val activity: AppCompatActivity,
    private val ejecutarReboot: () -> Unit,
    private val restablecerConfig: () -> Unit,
    private val finishAffinity: () -> Unit,
    private val versionName: String,
    private val drivingActionGuard: DrivingActionGuard,
    private val settingsUiStyler: SettingsUiStyler,
    private val radioDispatcher: CoroutineDispatcher = DispatcherProvider.storage
) {
    private var activeDialog: AlertDialog? = null
    private val legalNoticeController = LegalNoticeController(activity)
    private var radioJob: Job? = null
    private var errorCountJob: Job? = null
    private var errorReadJob: Job? = null
    private var installJob: Job? = null
    private var checkUpdateJob: Job? = null
    private var channelRestoreJob: Job? = null
    private var installGeneration = 0L
    private var requestGeneration = 0L
    private var errorViewerActive = false
    private val preferences = activity.getSharedPreferences(
        Prefs.FILE,
        android.content.Context.MODE_PRIVATE
    )
    private val memoryOptimizerController = SettingsMemoryOptimizerController(
        activity,
        SettingsMemoryOptimizerState(
            current = {
                preferences.getString(Prefs.Key.MEMORY_INACTIVITY, Prefs.Default.MEMORY_INACTIVITY)
            },
            persist = {
                preferences.edit().putString(Prefs.Key.MEMORY_INACTIVITY, it).apply()
            }
        )
    )

    fun bindRadio(binding: TabGeneralRadioBinding): Job {
        radioJob?.cancel()
        val job = activity.lifecycleScope.launch {
            val entries = withContext(radioDispatcher) {
                JancarAppCatalog.availableRadioSettings(activity.applicationContext)
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            populateRadioSettings(binding, entries)
        }
        radioJob = job
        return job
    }

    private fun populateRadioSettings(binding: TabGeneralRadioBinding, entries: List<JancarAppCatalog.Entry>) {
        fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()
        binding.txtNoRadioSettings.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        binding.radioSettingsContainer.removeAllViews()
        val interTypeface = androidx.core.content.res.ResourcesCompat.getFont(activity, R.font.inter)

        entries.forEach { entry ->
            val row = LinearLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                minimumHeight = dp(68)
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(activity, R.drawable.bg_settings_card)
                setPadding(dp(18), dp(12), dp(18), dp(12))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val launched = JancarAppCatalog.launch(activity, entry)
                    NativeRadioContinuityProcess.recordLaunch(
                        packageName = entry.packageName,
                        launched = launched,
                        route = "radio_settings"
                    )
                    if (!launched) {
                        AlertUtils.show(activity, "No se pudo abrir ${entry.label}")
                    }
                }
            }
            row.addView(TextView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                typeface = interTypeface
                includeFontPadding = false
                text = entry.label
                setTextColor(Color.WHITE)
                textSize = 16f
            })
            row.addView(TextView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
                typeface = interTypeface
                includeFontPadding = false
                text = entry.packageName
                setTextColor("#DDFFFFFF".toColorInt())
                textSize = 14f
            })
            settingsUiStyler.applyLightThemeContrast(row)
            binding.radioSettingsContainer.addView(row)
        }
    }

    fun bindAbout(binding: TabGeneralAboutBinding) {
        val unavailable = activity.getString(R.string.settings_system_value_unavailable)
        val deviceLabel = listOfNotNull(
            Build.BRAND?.takeIf { it.isNotBlank() },
            Build.DEVICE?.takeIf { it.isNotBlank() }
        ).distinct().joinToString(" ").ifBlank {
            Build.MODEL?.takeIf { it.isNotBlank() } ?: unavailable
        }
        binding.rowDeviceNameValue.text = deviceLabel
        binding.rowModelValue.text = Build.MODEL?.takeIf { it.isNotBlank() } ?: unavailable
        binding.rowFirmwareValue.text = Build.DISPLAY?.takeIf { it.isNotBlank() }
            ?: Build.ID?.takeIf { it.isNotBlank() }
            ?: unavailable
        binding.rowAndroidValue.text    = "Android ${Build.VERSION.RELEASE}"
        binding.rowSoftwareValue.text   = versionName
        bindAppErrors(binding)
        binding.rowLegalNotice.setOnClickListener { legalNoticeController.show() }
        binding.rowLegalDocuments.setOnClickListener { showLegalDocuments() }
    }

    private fun showLegalDocuments() {
        val urls = arrayOf(
            "https://github.com/RubyCrack/BL-launcher-releases/blob/HEAD/PRIVACY.md",
            "https://github.com/RubyCrack/BL-launcher-releases/blob/HEAD/TERMS.md",
            "https://open-meteo.com/en/licence",
            "https://www.openstreetmap.org/copyright"
        )
        showTrackedDialog(
            LauncherDialogBuilder(activity)
                .setTitle("Privacidad, términos y fuentes")
                .setItems(
                    arrayOf(
                        "Información de privacidad",
                        "Aviso de uso y seguridad vial",
                        "Tiempo: Open-Meteo.com (CC BY 4.0)",
                        "Radares: © OpenStreetMap (ODbL)"
                    )
                ) { _, selected ->
                    runCatching {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(urls[selected])))
                    }.onFailure {
                        AlertUtils.show(activity, "No se pudo abrir el navegador")
                    }
                }
                .setPositiveButton("CERRAR", null)
        )
    }

    /** Cuenta los registros de error (crash_/anr_) fuera del Main Thread y abre el visor al tocar. */
    private fun bindAppErrors(binding: TabGeneralAboutBinding) {
        refrescarContadorErrores(binding)
        binding.rowAppErrors.setOnClickListener { mostrarDialogoErrores(binding) }
    }

    fun onErrorViewerShown() {
        errorViewerActive = true
    }

    fun onErrorViewerHidden() {
        errorViewerActive = false
        cancelErrorRequests()
    }

    fun cancelErrorRequests() {
        requestGeneration += 1
        try {
            errorReadJob?.cancel()
        } finally {
            errorReadJob = null
        }
    }

    internal fun refrescarContadorErrores(binding: TabGeneralAboutBinding) {
        errorCountJob?.cancel()
        val appContext = activity.applicationContext
        errorCountJob = activity.lifecycleScope.launch {
            val total = withContext(DispatcherProvider.storage) { AppErrorLog.count(appContext) }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            binding.rowAppErrorsValue.text = if (total == 0) activity.getString(R.string.settings_system_no_errors) else total.toString()
        }
    }

    private fun mostrarDialogoErrores(binding: TabGeneralAboutBinding) {
        cancelErrorRequests()
        val generation = requestGeneration
        val appContext = activity.applicationContext
        errorReadJob = activity.lifecycleScope.launch {
            val entradas = withContext(DispatcherProvider.storage) { AppErrorLog.list(appContext) }
            if (!isCurrentErrorRequest(generation)) return@launch
            if (entradas.isEmpty()) {
                AlertUtils.show(activity, "No hay registros de error")
                return@launch
            }
            val titulos = entradas.map { it.title }.toTypedArray()
            showTrackedDialog(
                LauncherDialogBuilder(activity)
                .setTitle("Errores de la app (${entradas.size})")
                .setItems(titulos) { _, i -> mostrarContenidoError(entradas[i]) }
                .setNeutralButton("Exportar") { _, _ -> exportarErrores() }
                .setNegativeButton("Borrar") { _, _ -> borrarErrores(binding) }
                .setPositiveButton("Cerrar", null)
            )
        }
    }

    private fun mostrarContenidoError(entry: AppErrorLog.Entry) {
        cancelErrorRequests()
        val generation = requestGeneration
        errorReadJob = activity.lifecycleScope.launch {
            val contenido = withContext(DispatcherProvider.storage) { AppErrorLog.read(entry) }
            if (!isCurrentErrorRequest(generation)) return@launch
            showTrackedDialog(
                LauncherDialogBuilder(activity)
                .setTitle(entry.title)
                .setMessage(contenido)
                .setPositiveButton("Cerrar", null)
            )
        }
    }

    private fun isCurrentErrorRequest(generation: Long): Boolean =
        generation == requestGeneration &&
            errorViewerActive &&
            activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            !activity.isFinishing &&
            !activity.isDestroyed

    private fun showTrackedDialog(builder: AlertDialog.Builder) {
        if (activity.isFinishing || activity.isDestroyed) return
        activeDialog?.dismiss()
        val currentDialog = builder.create()
        activeDialog = currentDialog
        currentDialog.setOnDismissListener {
            if (activeDialog === currentDialog) activeDialog = null
        }
        currentDialog.show()
    }

    private fun exportarErrores() {
        val appContext = activity.applicationContext
        activity.lifecycleScope.launch {
            val estado = withContext(DispatcherProvider.storage) {
                CanBusDiagnosticLogger.exportDiagnosticSnapshot(appContext, AppErrorLog.buildExport(appContext))
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            AlertUtils.show(activity, estado)
        }
    }

    private fun borrarErrores(binding: TabGeneralAboutBinding) {
        val appContext = activity.applicationContext
        activity.lifecycleScope.launch {
            val borrados = withContext(DispatcherProvider.storage) { AppErrorLog.clear(appContext) }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            AlertUtils.show(activity, "Registros borrados: $borrados")
            refrescarContadorErrores(binding)
        }
    }

    fun bindUpdate(binding: TabGeneralUpdateBinding) {
        binding.switchPrepareUpdates.setOnCheckedChangeListener(null)
        binding.switchPrepareUpdates.isChecked = preferences.getBoolean(
            Prefs.Key.OTA_PREPARE_ON_START, Prefs.Default.OTA_PREPARE_ON_START)
        binding.switchPrepareUpdates.setOnCheckedChangeListener { _, enabled ->
            preferences.edit().putBoolean(Prefs.Key.OTA_PREPARE_ON_START, enabled).apply()
            if (enabled && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                    activity, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_OTA_NOTIFICATIONS)
            }
        }
        binding.txtVersionInstalada.text = activity.getString(R.string.settings_update_installed_version, versionName)
        OtaUpdater.selectChannel(
            OtaChannel.fromStored(preferences.getString(Prefs.Key.OTA_CHANNEL, Prefs.Default.OTA_CHANNEL))
        )
        binding.btnUpdateStableChannel.setOnClickListener {
            selectUpdateChannel(binding, OtaChannel.STABLE)
        }
        binding.btnUpdateBetaChannel.setOnClickListener {
            selectUpdateChannel(binding, OtaChannel.BETA)
        }
        renderUpdateChannel(binding, OtaUpdater.state.value)
        binding.btnCheckUpdate.setOnClickListener {
            if (checkUpdateJob?.isActive == true) return@setOnClickListener
            checkUpdateJob = activity.lifecycleScope.launch {
                OtaUpdater.check(activity.applicationContext)
            }
        }
        binding.btnUpdateAction.setOnClickListener {
            when (OtaUpdater.state.value.phase) {
                OtaState.Phase.AVAILABLE, OtaState.Phase.PAUSED, OtaState.Phase.ERROR -> {
                    try {
                        OtaUpdater.startDownload(activity.applicationContext)
                    } catch (failure: Exception) {
                        AlertUtils.show(activity, failure.message ?: "No se pudo iniciar la descarga")
                    }
                }
                OtaState.Phase.DOWNLOADING -> OtaUpdater.pauseActiveDownload()
                OtaState.Phase.READY -> confirmInstall(binding.root)
                else -> Unit
            }
        }
    }

    fun observeUpdate(binding: TabGeneralUpdateBinding): Job = activity.lifecycleScope.launch {
        val appContext = activity.applicationContext
        launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(OtaUpdater.state, JancarMcuEventMonitor.state) { ota, power ->
                    if (ota.phase == OtaState.Phase.READY && power.powerAwake) power.powerRevision else null
                }.distinctUntilChanged().collectLatest { revision ->
                    if (revision != null) OtaStationaryGps.track(appContext, revision)
                }
            }
        }
        OtaUpdater.restoreVerifiedApk(appContext)
        var previous: OtaState? = null
        var renderedChannel: OtaChannel? = null
        OtaUpdater.state.flowWithLifecycle(activity.lifecycle, Lifecycle.State.STARTED).collect { state ->
            if (previous?.phase != state.phase || renderedChannel != OtaUpdater.channel) {
                renderUpdateChannel(binding, state)
                renderedChannel = OtaUpdater.channel
            }
            binding.txtUpdateStatus.text = state.message
            binding.btnCheckUpdate.isEnabled = state.phase != OtaState.Phase.CHECKING &&
                state.phase != OtaState.Phase.DOWNLOADING
            binding.btnCheckUpdate.alpha = if (binding.btnCheckUpdate.isEnabled) 1f else 0.5f
            binding.updateProgress.visibility =
                if (state.phase == OtaState.Phase.DOWNLOADING || state.phase == OtaState.Phase.PAUSED)
                    View.VISIBLE else View.GONE
            binding.updateProgress.progress = state.progress
            if (previous == null || previous?.release != state.release) {
                val displayNotes = OtaNotesFormatter.format(state.release?.notes)
                binding.txtUpdateNotes.text = displayNotes
                binding.txtUpdateNotes.visibility = if (displayNotes.isBlank()) View.GONE else View.VISIBLE
                binding.txtUpdateReleaseHeader.visibility =
                    if (state.release == null) View.GONE else View.VISIBLE
                binding.txtUpdateReleaseHeader.text = state.release?.let { release ->
                    activity.getString(R.string.settings_update_release_header, release.versionName,
                        activity.getString(if (release.prerelease) R.string.settings_update_beta else R.string.settings_update_stable))
                }.orEmpty()
            }
            val action = when (state.phase) {
                OtaState.Phase.AVAILABLE -> activity.getString(R.string.settings_update_download)
                OtaState.Phase.DOWNLOADING -> activity.getString(R.string.settings_update_pause)
                OtaState.Phase.PAUSED -> activity.getString(R.string.settings_update_resume)
                OtaState.Phase.READY -> activity.getString(R.string.settings_update_install)
                OtaState.Phase.ERROR -> if (state.release != null) activity.getString(R.string.settings_update_retry) else null
                else -> null
            }
            binding.btnUpdateAction.visibility = if (action == null) View.GONE else View.VISIBLE
            binding.btnUpdateAction.text = action
            previous = state
        }
    }

    private fun selectUpdateChannel(binding: TabGeneralUpdateBinding, channel: OtaChannel) {
        val previousChannel = OtaUpdater.channel
        if (!OtaUpdater.selectChannel(channel)) return
        preferences.edit().putString(Prefs.Key.OTA_CHANNEL, channel.storedValue).apply()
        if (channel != previousChannel) OtaUpdateNotifications.clearStatus(activity)
        renderUpdateChannel(binding, OtaUpdater.state.value)
        channelRestoreJob?.cancel()
        channelRestoreJob = activity.lifecycleScope.launch {
            OtaUpdater.restoreVerifiedApk(activity.applicationContext)
        }
    }

    private fun renderUpdateChannel(binding: TabGeneralUpdateBinding, state: OtaState) {
        val beta = OtaUpdater.channel == OtaChannel.BETA
        val busy = state.phase == OtaState.Phase.CHECKING || state.phase == OtaState.Phase.DOWNLOADING
        settingsUiStyler.applySegmentOptionState(binding.btnUpdateStableChannel, !beta)
        settingsUiStyler.applySegmentOptionState(binding.btnUpdateBetaChannel, beta)
        binding.btnUpdateStableChannel.isEnabled = !busy
        binding.btnUpdateBetaChannel.isEnabled = !busy
        if (busy) {
            binding.btnUpdateStableChannel.alpha *= 0.5f
            binding.btnUpdateBetaChannel.alpha *= 0.5f
        }
        binding.txtUpdateChannelHint.text = if (beta) {
            activity.getString(R.string.settings_update_beta_help)
        } else {
            activity.getString(R.string.settings_update_stable_help)
        }
    }

    fun cancelInstallRequest() {
        installGeneration++
        installJob?.cancel()
        installJob = null
    }

    private fun confirmInstall(updateView: View) {
        cancelInstallRequest()
        val request = installGeneration
        fun isCurrent(): Boolean = request == installGeneration && updateView.isShown &&
            activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            !activity.isFinishing && !activity.isDestroyed
        if (!isCurrent()) return
        drivingActionGuard.confirmVerifiedStationaryAction(
            "instalar actualización",
            "Android pedirá confirmar la instalación."
        ) {
            if (!isCurrent()) return@confirmVerifiedStationaryAction
            installJob = activity.lifecycleScope.launch {
                try {
                    val apk = OtaUpdater.verifiedApk(activity.applicationContext)
                    if (!isCurrent()) return@launch
                    if (!DrivingActionSignals.isOtaStationary()) {
                        drivingActionGuard.showUnverifiedStopMessage("instalar actualización")
                    } else if (apk == null || !OtaUpdater.isCurrentVerifiedApk(apk)) {
                        AlertUtils.show(activity, "APK no válido. Vuelve a comprobar la actualización")
                    } else if (!OtaUpdater.canInstall(activity)) {
                        activity.startActivity(OtaUpdater.unknownSourcesIntent(activity))
                    } else {
                        activity.startActivity(OtaUpdater.installIntent(activity, apk))
                    }
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    if (isCurrent()) AlertUtils.show(activity, failure.message ?: "No se pudo abrir el instalador")
                }
            }
        }
    }

    fun bindExit(binding: TabGeneralExitBinding) {
        memoryOptimizerController.bind(binding)
        binding.btnAndroidSettings.setOnClickListener {
            runCatching {
                activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS))
            }.onFailure {
                AlertUtils.show(activity, "No se pudieron abrir los ajustes de Android")
            }
        }
        binding.btnExit.setOnClickListener   { finishAffinity() }
        binding.btnReboot.setOnClickListener {
            drivingActionGuard.confirmStationaryAction(
                "reiniciar la radio", "La radio se reiniciará ahora."
            ) { ejecutarReboot() }
        }
        binding.btnReset.setOnClickListener {
            drivingActionGuard.confirmStationaryAction(
                "restablecer la configuración", "Se borrarán los ajustes de todos los perfiles."
            ) { restablecerConfig() }
        }
    }

    fun dismissDialogs() {
        cancelInstallRequest()
        radioJob?.cancel()
        radioJob = null
        errorCountJob?.cancel()
        errorCountJob = null
        checkUpdateJob?.cancel()
        checkUpdateJob = null
        channelRestoreJob?.cancel()
        channelRestoreJob = null
        var firstFailure: RuntimeException? = null
        try {
            cancelErrorRequests()
        } catch (failure: RuntimeException) {
            firstFailure = failure
        }
        try {
            try {
                activeDialog?.dismiss()
            } finally {
                activeDialog = null
            }
        } catch (failure: RuntimeException) {
            if (firstFailure == null) firstFailure = failure
        }
        try {
            legalNoticeController.dismiss()
        } catch (failure: RuntimeException) {
            if (firstFailure == null) firstFailure = failure
        }
        try {
            memoryOptimizerController.dismissDialogs()
        } catch (failure: RuntimeException) {
            if (firstFailure == null) firstFailure = failure
        }
        firstFailure?.let { throw it }
    }
    private companion object {
        const val REQ_OTA_NOTIFICATIONS = 2011
    }

}
