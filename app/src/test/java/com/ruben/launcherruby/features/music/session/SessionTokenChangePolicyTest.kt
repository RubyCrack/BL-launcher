package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTokenChangePolicyTest {
    @Test fun equalTokensDoNotReconnect() {
        assertFalse(SessionTokenChangePolicy.didChange("same", "same"))
    }

    @Test fun differentTokensReconnect() {
        assertTrue(SessionTokenChangePolicy.didChange("old", "new"))
    }

    @Test fun nullAndTokenReconnect() {
        assertTrue(SessionTokenChangePolicy.didChange(null, "new"))
    }
}
