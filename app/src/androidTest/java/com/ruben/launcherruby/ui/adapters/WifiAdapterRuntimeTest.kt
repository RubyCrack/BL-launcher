package com.ruben.launcherruby.ui.adapters

import org.junit.Assert.assertFalse
import org.junit.Test

class WifiAdapterRuntimeTest {
    @Test fun wifiDiffOwnsIdentityWithoutAdvertisingHashBasedStableIds() {
        val adapter = WifiAdapter(mutableListOf(), "") {}
        assertFalse("DiffUtil must own identity instead of 32-bit BSSID hashes", adapter.hasStableIds())
    }
}
