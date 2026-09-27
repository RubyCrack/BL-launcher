package com.ruben.launcherruby.ui.settings

import android.content.Intent
import android.net.Uri
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFunctionsMusicPlaybackBinding
import com.ruben.launcherruby.databinding.TabFeaturesMusicBinding
import com.ruben.launcherruby.ui.common.AlertUtils

internal class SettingsMusicPresentationController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit,
    private val showInfo: (String, String) -> Unit
) {
    fun bindVisual(binding: TabFeaturesMusicBinding) {
        configureToggle(binding.btnMusicWidgetOff, binding.btnMusicWidgetOn, Prefs.Key.SHOW_MUSIC_WIDGET, true)
        configureVinylEffect(binding)
        configureMusicProgressStyle(binding)
        configureVisualInfoButtons(binding)
    }

    fun bindPlayback(binding: TabFunctionsMusicPlaybackBinding) {
        configureToggle(binding.btnResumeOff, binding.btnResumeOn, Prefs.Key.AUTO_RESUME, false)
        binding.btnTrueShuffleWeb.setOnClickListener {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://spotifyshuffler.com"))
                activity.startActivity(intent)
            } catch (e: Exception) {
                AlertUtils.show(activity, "Error: No hay un navegador web instalado en el coche.")
            }
        }
        binding.btnTrueShuffleInfo.setOnClickListener {
            showInfo("True Shuffle", "Abre la web Spotify Shuffler para reordenar tu playlist de forma 100% aleatoria real, evitando el algoritmo predictivo de Spotify.")
        }
        binding.btnResumeInfo.setOnClickListener {
            showInfo(
                "Auto Resume",
                "Intenta reanudar la música automáticamente al abrir el launcher o volver al coche.\n\n" +
                    "Funciona mejor con apps que exponen controles multimedia estándar. Si una app bloquea " +
                    "la reproducción automática, el launcher no fuerza nada."
            )
        }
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

    private fun configureVisualInfoButtons(binding: TabFeaturesMusicBinding) {
        binding.btnAlbumBackgroundInfo.setOnClickListener {
            showInfo(
                "Fondo dinámico",
                "Usa los colores dominantes de la carátula para animar el fondo del reproductor.\n\n" +
                    "Da más integración visual, pero puede cambiar mucho con algunas portadas y usar algo " +
                    "más de CPU/GPU."
            )
        }
        binding.btnMusicCanvasInfo.setOnClickListener {
            showInfo(
                "Canvas de canción",
                "Convierte la carátula en un fondo con movimiento tipo Canvas dentro del reproductor.\n\n" +
                    "Necesita Fondo dinámico activo. Se pausa con animaciones reducidas para cuidar el rendimiento."
            )
        }
        binding.btnCanvasIntensityInfo.setOnClickListener {
            showInfo(
                "Intensidad Canvas",
                "Controla cuánto movimiento tiene el Canvas: Suave prioriza lectura y fluidez, Medio es el " +
                    "equilibrio recomendado, y Alto es más vistoso pero más exigente."
            )
        }
        binding.btnVinylInfo.setOnClickListener {
            showInfo(
                "Carátula giratoria",
                "Hace que la portada gire como un vinilo mientras hay música.\n\n" +
                    "Es solo visual y tiene coste bajo, aunque puede desactivarse si prefieres una pantalla " +
                    "más tranquila al conducir."
            )
        }
        binding.btnMusicWidgetInfo.setOnClickListener {
            showInfo(
                "Widget de música",
                "Muestra u oculta el reproductor en la pantalla principal.\n\n" +
                    "Aunque lo ocultes, las apps de música siguen funcionando; solo se retira el widget del launcher."
            )
        }
        binding.btnWaveInfo.setOnClickListener {
            showInfo(
                "Visualizador de ondas",
                "Off lo desactiva. Simulado muestra una onda decorativa ligera. Reactivo analiza " +
                    "el audio de salida de las radios compatibles; Android exige permiso de audio. " +
                    "No graba sonido. Algunas radios FM pueden no exponer su audio al sistema."
            )
        }
        binding.btnProgressInfo.setOnClickListener {
            showInfo(
                "Estilo de progreso",
                "Línea y Bloque muestran la posición de la canción y permiten tocar o arrastrar para avanzar " +
                    "si la app de música lo admite.\n\n" +
                    "Anillo rodea los controles y queda más integrado visualmente, pero es solo indicador: no " +
                    "se usa para buscar dentro de la canción."
            )
        }
    }

    private companion object {
        const val PROGRESS_LINE = "line"
        const val PROGRESS_BLOCK = "block"
        const val PROGRESS_RING = "ring"
    }
}
