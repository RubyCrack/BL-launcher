package com.ruben.launcherruby.hardware.canbus.diagnostics

/** Returns a session resource only when the requested generation owns it. */
internal fun <T> resourceForSession(
    resource: T?,
    resourceOwnerToken: Long?,
    requestedToken: Long
): T? = resource?.takeIf { resourceOwnerToken == requestedToken }
