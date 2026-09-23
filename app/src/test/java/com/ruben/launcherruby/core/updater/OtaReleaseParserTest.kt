package com.ruben.launcherruby.core.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtaReleaseParserTest {
    private val digest = "a".repeat(64)
    private val url =
        "https://github.com/RubyCrack/BL-launcher-releases/releases/download/v3.7.6/BlackBird.apk"
    private val asset = OtaReleaseParser.Asset("BlackBird.apk", url, 12_000_000L, "sha256:$digest")

    @Test fun acceptsOneStableApkWithVersionCodeAndDigest() {
        val release = OtaReleaseParser.validate(false, false, "v3.7.6", "versionCode: 56\nCambios", listOf(asset))
        assertEquals(56L, release.versionCode)
        assertEquals(digest, release.sha256)
    }

    @Test fun rejectsPrereleaseAndMissingMetadata() {
        rejects { OtaReleaseParser.validate(false, true, "v3.7.6", "versionCode: 56", listOf(asset)) }
        rejects { OtaReleaseParser.validate(false, false, "v3.7.6", "Cambios", listOf(asset)) }
        rejects { OtaReleaseParser.validate(false, false, "v3.7.6", "versionCode: 56", listOf(asset.copy(digest = ""))) }
    }

    @Test fun rejectsMultipleApksAndUntrustedUrl() {
        rejects { OtaReleaseParser.validate(false, false, "v3.7.6", "versionCode: 56", listOf(asset, asset)) }
        rejects {
            OtaReleaseParser.validate(false, false, "v3.7.6", "versionCode: 56",
                listOf(asset.copy(url = "https://example.com/BlackBird.apk")))
        }
    }

    @Test fun olderTagFallbackIsStrict() {
        assertTrue(OtaReleaseParser.isOlderStableTag("v3.7.4", "3.7.5"))
        assertFalse(OtaReleaseParser.isOlderStableTag("v3.7.5", "3.7.5"))
        assertFalse(OtaReleaseParser.isOlderStableTag("v3.7.6", "3.7.5"))
        assertFalse(OtaReleaseParser.isOlderStableTag("v3.7.5-zeta", "3.7.5"))
    }

    private fun rejects(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected invalid release to be rejected")
        } catch (expected: IllegalArgumentException) {
            // require() rejected the release.
        } catch (expected: IllegalStateException) {
            // error() rejected missing metadata.
        }
    }
}
