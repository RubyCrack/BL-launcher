package com.ruben.launcherruby.features.maps

import android.annotation.SuppressLint
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.View
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

/** Keeps touches outside the guest's Card bounds from raising Home above the guest on Android 9. */
internal class FreeformTapExclusion(private val decor: View, private val map: View) {
    private var session: Any? = null
    private var window: Any? = null
    private var update: Method? = null
    private var lastRegions: List<Rect>? = null
    val isActive: Boolean get() = update != null
    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateRegions() }

    private class ReflectionHandles(
        val getViewRootImpl: Method,
        val windowSessionField: Field,
        val windowField: Field,
        val updateTapExcludeRegion: Method
    )

    @SuppressLint("PrivateApi")
    fun start(): Boolean {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.P || !decor.isAttachedToWindow) return false
        if (update != null) return true
        return try {
            val handles = resolveHandles() ?: return false
            val root = handles.getViewRootImpl.invoke(decor) ?: return false
            session = handles.windowSessionField.get(root)
            window = handles.windowField.get(root)
            update = handles.updateTapExcludeRegion
            decor.addOnLayoutChangeListener(layoutListener)
            map.addOnLayoutChangeListener(layoutListener)
            updateRegions()
            update != null
        } catch (error: ReflectiveOperationException) {
            Log.w(TAG, "Android 9 tap exclusion unavailable", error)
            stop()
            false
        } catch (error: RuntimeException) {
            Log.w(TAG, "Android 9 tap exclusion unavailable", error)
            stop()
            false
        }
    }

    private fun updateRegions() {
        val method = update ?: return
        if (decor.width <= 0 || decor.height <= 0 || map.width <= 0 || map.height <= 0) return
        val decorLocation = IntArray(2).also(decor::getLocationOnScreen)
        val mapLocation = IntArray(2).also(map::getLocationOnScreen)
        val mapBounds = Rect(
            mapLocation[0] - decorLocation[0], mapLocation[1] - decorLocation[1],
            mapLocation[0] - decorLocation[0] + map.width,
            mapLocation[1] - decorLocation[1] + map.height
        )
        val regions = outsideMapRegions(decor.width, decor.height, mapBounds)
        if (regions == lastRegions) return
        try {
            regions.forEachIndexed { index, rect ->
                method.invoke(session, window, REGION_ID_BASE + index, rect.left, rect.top, rect.width(), rect.height())
            }
            lastRegions = regions
        } catch (error: ReflectiveOperationException) {
            Log.w(TAG, "Could not update tap exclusion", error)
            stop()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not update tap exclusion", error)
            stop()
        }
    }

    fun stop() {
        decor.removeOnLayoutChangeListener(layoutListener)
        map.removeOnLayoutChangeListener(layoutListener)
        val method = update
        if (method != null) {
            repeat(4) { index ->
                runCatching { method.invoke(session, window, REGION_ID_BASE + index, 0, 0, 0, 0) }
            }
        }
        update = null
        session = null
        window = null
        lastRegions = null
    }

    companion object {
        private const val TAG = "FreeformTapExclusion"
        private const val REGION_ID_BASE = 0x424c00
        private val exemptionsApplied = AtomicBoolean()
        @Volatile private var cachedHandles: ReflectionHandles? = null

        @SuppressLint("PrivateApi")
        private fun resolveHandles(): ReflectionHandles? {
            cachedHandles?.let { return it }
            return synchronized(this) {
                cachedHandles?.let { return@synchronized it }
                if (!exemptionsApplied.get()) {
                    val lookup = Class::class.java.getDeclaredMethod(
                        "getDeclaredMethod", String::class.java, emptyArray<Class<*>>().javaClass
                    )
                    val runtimeClass = Class.forName("dalvik.system.VMRuntime")
                    val getRuntime = lookup.invoke(runtimeClass, "getRuntime", emptyArray<Class<*>>()) as Method
                    val exemptions = lookup.invoke(
                        runtimeClass, "setHiddenApiExemptions", arrayOf(Array<String>::class.java)
                    ) as Method
                    exemptions.invoke(getRuntime.invoke(null), arrayOf(
                        "Landroid/view/ViewRootImpl;->mWindow:",
                        "Landroid/view/ViewRootImpl;->mWindowSession:",
                        "Landroid/view/IWindowSession;->updateTapExcludeRegion("
                    ) as Any)
                    exemptionsApplied.set(true)
                }
                val rootClass = Class.forName("android.view.ViewRootImpl")
                val windowClass = Class.forName("android.view.IWindow")
                ReflectionHandles(
                    getViewRootImpl = View::class.java.getMethod("getViewRootImpl"),
                    windowSessionField = rootClass.getDeclaredField("mWindowSession").apply { isAccessible = true },
                    windowField = rootClass.getDeclaredField("mWindow").apply { isAccessible = true },
                    updateTapExcludeRegion = Class.forName("android.view.IWindowSession").getDeclaredMethod(
                        "updateTapExcludeRegion", windowClass, Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
                    )
                ).also { cachedHandles = it }
            }
        }

        internal fun outsideMapRegions(width: Int, height: Int, map: Rect): List<Rect> {
            val left = map.left.coerceIn(0, width)
            val top = map.top.coerceIn(0, height)
            val right = map.right.coerceIn(left, width)
            val bottom = map.bottom.coerceIn(top, height)
            if (left == right || top == bottom) return List(4) { Rect() }
            return listOf(
                Rect(0, 0, width, top), Rect(0, bottom, width, height),
                Rect(0, top, left, bottom), Rect(right, top, width, bottom)
            )
        }
    }
}
