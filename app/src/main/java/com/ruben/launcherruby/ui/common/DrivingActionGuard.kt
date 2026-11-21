package com.ruben.launcherruby.ui.common

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState

/** Guards actions that demand the driver's attention without trusting absent telemetry. */
class DrivingActionGuard(private val activity: Activity) {
    private var activeDialog: AlertDialog? = null

    fun runWhenStationary(action: String, proceed: () -> Unit) {
        when (DrivingActionSignals.currentState()) {
            DrivingState.MOVING -> showMovingMessage(action)
            DrivingState.STOPPED -> if (canUseActivity()) proceed()
            DrivingState.UNKNOWN -> showConfirmation(
                action,
                "No hay velocidad reciente. Confirma que el vehículo está detenido para $action.",
                proceed
            )
        }
    }

    fun confirmStationaryAction(action: String, message: String, proceed: () -> Unit) {
        when (DrivingActionSignals.currentState()) {
            DrivingState.MOVING -> showMovingMessage(action)
            DrivingState.STOPPED -> showConfirmation(action, message, proceed)
            DrivingState.UNKNOWN -> showConfirmation(
                action,
                "No hay velocidad reciente. Confirma que el vehículo está detenido.\n\n$message",
                proceed
            )
        }
    }

    fun close() {
        activeDialog?.dismiss()
        activeDialog = null
    }

    internal fun confirmVerifiedStationaryAction(action: String, message: String, proceed: () -> Unit) {
        if (!DrivingActionSignals.isOtaStationary()) {
            if (DrivingActionSignals.currentState() == DrivingState.MOVING) showMovingMessage(action)
            else showUnverifiedStopMessage(action)
            return
        }
        showConfirmation(action, message, verifiedOta = true, proceed = proceed)
    }

    internal fun showUnverifiedStopMessage(action: String) {
        if (canUseActivity()) {
            AlertUtils.show(activity, "Para $action, hace falta una lectura reciente y fiable de 0 km/h del vehículo o GPS.")
        }
    }

    private fun showConfirmation(action: String, message: String, proceed: () -> Unit, verifiedOta: Boolean = false) {
        if (!canUseActivity() || activeDialog?.isShowing == true) return
        val dialog = LauncherDialogBuilder(activity)
            .setTitle("Confirmar: $action")
            .setMessage(message)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Estoy detenido") { _, _ ->
                if (!canUseActivity()) return@setPositiveButton
                if (verifiedOta) {
                    if (DrivingActionSignals.isOtaStationary()) proceed()
                    else if (DrivingActionSignals.currentState() == DrivingState.MOVING) showMovingMessage(action)
                    else showUnverifiedStopMessage(action)
                } else if (DrivingActionSignals.currentState() == DrivingState.MOVING) {
                    showMovingMessage(action)
                } else {
                    proceed()
                }
            }
            .create()
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
    }

    private fun showMovingMessage(action: String) {
        if (canUseActivity()) AlertUtils.show(activity, "Detén el vehículo para $action")
    }

    private fun canUseActivity(): Boolean = !activity.isFinishing && !activity.isDestroyed
}
