package com.ruben.launcherruby.features.music.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionArtworkUriPolicyTest {
    @Test fun localProvidersAndSpotifyCdnKeepMetadataPriorityWithoutDuplicates() {
        val values = listOf(null, "", "content://player/art/42", "https://i.scdn.co/image/42",
            "content://player/art/42", "android.resource://player/drawable/cover")
        assertEquals(listOf("content://player/art/42", "https://i.scdn.co/image/42",
            "android.resource://player/drawable/cover"), SessionArtworkUriPolicy.candidates(values))
    }

    @Test fun unsafeOrUnsupportedUrisAreRejectedBeforeAnyIo() {
        val values = listOf("file:/private/cover", "data:image/png;base64,AAAA", "http://i.scdn.co/image/42",
            "https://i.scdn.co.evil.test/image/42", "https://evilscdn.co/image/42",
            "https://user:pass@i.scdn.co/image/42", "https://i.scdn.co:444/image/42",
            "https://127.0.0.1/image", "https://example.com/art", "content:///42",
            "content://user@player/art", "android.resource:///cover", "content://player/" + "x".repeat(8192))
        assertTrue(SessionArtworkUriPolicy.candidates(values).isEmpty())
    }

    @Test fun unavailableOrUnsafeFirstChoiceDoesNotMaskLaterSupportedChoice() {
        assertEquals(listOf("https://mosaic.scdn.co/640/abc", "content://player/art"),
            SessionArtworkUriPolicy.candidates(listOf("spotify:image:opaque", "https://evil.test/image",
                "https://mosaic.scdn.co/640/abc", "content://player/art")))
    }

    @Test fun androidAuthoritiesDoNotNeedToBeDnsHostNames() {
        assertEquals(listOf("content://oem_player/art"),
            SessionArtworkUriPolicy.candidates(listOf("content://oem_player/art")))
    }
}
