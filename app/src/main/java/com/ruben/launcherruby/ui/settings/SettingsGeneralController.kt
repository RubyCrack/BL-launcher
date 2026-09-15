package com.ruben.launcherruby.ui.settings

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
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.diagnostics.crash.AppErrorLog
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.databinding.TabGeneralAboutBinding
import com.ruben.launcherruby.databinding.TabGeneralExitBinding
import com.ruben.launcherruby.databinding.TabGeneralRadioBinding
import com.ruben.launcherruby.databinding.TabGeneralUpdateBinding
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.features.music.session.NativeRadioContinuityProcess
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

class SettingsGeneralController(
    private val activity: AppCompatActivity,
    private val ejecutarReboot: () -> Unit,
    private val restablecerConfig: () -> Unit,
    private val finishAffinity: () -> Unit,
    private val versionName: String
) {
    private var activeDialog: AlertDialog? = null
    private var errorReadJob: Job? = null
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

    fun bindRadio(binding: TabGeneralRadioBinding) {
        val entries = JancarAppCatalog.availableRadioSettings(activity)
        fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()
        binding.txtNoRadioSettings.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE

        binding.radioSettingsContainer.removeAllViews()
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
                typeface = activity.resources.getFont(R.font.montserrat)
                text = entry.label
                setTextColor(Color.WHITE)
                textSize = 16f
            })
            row.addView(TextView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
                typeface = activity.resources.getFont(R.font.montserrat)
                text = entry.packageName
                setTextColor("#99FFFFFF".toColorInt())
                textSize = 13f
            })
            binding.radioSettingsContainer.addView(row)
        }
    }

    fun bindAbout(binding: TabGeneralAboutBinding) {
        binding.rowDeviceNameValue.text = Build.MODEL
        binding.rowAndroidValue.text    = "Android ${Build.VERSION.RELEASE}"
        binding.rowSoftwareValue.text   = versionName
        bindAppErrors(binding)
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

    private fun refrescarContadorErrores(binding: TabGeneralAboutBinding) {
        activity.lifecycleScope.launch {
            val total = withContext(DispatcherProvider.io) { AppErrorLog.count(activity) }
            binding.rowAppErrorsValue.text = if (total == 0) "Sin errores" else total.toString()
        }
    }

    private fun mostrarDialogoErrores(binding: TabGeneralAboutBinding) {
        cancelErrorRequests()
        val generation = requestGeneration
        errorReadJob = activity.lifecycleScope.launch {
            val entradas = withContext(DispatcherProvider.io) { AppErrorLog.list(activity) }
            if (!isCurrentErrorRequest(generation)) return@launch
            if (entradas.isEmpty()) {
                AlertUtils.show(activity, "No hay registros de error")
                return@launch
            }
            val titulos = entradas.map { it.title }.toTypedArray()
            showTrackedDialog(
                AlertDialog.Builder(activity)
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
            val contenido = withContext(DispatcherProvider.io) { AppErrorLog.read(entry) }
            if (!isCurrentErrorRequest(generation)) return@launch
            showTrackedDialog(
                AlertDialog.Builder(activity)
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
        activeDialog?.dismiss()
        val currentDialog = builder.create()
        activeDialog = currentDialog
        currentDialog.setOnDismissListener {
            if (activeDialog === currentDialog) activeDialog = null
        }
        currentDialog.show()
    }

    private fun exportarErrores() {
        activity.lifecycleScope.launch {
            val estado = withContext(DispatcherProvider.io) {
                CanBusDiagnosticLogger.exportDiagnosticSnapshot(activity, AppErrorLog.buildExport(activity))
            }
            AlertUtils.show(activity, estado)
        }
    }

    private fun borrarErrores(binding: TabGeneralAboutBinding) {
        activity.lifecycleScope.launch {
            val borrados = withContext(DispatcherProvider.io) { AppErrorLog.clear(activity) }
            AlertUtils.show(activity, "Registros borrados: $borrados")
            refrescarContadorErrores(binding)
        }
    }

    fun bindUpdate(binding: TabGeneralUpdateBinding) {
        binding.txtVersionInstalada.text = "V: $versionName"
        binding.btnCheckUpdate.setOnClickListener {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/RubyCrack/BL-launcher/releases")))
            } catch (e: Exception) {
                android.util.Log.e("Settings", "Update fail: ${e.message}")
            }
        }
    }

    fun bindExit(binding: TabGeneralExitBinding) {
        memoryOptimizerController.bind(binding)
        binding.btnAndroidSettings.setOnClickListener {
            activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS))
        }
        binding.btnExit.setOnClickListener   { finishAffinity() }
        binding.btnReboot.setOnClickListener { ejecutarReboot() }
        binding.btnReset.setOnClickListener  { restablecerConfig() }
    }

    fun dismissDialogs() {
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
            memoryOptimizerController.dismissDialogs()
        } catch (failure: RuntimeException) {
            if (firstFailure == null) firstFailure = failure
        }
        firstFailure?.let { throw it }
    }
}
