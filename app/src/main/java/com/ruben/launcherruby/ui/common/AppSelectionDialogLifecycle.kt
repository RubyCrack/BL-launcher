package com.ruben.launcherruby.ui.common

import androidx.appcompat.app.AlertDialog
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding

internal fun AlertDialog.onAppSelectionDismissed(
    binding: DialogAppSelectionBinding,
    onDismiss: () -> Unit
) {
    setOnDismissListener {
        binding.rvAppList.adapter = null
        onDismiss()
    }
}
