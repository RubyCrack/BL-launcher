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

        // 6 columnas suele quedar mejor en pantallas horizontales de coche
        binding.rvApps.layoutManager = GridLayoutManager(this, 6)

        // Botón de volver al launcher
        binding.btnCerrarApps.setOnClickListener {
            finish()
        }

        // Cargar apps en segundo plano para no congelar la pantalla
        cargarAppsAsincrono()
    }

    override fun onResume() {
        super.onResume()
        ThemeManager.applyTheme(prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME), binding.animatedBackground)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }

    private fun cargarAppsAsincrono() {
        binding.progressBarApps.visibility = View.VISIBLE
        binding.rvApps.visibility = View.GONE

        // Usamos Corrutinas vinculadas al ciclo de vida para evitar leaks
        lifecycleScope.launch(Dispatchers.IO) {
            val appsCargadas = obtenerAppsInstaladas()

            // Volvemos al hilo principal para pintar la UI
            withContext(Dispatchers.Main) {
                binding.progressBarApps.visibility = View.GONE
                binding.rvApps.visibility = View.VISIBLE
                binding.rvApps.adapter = AppsAdapter(appsCargadas) { app ->
                    val intent = packageManager.getLaunchIntentForPackage(app.packageName)
                    if (intent != null) startActivity(intent)
                }
            }
        }
    }

    private fun obtenerAppsInstaladas(): List<AppInfo> {
        val lista = mutableListOf<AppInfo>()
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(intent, 0)

        for (app in apps) {
            val label = app.loadLabel(packageManager).toString()
            val packageName = app.activityInfo.packageName
            val icon = app.loadIcon(packageManager)

            // Thread-safety: convertimos a BitmapDrawable en IO antes de pasar a la UI (Android 9)
            val iconSafe = if (icon is BitmapDrawable) {
                icon
            } else {
                val bitmap = Bitmap.createBitmap(icon.intrinsicWidth, icon.intrinsicHeight, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                icon.setBounds(0, 0, canvas.width, canvas.height)
                icon.draw(canvas)
                BitmapDrawable(resources, bitmap)
            }

            if (packageName != this.packageName) { // No mostramos nuestro propio launcher
                lista.add(AppInfo(label, packageName, iconSafe))
            }
        }
        return lista.sortedBy { it.label.lowercase() }
    }
}

// --- EL ADAPTADOR ---
class AppsAdapter(
    private val apps: List<AppInfo>,
    private val onClick: (AppInfo) -> Unit
) : RecyclerView.Adapter<AppsAdapter.AppViewHolder>() {

    class AppViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icono: ImageView = view.findViewById(R.id.imgAppIcon)
        val nombre: TextView = view.findViewById(R.id.txtAppName)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false)
        return AppViewHolder(view)
    }

    override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
        val app = apps[position]
        holder.nombre.text = app.label
        holder.icono.setImageDrawable(app.icon)

        // Animación suave al pulsar
        holder.itemView.setOnClickListener {
            it.animate().scaleX(0.9f).scaleY(0.9f).setDuration(100).withEndAction {
                it.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                onClick(app)
            }.start()
        }
    }

    override fun getItemCount() = apps.size
}