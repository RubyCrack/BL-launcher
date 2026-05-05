package com.ruben.launcherruby

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Outline
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PKG_PAPA  = "com.android.launcher3"
        private const val PKG_RUBEN = "com.telenav.launcher"
    }

    private lateinit var prefs: SharedPreferences
    private var animando = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_LauncherRuby)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        prefs = getSharedPreferences(AdminActivity.PREFS, MODE_PRIVATE)

        // Lógica de re-entrada rápida (Botón HOME)
        if (intent?.hasCategory(Intent.CATEGORY_HOME) == true) {
            val sesion = prefs.getString(AdminActivity.KEY_SESION_ACTIVA, null)
            if (sesion != null) {
                lanzarLauncherDirecto(sesion)
                return
            }
        }

        setContentView(R.layout.activity_main)

        // Botón de Ajustes nativos del coche (¡Ya devuelto a su sitio!)
        findViewById<ImageView>(R.id.btnConfiguracion)?.setOnClickListener {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.error_generic), Toast.LENGTH_SHORT).show()
            }
        }

        configurarUI()
    }

    private fun configurarUI() {
        // Redondeo de los marcos (Solucionado el error de tipo de la línea 60)
        listOf(R.id.framePapa, R.id.frameRuben).forEach { id ->
            findViewById<View>(id)?.apply {
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setOval(0, 0, view.width, view.height)
                    }
                }
                clipToOutline = true
            }
        }

        cargarDatos()

        findViewById<View>(R.id.adminPerfiles)?.setOnClickListener {
            if (!animando) {
                startActivity(Intent(this, AdminActivity::class.java))
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }
        }

        findViewById<View>(R.id.btnPapa)?.setOnClickListener {
            if (!animando) animarSeleccion(it, R.id.btnRuben, R.id.glowPapa, PKG_PAPA)
        }

        findViewById<View>(R.id.btnRuben)?.setOnClickListener {
            if (!animando) animarSeleccion(it, R.id.btnPapa, R.id.glowRuben, PKG_RUBEN)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {}
        })

        ejecutarAnimacionEntrada()
    }

    private fun ejecutarAnimacionEntrada() {
        val views = listOfNotNull(
            findViewById<View>(R.id.titulo),
            findViewById<View>(R.id.reloj),
            findViewById<View>(R.id.fecha), // Añadida la fecha a la animación
            findViewById<View>(R.id.btnPapa),
            findViewById<View>(R.id.btnRuben),
            findViewById<View>(R.id.adminPerfiles)
        )

        views.forEachIndexed { index, view ->
            view.alpha = 0f
            view.translationY = 30f
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(700)
                .setStartDelay(index * 120L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun animarSeleccion(view: View, otroId: Int, glowId: Int, pkg: String) {
        animando = true
        val glow = findViewById<ImageView>(glowId)
        val otro = findViewById<View>(otroId)

        view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(100).withEndAction {
            glow?.animate()?.alpha(1f)?.scaleX(1.5f)?.scaleY(1.5f)?.setDuration(300)?.start()

            otro?.animate()?.alpha(0f)?.setDuration(400)?.start()
            findViewById<View>(R.id.titulo)?.animate()?.alpha(0f)?.setDuration(400)?.start()
            findViewById<View>(R.id.reloj)?.animate()?.alpha(0f)?.setDuration(400)?.start()
            findViewById<View>(R.id.fecha)?.animate()?.alpha(0f)?.setDuration(400)?.start()
            findViewById<View>(R.id.adminPerfiles)?.animate()?.alpha(0f)?.setDuration(400)?.start()

            val cx = resources.displayMetrics.widthPixels / 2f
            val cy = resources.displayMetrics.heightPixels / 2f
            val loc = IntArray(2).also { view.getLocationOnScreen(it) }

            view.animate()
                .translationX(cx - (loc[0] + view.width / 2f))
                .translationY(cy - (loc[1] + view.height / 2f))
                .scaleX(1.20f)
                .scaleY(1.20f)
                .setDuration(600)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction { ejecutarLanzamiento(pkg) }
                .start()
        }.start()
    }

    private fun cargarDatos() {
        findViewById<TextView>(R.id.txtNombrePapa)?.text = prefs.getString(AdminActivity.KEY_NOMBRE_PAPA, getString(R.string.nombre_papa_default))
        findViewById<TextView>(R.id.txtNombreRuben)?.text = prefs.getString(AdminActivity.KEY_NOMBRE_RUBEN, getString(R.string.nombre_ruben_default))

        val pathPapa = prefs.getString(AdminActivity.KEY_FOTO_PAPA, null)
        val pathRuben = prefs.getString(AdminActivity.KEY_FOTO_RUBEN, null)

        cargarFotoLocal(pathPapa, R.id.imgPerfilPapa)
        cargarFotoLocal(pathRuben, R.id.imgPerfilRuben)
    }

    private fun cargarFotoLocal(path: String?, imageViewId: Int) {
        if (!path.isNullOrEmpty()) {
            val file = File(path)
            if (file.exists()) {
                findViewById<ImageView>(imageViewId)?.setImageURI(Uri.fromFile(file))
            }
        }
    }

    private fun ejecutarLanzamiento(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            prefs.edit().putString(AdminActivity.KEY_SESION_ACTIVA, pkg).apply()
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            startActivity(intent)
            finish()
        } else {
            animando = false
            Toast.makeText(this, "${getString(R.string.error_launcher)} $pkg", Toast.LENGTH_LONG).show()
            recreate()
        }
    }

    private fun lanzarLauncherDirecto(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            startActivity(intent)
            finish()
        }
    }
}