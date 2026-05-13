package com.ruben.launcherruby.activities

import android.content.Intent
import android.graphics.drawable.Drawable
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppInfo(
    val nombre: String,
    val paquete: String,
    val icono: Drawable
)

class AppsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ocultarBarrasSistema()

        // 6 columnas suele quedar mejor en pantallas horizontales de coche
        binding.rvApps.layoutManager = GridLayoutManager(this, 6)

        // Botón de volver al launcher
        binding.btnCerrarApps.setOnClickListener {
            finish()
        }

        // Cargar apps en segundo plano para no congelar la pantalla
        cargarAppsAsincrono()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ocultarBarrasSistema()
    }

    private fun cargarAppsAsincrono() {
        binding.progressBarApps.visibility = View.VISIBLE
        binding.rvApps.visibility = View.GONE

        // Usamos Corrutinas para trabajar en segundo plano
        CoroutineScope(Dispatchers.IO).launch {
            val appsCargadas = obtenerAppsInstaladas()

            // Volvemos al hilo principal para pintar la UI
            withContext(Dispatchers.Main) {
                binding.progressBarApps.visibility = View.GONE
                binding.rvApps.visibility = View.VISIBLE
                binding.rvApps.adapter = AppsAdapter(appsCargadas) { app ->
                    val intent = packageManager.getLaunchIntentForPackage(app.paquete)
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
            val nombre = app.loadLabel(packageManager).toString()
            val paquete = app.activityInfo.packageName
            val icono = app.loadIcon(packageManager)

            if (paquete != packageName) { // No mostramos nuestro propio launcher
                lista.add(AppInfo(nombre, paquete, icono))
            }
        }
        return lista.sortedBy { it.nombre.lowercase() }
    }

    @Suppress("DEPRECATION")
    private fun ocultarBarrasSistema() {
        window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                )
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
        holder.nombre.text = app.nombre
        holder.icono.setImageDrawable(app.icono)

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