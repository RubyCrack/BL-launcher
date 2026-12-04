package com.ruben.launcherruby.ui.home.music

import android.view.View
import android.view.ViewTreeObserver

/** Owns the backdrop host's view listeners and suppresses duplicate presentation refreshes. */
internal class HomeMusicBackdropHostObserver(
    private val onPresentationChange: (isShown: Boolean) -> Unit
) {
    private val globalLayoutListener = ViewTreeObserver.OnGlobalLayoutListener { refresh() }
    private val attachStateListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            if (view === observedHost) {
                lastHostShown = false
                registerGlobalLayoutListener(view)
                refresh()
            }
        }

        override fun onViewDetachedFromWindow(view: View) {
            if (view === observedHost) {
                val wasShown = lastHostShown
                removeGlobalLayoutListener()
                lastHostShown = false
                lastHostWidth = -1
                lastHostHeight = -1
                if (wasShown) onPresentationChange(false)
            }
        }
    }

    private var observedHost: View? = null
    private var observedTree: ViewTreeObserver? = null
    private var lastHostShown = false
    private var lastHostWidth = -1
    private var lastHostHeight = -1

    fun observe(host: View?) {
        if (host == null) {
            onDestroy()
            return
        }
        if (observedHost === host) {
            val tree = host.viewTreeObserver
            if (host.isAttachedToWindow && (observedTree !== tree || observedTree?.isAlive != true)) {
                registerGlobalLayoutListener(host)
                refresh()
            }
            return
        }

        observedHost?.removeOnAttachStateChangeListener(attachStateListener)
        removeGlobalLayoutListener()
        observedHost = host
        lastHostShown = false
        lastHostWidth = -1
        lastHostHeight = -1
        host.addOnAttachStateChangeListener(attachStateListener)
        if (host.isAttachedToWindow) {
            registerGlobalLayoutListener(host)
            refresh()
        }
    }

    /** Ensures listeners are attached and triggers exactly one presentation check. */
    fun sync(host: View?) {
        if (host == null) {
            onDestroy()
            return
        }
        if (observedHost !== host) {
            observe(host)
            return
        }
        val tree = host.viewTreeObserver
        if (host.isAttachedToWindow && (observedTree !== tree || observedTree?.isAlive != true)) {
            registerGlobalLayoutListener(host)
        }
        refresh()
    }

    fun refresh() {
        val host = observedHost ?: return
        val isShown = host.isShown
        val wasShown = lastHostShown
        lastHostShown = isShown
        if (!isShown) {
            lastHostWidth = -1
            lastHostHeight = -1
            if (wasShown) onPresentationChange(false)
            return
        }

        val width = host.width
        val height = host.height
        if (wasShown && width == lastHostWidth && height == lastHostHeight) return
        lastHostWidth = width
        lastHostHeight = height
        onPresentationChange(true)
    }

    fun onDestroy() {
        observedHost?.removeOnAttachStateChangeListener(attachStateListener)
        removeGlobalLayoutListener()
        observedHost = null
        lastHostShown = false
        lastHostWidth = -1
        lastHostHeight = -1
    }

    private fun registerGlobalLayoutListener(host: View) {
        removeGlobalLayoutListener()
        val tree = host.viewTreeObserver.takeIf { it.isAlive } ?: return
        observedTree = tree
        tree.addOnGlobalLayoutListener(globalLayoutListener)
    }

    private fun removeGlobalLayoutListener() {
        val tree = observedTree?.takeIf { it.isAlive }
            ?: observedHost?.viewTreeObserver?.takeIf { it.isAlive }
        tree?.removeOnGlobalLayoutListener(globalLayoutListener)
        observedTree = null
    }
}
