package com.ruben.launcherruby.core.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * Guardia del contrato de ámbito de [PrefsScope]. Es el tripwire que convierte la "trampa
 * global/perfilado" (histórica, audit Codex #5) en un fallo de build en vez de un bug
 * silencioso en la radio: si alguien añade una clave a [Prefs.Key] y olvida clasificarla
 * como perfilada o global, [todasLasClaves_estanClasificadas] falla.
 *
 * Tests JVM puros (sin Android): [Prefs.Key] son `const val String`, legibles por reflexión.
 */
class PrefsScopeTest {
    @Test fun obdActivationIsGlobalAndOptIn() {
        assertTrue(Prefs.Key.OBD_ENABLED in PrefsScope.GLOBAL)
        assertTrue(Prefs.Key.OBD_ENABLED !in PrefsScope.PROFILED)
        assertEquals(false, Prefs.Default.OBD_ENABLED)
    }

    /** Todas las constantes String declaradas en Prefs.Key, leídas por reflexión. */
    private fun clavesDeclaradas(): Set<String> =
        Prefs.Key::class.java.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
            .map { it.isAccessible = true; it.get(null) as String }
            .toSet()

    @Test fun todasLasClaves_estanClasificadas() {
        val declaradas = clavesDeclaradas()
        val clasificadas = PrefsScope.ALL

        val sinClasificar = declaradas - clasificadas
        val fantasma = clasificadas - declaradas

        assertTrue(
            "Claves en Prefs.Key sin ámbito en PrefsScope (añádelas a PROFILED o GLOBAL): $sinClasificar",
            sinClasificar.isEmpty()
        )
        assertTrue(
            "Claves en PrefsScope que ya no existen en Prefs.Key (elimínalas): $fantasma",
            fantasma.isEmpty()
        )
        assertEquals(declaradas, clasificadas)
    }

    @Test fun splashKeys_areRetired() {
        assertTrue(clavesDeclaradas().none { it == "splash_path" || it == "splash_prepared_path" })
        assertTrue(PrefsScope.ALL.none { it == "splash_path" || it == "splash_prepared_path" })
    }

    @Test fun ningunaClave_esPerfiladaYGlobalALaVez() {
        val solapadas = PrefsScope.PROFILED intersect PrefsScope.GLOBAL
        assertTrue("Claves clasificadas en PROFILED y GLOBAL a la vez: $solapadas", solapadas.isEmpty())
    }

    @Test fun all_esLaUnionExactaSinDuplicados() {
        // Si hubiera solapamiento, el tamaño de la unión sería menor que la suma.
        assertEquals(PrefsScope.PROFILED.size + PrefsScope.GLOBAL.size, PrefsScope.ALL.size)
    }

    @Test fun clavesConHistorialDeBug_siguenPerfiladas() {
        // Regresión: estas reabrieron la trampa en el pasado. Si alguien las pasa a global,
        // este test lo caza antes de que el bug llegue al coche.
        listOf(
            Prefs.Key.MODO_OSCURO,
            Prefs.Key.NEON_GLOW_ON,
            Prefs.Key.THERMAL_GLOW_ON,
            Prefs.Key.METAL_GLOW_ON,
            Prefs.Key.MAP_FUSION_ON,
            Prefs.Key.MAP_FUSION_STEERING_ON
        ).forEach { key ->
            assertTrue("$key debe ser perfilada (historial de bug global/perfilado)", PrefsScope.isProfile(key))
        }
    }

    @Test fun memoryInactivity_isGlobal() {
        assertTrue(Prefs.Key.MEMORY_INACTIVITY in PrefsScope.GLOBAL)
    }

    @Test fun graphicsQuality_isGlobalAndDefaultsToStandard() {
        assertTrue(Prefs.Key.GRAPHICS_QUALITY in PrefsScope.GLOBAL)
        assertEquals("standard", Prefs.Default.GRAPHICS_QUALITY)
    }

    @Test fun isProfile_coincideConElConjuntoProfiled() {
        clavesDeclaradas().forEach { key ->
            assertEquals(key in PrefsScope.PROFILED, PrefsScope.isProfile(key))
        }
    }
}
