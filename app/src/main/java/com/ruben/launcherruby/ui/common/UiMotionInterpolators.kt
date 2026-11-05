package com.ruben.launcherruby.ui.common

import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator

internal object UiMotionInterpolators {
    val automotive = PathInterpolator(0.2f, 0f, 0f, 1f)
    val decelerate = DecelerateInterpolator()
    val decelerateStrong = DecelerateInterpolator(1.5f)
}
