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
                selection.collectLatest { prefsState ->
                    val desired = targets.mapValues { (_, fixedDashboard) ->
                        val dashboard = fixedDashboard ?: prefsState.activeDashboard
                        PreviewSpec(
                            theme = prefsState.theme,
                            dashboard = dashboard,
                            style = prefsState.stylesByDashboard[dashboard] ?: "standard",
                            showCardMap = dashboard == "card" && prefsState.cardMapEnabled
                        )
                    }
                    val changed = desired.filter { (view, spec) ->
                        lastSpecs[view] != spec || view.drawable == null
                    }
                    if (changed.isEmpty()) return@collectLatest

                    val decoded = decodePreviews(changed, targets)
                    val settled = mutableListOf<Pair<ImageView, BitmapDrawable>>()
                    val updatedSpecs = lastSpecs.toMutableMap()
                    try {
                        for ((view, spec, bitmap) in decoded) {
                            if (bitmap == null) {
                                view.setImageDrawable(null)
                                updatedSpecs.remove(view)
                                continue
                            }
                            val drawable = BitmapDrawable(view.resources, bitmap)
                            val previous = (view.drawable as? TransitionDrawable)?.let {
                                it.getDrawable(it.numberOfLayers - 1)
                            } ?: view.drawable
                            val transition = if (previous != null && themeTransitionsEnabled(prefs)) {
                                TransitionDrawable(arrayOf(previous, drawable)).apply {
                                    isCrossFadeEnabled = true
                                    startTransition(THEME_FADE_DURATION_MS)
                                }
                            } else null
                            view.setImageDrawable(transition ?: drawable)
                            view.contentDescription = spec.description
                            updatedSpecs[view] = spec
                            if (transition != null) settled.add(view to drawable)
                        }
                        lastSpecs = updatedSpecs
                        if (settled.isNotEmpty()) {
                            delay(THEME_FADE_DURATION_MS.toLong())
                            for ((view, drawable) in settled) {
                                if (view.drawable is TransitionDrawable) view.setImageDrawable(drawable)
                            }
                        }
                    } finally {
                        for ((view, _, bitmap) in decoded) {
                            if (bitmap != null && !updatedSpecs.containsKey(view)) bitmap.recycle()
                        }
                    }
                }
            } finally {
                if (ownsTargets(owner)) targets.keys.forEach { it.setImageDrawable(null) }
            }
        }
    }

    private data class DecodedPreview(
        val view: ImageView,
        val spec: PreviewSpec,
        val bitmap: Bitmap?
    )

    private suspend fun decodePreviews(
        changed: Map<ImageView, PreviewSpec>,
        targets: Map<ImageView, String?>
    ): List<DecodedPreview> = coroutineScope {
        val pendingBitmaps = java.util.Collections.synchronizedList(mutableListOf<Bitmap>())
        var published = false
        try {
            val results = changed.entries.map { (view, spec) ->
                val fullSize = targets[view] == null
                async(DispatcherProvider.artwork) {
                    val bitmap = try {
                        val options = BitmapFactory.Options().apply {
                            inScaled = false
                            inSampleSize = if (fullSize) 1 else 2
                        }
                        val base = activity.assets.open(spec.assetPath).use {
                            BitmapFactory.decodeStream(it, null, options)
                        } ?: throw IOException("Invalid dashboard preview: ${spec.assetPath}")
                        if (spec.showCardMap) composeCardMapPreview(base) else base
                    } catch (error: IOException) {
                        currentCoroutineContext().ensureActive()
                        Log.w("Settings", "Cannot load dashboard preview", error)
                        null
                    }
                    bitmap?.let(pendingBitmaps::add)
                    DecodedPreview(view, spec, bitmap)
                }
            }.awaitAll()
            published = true
            results
        } finally {
            if (!published) {
                pendingBitmaps.forEach { if (!it.isRecycled) it.recycle() }
            }
        }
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

    private fun composeCardMapPreview(source: Bitmap): Bitmap {
        val mapDrawable = ContextCompat.getDrawable(activity, com.ruben.launcherruby.R.drawable.dashboard_preview_map)
            ?: return source
        val preview = source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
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

    private companion object {
        val DASHBOARDS = setOf("classic", "card", "performance")
        const val MAP_PREVIEW_LEFT = 0.005f
        const val MAP_PREVIEW_TOP = 0.008f
        const val MAP_PREVIEW_RIGHT = 0.595f
        const val MAP_PREVIEW_BOTTOM = 0.892f
        const val MAP_PREVIEW_CORNER_FRACTION = 0.018f
    }
}
