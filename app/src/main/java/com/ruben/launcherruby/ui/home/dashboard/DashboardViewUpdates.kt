package com.ruben.launcherruby.ui.home.dashboard

import android.text.TextUtils
import android.view.View
import android.widget.TextView

/** Compare the displayed value, so sweep/theme changes do not invalidate a parallel cache. */
internal fun TextView.setTextIfChanged(value: CharSequence) {
    if (!TextUtils.equals(text, value)) text = value
}

internal fun TextView.setTextColorIfChanged(color: Int) {
    if (currentTextColor != color) setTextColor(color)
}

internal fun View.setAlphaIfChanged(value: Float) {
    if (alpha != value) alpha = value
}
