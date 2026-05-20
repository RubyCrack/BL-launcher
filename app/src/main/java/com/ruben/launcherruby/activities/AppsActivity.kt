package com.ruben.launcherruby.activities

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityAppsBinding
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.utils.Prefs
import com.ruben.launcherruby.utils.ThemeManager
import com.ruben.launcherruby.utils.ocultarBarrasSistema
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppsBinding
    private val prefs by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.ocultarBarrasSistema()

        val recyclerView = findViewById<RecyclerView>(R.id.rvApps)

        recyclerView.apply {
            // Bajamos a 5 columnas para que los iconos grandes quepan perfectos
            layoutManager = GridLayoutManager(this@AppsActivity, 5)
            setHasFixedSize(true)
            setItemViewCacheSize(20)
        }

        binding.btnCerrarApps.setOnClickListener { finish() }

        cargarAppsAsincrono(recyclerView)
    }

    override fun onResume() {
        super.onResume()
        ThemeManager.applyTheme(prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME), binding.animatedBackground)
    }

    private fun cargarAppsAsincrono(recyclerView: RecyclerView) {
        binding.progressBarApps.visibility = View.VISIBLE
        binding.rvApps.visibility = View.GONE

        lifecycleScope.launch(Dispatchers.Default) {
            val appsCargadas = obtenerAppsInstaladas()

            withContext(Dispatchers.Main) {
                if (!isFinishing && !isDestroyed) {
                    binding.progressBarApps.visibility = View.GONE
                    binding.rvApps.visibility = View.VISIBLE
                    recyclerView.adapter = AppsAdapter(appsCargadas) { app ->
                        packageManager.getLaunchIntentForPackage(app.packageName)?.let {
                            startActivity(it)
                        }
                    }
                }
            }
        }
    }

    private fun obtenerAppsInstaladas(): List<AppInfo> {
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(intent, 0)

        return apps.mapNotNull { resolveInfo ->
            val packageName = resolveInfo.activityInfo.packageName
            if (packageName == this.packageName) return@mapNotNull null

            val label = resolveInfo.loadLabel(packageManager).toString()
            val icon = resolveInfo.loadIcon(packageManager)

            val bitmap = Bitmap.createBitmap(
                icon.intrinsicWidth.coerceAtLeast(1),
                icon.intrinsicHeight.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888
            )
            val canvas = Canvas(bitmap)
            icon.setBounds(0, 0, canvas.width, canvas.height)
            icon.draw(canvas)

            AppInfo(label, packageName, BitmapDrawable(resources, bitmap))
        }.sortedBy { it.label.lowercase() }
    }
}