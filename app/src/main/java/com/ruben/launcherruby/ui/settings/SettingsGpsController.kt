package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.R

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.LauncherDialogBuilder
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabDisplayGpsBinding
import com.ruben.launcherruby.features.maps.FreeformCaptionCollapseService
import com.ruben.launcherruby.features.maps.FreeformMapWindowLauncher
import com.ruben.launcherruby.features.maps.MapManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pestaña de ajustes de GPS/mapa, extraída de SettingsActivity: switch maestro y dependientes,
 * selector de estilo de mapa, seek de intervalo y editor de coordenadas por defecto (con
 * "obtener ubicación actual"). Mismo patrón que los demás Settings*Controller.
 */
class SettingsGpsController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val actualizarEstadoBoton: (TextView?, Boolean) -> Unit
) {

    private var boundBinding: TabDisplayGpsBinding? = null

    /** Cablea toda la pestaña GPS sobre su binding ya inflado. */
    fun bind(binding: TabDisplayGpsBinding) {
        boundBinding = binding
        setupSwitches(binding)
        setupFreeformCaptionAccessibility(binding)
        setupMapStyleSelector(binding)
        setupIntervalSeek(binding)
        setupCoordinatesEditor(binding)
    }

    fun onShow(binding: TabDisplayGpsBinding): Job = activity.lifecycleScope.launch {
        activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var request: Job? = null
            binding.btnObtenerActuales.setOnClickListener {
                if (request?.isActive == true) return@setOnClickListener
                request = launch { obtenerUbiActual(binding.etLatDefault, binding.etLonDefault) }
            }
            binding.btnGuardarCoordenadas.setOnClickListener {
                request?.cancel()
                guardarCoords(binding.etLatDefault, binding.etLonDefault)
            }
            try { awaitCancellation() }
            finally {
                binding.btnObtenerActuales.setOnClickListener(null)
                binding.btnGuardarCoordenadas.setOnClickListener(null)
            }
        }
    }

    private fun setupMapStyleSelector(binding: TabDisplayGpsBinding) {
        val btns = mapOf(
            "auto" to binding.btnMapStyleAuto,
            "light" to binding.btnMapStyleLight,
            "dark" to binding.btnMapStyleDark,
            "theme" to binding.btnMapStyleTheme,
            "racing" to binding.btnMapStyleRacing
        )

        fun upd(m: String, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.MAP_STYLE_MODE, m)
            btns.forEach { (key, btn) -> actualizarEstadoBoton(btn, key == m) }
            if (persist) MapManager.getInstancia()?.setPreferenciaEstilo(m)
        }

        upd(profilePrefs.getString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE), false)
        binding.btnMapStyleAuto.setOnClickListener  { upd("auto", true) }
        binding.btnMapStyleLight.setOnClickListener { upd("light", true) }
        binding.btnMapStyleDark.setOnClickListener  { upd("dark", true) }
        binding.btnMapStyleTheme.setOnClickListener { upd("theme", true) }
        binding.btnMapStyleRacing.setOnClickListener { upd("racing", true) }
    }

    private fun setupSwitches(binding: TabDisplayGpsBinding) {
        fun setEnabledRecursive(view: View, enabled: Boolean) {
            view.isEnabled = enabled
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) setEnabledRecursive(view.getChildAt(i), enabled)
            }
        }

        val tarjetasSoloGps = listOf(
            binding.tarjetaVelocimetro,
            binding.tarjetaIntervalo,
            binding.tarjetaRadares
        )
        val tarjetasSoloMapa = listOf(
            binding.tarjetaDynamicZoom,
            binding.tarjetaModoMapa,
            binding.tarjetaMapFusion
        )

        fun aplicarDisponibilidadControles() {
            val gpsActivo = binding.switchGpsMaster.isChecked
            val cardMapActivo = binding.switchCardMap.isChecked
            val freeformDisponible = !cardMapActivo
            binding.tarjetaCardFreeformMap.alpha = if (freeformDisponible) 1f else 0.4f
            setEnabledRecursive(binding.tarjetaCardFreeformMap, freeformDisponible)
            binding.tarjetaFreeformCaptionAccessibility.alpha = if (freeformDisponible) 1f else 0.4f
            setEnabledRecursive(binding.tarjetaFreeformCaptionAccessibility, freeformDisponible)
            tarjetasSoloGps.forEach { tarjeta ->
                tarjeta.alpha = if (gpsActivo) 1f else 0.4f
                setEnabledRecursive(tarjeta, gpsActivo)
            }
            val mapaActivo = gpsActivo && cardMapActivo
            tarjetasSoloMapa.forEach { tarjeta ->
                tarjeta.alpha = if (mapaActivo) 1f else 0.4f
                setEnabledRecursive(tarjeta, mapaActivo)
            }
        }

        // Independent of the GPS master: this controls only Card's map surface.
        val cardMapEnabled = profilePrefs.getBoolean(Prefs.Key.CARD_MAP_ENABLED, Prefs.Default.CARD_MAP_ENABLED)
        binding.switchCardMap.isChecked = cardMapEnabled
        binding.switchCardMap.setOnCheckedChangeListener { _, enabled ->
            profilePrefs.putBoolean(Prefs.Key.CARD_MAP_ENABLED, enabled)
            aplicarDisponibilidadControles()
        }

        val freeformInitial = profilePrefs.getBoolean(
            Prefs.Key.CARD_FREEFORM_MAP_ENABLED,
            Prefs.Default.CARD_FREEFORM_MAP_ENABLED
        ) && FreeformMapWindowLauncher.isFreeformSupported(activity)
        binding.switchCardFreeformMap.isChecked = freeformInitial
        var revertingFreeform = false
        binding.switchCardFreeformMap.setOnCheckedChangeListener { buttonView, enabled ->
            if (revertingFreeform) return@setOnCheckedChangeListener
            if (!enabled) {
                profilePrefs.putBoolean(Prefs.Key.CARD_FREEFORM_MAP_ENABLED, false)
                return@setOnCheckedChangeListener
            }
            if (FreeformMapWindowLauncher.isFreeformSupported(activity)) {
                profilePrefs.putBoolean(Prefs.Key.CARD_FREEFORM_MAP_ENABLED, true)
            } else {
                revertingFreeform = true
                buttonView.isChecked = false
                revertingFreeform = false
                profilePrefs.putBoolean(Prefs.Key.CARD_FREEFORM_MAP_ENABLED, false)
                showFreeformSetupDialog()
            }
        }

        binding.switchDynamicZoom.isChecked =
            profilePrefs.getBoolean(Prefs.Key.MAP_DYNAMIC_ZOOM, Prefs.Default.MAP_DYNAMIC_ZOOM)
        binding.switchDynamicZoom.setOnCheckedChangeListener { _, enabled ->
            profilePrefs.putBoolean(Prefs.Key.MAP_DYNAMIC_ZOOM, enabled)
        }

        binding.switchGpsMaster.isChecked = profilePrefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)
        aplicarDisponibilidadControles()
        binding.switchGpsMaster.setOnCheckedChangeListener { _, activo ->
            profilePrefs.putBoolean(Prefs.Key.GPS_ACTIVADO, activo)
            aplicarDisponibilidadControles()
        }

        binding.switchVelocimetro.isChecked = profilePrefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)
        binding.switchVelocimetro.setOnCheckedChangeListener { _, activo ->
            profilePrefs.putBoolean(Prefs.Key.VELOCIMETRO_ON, activo)
        }

        binding.switchRadares.isChecked = profilePrefs.getBoolean(Prefs.Key.RADAR_ON, true)
        binding.switchRadares.setOnCheckedChangeListener { _, activo ->
            profilePrefs.putBoolean(Prefs.Key.RADAR_ON, activo)
        }

        // Fusión GPS+CAN (clave por perfil; HomeActivity la relee vía HomePrefsCache en onResume).
        binding.switchMapFusion.isChecked =
            profilePrefs.getBoolean(Prefs.Key.MAP_FUSION_ON, Prefs.Default.MAP_FUSION_ON)
        binding.switchMapFusion.setOnCheckedChangeListener { _, activo ->
            profilePrefs.putBoolean(Prefs.Key.MAP_FUSION_ON, activo)
        }
    }

    private var activeDialog: androidx.appcompat.app.AlertDialog? = null

    private fun setupFreeformCaptionAccessibility(binding: TabDisplayGpsBinding) {
        binding.btnFreeformCaptionAccessibility.setOnClickListener {
            runCatching {
                activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }.onFailure {
                AlertUtils.show(activity, activity.getString(R.string.card_freeform_caption_open_failed))
            }
        }
        refreshFreeformAccessibilityStatus()
    }

    fun refreshFreeformAccessibilityStatus() {
        val binding = boundBinding ?: return
        val enabled = FreeformCaptionCollapseService.isEnabledInSettings(activity)
        binding.txtFreeformCaptionStatus.setText(
            if (enabled) R.string.card_freeform_caption_status_on
            else R.string.card_freeform_caption_status_off
        )
        binding.btnFreeformCaptionAccessibility.setText(
            if (enabled) R.string.card_freeform_caption_action_manage
            else R.string.card_freeform_caption_action_enable
        )
    }

    fun dismissDialogs() {
        activeDialog?.dismiss()
        activeDialog = null
        boundBinding = null
    }

    private fun showFreeformSetupDialog() {
        if (activity.isFinishing || activity.isDestroyed) return
        if (FreeformMapWindowLauncher.canWriteSecureSettings(activity)) {
            activeDialog?.dismiss()
            val dialog = LauncherDialogBuilder(activity)
                .setTitle(R.string.card_freeform_map_dialog_title)
                .setMessage(R.string.card_freeform_map_dialog_grant_message)
                .setPositiveButton(R.string.card_freeform_map_enable_now) { _, _ ->
                    if (FreeformMapWindowLauncher.tryEnableFreeformSettings(activity)) {
                        AlertUtils.show(activity, activity.getString(R.string.card_freeform_map_enabled_reboot))
                    } else {
                        AlertUtils.show(activity, activity.getString(R.string.card_freeform_map_enable_failed))
                        showFreeformAdbInstructionsDialog()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .create()
            dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
            activeDialog = dialog
            dialog.show()
        } else {
            showFreeformAdbInstructionsDialog()
        }
    }

    private fun showFreeformAdbInstructionsDialog() {
        if (activity.isFinishing || activity.isDestroyed) return
        val commands = FreeformMapWindowLauncher.ADB_ENABLE_COMMANDS
        activeDialog?.dismiss()
        val dialog = LauncherDialogBuilder(activity)
            .setTitle(R.string.card_freeform_map_dialog_title)
            .setMessage(activity.getString(R.string.card_freeform_map_dialog_adb_message, commands))
            .setPositiveButton(R.string.card_freeform_map_copy_commands) { _, _ ->
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("freeform_adb_commands", commands))
                AlertUtils.show(activity, activity.getString(R.string.card_freeform_map_commands_copied))
            }
            .setNegativeButton(android.R.string.ok, null)
            .create()
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
    }

    private fun setupIntervalSeek(binding: TabDisplayGpsBinding) {
        val msGuardado  = profilePrefs.getLong(Prefs.Key.GPS_INTERVALO_MS, Prefs.Default.GPS_INTERVALO)
        val segundos    = (msGuardado / 1000L).toInt().coerceIn(GPS_INTERVALO_MIN_S, GPS_INTERVALO_MAX_S)
        val pasoInicial = segundos - GPS_INTERVALO_MIN_S

        binding.seekGpsIntervalo.max      = GPS_INTERVALO_MAX_S - GPS_INTERVALO_MIN_S
        binding.seekGpsIntervalo.progress = pasoInicial
        binding.txtGpsIntervaloValor.text = "${segundos}s"

        binding.seekGpsIntervalo.setOnSeekBarChangeListener(
            SettingsSliderListener(
                preview = { p, _ -> binding.txtGpsIntervaloValor.text = "${p + GPS_INTERVALO_MIN_S}s" },
                save = { p ->
                    val seg = (p + GPS_INTERVALO_MIN_S).coerceIn(GPS_INTERVALO_MIN_S, GPS_INTERVALO_MAX_S)
                    profilePrefs.putLong(Prefs.Key.GPS_INTERVALO_MS, seg * 1000L)
                }
            )
        )
    }

    private fun setupCoordinatesEditor(binding: TabDisplayGpsBinding) {
        val (lat, lon) = profilePrefs.getCoordinates()
        binding.etLatDefault.setText(lat.toString())
        binding.etLonDefault.setText(lon.toString())
    }

    private suspend fun obtenerUbiActual(etLat: EditText, etLon: EditText) {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            AlertUtils.show(activity, "Permiso de ubicación no concedido")
            return
        }

        val appContext = activity.applicationContext
        val previousLatitude = etLat.text.toString()
        val previousLongitude = etLon.text.toString()

        try {
            val loc = withContext(DispatcherProvider.telemetry) {
                val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
                @Suppress("MissingPermission")
                val gps = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ensureActive()
                @Suppress("MissingPermission")
                gps ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            }
            if (activity.isDestroyed || activity.isFinishing) return
            if (etLat.text.toString() != previousLatitude || etLon.text.toString() != previousLongitude) return

            if (loc == null) {
                AlertUtils.show(activity, "Sin ubicación disponible. Activa el GPS y conduce un momento.")
                return
            }

            val edadMs = System.currentTimeMillis() - loc.time
            if (edadMs > GPS_UBICACION_MAX_AGE) {
                val minutosAtras = (edadMs / 60_000L).toInt()
                AlertUtils.show(activity, activity.getString(R.string.settings_gps_loaded_old, minutosAtras))
            } else {
                AlertUtils.show(activity, activity.getString(R.string.settings_gps_loaded))
            }

            etLat.setText(loc.latitude.toString())
            etLon.setText(loc.longitude.toString())

        } catch (e: SecurityException) {
            currentCoroutineContext().ensureActive()
            android.util.Log.e("Settings", "GPS permiso denegado en tiempo de ejecución: ${e.message}")
            AlertUtils.show(activity, "Sin acceso al GPS")
        }
    }

    private fun guardarCoords(etLat: EditText, etLon: EditText) {
        val lat = etLat.text.toString().trim().replace(',', '.').toDoubleOrNull()
        val lon = etLon.text.toString().trim().replace(',', '.').toDoubleOrNull()

        when {
            lat == null || lon == null ->
                AlertUtils.show(activity, "Formato incorrecto. Usa números decimales (ej: 40.416)")
            lat !in -90.0..90.0 ->
                AlertUtils.show(activity, "Latitud inválida. Debe estar entre -90 y 90")
            lon !in -180.0..180.0 ->
                AlertUtils.show(activity, "Longitud inválida. Debe estar entre -180 y 180")
            else -> {
                profilePrefs.putCoordinates(lat, lon)
                AlertUtils.show(activity, "Guardado ✓")
            }
        }
    }

    private companion object {
        private const val GPS_INTERVALO_MIN_S   = 1
        private const val GPS_INTERVALO_MAX_S   = 10
        private const val GPS_UBICACION_MAX_AGE = 5 * 60 * 1000L
    }
}
