package com.ruben.launcherruby.ui.settings

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.TransitionDrawable
import android.util.Log
import android.widget.ImageView
import android.view.View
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale

internal const val THEME_FADE_DURATION_MS = 300

internal fun themeTransitionsEnabled(prefs: ProfilePrefsManager): Boolean =
    MotionSettingsManager.config(prefs).transitions && ValueAnimator.areAnimatorsEnabled()

internal data class DashboardPreviewSelection(
    val theme: String,
    val dashboard: String,
    val style: String,
    val cardMapEnabled: Boolean = false,
    val dashboardStyles: Map<String, String> = emptyMap()
) {
    val showCardMap: Boolean get() = dashboard == "card" && cardMapEnabled
    val assetPath: String get() = "dashboard-previews/${theme.lowercase(Locale.ROOT).replace(' ', '_')}/${dashboard}_${style}.webp"
    val description: String get() = "$dashboard · $theme · ${when (style) {
        "minimal" -> "Minimalista"
        "enhanced" -> "Estilizado"
        else -> "Normal"
    }}${if (showCardMap) " · mapa de ejemplo" else ""} · Ejemplo"
}

/** Only the visible tab owns decoded examples; cached tabs retain no bitmaps or collectors. */
internal class SettingsDashboardPreviews(
    private val activity: AppCompatActivity,
    private val prefs: ProfilePrefsManager
) {
    private val selection = MutableStateFlow(readSelection())

    fun refresh() { selection.value = readSelection() }

    fun bind(root: View, targets: Map<ImageView, String?>) {
        val listener = object : View.OnAttachStateChangeListener {
            private var job: Job? = null
            override fun onViewAttachedToWindow(view: View) {
                // Publish ownership before lifecycle callbacks can run inline on Main.
                val next = activity.lifecycleScope.launch(start = CoroutineStart.LAZY) {
                    show(targets) { it === job }
                }
                job = next
                next.start()
            }
            override fun onViewDetachedFromWindow(view: View) {
                job?.cancel()
                job = null
                targets.keys.forEach { it.setImageDrawable(null) }
            }
        }
        root.addOnAttachStateChangeListener(listener)
        if (root.isAttachedToWindow) listener.onViewAttachedToWindow(root)
    }

    private suspend fun show(targets: Map<ImageView, String?>, ownsTargets: (Job) -> Boolean) {
        val owner = currentCoroutineContext().job
        activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            refresh()
            try {
                selection.map { selected ->
                    targets.map { (view, dashboard) ->
                        val previewDashboard = dashboard ?: selected.dashboard
                        view to selected.copy(
                            dashboard = previewDashboard,
                            style = selected.dashboardStyles[previewDashboard] ?: selected.style
                        )
                    }
                }.distinctUntilChanged().collectLatest { requested ->
                    val decoded = ArrayList<Bitmap>(requested.size)
                    var published = false
                    try {
                        withContext(DispatcherProvider.artwork) {
                            for ((view, spec) in requested) {
                                ensureActive()
                                val options = BitmapFactory.Options().apply {
                                    inScaled = false
                                    inSampleSize = if (targets[view] == null) 1 else 2
                                }
                                val bitmap = activity.assets.open(spec.assetPath).use {
                                    BitmapFactory.decodeStream(it, null, options)
                                } ?: throw IOException("Invalid dashboard preview: ${spec.assetPath}")
                                decoded += if (spec.showCardMap) composeCardMapPreview(bitmap) else bitmap
                            }
                        }
                        val transitions = mutableListOf<Pair<ImageView, TransitionDrawable>>()
                        requested.forEachIndexed { index, (view, spec) ->
                            val bitmap = decoded[index]
                            val drawable = BitmapDrawable(view.resources, bitmap)
                            val previous = (view.drawable as? TransitionDrawable)?.let { it.getDrawable(it.numberOfLayers - 1) }
                                ?: view.drawable
                            view.setImageDrawable(if (previous != null && themeTransitionsEnabled(prefs)) {
                                TransitionDrawable(arrayOf(previous, drawable)).apply {
                                    isCrossFadeEnabled = true
                                    startTransition(THEME_FADE_DURATION_MS)
                                    transitions += view to this
                                }
                            } else drawable)
                            view.contentDescription = spec.description
                        }
                        published = true
                        if (transitions.isNotEmpty()) {
                            delay(THEME_FADE_DURATION_MS.toLong())
                            transitions.forEach { (view, transition) ->
                                if (view.drawable === transition) view.setImageDrawable(transition.getDrawable(1))
                            }
                        }
                    } catch (error: IOException) {
                        currentCoroutineContext().ensureActive()
                        Log.w("Settings", "Cannot load dashboard preview", error)
                        targets.keys.forEach { it.setImageDrawable(null) }
                    } finally {
                        if (!published) decoded.forEach(Bitmap::recycle)
                    }
                }
            } finally {
                if (ownsTargets(owner)) targets.keys.forEach { it.setImageDrawable(null) }
            }
        }
    }

    private fun readSelection(): DashboardPreviewSelection {
        val dashboard = prefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
            .takeIf { it in DASHBOARDS } ?: "classic"
        return DashboardPreviewSelection(
            prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
                .takeIf { it in ThemeManager.themeNames } ?: "Dark",
            dashboard,
            prefs.dashboardStyle(dashboard),
            prefs.getBoolean(Prefs.Key.CARD_MAP_ENABLED, Prefs.Default.CARD_MAP_ENABLED),
            DASHBOARDS.associateWith(prefs::dashboardStyle)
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
