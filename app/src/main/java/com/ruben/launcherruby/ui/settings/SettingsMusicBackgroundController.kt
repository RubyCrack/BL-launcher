package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.databinding.TabFeaturesMusicBinding
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.home.music.MusicBackgroundStylePolicy

internal class SettingsMusicBackgroundController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit
) {
    private var activeDialog: AlertDialog? = null

    fun bind(binding: TabFeaturesMusicBinding) {
        configureDynamicAlbumBackground(binding)
        configureMusicBackgroundStyle(binding)
        configureCanvasBackground(binding)
        configureCanvasIntensity(binding)
    }

    fun dismissDialogs() {
        try {
            activeDialog?.dismiss()
        } finally {
            activeDialog = null
        }
    }

    private fun configureDynamicAlbumBackground(binding: TabFeaturesMusicBinding) {
        val mode = profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE)
        updateAlbumBackgroundSelection(binding, mode)

        binding.btnBgOff.setOnClickListener {
            profilePrefs.putInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.BG_MODE_OFF)
            updateAlbumBackgroundSelection(binding, Prefs.BG_MODE_OFF)
            updateMusicBackgroundStyleAvailability(binding)
            refreshCanvasPresentation(binding)
        }

        binding.btnBgTheme.setOnClickListener {
            profilePrefs.putInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.BG_MODE_THEME)
            updateAlbumBackgroundSelection(binding, Prefs.BG_MODE_THEME)
            updateMusicBackgroundStyleAvailability(binding)
            refreshCanvasPresentation(binding)
        }

        binding.btnBgMusic.setOnClickListener {
            if (profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE) == Prefs.BG_MODE_MUSIC) {
                return@setOnClickListener
            }
            showDynamicAlbumPopup(
                onAccept = {
                    profilePrefs.putInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.BG_MODE_MUSIC)
                    updateAlbumBackgroundSelection(binding, Prefs.BG_MODE_MUSIC)
                    updateMusicBackgroundStyleAvailability(binding)
                    refreshCanvasPresentation(binding)
                },
                onCancel = {
                    updateAlbumBackgroundSelection(
                        binding,
                        profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE)
                    )
                }
            )
        }
    }

    private fun configureMusicBackgroundStyle(binding: TabFeaturesMusicBinding) {
        fun update(style: String) {
            val normalizedStyle = MusicBackgroundStylePolicy.normalize(style)
            updateButtonState(
                binding.btnMusicBackgroundGradient,
                normalizedStyle == MusicBackgroundStylePolicy.GRADIENT
            )
            updateButtonState(binding.btnMusicBackgroundPalette, normalizedStyle == MusicBackgroundStylePolicy.PALETTE)
            updateButtonState(
                binding.btnMusicBackgroundArtwork,
                normalizedStyle == MusicBackgroundStylePolicy.ARTWORK
            )
        }

        update(
            MusicBackgroundStylePolicy.normalize(
                profilePrefs.getString(
                    Prefs.Key.MUSIC_BACKGROUND_STYLE,
                    Prefs.Default.MUSIC_BACKGROUND_STYLE
                )
            )
        )
        updateMusicBackgroundStyleAvailability(binding)

        binding.btnMusicBackgroundGradient.setOnClickListener {
            profilePrefs.putString(
                Prefs.Key.MUSIC_BACKGROUND_STYLE,
                MusicBackgroundStylePolicy.GRADIENT
            )
            update(MusicBackgroundStylePolicy.GRADIENT)
            refreshCanvasPresentation(binding)
        }
        binding.btnMusicBackgroundPalette.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MUSIC_BACKGROUND_STYLE, MusicBackgroundStylePolicy.PALETTE)
            update(MusicBackgroundStylePolicy.PALETTE)
            refreshCanvasPresentation(binding)
        }
        binding.btnMusicBackgroundArtwork.setOnClickListener {
            profilePrefs.putString(
                Prefs.Key.MUSIC_BACKGROUND_STYLE,
                MusicBackgroundStylePolicy.ARTWORK
            )
            update(MusicBackgroundStylePolicy.ARTWORK)
            refreshCanvasPresentation(binding)
        }
    }

    private fun configureCanvasBackground(binding: TabFeaturesMusicBinding) {
        val storedCanvasOn = profilePrefs.getBoolean(
            Prefs.Key.MUSIC_CANVAS_BACKGROUND,
            Prefs.Default.MUSIC_CANVAS_BACKGROUND
        )
        updateCanvasBackgroundSelection(
            binding,
            storedCanvasOn
        )
        updateCanvasAvailability(binding)

        binding.btnMusicCanvasOff.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND, false)
            refreshCanvasPresentation(binding)
        }
        binding.btnMusicCanvasOn.setOnClickListener {
            if (!isCanvasAvailable()) {
                AlertUtils.show(activity, "Requiere Fondo Animado: Música y Fondo del widget: Gradiente")
                return@setOnClickListener
            }
            if (profilePrefs.getBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND, Prefs.Default.MUSIC_CANVAS_BACKGROUND)) {
                return@setOnClickListener
            }
            showMusicCanvasPopup(
                onAccept = {
                    profilePrefs.putBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND, true)
                    refreshCanvasPresentation(binding)
                },
                onCancel = { refreshCanvasPresentation(binding) }
            )
        }
    }

    private fun configureCanvasIntensity(binding: TabFeaturesMusicBinding) {
        fun update(mode: String) {
            updateButtonState(binding.btnCanvasSoft, mode == CANVAS_SOFT)
            updateButtonState(binding.btnCanvasMedium, mode == CANVAS_MEDIUM)
            updateButtonState(binding.btnCanvasHigh, mode == CANVAS_HIGH)
        }

        update(
            normalizeCanvasIntensity(
                profilePrefs.getString(
                    Prefs.Key.MUSIC_CANVAS_INTENSITY,
                    Prefs.Default.MUSIC_CANVAS_INTENSITY
                )
            )
        )

        binding.btnCanvasSoft.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MUSIC_CANVAS_INTENSITY, CANVAS_SOFT)
            update(CANVAS_SOFT)
        }
        binding.btnCanvasMedium.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MUSIC_CANVAS_INTENSITY, CANVAS_MEDIUM)
            update(CANVAS_MEDIUM)
        }
        binding.btnCanvasHigh.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MUSIC_CANVAS_INTENSITY, CANVAS_HIGH)
            update(CANVAS_HIGH)
        }
        updateCanvasAvailability(binding)
    }

    fun refreshCanvasPresentation(binding: TabFeaturesMusicBinding) {
        updateCanvasBackgroundSelection(
            binding,
            profilePrefs.getBoolean(
                Prefs.Key.MUSIC_CANVAS_BACKGROUND,
                Prefs.Default.MUSIC_CANVAS_BACKGROUND
            )
        )
        updateCanvasAvailability(binding)
    }

    private fun updateAlbumBackgroundSelection(binding: TabFeaturesMusicBinding, mode: Int) {
        updateButtonState(binding.btnBgOff, mode == Prefs.BG_MODE_OFF)
        updateButtonState(binding.btnBgTheme, mode == Prefs.BG_MODE_THEME)
        updateButtonState(binding.btnBgMusic, mode == Prefs.BG_MODE_MUSIC)
    }

    private fun updateCanvasBackgroundSelection(binding: TabFeaturesMusicBinding, on: Boolean) {
        updateButtonState(binding.btnMusicCanvasOff, !on)
        updateButtonState(binding.btnMusicCanvasOn, on)
    }

    private fun updateCanvasAvailability(binding: TabFeaturesMusicBinding) {
        val canvasAvailable = isCanvasAvailable()
        val canvasEnabled = profilePrefs.getBoolean(
            Prefs.Key.MUSIC_CANVAS_BACKGROUND,
            Prefs.Default.MUSIC_CANVAS_BACKGROUND
        )
        val motionEnabled = MotionSettingsManager.config(profilePrefs).canvas
        val pausedReason = MusicCanvasStatusPolicy.pausedReason(
            storedOn = canvasEnabled,
            backgroundAvailable = canvasAvailable,
            motionEnabled = motionEnabled
        )
        binding.txtMusicCanvasStatus.visibility = if (pausedReason == null) View.GONE else View.VISIBLE
        when (pausedReason) {
            MusicCanvasPausedReason.BACKGROUND -> binding.txtMusicCanvasStatus.setText(R.string.music_canvas_waiting_background)
            MusicCanvasPausedReason.MOTION -> binding.txtMusicCanvasStatus.setText(R.string.music_canvas_paused_motion)
            null -> binding.txtMusicCanvasStatus.text = null
        }
        val intensityAvailable = MusicBackgroundStylePolicy.areCanvasControlsEnabled(
            profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE),
            musicBackgroundStyle(),
            canvasEnabled
        ) && motionEnabled
        setEnabledRecursive(binding.rowMusicCanvasBackground, canvasAvailable)
        binding.rowMusicCanvasBackground.alpha = if (canvasAvailable) 1f else 0.42f
        setEnabledRecursive(binding.rowMusicCanvasIntensity, intensityAvailable)
        binding.rowMusicCanvasIntensity.alpha = if (intensityAvailable) 1f else 0.42f
    }

    private fun isCanvasAvailable(): Boolean =
        profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE) ==
            Prefs.BG_MODE_MUSIC && musicBackgroundStyle() == MusicBackgroundStylePolicy.GRADIENT

    private fun musicBackgroundStyle(): String = MusicBackgroundStylePolicy.normalize(
        profilePrefs.getString(
            Prefs.Key.MUSIC_BACKGROUND_STYLE,
            Prefs.Default.MUSIC_BACKGROUND_STYLE
        )
    )

    private fun updateMusicBackgroundStyleAvailability(binding: TabFeaturesMusicBinding) {
        val enabled = profilePrefs.getInt(
            Prefs.Key.ANIMATED_BG_MODE,
            Prefs.Default.ANIMATED_BG_MODE
        ) == Prefs.BG_MODE_MUSIC
        setEnabledRecursive(binding.rowMusicBackgroundStyle, enabled)
        binding.rowMusicBackgroundStyle.alpha = if (enabled) 1f else 0.42f
    }

    private fun setEnabledRecursive(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) setEnabledRecursive(view.getChildAt(i), enabled)
        }
    }

    private fun normalizeCanvasIntensity(value: String): String =
        when (value.lowercase()) {
            CANVAS_SOFT -> CANVAS_SOFT
            CANVAS_HIGH -> CANVAS_HIGH
            else -> CANVAS_MEDIUM
        }

    private fun showDynamicAlbumPopup(onAccept: () -> Unit, onCancel: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        val view = activity.layoutInflater.inflate(R.layout.dialog_warning, null)
        val dialog = LauncherDialogBuilder(activity)
            .setView(view)
            .setCancelable(false)
            .create()

        view.findViewById<TextView>(R.id.txtTitle).text = "Fondo de Álbum Dinámico"
        view.findViewById<TextView>(R.id.txtMessage).text = "Los colores de la carátula animarán el fondo de la música.\n\n" +
            "Esto puede aumentar ligeramente el uso de CPU/GPU, causar cambios frecuentes de color, " +
            "y reducir la legibilidad con algunas carátulas.\n\n" +
            "Los detalles como las ondas y el progreso seguirán siendo dinámicos aunque desactives esta opción."

        view.findViewById<android.widget.Button>(R.id.btnAccept).setOnClickListener {
            onAccept()
            dialog.dismiss()
        }
        view.findViewById<android.widget.Button>(R.id.btnCancel).setOnClickListener {
            onCancel()
            dialog.dismiss()
        }
        replaceActiveDialog(dialog)

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun showMusicCanvasPopup(onAccept: () -> Unit, onCancel: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        val view = activity.layoutInflater.inflate(R.layout.dialog_warning, null)
        val dialog = LauncherDialogBuilder(activity)
            .setView(view)
            .setCancelable(false)
            .create()

        view.findViewById<TextView>(R.id.txtTitle).text = "Canvas de Canción"
        view.findViewById<TextView>(R.id.txtMessage).text =
            "El fondo usará la carátula para crear un movimiento tipo Canvas.\n\n" +
                "Es opcional y se pausará con el modo de animaciones reducidas, pero puede aumentar ligeramente el uso de GPU.\n\n" +
                "Requiere Fondo Dinámico activo."

        view.findViewById<android.widget.Button>(R.id.btnAccept).setOnClickListener {
            onAccept()
            dialog.dismiss()
        }
        view.findViewById<android.widget.Button>(R.id.btnCancel).setOnClickListener {
            onCancel()
            dialog.dismiss()
        }
        replaceActiveDialog(dialog)

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun replaceActiveDialog(dialog: AlertDialog) {
        activeDialog?.dismiss()
        activeDialog = dialog
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
    }

    private companion object {
        const val CANVAS_SOFT = "soft"
        const val CANVAS_MEDIUM = "medium"
        const val CANVAS_HIGH = "high"
    }
}
