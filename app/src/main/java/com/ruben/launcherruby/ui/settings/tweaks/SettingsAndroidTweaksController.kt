package com.ruben.launcherruby.ui.settings.tweaks

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import android.view.View
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.databinding.TabAdvancedAndroidTweaksBinding
import com.ruben.launcherruby.ui.common.AlertUtils

class SettingsAndroidTweaksController(
    private val activity: Activity,
    private val prefs: SharedPreferences,
    private val showInfo: (title: String, message: String) -> Unit
) {
    private var binding: TabAdvancedAndroidTweaksBinding? = null
    private var attachListener: View.OnAttachStateChangeListener? = null
    private var progress = loadProgress()

    fun bind(binding: TabAdvancedAndroidTweaksBinding) {
        unbind()
        this.binding = binding
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (this@SettingsAndroidTweaksController.binding !== binding) {
                    this@SettingsAndroidTweaksController.binding = binding
                    refresh()
                }
            }

            override fun onViewDetachedFromWindow(v: View) {
                if (this@SettingsAndroidTweaksController.binding === binding) {
                    this@SettingsAndroidTweaksController.binding = null
                }
            }
        }
        attachListener = listener
        binding.root.addOnAttachStateChangeListener(listener)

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

    fun unbind() {
        attachListener?.let { listener -> binding?.root?.removeOnAttachStateChangeListener(listener) }
        attachListener = null
        binding = null
    }

    fun refresh() {
        val currentBinding = binding ?: return
        progress = loadProgress()
        val step = AndroidTweaksGuidePolicy.stepAt(progress.currentIndex)
        val developerOptionsEnabled = developerOptionsEnabled()

        currentBinding.txtTweakDeveloperState.text = if (developerOptionsEnabled) {
            "Opciones de desarrollador activadas"
        } else {
            "Opciones de desarrollador desactivadas: primero pulsa 7 veces sobre Número de compilación o Versión"
        }
        val stepProgress = "Paso ${progress.currentIndex + 1} de ${AndroidTweaksGuidePolicy.steps.size}"
        currentBinding.txtTweakProgress.text = when (step.id) {
            in progress.skippedStepIds -> "$stepProgress · Omitido"
            else -> stepProgress
        }
        currentBinding.txtTweakTitle.text = step.title
        currentBinding.txtTweakSettingName.text = "Ajuste: ${step.settingName}"
        currentBinding.txtTweakRecommendedValue.text = "Recomendado: ${step.recommendedValue}"
        currentBinding.txtTweakBenefit.text = step.benefit
        currentBinding.txtTweakWarning.text = step.warning
        currentBinding.txtTweakDetected.visibility = if (step.id == "animations") View.VISIBLE else View.GONE
        if (step.id == "animations") {
            val status = readAnimationScaleStatus()
            val optimal = status.contains("0.5") && !status.contains("No se puede")
            currentBinding.txtTweakDetected.text = status
            currentBinding.txtTweakDetected.tag = if (optimal) "settings_permission_granted" else "settings_permission_pending"
            currentBinding.txtTweakDetected.setTextColor(
                if (optimal) 0xFF43A047.toInt() else 0xFFFFB300.toInt()
            )
        }

        currentBinding.btnOpenAndroidSettings.text = if (!developerOptionsEnabled) {
            activity.getString(R.string.settings_android_tweaks_open_device_info)
        } else {
            activity.getString(R.string.settings_android_tweaks_open_developer_options)
        }
        currentBinding.btnPreviousTweak.isEnabled = progress.currentIndex > 0
        currentBinding.btnPreviousTweak.alpha = if (progress.currentIndex > 0) 1f else DISABLED_ALPHA
        currentBinding.btnUnavailableTweak.visibility = if (step.optional) View.VISIBLE else View.GONE
        currentBinding.btnCompleteTweak.text = if (step.id in progress.reviewedStepIds) {
            activity.getString(R.string.settings_android_tweaks_reviewed)
        } else {
            activity.getString(R.string.settings_android_tweaks_mark_reviewed)
        }
    }

    private fun updateProgress(updated: AndroidTweaksProgress) {
        progress = updated.normalized()
        prefs.edit()
            .putInt(Prefs.Key.ANDROID_TWEAKS_STEP, progress.currentIndex)
            .putStringSet(Prefs.Key.ANDROID_TWEAKS_REVIEWED, progress.reviewedStepIds.toSet())
            .putStringSet(Prefs.Key.ANDROID_TWEAKS_SKIPPED, progress.skippedStepIds.toSet())
            .apply()
        refresh()
    }

    private fun loadProgress(): AndroidTweaksProgress = AndroidTweaksProgress(
        currentIndex = prefs.getInt(Prefs.Key.ANDROID_TWEAKS_STEP, 0),
        reviewedStepIds = prefs.getStringSet(Prefs.Key.ANDROID_TWEAKS_REVIEWED, emptySet())?.toSet().orEmpty(),
        skippedStepIds = prefs.getStringSet(Prefs.Key.ANDROID_TWEAKS_SKIPPED, emptySet())?.toSet().orEmpty()
    ).normalized()

    private fun developerOptionsEnabled(): Boolean = runCatching {
        Settings.Global.getInt(
            activity.contentResolver,
            Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
            0
        ) == 1
    }.getOrDefault(false)

    private fun readAnimationScaleStatus(): String {
        val resolver = activity.contentResolver
        fun scale(key: String): Float? = runCatching {
            Settings.Global.getFloat(resolver, key)
        }.getOrNull()
        return AndroidTweaksGuidePolicy.animationScaleStatus(
            scale(Settings.Global.WINDOW_ANIMATION_SCALE),
            scale(Settings.Global.TRANSITION_ANIMATION_SCALE),
            scale(Settings.Global.ANIMATOR_DURATION_SCALE)
        )
    }

    private fun openRecommendedSettings() {
        val devEnabled = developerOptionsEnabled()
        val action = if (!devEnabled) {
            Settings.ACTION_DEVICE_INFO_SETTINGS
        } else {
            Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
        }
        if (startSettings(action)) return
        if (startSettings(Settings.ACTION_SETTINGS)) {
            val hint = if (!devEnabled) {
                "Busca Información del dispositivo en Ajustes"
            } else {
                "Busca Opciones de desarrollador en Ajustes"
            }
            AlertUtils.show(activity, hint)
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
