package com.ruben.launcherruby.ui.common

import android.graphics.Typeface

internal object UiTypography {
    private const val FONT_CONDENSED = "sans-serif-condensed"

    val condensedBold: Typeface = Typeface.create(FONT_CONDENSED, Typeface.BOLD)
    val condensedNormal: Typeface = Typeface.create(FONT_CONDENSED, Typeface.NORMAL)
}
