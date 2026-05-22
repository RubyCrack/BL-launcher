package com.ruben.launcherruby.activities

import android.content.Intent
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

        binding.rvApps.apply {
            layoutManager = GridLayoutManager(this@AppsActivity, 5)
            setHasFixedSize(true)
            // FIX: reducido de 20 a 10 — con 5 columnas y pantalla de coche
            // hay ~3-4 filas visibles, 10 vistas cacheadas es más que suficiente
            // y evita consumo de memoria innecesario en la GE8300.
            setItemViewCacheSize(10)
        }

        binding.btnCerrarApps.setOnClickListener { finish() }

        cargarAppsAsincrono(binding.rvApps)
    }

    override fun onResume() {
        super.onResume()
        ThemeManager.applyTheme(
            prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME),
            binding.animatedBackground
        )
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

            // FIX rendimiento: se elimina la conversión manual a Bitmap (Canvas + BitmapDrawable).
            // En el Cortex-A53 crear un Bitmap + Canvas por cada icono es lo más costoso
            // de esta función. El Drawable original funciona perfectamente en ImageView
            // sin necesidad de rasterizarlo a mano.
            val icon = resolveInfo.loadIcon(packageManager)

            AppInfo(label, packageName, icon)
        }.sortedBy { it.label.lowercase() }
    }

    // ── Adapter interno ───────────────────────────────────────────────────

    private inner class AppsAdapter(
        private val apps: List<AppInfo>,
        private val onAppClick: (AppInfo) -> Unit
    ) : RecyclerView.Adapter<AppsAdapter.ViewHolder>() {

        inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val icon: ImageView = itemView.findViewById(R.id.imgAppIcon)
            val name: TextView  = itemView.findViewById(R.id.txtAppName)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_app, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val app = apps[position]
            holder.icon.setImageDrawable(app.icon)
            holder.name.text = app.label
            holder.itemView.setOnClickListener { onAppClick(app) }
        }

        override fun getItemCount() = apps.size
    }
}