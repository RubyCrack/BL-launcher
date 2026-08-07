package com.ruben.launcherruby.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import shark.LibraryLeakReferenceMatcher
import shark.ReferencePattern

class NotificationListenerLeakMatcherTest {
    @Test
    fun api28ClassifiesNotificationListenerWrapperOuterReferenceAsLibraryLeak() {
        val matcher = NotificationListenerLeakMatcher.forSdk(28).single()

        assertTrue(matcher is LibraryLeakReferenceMatcher)
        matcher as LibraryLeakReferenceMatcher
        assertEquals(
            ReferencePattern.InstanceFieldPattern(
                "android.service.notification.NotificationListenerService\$NotificationListenerWrapper",
                "this\$0"
            ),
            matcher.pattern
        )
        assertTrue(matcher.description.contains("Android 9"))
    }

    @Test
    fun matcherDoesNotApplyOutsideApi28() {
        assertTrue(NotificationListenerLeakMatcher.forSdk(27).isEmpty())
        assertTrue(NotificationListenerLeakMatcher.forSdk(29).isEmpty())
    }
}
