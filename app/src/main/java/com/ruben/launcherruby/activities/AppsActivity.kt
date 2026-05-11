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

// --- 1. LA FICHA (Para que no de error de Unresolved Reference) ---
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

        // Configuramos la cuadrícula (5 columnas para que quepan muchas apps)
        binding.rvApps.layoutManager = GridLayoutManager(this, 5)

        val appsCargadas = obtenerAppsInstaladas()

        binding.rvApps.adapter = AppsAdapter(appsCargadas) { app ->
            val intent = packageManager.getLaunchIntentForPackage(app.paquete)
            if (intent != null) startActivity(intent)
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

            if (paquete != packageName) {
                lista.add(AppInfo(nombre, paquete, icono))
            }
        }
        return lista.sortedBy { it.nombre.lowercase() }
    }
}

// --- 2. EL ADAPTADOR (El que dibuja los iconos) ---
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
        holder.itemView.setOnClickListener { onClick(app) }
    }

    override fun getItemCount() = apps.size
}