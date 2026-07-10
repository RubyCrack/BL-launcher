package com.ruben.launcherruby.ui.adapters

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AppSelectionIdPolicyTest {

    @Test
    fun `ids estables distinguen paquetes con el mismo hash de String`() {
        // "Aa" y "BB" comparten String.hashCode(); un Long derivado de ese hash también colisiona.
        assertEquals("Aa".hashCode(), "BB".hashCode())

        assertNotEquals(
            AppSelectionIdPolicy.stableIdForPackage("com.example.Aa"),
            AppSelectionIdPolicy.stableIdForPackage("com.example.BB")
        )
    }

    @Test
    fun `id estable es determinista`() {
        val packageName = "com.spotify.music"

        assertEquals(
            AppSelectionIdPolicy.stableIdForPackage(packageName),
            AppSelectionIdPolicy.stableIdForPackage(packageName)
        )
    }
}
