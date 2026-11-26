package com.ruben.launcherruby.ui.common

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState

/** Blocks attention-heavy actions during detected movement. */
class DrivingActionGuard(private val activity: Activity) {
    private var activeDialog: AlertDialog? = null

    fun runWhenStationary(proceed: () -> Unit) {
        if (canProceed()) proceed()
    }

    fun confirmStationaryAction(action: String, message: String, proceed: () -> Unit) {
        if (!canProceed() || activeDialog?.isShowing == true) return
        val dialog = LauncherDialogBuilder(activity)
            .setTitle("Confirmar: $action")
            .setMessage(message)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Confirmar") { _, _ -> runWhenStationary(proceed) }
            .create()
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
    }

    fun close() {
        activeDialog?.dismiss()
        activeDialog = null
    }

    private fun canProceed(): Boolean = !activity.isFinishing && !activity.isDestroyed &&
        DrivingActionSignals.currentState() != DrivingState.MOVING
}
