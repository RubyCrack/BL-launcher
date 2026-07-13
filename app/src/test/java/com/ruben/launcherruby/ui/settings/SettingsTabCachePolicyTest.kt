package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsTabCachePolicyTest {

    @Test fun leastRecentlyUsedTabIsEvictedAtCapacity() {
        val policy = SettingsTabCachePolicy(capacity = 2)

        assertNull(policy.recordAccess("appearance"))
        assertNull(policy.recordAccess("music"))
        assertEquals("appearance", policy.recordAccess("health"))
    }

    @Test fun cacheHitRefreshesRecency() {
        val policy = SettingsTabCachePolicy(capacity = 2)
        policy.recordAccess("appearance")
        policy.recordAccess("music")

        assertNull(policy.recordAccess("appearance"))
        assertEquals("music", policy.recordAccess("health"))
    }

    @Test fun explicitRemovalPreventsStaleEviction() {
        val policy = SettingsTabCachePolicy(capacity = 2)
        policy.recordAccess("wifi")
        policy.recordAccess("music")
        policy.remove("wifi")

        assertNull(policy.recordAccess("health"))
    }
}
