package com.ruben.launcherruby.ui.settings.tweaks

import com.ruben.launcherruby.R
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import android.view.View
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.databinding.TabAdvancedAndroidTweaksBinding
import com.ruben.launcherruby.ui.common.AlertUtils
import java.lang.ref.WeakReference

class SettingsAndroidTweaksController(
    private val activity: Activity,
    private val prefs: SharedPreferences,
    private val showInfo: (title: String, message: String) -> Unit
) {
    private var rootRef: WeakReference<View>? = null
    private var progress = loadProgress()

    fun bind(binding: TabAdvancedAndroidTweaksBinding) {
        rootRef = WeakReference(binding.root)
        binding.btnPreviousTweak.setOnClickListener { updateProgress(progress.previous()) }
        binding.btnCompleteTweak.setOnClickListener { updateProgress(progress.reviewCurrent()) }
        binding.btnUnavailableTweak.setOnClickListener { updateProgress(progress.skipCurrent()) }
        binding.btnRestartTweaks.setOnClickListener { updateProgress(progress.restart()) }
        binding.btnShowRestoreTweaks.setOnClickListener {
            showInfo("Restaurar configuración", AndroidTweaksGuidePolicy.restoreSummary)
        }
        binding.btnOpenAndroidSettings.setOnClickListener { openRecommendedSettings() }
        refresh()
    }

    fun refresh() {
        val binding = rootRef?.get()?.let(TabAdvancedAndroidTweaksBinding::bind) ?: return
        progress = loadProgress()
        val step = AndroidTweaksGuidePolicy.stepAt(progress.currentIndex)
        val developerOptionsEnabled = developerOptionsEnabled()

        binding.txtTweakDeveloperState.text = if (developerOptionsEnabled) {
            "Opciones de desarrollador activadas"
        } else {
            "Opciones de desarrollador desactivadas: primero pulsa 7 veces sobre Número de compilación o Versión"
        }
        binding.txtTweakProgress.text = "Paso ${progress.currentIndex + 1} de ${AndroidTweaksGuidePolicy.steps.size}"
        binding.txtTweakTitle.text = step.title
        binding.txtTweakSettingName.text = "Ajuste: ${step.settingName}"
        binding.txtTweakRecommendedValue.text = "Recomendado: ${step.recommendedValue}"
        binding.txtTweakBenefit.text = step.benefit
        binding.txtTweakWarning.text = step.warning
        binding.txtTweakDetected.visibility = if (step.id == "animations") View.VISIBLE else View.GONE
        if (step.id == "animations") binding.txtTweakDetected.text = readAnimationScaleStatus()

        binding.btnOpenAndroidSettings.text = if (!developerOptionsEnabled) {
            activity.getString(R.string.settings_android_tweaks_open_device_info)
        } else {
            activity.getString(R.string.settings_android_tweaks_open_developer_options)
        }
        binding.btnPreviousTweak.isEnabled = progress.currentIndex > 0
        binding.btnPreviousTweak.alpha = if (progress.currentIndex > 0) 1f else DISABLED_ALPHA
        binding.btnUnavailableTweak.visibility = if (step.optional) View.VISIBLE else View.GONE
        binding.btnCompleteTweak.text = if (step.id in progress.reviewedStepIds) activity.getString(R.string.settings_android_tweaks_reviewed) else activity.getString(R.string.settings_android_tweaks_mark_reviewed)
    }

    private fun updateProgress(updated: AndroidTweaksProgress) {
        progress = updated.normalized()
        prefs.edit()
            .putInt(Prefs.Key.ANDROID_TWEAKS_STEP, progress.currentIndex)
            .putStringSet(Prefs.Key.ANDROID_TWEAKS_REVIEWED, progress.reviewedStepIds.toSet())
            .apply()
        refresh()
    }

    private fun loadProgress(): AndroidTweaksProgress = AndroidTweaksProgress(
        currentIndex = prefs.getInt(Prefs.Key.ANDROID_TWEAKS_STEP, 0),
        reviewedStepIds = prefs.getStringSet(Prefs.Key.ANDROID_TWEAKS_REVIEWED, emptySet())?.toSet().orEmpty()
    ).normalized()

    private fun developerOptionsEnabled(): Boolean = runCatching {
        Settings.Global.getInt(
            activity.contentResolver,
            Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
            0
        ) == 1
    }.getOrDefault(false)

    private fun readAnimationScaleStatus(): String {
        fun scale(key: String): Float? = runCatching {
            Settings.Global.getFloat(activity.contentResolver, key)
        }.getOrNull()
        return AndroidTweaksGuidePolicy.animationScaleStatus(
            scale(Settings.Global.WINDOW_ANIMATION_SCALE),
            scale(Settings.Global.TRANSITION_ANIMATION_SCALE),
            scale(Settings.Global.ANIMATOR_DURATION_SCALE)
        )
    }

    private fun openRecommendedSettings() {
        val action = if (!developerOptionsEnabled()) {
            Settings.ACTION_DEVICE_INFO_SETTINGS
        } else {
            Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
        }
        if (startSettings(action)) return
        if (startSettings(Settings.ACTION_SETTINGS)) {
            AlertUtils.show(activity, "Busca Opciones de desarrollador en Ajustes")
        } else {
            AlertUtils.show(activity, "No se pudieron abrir los ajustes de Android")
        }
    }

    private fun startSettings(action: String): Boolean = try {
        activity.startActivity(Intent(action))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private companion object {
        const val DISABLED_ALPHA = 0.45f
    }
}
