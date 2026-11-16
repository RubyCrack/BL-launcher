package com.ruben.launcherruby.ui.settings

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.widget.TextView
import android.view.animation.OvershootInterpolator
import androidx.core.graphics.toColorInt
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.databinding.ActivitySettingsBinding

class SettingsSidebarController(
    private val binding: ActivitySettingsBinding,
    private val profilePrefs: ProfilePrefsManager,
    private val selectionState: SettingsSidebarSelectionState = SettingsSidebarSelectionState()
) {

    private val buttonsBySection = mapOf(
        SettingsSection.APPEARANCE to binding.btnMenuAppearance,
        SettingsSection.FUNCTIONS to binding.btnMenuFunctions,
        SettingsSection.CONNECTIONS to binding.btnMenuConnections,
        SettingsSection.USER to binding.btnMenuUser,
        SettingsSection.SYSTEM to binding.btnMenuSystem,
        SettingsSection.ADVANCED to binding.btnMenuAdvanced
    )
    private var pendingPillUpdate: Runnable? = null

    fun bind(actions: Map<SettingsSection, () -> Unit>) {
        require(actions.keys == buttonsBySection.keys) {
            "Settings sidebar actions must match the six supported sections exactly."
        }
        buttonsBySection.forEach { (section, button) ->
            button.setOnClickListener { actions.getValue(section).invoke() }
        }
    }

    fun select(section: SettingsSection) {
        if (!selectionState.select(section)) return
        val activeButton = buttonsBySection.getValue(section)

        pendingPillUpdate?.let(binding.sidebar::removeCallbacks)
        val update = Runnable {
            pendingPillUpdate = null
            val transitionsEnabled = ValueAnimator.areAnimatorsEnabled() && MotionSettingsManager.config(profilePrefs).transitions
            applySelectionPill(activeButton, transitionsEnabled)
            val scroll = binding.sidebarScrollView
            val target = when {
                activeButton.top < scroll.scrollY -> activeButton.top
                activeButton.bottom > scroll.scrollY + scroll.height -> activeButton.bottom - scroll.height
                else -> scroll.scrollY
            }
            if (transitionsEnabled && target != scroll.scrollY) {
                scroll.smoothScrollTo(0, target)
            } else {
                scroll.smoothScrollBy(0, 0, 0)
                if (target != scroll.scrollY) scroll.scrollTo(0, target)
            }
        }
        pendingPillUpdate = update
        binding.sidebar.post(update)
        applyButtonState(activeButton)
    }

    fun clear() {
        selectionState.clear()
        pendingPillUpdate?.let(binding.sidebar::removeCallbacks)
        pendingPillUpdate = null
        binding.sidebarSelectionPill.animate().cancel()
        binding.sidebarScrollView.smoothScrollBy(0, 0, 0)
        buttonsBySection.values.forEach { it.setOnClickListener(null) }
    }

    private fun applySelectionPill(activeButton: TextView, transitionsEnabled: Boolean) {
        val targetY = activeButton.y
        binding.sidebarSelectionPill.animate().cancel()

        if (!transitionsEnabled) {
            binding.sidebarSelectionPill.translationY = targetY
            binding.sidebarSelectionPill.alpha = ACTIVE_ALPHA
            return
        }

        if (binding.sidebarSelectionPill.alpha == 0f) {
            binding.sidebarSelectionPill.translationY = targetY
            binding.sidebarSelectionPill.animate()
                .alpha(ACTIVE_ALPHA)
                .setDuration(FIRST_REVEAL_DURATION_MS)
                .start()
            return
        }

        binding.sidebarSelectionPill.animate()
            .translationY(targetY)
            .setDuration(MOVE_DURATION_MS)
            .setInterpolator(OvershootInterpolator(OVERSHOOT_TENSION))
            .start()
    }

    private fun applyButtonState(activeButton: TextView) {
        buttonsBySection.values.forEach { button ->
            val isActive = button === activeButton
            val textColor = if (isActive) ACTIVE_TEXT_COLOR else INACTIVE_TEXT_COLOR
            button.isSelected = isActive
            button.paint.isFakeBoldText = isActive
            button.setTextColor(textColor)
            button.compoundDrawableTintList = ColorStateList.valueOf(textColor)
            button.alpha = if (isActive) ACTIVE_ALPHA else INACTIVE_ALPHA
        }
    }

    companion object {
        private val INACTIVE_TEXT_COLOR = "#BBFFFFFF".toColorInt()
        private val ACTIVE_TEXT_COLOR = Color.WHITE
        private const val ACTIVE_ALPHA = 1f
        private const val INACTIVE_ALPHA = 1f
        private const val FIRST_REVEAL_DURATION_MS = 200L
        private const val MOVE_DURATION_MS = 300L
        private const val OVERSHOOT_TENSION = 0.7f
    }
}
