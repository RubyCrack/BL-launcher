package com.ruben.launcherruby.features.maps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlin.math.roundToInt
import android.os.Handler
import android.os.Process
import android.os.Looper
import android.util.Log
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.MapStyleOptions
import com.ruben.launcherruby.R
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal class MapAssetLoader(
    private val descriptorFactory: (Bitmap) -> BitmapDescriptor = BitmapDescriptorFactory::fromBitmap
) {
    companion object {
        private const val TAG = "MapAssetLoader"
        private const val COCHE_ALTO_PX = 80
    }

    private val gate = MapAssetLoadGate()
    private val released = AtomicBoolean(false)

    // Caché en memoria protegida por el hilo principal
    private var cachedOptions: MapStyleOptions? = null
    private data class CarIcon(val bitmap: Bitmap, val descriptor: BitmapDescriptor)
    private val carIcons = mutableMapOf<Int, CarIcon>()
    private val pendingCarIconLoads = mutableMapOf<Int, MutableList<(Bitmap, BitmapDescriptor) -> Unit>>()

    private val ioExecutor = Executors.newSingleThreadExecutor { task ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "MapAssetLoader-IO")
    }
    private val uiHandler = Handler(Looper.getMainLooper())

    @androidx.annotation.MainThread
    fun loadStyle(resId: Int, context: Context, onLoaded: (MapStyleOptions) -> Unit) {
        if (released.get()) return
        val gen = gate.beginStyleRequest()

        // 1. Verificamos si ya está cargado y tenemos caché
        if (!gate.shouldLoadStyle(resId)) {
            cachedOptions?.let {
                onLoaded(it)
                return
            }
        }

        ioExecutor.execute {
            if (released.get() || !gate.acceptsStyle(gen)) return@execute
            
            try {
                val options = MapStyleOptions.loadRawResourceStyle(context, resId)
                uiHandler.post {
                    if (released.get() || !gate.acceptsStyle(gen)) return@post
                    
                    gate.markStyleLoaded(resId)
                    cachedOptions = options
                    onLoaded(options)
                }
            } catch (e: Exception) {
                MapDiagnostics.markError("Map style: ${e.message ?: e.javaClass.simpleName}")
                Log.e(TAG, "No se pudo cargar el estilo JSON: $e")
            }
        }
    }

    @androidx.annotation.MainThread
    fun loadCarIcon(
        context: Context,
        @androidx.annotation.DrawableRes resId: Int = R.drawable.ic_c4,
        onLoaded: (Bitmap, BitmapDescriptor) -> Unit
    ) {
        if (released.get()) return

        carIcons[resId]?.let {
            onLoaded(it.bitmap, it.descriptor)
            return
        }

        val pending = pendingCarIconLoads.getOrPut(resId) { mutableListOf() }
        pending += onLoaded
        if (pending.size > 1) return

        val gen = gate.generation
        ioExecutor.execute {
            if (released.get() || !gate.accepts(gen)) return@execute

            var ownedBitmap: Bitmap? = null
            val (scaled, desc) = try {
                val opts = BitmapFactory.Options().apply { inScaled = false }
                val original = BitmapFactory.decodeResource(context.resources, resId, opts)
                ownedBitmap = original
                val width = (original.width * COCHE_ALTO_PX.toFloat() / original.height).roundToInt()
                val car = Bitmap.createScaledBitmap(original, width, COCHE_ALTO_PX, true)
                ownedBitmap = car
                car.density = Bitmap.DENSITY_NONE
                if (original !== car) original.recycle()
                val outline = car.extractAlpha()
                val bmp = Bitmap.createBitmap(width + 4, COCHE_ALTO_PX + 4, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(bmp)
                    val paint = Paint().apply {
                        color = if (resId == R.drawable.ic_c4_white_solid) Color.DKGRAY else Color.WHITE
                    }
                    canvas.drawBitmap(outline, 1f, 2f, paint)
                    canvas.drawBitmap(outline, 3f, 2f, paint)
                    canvas.drawBitmap(outline, 2f, 1f, paint)
                    canvas.drawBitmap(outline, 2f, 3f, paint)
                    canvas.drawBitmap(car, 2f, 2f, null)
                } finally {
                    outline.recycle()
                    car.recycle()
                    ownedBitmap = bmp
                }
                bmp to descriptorFactory(bmp)
            } catch (e: Exception) {
                ownedBitmap?.recycle()
                MapDiagnostics.markError("Map car icon: ${e.message ?: e.javaClass.simpleName}")
                Log.e(TAG, "No se pudo cargar el icono del coche ($resId)", e)
                null to null
            }

            uiHandler.post {
                val callbacks = pendingCarIconLoads.remove(resId).orEmpty()
                if (released.get() || !gate.accepts(gen) || desc == null || scaled == null) {
                    scaled?.recycle()
                    return@post
                }
                
                carIcons[resId] = CarIcon(scaled, desc)
                for (callback in callbacks) {
                    if (released.get()) break
                    callback(scaled, desc)
                }
            }
        }
    }

    @androidx.annotation.MainThread
    fun release() {
        if (released.getAndSet(true)) return

        gate.close()
        pendingCarIconLoads.clear()
        
        ioExecutor.shutdown()
        // Pending deliveries must run their stale guard to recycle decoded, unpublished bitmaps.

        carIcons.values.forEach { it.bitmap.recycle() }
        carIcons.clear()
        cachedOptions = null
    }
}
