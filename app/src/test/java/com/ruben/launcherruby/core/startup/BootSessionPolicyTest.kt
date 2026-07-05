package com.ruben.launcherruby.core.startup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootSessionPolicyTest {

    @Test
    fun `sesion del mismo arranque es valida`() {
        assertTrue(BootSessionPolicy.esMismoArranque("boot-abc", "boot-abc"))
    }

    @Test
    fun `sesion de un arranque anterior no es valida`() {
        assertFalse(BootSessionPolicy.esMismoArranque("boot-abc", "boot-xyz"))
    }

    @Test
    fun `sesion sin boot id guardado no es valida`() {
        // Sesiones escritas antes de introducir el tracking de arranque (o cuyo
        // boot id se perdió) deben volver a pasar por el selector de perfil.
        assertFalse(BootSessionPolicy.esMismoArranque(null, "boot-abc"))
        assertFalse(BootSessionPolicy.esMismoArranque("", "boot-abc"))
    }

    @Test
    fun `sin boot id actual se conserva el comportamiento previo`() {
        // Si /proc/sys/kernel/random/boot_id no es legible en esta ROM no podemos
        // distinguir arranques: la sesión persistida se respeta (comportamiento
        // histórico) en vez de forzar el selector en cada HOME.
        assertTrue(BootSessionPolicy.esMismoArranque("boot-abc", null))
        assertTrue(BootSessionPolicy.esMismoArranque(null, null))
        assertTrue(BootSessionPolicy.esMismoArranque("boot-abc", ""))
    }
}
