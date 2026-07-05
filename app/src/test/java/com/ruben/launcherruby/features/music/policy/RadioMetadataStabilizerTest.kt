package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertEquals
import org.junit.Test

class RadioMetadataStabilizerTest {

    @Test fun blankRdsOnSameFrequency_keepsLastStation() {
        val stabilizer = RadioMetadataStabilizer()

        assertEquals("Rock FM", stabilizer.resolve(100300, "Rock FM"))
        assertEquals("Rock FM", stabilizer.resolve(100300, ""))
    }

    @Test fun frequencyChange_doesNotCarryPreviousStation() {
        val stabilizer = RadioMetadataStabilizer()
        stabilizer.resolve(100300, "Rock FM")

        assertEquals("", stabilizer.resolve(101700, ""))
        assertEquals("Los 40", stabilizer.resolve(101700, "Los 40"))
    }

    @Test fun frequencyChange_ignoresOneStaleRdsSampleFromPreviousStation() {
        val stabilizer = RadioMetadataStabilizer()
        stabilizer.resolve(100300, "Rock FM")

        assertEquals("", stabilizer.resolve(101700, "Rock FM"))
        assertEquals("Los 40", stabilizer.resolve(101700, "Los 40"))
    }

    @Test fun unknownFrequency_clearsStation() {
        val stabilizer = RadioMetadataStabilizer()
        stabilizer.resolve(100300, "Rock FM")

        assertEquals("", stabilizer.resolve(-1, ""))
    }
}
