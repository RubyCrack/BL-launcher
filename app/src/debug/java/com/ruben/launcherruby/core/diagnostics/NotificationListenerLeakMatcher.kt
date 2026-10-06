package com.ruben.launcherruby.core.diagnostics

import android.os.Build
import shark.LibraryLeakReferenceMatcher
import shark.ReferenceMatcher
import shark.ReferencePattern

internal object NotificationListenerLeakMatcher {
    fun forSdk(sdkInt: Int): List<ReferenceMatcher> =
        if (sdkInt == Build.VERSION_CODES.P) {
            listOf(
                LibraryLeakReferenceMatcher(
                    pattern = ReferencePattern.InstanceFieldPattern(
                        WRAPPER_CLASS,
                        OUTER_FIELD
                    ),
                    description = DESCRIPTION
                )
            )
        } else {
            emptyList()
        }

    private const val WRAPPER_CLASS =
        "android.service.notification.NotificationListenerService\$NotificationListenerWrapper"
    private const val OUTER_FIELD = "this\$0"
    private const val DESCRIPTION =
        "Observed on Android 9 head units: a native Binder root retains NotificationListenerWrapper " +
            "after Service.onDestroy(). This is a local diagnostic classification, not a leak fix."
}
