package com.ruben.launcherruby.ui.views

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GaugeStaticLayerPolicyTest {

    @Test
    fun buildsOnlyAfterGaugeReceivesItsStaticConfiguration() {
        assertFalse(GaugeStaticLayerPolicy.shouldBuild(configured = false, hasSize = true))
        assertTrue(GaugeStaticLayerPolicy.shouldBuild(configured = true, hasSize = true))
    }

    @Test
    fun waitsUntilTheViewHasSize() {
        assertFalse(GaugeStaticLayerPolicy.shouldBuild(configured = true, hasSize = false))
    }
}
