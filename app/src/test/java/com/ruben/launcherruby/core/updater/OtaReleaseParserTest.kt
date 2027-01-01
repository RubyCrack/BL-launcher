package com.ruben.launcherruby.core.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtaReleaseParserTest {
    private val digest = "a".repeat(64)
    private val url =
        "https://github.com/RubyCrack/BL-launcher/releases/download/v3.7.6/BlackBird.apk"
    private val asset = OtaReleaseParser.Asset("BlackBird.apk", url, 12_000_000L, "sha256:$digest")

    @Test fun acceptsOneStableApkWithVersionCodeAndDigest() {
        val release = OtaReleaseParser.validate(false, false, "v3.7.6", "versionCode: 56\nCambios", listOf(asset))
        assertEquals(56L, release.versionCode)
        assertEquals(digest, release.sha256)
        assertFalse(release.prerelease)
    }

    @Test fun betaChannelAcceptsVerifiedPrereleasesButNeverDrafts() {
        val beta = OtaReleaseParser.validate(
            false, true, "v3.7.6-beta.1", "versionCode: 56", listOf(asset), OtaChannel.BETA
        )
        assertTrue(beta.prerelease)
        rejects {
            OtaReleaseParser.validate(
                true, true, "v3.7.6-beta.2", "versionCode: 57", listOf(asset), OtaChannel.BETA
            )
        }
    }

    @Test fun betaCatalogSelectsHighestVersionCodeAndPrefersStableOnTie() {
        val olderBeta = OtaReleaseParser.validate(
            false, true, "v3.7.6-beta.1", "versionCode: 56", listOf(asset), OtaChannel.BETA
        )
        val newerBeta = OtaReleaseParser.validate(
            false, true, "v3.7.7-beta.1", "versionCode: 57", listOf(asset), OtaChannel.BETA
        )
        val stable = OtaReleaseParser.validate(
            false, false, "v3.7.7", "versionCode: 57", listOf(asset), OtaChannel.BETA
        )
        assertEquals(newerBeta, OtaReleaseParser.selectBest(listOf(olderBeta, newerBeta)))
        assertEquals(stable, OtaReleaseParser.selectBest(listOf(newerBeta, stable)))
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
        rejects {
            OtaReleaseParser.validate(false, false, "v3.7.6", "versionCode: 56",
                listOf(asset.copy(url = "https://github.com/RubyCrack/BL-launcher-releases/releases/download/v3.7.6/BlackBird.apk")))
        }
        rejects {
            OtaReleaseParser.validate(false, false, "v3.7.6", "versionCode: 56",
                listOf(asset.copy(url = "https://github.com/RubyCrack/other-repo/releases/download/v3.7.6/BlackBird.apk")),
                restoringFromCache = true)
        }
        val legacyRestored = OtaReleaseParser.validate(false, false, "v3.7.6", "versionCode: 56",
            listOf(asset.copy(url = "https://github.com/RubyCrack/BL-launcher-releases/releases/download/v3.7.6/BlackBird.apk")),
            restoringFromCache = true)
        assertTrue(legacyRestored.apkUrl.contains("/RubyCrack/BL-launcher-releases/"))
        rejects {
            OtaReleaseParser.validate(false, false, "v3.7.6", "versionCode: 56",
                listOf(asset.copy(url = "https://github.com:8443/RubyCrack/BL-launcher-releases/releases/download/v3.7.6/BlackBird.apk")))
        }
        rejects {
            OtaReleaseParser.validate(false, false, "v3.7.6", "versionCode: 56",
                listOf(asset.copy(url = "https://github.com/RubyCrack/BL-launcher/releases/download/../../other/releases/download/v1/x.apk")))
        }
        rejects {
            OtaReleaseParser.validate(false, false, "v3.7.6", "versionCode: 56",
                listOf(asset.copy(url = "https://github.com/RubyCrack/BL-launcher/releases/download/%2e%2e/x.apk")))
        }
    }

    @Test fun parsesVersionCodePastTruncatedNotesBoundary() {
        val longBody = "Cambios detallados\n".repeat(260) + "\nversionCode: 88\n"
        val release = OtaReleaseParser.validate(false, false, "v3.8.8", longBody, listOf(asset))
        assertEquals(88L, release.versionCode)
        assertEquals(4000, release.notes.length)
    }

    @Test fun versionCodeMustBeUnambiguousAndOnOneLine() {
        for (body in listOf("versionCode: 66\nversionCode: 67", "versionCode:\n67")) {
            rejects { OtaReleaseParser.validate(false, false, "3.8.1", body, listOf(asset)) }
        }
        val release = OtaReleaseParser.validate(false, false, "3.8.1",
            "versionCode: 67\r\n\r\nCambios", listOf(asset))
        assertEquals(67L, release.versionCode)
    }

    @Test fun cachedNotesDoNotSplitAnEmojiAtTheStorageLimit() {
        val prefix = "versionCode: 67\n".padEnd(3999, 'a')
        val release = OtaReleaseParser.validate(false, false, "3.8.1", prefix + "🚗 GPS", listOf(asset))
        assertEquals(prefix, release.notes)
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
