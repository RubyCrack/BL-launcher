package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import kotlinx.coroutines.Job

internal class SettingsTabHostController(
    private val context: Context,
    private val profilePrefs: ProfilePrefsManager,
    private val styler: SettingsUiStyler,
    cacheCapacity: Int = DEFAULT_CACHE_CAPACITY
) {
    private val policy = SettingsTabCachePolicy(cacheCapacity)
    private val views = mutableMapOf<String, View>()
    private val hosts = mutableMapOf<String, View>()
    private val activeJobOwner = SettingsTabJobOwner()
    private var styledTheme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)

    fun show(
        container: FrameLayout,
        cacheKey: String,
        layoutRes: Int,
        onShow: (View) -> Job? = { null },
        init: (View) -> Unit
    ) {
        refreshThemeIfChanged()
        val view = views[cacheKey] ?: LayoutInflater.from(context)
            .inflate(layoutRes, container, false)
            .also {
                styler.applyCommonTabStyle(it)
                init(it)
                views[cacheKey] = it
            }

        policy.recordAccess(cacheKey)?.let(::evict)
        activeJobOwner.clear()
        val job = onShow(view)
        if (job != null) activeJobOwner.replace(job)
        // A parent may show a cached child from onShow; retain the visible parent after that touch.
        policy.recordAccess(cacheKey)?.let(::evict)
        val host = hosts[cacheKey] ?: createHost(view).also { hosts[cacheKey] = it }
        if (host.parent !== container) {
            (host.parent as? ViewGroup)?.removeView(host)
            container.removeAllViews()
            container.addView(host)
            animateEntry(host)
        }
        styler.applyLightThemeContrast(host)
        host.setTag(R.id.tag_settings_tab_style_owner, true)
    }

    fun refreshThemeIfChanged() {
        val theme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        if (theme == styledTheme) return
        if (styledTheme == LIGHT_THEME_NAME && theme != LIGHT_THEME_NAME) {
            hosts.values.forEach(::restoreManagedLightText)
        }
        hosts.values.forEach { host ->
            styler.applyLightThemeContrast(host)
            refreshSectionTabs(host)
        }
        styledTheme = theme
    }

    fun refreshSectionTabs(root: View) {
        if (root is TextView && root.tag == TAG_SECTION_TAB) {
            styler.applySectionTabState(root, root.isSelected)
            return
        }
        val group = root as? ViewGroup ?: return
        for (index in 0 until group.childCount) {
            refreshSectionTabs(group.getChildAt(index))
        }
    }

    private fun restoreManagedLightText(view: View) {
        val palette = SettingsPalettePolicy.forTheme(LIGHT_THEME_NAME) ?: return
        restoreManagedLightTextRecursive(view, palette, isRoot = true)
    }

    private fun restoreManagedLightTextRecursive(
        view: View,
        lightPalette: SettingsPalette,
        isRoot: Boolean
    ) {
        if (!isRoot && view.getTag(R.id.tag_settings_tab_style_owner) == true) return
        if (view is TextView && view.background == null) {
            val actual = view.currentTextColor
            if (matchesRgb(actual, lightPalette.textPrimary) || matchesRgb(actual, lightPalette.textSecondary)) {
                val restored = Color.argb(Color.alpha(actual), 255, 255, 255)
                view.setTextColor(restored)
                if (view.compoundDrawablesRelative.any { it != null }) {
                    view.compoundDrawableTintList = ColorStateList.valueOf(restored)
                }
            }
        } else if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                restoreManagedLightTextRecursive(view.getChildAt(index), lightPalette, isRoot = false)
            }
        }
    }

    private fun matchesRgb(first: Int, second: Int): Boolean =
        Color.red(first) == Color.red(second) &&
            Color.green(first) == Color.green(second) &&
            Color.blue(first) == Color.blue(second)

    fun invalidate(cacheKey: String) {
        policy.remove(cacheKey)
        evict(cacheKey)
    }

    fun cancelActiveJob() {
        activeJobOwner.clear()
    }

    fun clear() {
        activeJobOwner.clear()
        hosts.values.forEach(::detach)
        hosts.clear()
        views.clear()
        policy.clear()
    }

    private fun evict(cacheKey: String) {
        hosts.remove(cacheKey)?.let(::detach)
        views.remove(cacheKey)?.let(::detach)
    }

    private fun detach(view: View) {
        view.setTag(R.id.tag_settings_tab_style_owner, null)
        view.animate().cancel()
        (view.parent as? ViewGroup)?.removeView(view)
    }

    private fun createHost(content: View): View {
        if (content.isSelfScrollingTab()) {
            (content as? ScrollView)?.isFillViewport = true
            (content as? NestedScrollView)?.isFillViewport = true
            return content.apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                (this as? ViewGroup)?.clipToPadding = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                if (this is ScrollView || this is NestedScrollView) {
                    setPadding(paddingLeft, paddingTop, paddingRight, styler.dp(28))
                }
            }
        }

        return NestedScrollView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setPadding(0, 0, 0, styler.dp(28))
            (content.parent as? ViewGroup)?.removeView(content)
            addView(
                content,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
    }

    private fun animateEntry(host: View) {
        if (!MotionSettingsManager.config(profilePrefs).transitions || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            host.animate().cancel()
            host.alpha = 1f
            host.translationX = 0f
            return
        }
        host.alpha = 0f
        host.translationX = 80f
        host.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(300)
            .setInterpolator(com.ruben.launcherruby.ui.common.UiMotionInterpolators.decelerateStrong)
            .withLayer()
            .start()
    }

    private fun View.isSelfScrollingTab(): Boolean =
        this is ScrollView || this is NestedScrollView || containsRecyclerView()

    private fun View.containsRecyclerView(): Boolean {
        if (this is RecyclerView) return true
        val group = this as? ViewGroup ?: return false
        for (index in 0 until group.childCount) {
            if (group.getChildAt(index).containsRecyclerView()) return true
        }
        return false
    }

    private companion object {
        const val DEFAULT_CACHE_CAPACITY = 6
        const val LIGHT_THEME_NAME = "Light"
        const val TAG_SECTION_TAB = "settings_section_tab"
    }
}
