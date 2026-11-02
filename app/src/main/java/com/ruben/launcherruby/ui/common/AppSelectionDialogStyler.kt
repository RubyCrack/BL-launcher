package com.ruben.launcherruby.ui.common

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding

object AppSelectionDialogStyler {

    fun apply(binding: DialogAppSelectionBinding) {
        binding.root.setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(binding.root.context, com.ruben.launcherruby.R.color.dialog_surface))
        binding.root.strokeColor = androidx.core.content.ContextCompat.getColor(binding.root.context, com.ruben.launcherruby.R.color.dialog_outline)
        binding.dialogAnimatedBackground.visibility = android.view.View.GONE
        binding.dialogAnimatedBackground.pausarAnimador()
    }

    fun prepareWindow(window: Window?) {
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

}
