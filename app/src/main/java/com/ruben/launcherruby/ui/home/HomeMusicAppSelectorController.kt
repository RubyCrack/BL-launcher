package com.ruben.launcherruby.ui.home

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.utils.DispatcherProvider
import com.ruben.launcherruby.utils.JancarAppCatalog
import com.ruben.launcherruby.utils.MusicManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class HomeMusicAppSelectorController(
    private val activity: Activity,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val musicManager: MusicManager
) {
    private data class MusicAppEntry(val label: String, val packageName: String, val icon: Drawable?)

    private var musicAppsCache: List<MusicAppEntry>? = null
    private var menuMusicaPopup: PopupWindow? = null

    fun openActiveOrSelector(anchor: View) {
        val packageName = musicManager.getPaqueteActivo()
        if (packageName == null || !JancarAppCatalog.launch(activity, packageName)) {
            showSelector(anchor)
        }
    }

    fun showSelector(anchor: View) {
        menuMusicaPopup?.dismiss()
        val parent = activity.window.decorView.findViewById<ViewGroup>(android.R.id.content)
        val view = activity.layoutInflater.inflate(R.layout.popup_musica, parent, false)
        val container = view.findViewById<LinearLayout>(R.id.menuContenedor)
        menuMusicaPopup = PopupWindow(view, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = POPUP_ELEVATION
            showAsDropDown(anchor, POPUP_OFFSET_X, POPUP_OFFSET_Y)
        }
        lifecycleScope.launch {
            val apps = withContext(DispatcherProvider.io) { getMusicApps() }
            if (activity.isFinishing || activity.isDestroyed || menuMusicaPopup?.isShowing != true) return@launch
            apps.forEach { app ->
                addMusicMenuEntry(container, app)
            }
        }
    }

    fun dismiss() {
        menuMusicaPopup?.dismiss()
        menuMusicaPopup = null
    }

    private fun addMusicMenuEntry(container: LinearLayout, app: MusicAppEntry) {
        val row = activity.layoutInflater.inflate(R.layout.item_menu_musica, container, false)
        app.icon?.let { row.findViewById<ImageView>(R.id.imgMenuApp).setImageDrawable(it) }
        row.findViewById<TextView>(R.id.txtMenuApp).text = app.label
        row.setOnClickListener {
            musicManager.seleccionarApp(app.packageName)
            menuMusicaPopup?.dismiss()
        }
        container.addView(row)
    }

    private fun getMusicApps(): List<MusicAppEntry> {
        val activePackage = musicManager.getPaqueteActivo()
        musicAppsCache?.takeIf { activePackage == null || it.any { app -> app.packageName == activePackage } }?.let {
            return it
        }

        val packages = mutableSetOf<String>()
        activity.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC), 0)
            .forEach { packages.add(it.activityInfo.packageName) }
        activity.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)
            .forEach { packages.add(it.activityInfo.packageName) }
        activePackage?.let { packages.add(it) }

        MUSIC_APP_FALLBACKS.forEach { pkg ->
            runCatching {
                activity.packageManager.getPackageInfo(pkg, 0)
                packages.add(pkg)
            }
        }

        return packages.asSequence()
            .filter { it != activity.packageName }
            .mapNotNull { pkg ->
                runCatching {
                    val info = activity.packageManager.getApplicationInfo(pkg, 0)
                    MusicAppEntry(
                        label = activity.packageManager.getApplicationLabel(info).toString(),
                        packageName = pkg,
                        icon = activity.packageManager.getApplicationIcon(info)
                    )
                }.getOrNull()
            }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
            .toList()
            .also { musicAppsCache = it }
    }

    private companion object {
        private const val POPUP_ELEVATION = 20f
        private const val POPUP_OFFSET_X = -200
        private const val POPUP_OFFSET_Y = 15

        private val MUSIC_APP_FALLBACKS = listOf(
            "com.spotify.music", "deezer.android.app", "fm.rockfm.radio", "com.google.android.music",
            "com.android.car.radio", "com.ivoox.app.android", "es.cope.android", "com.onda.android",
            "es.cadenaser.android", "com.mytuner.radio", "com.radio.fmradio", "com.jancar.radio",
            "com.xyauto.radio", "com.android.fmradio"
        )
    }
}
