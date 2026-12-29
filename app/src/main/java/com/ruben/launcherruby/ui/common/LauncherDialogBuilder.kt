package com.ruben.launcherruby.ui.common

import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.ruben.launcherruby.R

/** Shared privacy-dialog presentation; AlertDialog still owns choices, callbacks and dismissal. */
class LauncherDialogBuilder(
    context: Context,
    private val transparentWindow: Boolean = false,
    private val afterShow: (AlertDialog) -> Unit = {}
) : AlertDialog.Builder(context, R.style.ThemeOverlay_BL_Dialog) {
    private var heading: CharSequence? = null

    override fun setTitle(title: CharSequence?): AlertDialog.Builder {
        heading = title
        return super.setTitle(title)
    }

    override fun setTitle(titleId: Int): AlertDialog.Builder = setTitle(context.getText(titleId))

    override fun create(): AlertDialog {
        heading?.let { title ->
            val header = LayoutInflater.from(context).inflate(R.layout.dialog_launcher_header, null)
            header.findViewById<TextView>(R.id.txtTitle).text = title
            super.setCustomTitle(header)
        }
        return super.create().also { dialog ->
            dialog.setOnShowListener {
                val metrics = context.resources.displayMetrics
                dialog.window?.apply {
                    if (transparentWindow) {
                        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                    } else {
                        setBackgroundDrawableResource(R.drawable.bg_legal_notice_dialog)
                    }
                    setLayout((metrics.widthPixels * 0.88f).toInt().coerceAtMost((720 * metrics.density).toInt()),
                        attributes.height)
                }
                if (heading != null) {
                    dialog.findViewById<ViewGroup>(androidx.appcompat.R.id.topPanel)?.setPadding(0, 0, 0, 0)
                }
                dialog.findViewById<TextView>(android.R.id.message)?.apply {
                    typeface = ResourcesCompat.getFont(context, R.font.inter)
                    setTextColor(ContextCompat.getColor(context, R.color.dialog_body))
                    textSize = 16f
                    setLineSpacing(3 * metrics.density, 1f)
                }
                val buttons = listOf(
                    dialog.getButton(DialogInterface.BUTTON_POSITIVE),
                    dialog.getButton(DialogInterface.BUTTON_NEGATIVE),
                    dialog.getButton(DialogInterface.BUTTON_NEUTRAL),
                    dialog.findViewById<Button>(R.id.btnAccept),
                    dialog.findViewById<Button>(R.id.btnCancel),
                    dialog.findViewById<Button>(R.id.legalNoticeAction)
                )
                buttons.filterNotNull().forEach { button ->
                    val primary = button === dialog.getButton(DialogInterface.BUTTON_POSITIVE) ||
                        button.id == R.id.btnAccept || button.id == R.id.legalNoticeAction
                    button.backgroundTintList = null
                    button.setBackgroundResource(if (primary) R.drawable.bg_legal_notice_action else R.drawable.bg_dialog_secondary_action)
                    button.setTextColor(ContextCompat.getColor(context, R.color.dialog_title))
                    button.typeface = Typeface.create(ResourcesCompat.getFont(context, R.font.inter),
                        if (primary) Typeface.BOLD else Typeface.NORMAL)
                    button.textSize = 16f
                    button.isAllCaps = false
                    button.minHeight = (56 * metrics.density).toInt()
                    (button.layoutParams as? ViewGroup.MarginLayoutParams)?.takeIf {
                        button.id == android.R.id.button1 || button.id == android.R.id.button2 || button.id == android.R.id.button3
                    }?.let { params ->
                        params.marginStart = (4 * metrics.density).toInt()
                        params.marginEnd = (4 * metrics.density).toInt()
                    }
                }
                afterShow(dialog)
            }
        }
    }
}
