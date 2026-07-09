package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * REGRESIÓN 3.6.8: el permiso de notification-listener se concede POR COMPONENTE
 * (pkg/clase), no por paquete. Al renombrar core.common.NotificationReceiver →
 * core.notifications.NotificationReceiver, el grant guardado quedó apuntando a la
 * clase vieja; el chequeo antiguo (`contains(packageName)`) seguía devolviendo true
 * → getActiveSessions lanzaba SecurityException en silencio y el widget mostraba
 * "Sin reproducción" sin avisar de que faltaba el permiso.
 */
class NotificationAccessPolicyTest {

    private val pkg = "com.ruben.launcherruby"
    private val cls = "com.ruben.launcherruby.core.notifications.NotificationReceiver"
    private val oldCls = "com.ruben.launcherruby.core.common.NotificationReceiver"

    @Test
    fun `grant exacto en forma larga es valido`() {
        assertTrue(NotificationAccessPolicy.isComponentEnabled("$pkg/$cls", pkg, cls))
    }

    @Test
    fun `grant exacto en forma corta (clase relativa) es valido`() {
        assertTrue(
            NotificationAccessPolicy.isComponentEnabled(
                "$pkg/.core.notifications.NotificationReceiver", pkg, cls
            )
        )
    }

    @Test
    fun `grant a la clase VIEJA no cuenta como acceso (el caso de la regresion)`() {
        assertFalse(NotificationAccessPolicy.isComponentEnabled("$pkg/$oldCls", pkg, cls))
    }

    @Test
    fun `lista con varios listeners encuentra el nuestro`() {
        val lista = "com.other.app/com.other.app.Listener:$pkg/$cls"
        assertTrue(NotificationAccessPolicy.isComponentEnabled(lista, pkg, cls))
    }

    @Test
    fun `null o vacio no es acceso`() {
        assertFalse(NotificationAccessPolicy.isComponentEnabled(null, pkg, cls))
        assertFalse(NotificationAccessPolicy.isComponentEnabled("", pkg, cls))
    }

    @Test
    fun `otro paquete con misma clase no cuenta`() {
        assertFalse(NotificationAccessPolicy.isComponentEnabled("com.fake/$cls", pkg, cls))
    }
}
