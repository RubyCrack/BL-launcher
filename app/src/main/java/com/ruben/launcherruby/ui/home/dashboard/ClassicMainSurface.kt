package com.ruben.launcherruby.ui.home.dashboard

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import com.ruben.launcherruby.R

/** Share the header with the music card when two rows of controls would not fit below it. */
class ClassicMainSurface(context: Context, attrs: AttributeSet?) : ConstraintLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val music = getViewById(R.id.classicMusicCard) ?: return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val clock = getViewById(R.id.txtClockMap) ?: return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val card = music.layoutParams as LayoutParams
        val header = clock.layoutParams as LayoutParams
        val height = View.MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
        // Minimal places music below the instruments and owns its own constraints.
        val standard = card.bottomToTop == R.id.classicTopBottom
        // At 420dp the upper 51% leaves 142dp after the header, margins and panel padding.
        val compact = standard && View.MeasureSpec.getMode(heightMeasureSpec) != View.MeasureSpec.UNSPECIFIED &&
            height < 420 * resources.displayMetrics.density
        val clockStart = if (compact) R.id.classicVerticalSplit else LayoutParams.PARENT_ID
        if (header.startToStart != clockStart) {
            header.startToStart = clockStart
            header.endToStart = if (compact) R.id.txtThermalWarningGlobal else LayoutParams.UNSET
            header.endToEnd = if (compact) LayoutParams.UNSET else LayoutParams.PARENT_ID
            clock.layoutParams = header
        }
        val top = if (compact) LayoutParams.PARENT_ID else LayoutParams.UNSET
        if (standard && card.topToTop != top) {
            card.topToTop = top
            card.topToBottom = if (compact) LayoutParams.UNSET else R.id.txtClockMap
            music.layoutParams = card
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
