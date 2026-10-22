package com.ruben.launcherruby.core.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NavigationPayloadTextBoundaryTest {

    @Test
    fun truncatesBeforeMaterializingTheSourceCharSequence() {
        val text = object : CharSequence {
            override val length = 1_000_000
            override fun get(index: Int): Char = 'n'
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
                assertEquals(0, startIndex)
                assertEquals(NAVIGATION_PAYLOAD_FIELD_MAX_CHARS, endIndex)
                return "n".repeat(endIndex)
            }
            override fun toString(): String = error("Full notification text must not be materialized")
        }

        assertEquals("n".repeat(NAVIGATION_PAYLOAD_FIELD_MAX_CHARS), boundedNavigationPayloadText(text))
    }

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
