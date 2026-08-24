package com.ruben.launcherruby.core.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NavigationPayloadTextBoundaryTest {

    @Test
    fun preservesNullAndShortStringWithoutReplacement() {
        val short = "Turn right"

        assertNull(boundedNavigationPayloadText(null))
        assertSame(short, boundedNavigationPayloadText(short))
    }

    @Test
    fun capsNotificationTextAtFiveHundredTwelveUtf16Characters() {
        val at511 = "a".repeat(511)
        val at512 = "b".repeat(512)
        val at513 = "c".repeat(512) + "z"

        assertSame(at511, boundedNavigationPayloadText(at511))
        assertSame(at512, boundedNavigationPayloadText(at512))
        assertEquals("c".repeat(512), boundedNavigationPayloadText(at513))
        assertEquals(
            NAVIGATION_PAYLOAD_FIELD_MAX_CHARS,
            boundedNavigationPayloadText(StringBuilder(at513))?.length
        )
    }
}
