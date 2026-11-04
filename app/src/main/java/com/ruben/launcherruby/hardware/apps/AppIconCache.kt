package com.ruben.launcherruby.hardware.apps

import android.content.Context
import android.content.ComponentName
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import android.util.LruCache
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/**
 * Caché de iconos de aplicaciones a nivel de PROCESO.
 *
 * Antes la LruCache vivía dentro de AppsAdapter, que se recrea cada vez que se abre el cajón
     * de apps (y se anula en onDestroy). Resultado: al reabrir el cajón se re-pedía cada icono
 * iconos vía PackageManager (un binder IPC + decode de recurso desde eMMC por icono) → el
 * típico "los iconos aparecen uno a uno". El listado de apps ya se cachea a nivel de proceso
 * en [AppRegistryManager]; esto hace lo mismo con los iconos, así que reabrir es instantáneo.
 *
 * Además carga el icono a DENSIDAD ALTA. `getApplicationIcon(pkg)` devuelve el bucket de
 * densidad que el firmware tenga configurado, y estas HU reportan densidades inconsistentes
 * (la misma causa de las fotos de perfil borrosas) → el icono llegaba submuestreado y se veía
 * blando escalado a 72dp. Pedimos al menos XHIGH para que llegue nítido.
 */
object AppIconCache {

    private const val MAX_CACHE_KB = 8 * 1024

    // 8 MB: sizeOf devuelve KB (ancho*alto*4 bytes ARGB_8888 / 1024). Tope conservador para 1 GB RAM.
    private val cache = object : LruCache<String, Drawable>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Drawable): Int {
            val w = value.intrinsicWidth.coerceAtLeast(1)
            val h = value.intrinsicHeight.coerceAtLeast(1)
            // One KB holds 256 ARGB pixels. Round up so tiny/vector icons never have zero
            // weight, and use Long so large intrinsic dimensions cannot overflow the budget.
            val pixels = w.toLong() * h
            // Oversized entries need only exceed the budget. Saturating here also prevents
            // LruCache's Int total from overflowing when other icons are already retained.
            return ((pixels + 255L) / 256L).coerceAtMost(MAX_CACHE_KB + 1L).toInt()
        }
    }
    private val lock = Any()
    private class PendingLoad(decode: () -> Drawable?) {
        val task = FutureTask(decode)
        var invalidated = false
        var cacheable = true
        var callers = 0
    }
    private val pendingLoads = mutableMapOf<String, PendingLoad>()

    /** Instancia canónica cacheada (sin copiar). Uso interno: comprobaciones y carga. */
    private fun peek(packageName: String): Drawable? = synchronized(lock) { cache[packageName] }

    /**
     * Copia independiente para entregar a una View. `newDrawable()` comparte el ConstantState
     * (los píxeles del bitmap) → barato, sin re-decode ni re-IPC; `mutate()` le da estado mutable
     * propio (alpha/colorFilter/level/bounds) para que NO sangre entre las distintas ImageView que
     * muestran el mismo paquete (p.ej. el dock pinta imgAppActual y btnMusic, y el AppsAdapter
     * recicla vistas). Sin ConstantState (raro), se devuelve la instancia tal cual.
     */
    private fun copia(drawable: Drawable): Drawable =
        drawable.constantState?.newDrawable()?.mutate() ?: drawable

    /**
     * Icono ya cacheado o null, como copia independiente lista para una View. Síncrono —
     * camino rápido para [onBindViewHolder]. Cada llamada entrega su propia copia.
     */
    operator fun get(packageName: String): Drawable? = peek(packageName)?.let(::copia)

    operator fun get(component: ComponentName): Drawable? = peek(component.flattenToString())?.let(::copia)

    /**
     * Devuelve el icono de [packageName] (copia independiente), cargándolo y cacheándolo si hace
     * falta. Hace IO (PackageManager + recursos de la otra app), así que llamar desde un dispatcher
     * de IO. La instancia canónica vive en la caché; al caller siempre se le entrega una copia.
     */
    fun load(context: Context, packageName: String): Drawable? {
        val appContext = context.applicationContext
        return loadCached(packageName) { decodeIcon(appContext, packageName) }
    }

    /** Launcher activities and aliases may override their application's icon. */
    fun load(context: Context, component: ComponentName): Drawable? {
        val appContext = context.applicationContext
        return loadCached(component.flattenToString()) {
            val pm = appContext.packageManager
            runCatching {
                val activity = pm.getActivityInfo(component, 0)
                val targetDensity = maxOf(appContext.resources.displayMetrics.densityDpi, DisplayMetrics.DENSITY_XHIGH)
                if (activity.icon != 0) {
                    pm.getResourcesForApplication(activity.applicationInfo)
                        .getDrawableForDensity(activity.icon, targetDensity, null) ?: pm.getActivityIcon(component)
                } else {
                    decodeIcon(appContext, component.packageName)
                }
            }.getOrElse { decodeIcon(appContext, component.packageName) }
        }
    }

    /** Vaciar bajo presión de memoria (Activity.onTrimMemory). */
    fun trim() = synchronized(lock) {
        pendingLoads.values.forEach { it.cacheable = false }
        cache.evictAll()
    }

    fun invalidate(packageName: String) = synchronized(lock) {
        fun belongsToPackage(key: String) = key == packageName || key.startsWith("$packageName/")
        pendingLoads.keys.filter(::belongsToPackage).forEach { key ->
            pendingLoads.remove(key)?.invalidated = true
        }
        cache.snapshot().keys.filter(::belongsToPackage)
            .forEach(cache::remove)
    }

    internal fun loadCached(key: String, decode: () -> Drawable?): Drawable? {
        val pending = synchronized(lock) {
            cache[key]?.let { return copia(it) }
            pendingLoads.getOrPut(key) { PendingLoad(decode) }.also { it.callers++ }
        }
        try {
            // FutureTask runs once on a caller's IO thread; other callers share its result.
            pending.task.run()
            val drawable = try {
                pending.task.get()
            } catch (error: ExecutionException) {
                throw (error.cause ?: error)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw error
            } ?: return null
            return synchronized(lock) {
                if (pending.invalidated) null else {
                    if (pending.cacheable) cache.put(key, drawable)
                    copia(drawable)
                }
            }
        } finally {
            synchronized(lock) {
                pending.callers--
                if (pendingLoads[key] === pending && pending.callers == 0) pendingLoads.remove(key)
            }
        }
    }

    private fun decodeIcon(context: Context, packageName: String): Drawable? {
        val pm = context.packageManager
        // Al menos XHIGH para no recibir un icono de un bucket de densidad bajo mal configurado.
        val targetDensity = maxOf(context.resources.displayMetrics.densityDpi, DisplayMetrics.DENSITY_XHIGH)
        return runCatching {
            val appInfo = pm.getApplicationInfo(packageName, 0)
            val iconRes = appInfo.icon
            if (iconRes != 0) {
                val res = pm.getResourcesForApplication(appInfo)
                @Suppress("DEPRECATION")
                res.getDrawableForDensity(iconRes, targetDensity, null) ?: pm.getApplicationIcon(appInfo)
            } else {
                pm.getApplicationIcon(appInfo)
            }
        }.getOrElse {
            // Apps ocultas/raras (catálogo Jancar) que no resuelven recursos: icono genérico.
            runCatching { pm.getApplicationIcon(packageName) }.getOrNull()
        }
    }
}
