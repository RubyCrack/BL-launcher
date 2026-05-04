package com.ruben.launcherruby

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewOutlineProvider
import android.graphics.Outline
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PKG_PAPA  = "com.android.launcher3"
        private const val PKG_RUBEN = "com.telenav.launcher"
        private const val KEY_SESION_ACTIVA = "sesion_activa"
    }

    private var animando = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 1. Lógica de Sesión con retraso de 2 segundos
        val prefs = getSharedPreferences(AdminActivity.PREFS, MODE_PRIVATE)
        val sesionIniciada = prefs.getString(KEY_SESION_ACTIVA, null)

        if (sesionIniciada != null) {
            Handler(Looper.getMainLooper()).postDelayed({
                // Comprobamos si el usuario NO ha entrado en Admin (que borraría la sesión)
                val sesionTodaviaActiva = prefs.getString(KEY_SESION_ACTIVA, null)
                if (sesionTodaviaActiva != null) {
                    lanzarLauncher(sesionTodaviaActiva)
                }
            }, 2000) // Margen de 2 segundos para dar tiempo a pulsar "Admin"
        }

        // 2. Configuración de la interfaz
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        // Ajuste de esferas (Limpiado para evitar avisos de Redundant Qualifier)
        listOf(
            findViewById<View>(R.id.framePapa),
            findViewById<View>(R.id.frameRuben)
        ).forEach { frame ->
            frame.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            frame.clipToOutline = true
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { }
        })

        // Ocultar elementos para la animación
        listOf<View>(
            findViewById(R.id.titulo),
            findViewById(R.id.reloj),
            findViewById(R.id.btnPapa),
            findViewById(R.id.btnRuben),
            findViewById(R.id.adminPerfiles)
        ).forEach { it.alpha = 0f }

        animarEntrada()
        cargarDatosPerfiles()

        // Configuración de botones
        findViewById<LinearLayout>(R.id.btnPapa).setOnClickListener {
            if (!animando) animarSeleccion(
                seleccionado = findViewById(R.id.btnPapa),
                otro         = findViewById(R.id.btnRuben),
                glow         = findViewById(R.id.glowPapa),
                packageName  = PKG_PAPA
            )
        }

        findViewById<LinearLayout>(R.id.btnRuben).setOnClickListener {
            if (!animando) animarSeleccion(
                seleccionado = findViewById(R.id.btnRuben),
                otro         = findViewById(R.id.btnPapa),
                glow         = findViewById(R.id.glowRuben),
                packageName  = PKG_RUBEN
            )
        }

        findViewById<TextView>(R.id.adminPerfiles).setOnClickListener {
            if (!animando) {
                // Si entramos en Admin, es buena idea parar el auto-lanzamiento
                // El código de AdminActivity ya se encarga de borrar la sesión al guardar/volver
                startActivity(Intent(this, AdminActivity::class.java))
            }
        }
    }

    private fun animarEntrada() {
        val duracion = 400L
        val delay    = 150L
        findViewById<View>(R.id.titulo).animate().alpha(1f).setDuration(duracion).start()
        findViewById<View>(R.id.reloj).animate().alpha(1f).setDuration(duracion).setStartDelay(delay).start()
        findViewById<View>(R.id.btnPapa).animate().alpha(1f).translationYBy(-20f).setDuration(duracion).setStartDelay(delay * 2).start()
        findViewById<View>(R.id.btnRuben).animate().alpha(1f).translationYBy(-20f).setDuration(duracion).setStartDelay(delay * 2).start()
        findViewById<View>(R.id.adminPerfiles).animate().alpha(1f).setDuration(duracion).setStartDelay(delay * 3).start()
    }

    private fun animarSeleccion(seleccionado: LinearLayout, otro: LinearLayout, glow: ImageView, packageName: String) {
        animando = true
        otro.animate().alpha(0f).setDuration(300).start()
        findViewById<View>(R.id.titulo).animate().alpha(0f).setDuration(300).start()
        findViewById<View>(R.id.reloj).animate().alpha(0f).setDuration(300).start()
        findViewById<View>(R.id.adminPerfiles).animate().alpha(0f).setDuration(300).start()

        val screenCenterX = resources.displayMetrics.widthPixels / 2f
        val screenCenterY = resources.displayMetrics.heightPixels / 2f
        val location = IntArray(2).apply { seleccionado.getLocationOnScreen(this) }
        val dx = screenCenterX - (location[0] + seleccionado.width / 2f)
        val dy = screenCenterY - (location[1] + seleccionado.height / 2f)

        glow.animate().alpha(1f).scaleX(1.2f).scaleY(1.2f).setDuration(200).withEndAction {
            glow.animate().alpha(0f).scaleX(3.5f).scaleY(3.5f).setDuration(500).start()
        }.start()

        seleccionado.animate().translationX(dx).translationY(dy).scaleX(1.3f).scaleY(1.3f).setDuration(450).withEndAction {
            Handler(Looper.getMainLooper()).postDelayed({ lanzarLauncher(packageName) }, 150)
        }.start()
    }

    override fun onResume() {
        super.onResume()
        animando = false
        listOf<View>(findViewById(R.id.titulo), findViewById(R.id.reloj), findViewById(R.id.btnPapa), findViewById(R.id.btnRuben), findViewById(R.id.adminPerfiles))
            .forEach { it.animate().alpha(1f).setDuration(300).start() }

        findViewById<View>(R.id.btnPapa).apply { translationX = 0f; translationY = 0f; scaleX = 1f; scaleY = 1f }
        findViewById<View>(R.id.btnRuben).apply { translationX = 0f; translationY = 0f; scaleX = 1f; scaleY = 1f }
        cargarDatosPerfiles()
    }

    private fun cargarDatosPerfiles() {
        val prefs = getSharedPreferences(AdminActivity.PREFS, MODE_PRIVATE)
        findViewById<TextView>(R.id.txtNombrePapa).text = prefs.getString(AdminActivity.KEY_NOMBRE_PAPA, "PERFIL 1")
        findViewById<TextView>(R.id.txtNombreRuben).text = prefs.getString(AdminActivity.KEY_NOMBRE_RUBEN, "PERFIL 2")

        val fotoPapa = prefs.getString(AdminActivity.KEY_FOTO_PAPA, null)
        val fotoRuben = prefs.getString(AdminActivity.KEY_FOTO_RUBEN, null)

        if (fotoPapa != null) try { findViewById<ImageView>(R.id.imgPerfilPapa).setImageURI(Uri.parse(fotoPapa)) } catch (e: Exception) {}
        if (fotoRuben != null) try { findViewById<ImageView>(R.id.imgPerfilRuben).setImageURI(Uri.parse(fotoRuben)) } catch (e: Exception) {}
    }

    private fun lanzarLauncher(packageName: String) {
        try {
            val prefs = getSharedPreferences(AdminActivity.PREFS, MODE_PRIVATE)
            prefs.edit().putString(KEY_SESION_ACTIVA, packageName).apply()
            val intent = packageManager.getLaunchIntentForPackage(packageName)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                startActivity(intent)
                finish()
            }
        } catch (e: Exception) {
            animando = false
            Toast.makeText(this, "Error: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }
}