package com.ruben.launcherruby.ui.settings

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.TransitionDrawable
import android.util.Log
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.dashboardStyle
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.WeakHashMap
import java.lang.ref.WeakReference

internal const val THEME_FADE_DURATION_MS = 300

internal fun themeTransitionsEnabled(prefs: ProfilePrefsManager): Boolean =
    MotionSettingsManager.config(prefs).transitions && ValueAnimator.areAnimatorsEnabled()

internal data class PreviewPreferences(
    val theme: String,
    val activeDashboard: String,
    val stylesByDashboard: Map<String, String>,
    val cardMapEnabled: Boolean
)

internal data class PreviewSpec(
    val theme: String,
    val dashboard: String,
    val style: String,
    val showCardMap: Boolean = false
) {
    val assetPath: String
        get() = "dashboard-previews/${theme.lowercase(Locale.ROOT).replace(' ', '_')}/${dashboard}_${style}.webp"

    val description: String
        get() = "$dashboard · $theme · ${
            when (style) {
                "minimal" -> "Minimalista"
                "enhanced" -> "Estilizado"
                else -> "Normal"
            }
        }${if (showCardMap) " · mapa de ejemplo" else ""} · Ejemplo"
}

/** Only the visible tab owns decoded examples; cached tabs retain no bitmaps or collectors. */
internal class SettingsDashboardPreviews(
    private val activity: AppCompatActivity,
    private val prefs: ProfilePrefsManager
) {
    private val selection = MutableStateFlow(readPreferences())
    private val boundListeners = WeakHashMap<View, WeakReference<ManagedAttachListener>>()

    fun refresh() {
        selection.value = readPreferences()
    }

    fun bind(root: View, targets: Map<ImageView, String?>) {
        boundListeners.remove(root)?.get()?.let { previous ->
            root.removeOnAttachStateChangeListener(previous)
            previous.detach()
        }
        val listener = ManagedAttachListener(targets)
        boundListeners[root] = WeakReference(listener)
        root.addOnAttachStateChangeListener(listener)
        if (root.isAttachedToWindow) listener.onViewAttachedToWindow(root)
    }

    private inner class ManagedAttachListener(
        private val targets: Map<ImageView, String?>
    ) : View.OnAttachStateChangeListener {
        private var job: Job? = null

        override fun onViewAttachedToWindow(view: View) {
            job?.cancel()
            // Publish ownership before lifecycle callbacks can run inline on Main.
            val next = activity.lifecycleScope.launch(start = CoroutineStart.LAZY) {
                show(targets) { it === job }
            }
            job = next
            next.start()
        }

        override fun onViewDetachedFromWindow(view: View) {
            detach()
        }

        fun detach() {
            job?.cancel()
            job = null
            targets.keys.forEach { it.setImageDrawable(null) }
        }
    }

    private suspend fun show(targets: Map<ImageView, String?>, ownsTargets: (Job) -> Boolean) {
        val owner = currentCoroutineContext().job
        activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            refresh()
            var lastSpecs = emptyMap<ImageView, PreviewSpec>()
            try {
                selection.map { prefsState ->
                    targets.mapValues { (_, fixedDashboard) ->
                        val dashboard = fixedDashboard ?: prefsState.activeDashboard
                        PreviewSpec(
                            theme = prefsState.theme,
                            dashboard = dashboard,
                            style = prefsState.stylesByDashboard[dashboard] ?: "standard",
                            showCardMap = dashboard == "card" && prefsState.cardMapEnabled
                        )
                    }
                }.distinctUntilChanged().collectLatest { desired ->
                    val changed = desired.filter { (view, spec) ->
                        lastSpecs[view] != spec || view.drawable == null
                    }
                    if (changed.isEmpty()) return@collectLatest

                    val decoded = decodePreviews(changed, targets)
                    val transitions = mutableListOf<Pair<ImageView, TransitionDrawable>>()
                    val updatedSpecs = lastSpecs.toMutableMap()
                    try {
                        for ((view, spec, bitmap) in decoded) {
                            val drawable = bitmap?.let { BitmapDrawable(view.resources, it) }
                            val previous = (view.drawable as? TransitionDrawable)?.getDrawable(1) ?: view.drawable
                            val transition = if (previous != null && drawable != null && themeTransitionsEnabled(prefs)) {
                                TransitionDrawable(arrayOf(previous, drawable)).apply {
                                    isCrossFadeEnabled = true
                                    startTransition(THEME_FADE_DURATION_MS)
                                }
                            } else null
                            view.setImageDrawable(transition ?: drawable)
                            if (drawable == null) updatedSpecs.remove(view) else updatedSpecs[view] = spec
                            view.contentDescription = if (drawable == null) null else spec.description
                            if (transition != null) transitions.add(view to transition)
                        }
                        lastSpecs = updatedSpecs
                        if (transitions.isNotEmpty()) delay(THEME_FADE_DURATION_MS.toLong())
                    } finally {
                        for ((view, transition) in transitions) {
                            if (view.drawable === transition) view.setImageDrawable(transition.getDrawable(1))
                        }
                    }
                }
            } finally {
                if (ownsTargets(owner)) targets.keys.forEach { it.setImageDrawable(null) }
            }
        }
    }

    private data class PreviewCacheKey(val spec: PreviewSpec, val fullSize: Boolean)

    private data class DecodedPreview(
        val view: ImageView,
        val spec: PreviewSpec,
        val bitmap: Bitmap?
    )

    private suspend fun decodePreviews(
        changed: Map<ImageView, PreviewSpec>,
        targets: Map<ImageView, String?>
    ): List<DecodedPreview> {
        val cached = mutableListOf<DecodedPreview>()
        val misses = mutableListOf<Triple<ImageView, PreviewSpec, PreviewCacheKey>>()
        for ((view, spec) in changed) {
            val key = PreviewCacheKey(spec, fullSize = targets[view] == null)
            val hit = previewCache.get(key)
            if (hit != null) {
                cached += DecodedPreview(view, spec, hit)
            } else {
                misses += Triple(view, spec, key)
            }
        }
        if (misses.isEmpty()) return cached
        val appContext = activity.applicationContext
        val loaded = coroutineScope {
            misses.map { (view, spec, key) ->
                async(DispatcherProvider.artwork) {
                    val bitmap = try {
                        val options = BitmapFactory.Options().apply {
                            inScaled = false
                            inSampleSize = if (key.fullSize) 1 else 2
                        }
                        val base = appContext.assets.open(spec.assetPath).use {
                            BitmapFactory.decodeStream(it, null, options)
                        } ?: throw IOException("Invalid dashboard preview: ${spec.assetPath}")
                        val composed = if (spec.showCardMap) composeCardMapPreview(appContext, base) else base
                        try {
                            currentCoroutineContext().ensureActive()
                            previewCache.put(key, composed)
                            composed
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            composed.recycle()
                            throw cancelled
                        }
                    } catch (error: IOException) {
                        currentCoroutineContext().ensureActive()
                        Log.w("Settings", "Cannot load dashboard preview", error)
                        null
                    } catch (oom: OutOfMemoryError) {
                        Log.w("Settings", "Out of memory loading dashboard preview", oom)
                        null
                    }
                    DecodedPreview(view, spec, bitmap)
                }
            }.awaitAll()
        }
        return cached + loaded
    }

    private fun readPreferences(): PreviewPreferences {
        val dashboard = prefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
            .takeIf { it in DASHBOARDS } ?: "classic"
        return PreviewPreferences(
            theme = prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
                .takeIf { it in ThemeManager.themeNames } ?: "Dark",
            activeDashboard = dashboard,
            stylesByDashboard = DASHBOARDS.associateWith(prefs::dashboardStyle),
            cardMapEnabled = prefs.getBoolean(Prefs.Key.CARD_MAP_ENABLED, Prefs.Default.CARD_MAP_ENABLED)
        )
    }

    private fun composeCardMapPreview(context: android.content.Context, source: Bitmap): Bitmap {
        val mapDrawable = ContextCompat.getDrawable(context, com.ruben.launcherruby.R.drawable.dashboard_preview_map)
            ?.mutate() ?: return source
        val preview = try {
            source.copy(Bitmap.Config.ARGB_8888, true)
        } catch (_: OutOfMemoryError) {
            null
        } ?: return source
        val width = preview.width.toFloat()
        val height = preview.height.toFloat()
        val panel = RectF(
            width * MAP_PREVIEW_LEFT,
            height * MAP_PREVIEW_TOP,
            width * MAP_PREVIEW_RIGHT,
            height * MAP_PREVIEW_BOTTOM
        )
        val clip = Path().apply {
            addRoundRect(panel, width * MAP_PREVIEW_CORNER_FRACTION, width * MAP_PREVIEW_CORNER_FRACTION, Path.Direction.CW)
        }
        val canvas = Canvas(preview)
        canvas.save()
        canvas.clipPath(clip)
        mapDrawable.setBounds(panel.left.toInt(), panel.top.toInt(), panel.right.toInt(), panel.bottom.toInt())
        mapDrawable.draw(canvas)
        canvas.restore()
        source.recycle()
        return preview
    }

    internal companion object {
        const val MAX_CACHED_PREVIEW_KB = 12 * 1024
        private val previewCache = object : LruCache<PreviewCacheKey, Bitmap>(MAX_CACHED_PREVIEW_KB) {
            override fun sizeOf(key: PreviewCacheKey, value: Bitmap): Int =
                (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
        internal fun clearCache() = previewCache.evictAll()
        val DASHBOARDS = setOf("classic", "card", "performance")
        const val MAP_PREVIEW_LEFT = 0.005f
        const val MAP_PREVIEW_TOP = 0.008f
        const val MAP_PREVIEW_RIGHT = 0.595f
        const val MAP_PREVIEW_BOTTOM = 0.892f
        const val MAP_PREVIEW_CORNER_FRACTION = 0.018f
    }
}
