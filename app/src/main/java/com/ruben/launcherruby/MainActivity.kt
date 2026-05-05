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
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.databinding.ActivityMainBinding
import java.io.File

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PKG_PAPA  = "com.android.launcher3"
        private const val PKG_RUBEN = "com.telenav.launcher"
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences
    private var animando = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_LauncherRuby)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        prefs = getSharedPreferences(AdminActivity.PREFS, MODE_PRIVATE)

        if (intent?.hasCategory(Intent.CATEGORY_HOME) == true) {
            val sesion = prefs.getString(AdminActivity.KEY_SESION_ACTIVA, null)
            if (sesion != null) {
                lanzarLauncherDirecto(sesion)
                return
            }
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnConfiguracion.setOnClickListener {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.error_generic), Toast.LENGTH_SHORT).show()
            }
        }

        configurarUI()
    }

    private fun configurarUI() {
        listOf(binding.framePapa, binding.frameRuben).forEach { vista ->
            vista.apply {
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setOval(0, 0, view.width, view.height)
                    }
                }
                clipToOutline = true
            }
        }

        cargarDatos()

        binding.adminPerfiles.setOnClickListener {
            if (!animando) {
                startActivity(Intent(this, AdminActivity::class.java))
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }
        }

        binding.btnPapa.setOnClickListener {
            if (!animando) animarSeleccion(it, binding.btnRuben, binding.glowPapa, PKG_PAPA)
        }

        binding.btnRuben.setOnClickListener {
            if (!animando) animarSeleccion(it, binding.btnPapa, binding.glowRuben, PKG_RUBEN)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {}
        })

        ejecutarAnimacionEntrada()
    }

    private fun ejecutarAnimacionEntrada() {
        val views = listOf(
            binding.titulo,
            binding.reloj,
            binding.fecha,
            binding.btnPapa,
            binding.btnRuben,
            binding.adminPerfiles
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

    private fun animarSeleccion(view: View, otroLayout: View, glow: ImageView, pkg: String) {
        animando = true

        val cx = resources.displayMetrics.widthPixels / 2f
        val cy = resources.displayMetrics.heightPixels / 2f
        val loc = IntArray(2).also { view.getLocationOnScreen(it) }
        val dx = cx - (loc[0] + view.width / 2f)
        val dy = cy - (loc[1] + view.height / 2f)

        // 1. Todo lo demás desaparece
        listOf(otroLayout, binding.titulo, binding.reloj,
            binding.fecha, binding.adminPerfiles).forEach {
            it.animate().alpha(0f).setDuration(250).start()
        }

        // 2. Glow aparece donde está el perfil y explota hacia fuera
        //    SIN translación — crece desde su posición natural
        glow.alpha = 0f
        glow.scaleX = 0.8f
        glow.scaleY = 0.8f
        glow.translationX = 0f
        glow.translationY = 0f
        glow.animate()
            .alpha(1f)
            .scaleX(1.0f).scaleY(1.0f)
            .setDuration(150)
            .withEndAction {
                // Explota y desaparece mientras el perfil viaja al centro
                glow.animate()
                    .alpha(0f)
                    .scaleX(2.0f).scaleY(2.0f)
                    .setDuration(500)
                    .start()
            }.start()

        // 3. Perfil: rebote y viaje al centro
        view.animate()
            .scaleX(0.92f).scaleY(0.92f)
            .setDuration(80)
            .withEndAction {
                view.animate()
                    .translationX(dx).translationY(dy)
                    .scaleX(1.15f).scaleY(1.15f)
                    .setDuration(400)
                    .setInterpolator(DecelerateInterpolator())
                    .withEndAction { ejecutarLanzamiento(pkg) }
                    .start()
            }.start()
    }

    // ── Resetear todo al volver ───────────────────────────────────────────────
    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return

        animando = false

        // Resetear glows
        listOf(binding.glowPapa, binding.glowRuben).forEach {
            it.apply {
                alpha = 0f
                scaleX = 0.5f; scaleY = 0.5f
                translationX = 0f; translationY = 0f
            }
        }

        // Resetear posición y escala de perfiles
        listOf(binding.btnPapa, binding.btnRuben).forEach {
            it.apply {
                translationX = 0f; translationY = 0f
                scaleX = 1f; scaleY = 1f
            }
        }

        // Restaurar visibilidad de todos los elementos
        listOf(
            binding.titulo, binding.reloj, binding.fecha,
            binding.btnPapa, binding.btnRuben, binding.adminPerfiles
        ).forEach { it.animate().alpha(1f).setDuration(300).start() }

        // Asegurar que el botón de configuración sea visible
        binding.btnConfiguracion.alpha = 1f

        cargarDatos()
    }

    private fun cargarDatos() {
        binding.txtNombrePapa.text = prefs.getString(
            AdminActivity.KEY_NOMBRE_PAPA, getString(R.string.nombre_papa_default))
        binding.txtNombreRuben.text = prefs.getString(
            AdminActivity.KEY_NOMBRE_RUBEN, getString(R.string.nombre_ruben_default))

        cargarFotoLocal(prefs.getString(AdminActivity.KEY_FOTO_PAPA, null), binding.imgPerfilPapa)
        cargarFotoLocal(prefs.getString(AdminActivity.KEY_FOTO_RUBEN, null), binding.imgPerfilRuben)
    }

    private fun cargarFotoLocal(path: String?, imageView: ImageView) {
        if (!path.isNullOrEmpty()) {
            val file = File(path)
            if (file.exists()) imageView.setImageURI(Uri.fromFile(file))
        }
    }

    private fun ejecutarLanzamiento(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            prefs.edit().putString(AdminActivity.KEY_SESION_ACTIVA, pkg).apply()
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            startActivity(intent)
            finish()
        } else {
            // CORREGIDO: sin recreate() — simplemente avisa y desbloquea
            animando = false
            Toast.makeText(
                this,
                "${getString(R.string.error_launcher)} $pkg",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun lanzarLauncherDirecto(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            startActivity(intent)
            finish()
        }
    }
}