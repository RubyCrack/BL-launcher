package com.ruben.launcherruby.ui.common

import android.app.Activity
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter

/** Shared modal app-selection dialog with transparent window styling applied after show(). */
internal object AppSelectionDialog {
    fun show(
        activity: Activity,
        title: CharSequence,
        options: List<Pair<String, String>>,
        freeformWidth: Int? = null,
        onSelect: (String, String) -> Unit,
        onDismiss: (AlertDialog) -> Unit = {}
    ): AlertDialog? {
        if (activity.isFinishing || activity.isDestroyed) return null
        val binding = DialogAppSelectionBinding.inflate(activity.layoutInflater)
        lateinit var dialog: AlertDialog
        dialog = LauncherDialogBuilder(activity, transparentWindow = true) { shown ->
            freeformWidth?.let { width ->
                shown.window?.apply {
                    setGravity(Gravity.END or Gravity.CENTER_VERTICAL)
                    setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            }
        }.setView(binding.root).create()
        binding.dialogHeader.txtTitle.text = title
        binding.rvAppList.layoutManager = LinearLayoutManager(activity)
        binding.rvAppList.adapter = AppSelectionAdapter(options) { label, packageName ->
            if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@AppSelectionAdapter
            dialog.dismiss()
            onSelect(label, packageName)
        }
        dialog.setOnDismissListener {
            binding.rvAppList.adapter = null
            onDismiss(dialog)
        }
        return try {
            dialog.show()
            dialog
        } catch (_: WindowManager.BadTokenException) {
            binding.rvAppList.adapter = null
            null
        }
    }
}
