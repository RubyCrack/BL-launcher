package com.ruben.launcherruby.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFeaturesMusicBinding
import com.ruben.launcherruby.ui.common.AlertUtils

class SettingsMusicController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit,
    private val mostrarInfo: (titulo: String, mensaje: String) -> Unit
) {
    private var activeDialog: AlertDialog? = null
    private val backgroundController = SettingsMusicBackgroundController(
        activity,
        profilePrefs,
        updateButtonState
    )
    private var waveBinding: java.lang.ref.WeakReference<TabFeaturesMusicBinding>? = null

    fun dismissDialogs() {
        activeDialog?.dismiss()
        activeDialog = null
        backgroundController.dismissDialogs()
    }

    fun bind(binding: TabFeaturesMusicBinding) {
        waveBinding = java.lang.ref.WeakReference(binding)
        configureToggle(binding.btnResumeOff, binding.btnResumeOn, Prefs.Key.AUTO_RESUME, false)
        configureToggle(binding.btnMusicWidgetOff, binding.btnMusicWidgetOn, Prefs.Key.SHOW_MUSIC_WIDGET, true)
        backgroundController.bind(binding)
        configureVinylEffect(binding)
        configureWave(binding)
        configureMusicProgressStyle(binding)
        configureInfoButtons(binding)

        binding.btnTrueShuffleWeb.setOnClickListener {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://spotifyshuffler.com"))
                activity.startActivity(intent)
            } catch (e: Exception) {
                AlertUtils.show(activity, "Error: No hay un navegador web instalado en el coche.")
            }
        }
        binding.btnTrueShuffleInfo.setOnClickListener {
            mostrarInfo("True Shuffle", "Abre la web Spotify Shuffler para reordenar tu playlist de forma 100% aleatoria real, evitando el algoritmo predictivo de Spotify.")
        }
    }

    fun onRecordAudioPermissionGranted() {
        profilePrefs.putString(Prefs.Key.WAVE_MODE, WAVE_REACTIVE)
        updateWaveSelection(WAVE_REACTIVE)
        AlertUtils.show(activity, "Reactive ON")
    }

    private fun configureToggle(buttonOff: TextView, buttonOn: TextView, key: String, defaultValue: Boolean) {
        fun update(on: Boolean, persist: Boolean) {
            if (persist) profilePrefs.putBoolean(key, on)
            updateButtonState(buttonOff, !on)
            updateButtonState(buttonOn, on)
        }
        update(profilePrefs.getBoolean(key, defaultValue), false)
        buttonOff.setOnClickListener { update(false, true) }
        buttonOn.setOnClickListener { update(true, true) }
    }

    private fun configureVinylEffect(binding: TabFeaturesMusicBinding) {
        val buttonOff = binding.btnVinylOff
        val buttonOn = binding.btnVinylOn

        fun update(on: Boolean) {
            updateButtonState(buttonOff, !on)
            updateButtonState(buttonOn, on)
        }

        update(profilePrefs.getBoolean(Prefs.Key.VINYL_EFFECT, Prefs.Default.VINYL_EFFECT))
        buttonOff.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.VINYL_EFFECT, false)
            update(false)
        }
        buttonOn.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.VINYL_EFFECT, true)
            update(true)
        }
    }

    private fun configureMusicProgressStyle(binding: TabFeaturesMusicBinding) {
        fun update(style: String) {
            updateButtonState(binding.btnProgressLine, style == PROGRESS_LINE)
            updateButtonState(binding.btnProgressBlock, style == PROGRESS_BLOCK)
            updateButtonState(binding.btnProgressRing, style == PROGRESS_RING)
        }

        update(profilePrefs.getString(Prefs.Key.MUSIC_PROGRESS_STYLE, Prefs.Default.MUSIC_PROGRESS_STYLE))
        binding.btnProgressLine.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MUSIC_PROGRESS_STYLE, PROGRESS_LINE)
            update(PROGRESS_LINE)
        }
        binding.btnProgressBlock.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MUSIC_PROGRESS_STYLE, PROGRESS_BLOCK)
            update(PROGRESS_BLOCK)
        }
        binding.btnProgressRing.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MUSIC_PROGRESS_STYLE, PROGRESS_RING)
            update(PROGRESS_RING)
        }
    }

    private fun configureInfoButtons(binding: TabFeaturesMusicBinding) {
        binding.btnResumeInfo.setOnClickListener {
            mostrarInfo(
                "Auto Resume",
                "Intenta reanudar la música automáticamente al abrir el launcher o volver al coche.\n\n" +
                    "Funciona mejor con apps que exponen controles multimedia estándar. Si una app bloquea " +
                    "la reproducción automática, el launcher no fuerza nada."
            )
        }
        binding.btnAlbumBackgroundInfo.setOnClickListener {
            mostrarInfo(
                "Fondo dinámico",
                "Usa los colores dominantes de la carátula para animar el fondo del reproductor.\n\n" +
                    "Da más integración visual, pero puede cambiar mucho con algunas portadas y usar algo " +
                    "más de CPU/GPU."
            )
        }
        binding.btnMusicCanvasInfo.setOnClickListener {
            mostrarInfo(
                "Canvas de canción",
                "Convierte la carátula en un fondo con movimiento tipo Canvas dentro del reproductor.\n\n" +
                    "Necesita Fondo dinámico activo. Se pausa con animaciones reducidas para cuidar el rendimiento."
            )
        }
        binding.btnCanvasIntensityInfo.setOnClickListener {
            mostrarInfo(
                "Intensidad Canvas",
                "Controla cuánto movimiento tiene el Canvas: Suave prioriza lectura y fluidez, Medio es el " +
                    "equilibrio recomendado, y Alto es más vistoso pero más exigente."
            )
        }
        binding.btnVinylInfo.setOnClickListener {
            mostrarInfo(
                "Carátula giratoria",
                "Hace que la portada gire como un vinilo mientras hay música.\n\n" +
                    "Es solo visual y tiene coste bajo, aunque puede desactivarse si prefieres una pantalla " +
                    "más tranquila al conducir."
            )
        }
        binding.btnMusicWidgetInfo.setOnClickListener {
            mostrarInfo(
                "Widget de música",
                "Muestra u oculta el reproductor en la pantalla principal.\n\n" +
                    "Aunque lo ocultes, las apps de música siguen funcionando; solo se retira el widget del launcher."
            )
        }
        binding.btnWaveInfo.setOnClickListener {
            mostrarInfo(
                "Visualizador de ondas",
                "Off lo desactiva. Simulado muestra una onda decorativa ligera. Reactivo intenta moverse " +
                    "con el audio real y necesita permiso de micrófono.\n\n" +
                    "Reactivo es el modo más llamativo, pero también el más exigente."
            )
        }
        binding.btnProgressInfo.setOnClickListener {
            mostrarInfo(
                "Estilo de progreso",
                "Línea y Bloque muestran la posición de la canción y permiten tocar o arrastrar para avanzar " +
                    "si la app de música lo admite.\n\n" +
                    "Anillo rodea los controles y queda más integrado visualmente, pero es solo indicador: no " +
                    "se usa para buscar dentro de la canción."
            )
        }
    }

    private fun configureWave(binding: TabFeaturesMusicBinding) {
        fun update(mode: String) {
            updateButtonState(binding.btnWaveOff, mode == WAVE_OFF)
            updateButtonState(binding.btnWaveSimulated, mode == WAVE_SIMULATED)
            updateButtonState(binding.btnWaveReactive, mode == WAVE_REACTIVE)
        }

        binding.btnWaveOff.setOnClickListener {
            profilePrefs.putString(Prefs.Key.WAVE_MODE, WAVE_OFF)
            update(WAVE_OFF)
        }
        binding.btnWaveSimulated.setOnClickListener {
            profilePrefs.putString(Prefs.Key.WAVE_MODE, WAVE_SIMULATED)
            update(WAVE_SIMULATED)
        }
        binding.btnWaveReactive.setOnClickListener {
            if (profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE) != WAVE_REACTIVE) {
                showReactivePopup { activateReactive() }
            }
        }
        update(profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE))
    }

    private fun activateReactive() {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            profilePrefs.putString(Prefs.Key.WAVE_MODE, WAVE_REACTIVE)
            updateWaveSelection(WAVE_REACTIVE)
            AlertUtils.show(activity, "Reactive OK")
        } else {
            activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
        }
    }

    private fun updateWaveSelection(mode: String) {
        val b = waveBinding?.get() ?: return
        if (!b.root.isAttachedToWindow) return
        updateButtonState(b.btnWaveOff, mode == WAVE_OFF)
        updateButtonState(b.btnWaveSimulated, mode == WAVE_SIMULATED)
        updateButtonState(b.btnWaveReactive, mode == WAVE_REACTIVE)
    }

    private fun showReactivePopup(onAccept: () -> Unit) {
        val view = activity.layoutInflater.inflate(R.layout.dialog_warning, null)
        val dialog = AlertDialog.Builder(activity)
            .setView(view)
            .setCancelable(true)
            .create()

        view.findViewById<android.widget.TextView>(R.id.txtTitle).text = "Modo Reactivo"
        view.findViewById<android.widget.TextView>(R.id.txtMessage).text = "Se requiere acceso al micrófono para visualizar el audio en tiempo real."
        view.findViewById<android.widget.Button>(R.id.btnCancel).visibility = android.view.View.GONE
        view.findViewById<android.widget.Button>(R.id.btnAccept).text = "ENTENDIDO"
        view.findViewById<android.widget.Button>(R.id.btnAccept).setOnClickListener {
            onAccept()
            dialog.dismiss()
        }
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    companion object {
        const val REQ_RECORD_AUDIO = 1001
        private const val PROGRESS_LINE = "line"
        private const val PROGRESS_BLOCK = "block"
        private const val PROGRESS_RING = "ring"
        private const val WAVE_OFF = "off"
        private const val WAVE_SIMULATED = "simulated"
        private const val WAVE_REACTIVE = "reactive"
    }
}
