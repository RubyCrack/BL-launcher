package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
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
    private val cacheCapacity: Int = DEFAULT_CACHE_CAPACITY
) {
    private data class CachedTab(val content: View, val host: View, var styledTheme: String? = null)
    private data class CachedSection(val binding: Any, val root: View, var styledTheme: String? = null)

    private val tabs = object : LinkedHashMap<String, CachedTab>(cacheCapacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedTab>): Boolean {
            if (size <= cacheCapacity) return false
            evictEntry(eldest.value)
            return true
        }
    }
    private val sections = mutableMapOf<String, CachedSection>()
    private val activeJobOwner = SettingsTabJobOwner()
    private var jobGeneration = 0L
    private var styledTheme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)

    init {
        require(cacheCapacity > 0) { "capacity must be positive" }
    }

    fun show(
        container: FrameLayout,
        cacheKey: String,
        layoutRes: Int,
        onShow: (View) -> Job? = { null },
        init: (View) -> Unit
    ) {
        refreshThemeIfChanged()
        touchAncestorTabs(container)
        val entry = tabs[cacheKey] ?: LayoutInflater.from(context)
            .inflate(layoutRes, container, false)
            .let { view ->
                styler.applyCommonTabStyle(view)
                init(view)
                CachedTab(view, createHost(view))
            }
            .also { tabs[cacheKey] = it }

        activeJobOwner.clear()
        val generationBeforeShow = jobGeneration
        val job = onShow(entry.content)
        if (job != null) {
            if (jobGeneration == generationBeforeShow) {
                jobGeneration++
                activeJobOwner.replace(job)
            } else {
                job.cancel()
            }
        }
        // A parent may show a cached child from onShow; retain the visible parent after that touch.
        tabs[cacheKey] = entry
        val host = entry.host
        if (host.parent !== container) {
            val shouldAnimate = container.childCount > 0 && container.isAttachedToWindow
            (host.parent as? ViewGroup)?.removeView(host)
            container.removeAllViews()
            container.addView(host)
            if (shouldAnimate) {
                animateEntry(host)
            } else {
                host.animate().cancel()
                host.alpha = 1f
                host.translationX = 0f
            }
        } else if (!host.isAttachedToWindow) {
            host.animate().cancel()
            host.alpha = 1f
            host.translationX = 0f
        }
        if (entry.styledTheme != styledTheme) {
            styler.applyLightThemeContrast(host)
            entry.styledTheme = styledTheme
        }
        host.setTag(R.id.tag_settings_tab_style_owner, true)
    }

    internal fun <B : Any> showSection(
        container: FrameLayout,
        key: String,
        inflate: (LayoutInflater, ViewGroup) -> B,
        rootOf: (B) -> View,
        bindOnce: (B) -> Unit = {},
        select: (B) -> Unit
    ): B {
        refreshThemeIfChanged()
        val entry = sections[key] ?: inflate(LayoutInflater.from(context), container).let { binding ->
            bindOnce(binding)
            CachedSection(binding, rootOf(binding)).also { sections[key] = it }
        }
        @Suppress("UNCHECKED_CAST")
        val binding = entry.binding as B
        // Select before attaching so top-level section switches never trigger nested tab entry animations.
        select(binding)
        if (entry.root.parent !== container) {
            (entry.root.parent as? ViewGroup)?.removeView(entry.root)
            container.removeAllViews()
            container.addView(entry.root)
        }
        if (entry.styledTheme != styledTheme) {
            styler.applyLightThemeContrast(entry.root)
            entry.styledTheme = styledTheme
        }
        return binding
    }

    internal fun cachedSection(key: String): Any? = sections[key]?.binding

    fun refreshThemeIfChanged() {
        val theme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        if (theme == styledTheme) return
        tabs.values.forEach { entry ->
            styler.applyLightThemeContrast(entry.host)
            entry.styledTheme = theme
        }
        sections.values.forEach { entry ->
            styler.applyLightThemeContrast(entry.root)
            entry.styledTheme = theme
        }
        styledTheme = theme
    }

    fun invalidate(cacheKey: String) {
        tabs.remove(cacheKey)?.let(::evictEntry)
    }

    fun cancelActiveJob() {
        jobGeneration++
        activeJobOwner.clear()
    }

    fun clear() {
        jobGeneration++
        activeJobOwner.clear()
        tabs.values.forEach(::evictEntry)
        tabs.clear()
        sections.values.forEach { detach(it.root) }
        sections.clear()
    }

    private fun touchAncestorTabs(container: FrameLayout) {
        var ancestor: View? = container
        while (ancestor != null) {
            val ancestorKey = tabs.entries.firstOrNull { it.value.host === ancestor }?.key
            if (ancestorKey != null) tabs[ancestorKey]
            ancestor = ancestor.parent as? View
        }
    }

    private fun evictEntry(entry: CachedTab) {
        detach(entry.host)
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
        host.animate().cancel()
        if (!MotionSettingsManager.config(profilePrefs).transitions || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            host.alpha = 1f
            host.translationX = 0f
            return
        }
        host.alpha = 0f
        host.translationX = 18f
        host.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(160)
            .setInterpolator(com.ruben.launcherruby.ui.common.UiMotionInterpolators.decelerateStrong)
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
        const val DEFAULT_CACHE_CAPACITY = 10
    }
}
