package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.databinding.TabGeneralExitBinding
import com.ruben.launcherruby.ui.home.memory.HomeMemoryInactivityPolicy

internal class SettingsMemoryOptimizerState(
    private val current: () -> String?,
    private val persist: (String) -> Unit
) {
    fun currentOption(): HomeMemoryInactivityPolicy.Option = option(current())

    fun select(optionId: String): HomeMemoryInactivityPolicy.Option {
        val selected = option(optionId)
        persist(selected.id)
        return selected
    }

    private fun option(raw: String?): HomeMemoryInactivityPolicy.Option =
        HomeMemoryInactivityPolicy.options.first {
            it.id == HomeMemoryInactivityPolicy.normalize(raw)
        }
}

internal class SettingsMemoryOptimizerController(
    private val activity: AppCompatActivity,
    private val state: SettingsMemoryOptimizerState
) {
    private var dialog: AlertDialog? = null

    fun bind(binding: TabGeneralExitBinding) {
        fun render() {
            binding.memoryInactivityValue.text = state.currentOption().label
        }
        render()
        binding.rowMemoryInactivity.setOnClickListener {
            if (activity.isFinishing || activity.isDestroyed) return@setOnClickListener
            val options = HomeMemoryInactivityPolicy.options
            val selected = options.indexOfFirst { it.id == state.currentOption().id }
            dialog?.dismiss()
            val currentDialog = LauncherDialogBuilder(activity)
                .setTitle("Aplicaciones sin usar")
                .setSingleChoiceItems(options.map { it.label }.toTypedArray(), selected) { dialog, index ->
                    state.select(options[index].id)
                    render()
                    dialog.dismiss()
                }
                .setNegativeButton("Cancelar", null)
                .create()
            dialog = currentDialog
            currentDialog.setOnDismissListener {
                if (dialog === currentDialog) dialog = null
            }
            currentDialog.show()
        }
    }

    fun dismissDialogs() {
        try {
            dialog?.dismiss()
        } finally {
            dialog = null
        }
    }
}
