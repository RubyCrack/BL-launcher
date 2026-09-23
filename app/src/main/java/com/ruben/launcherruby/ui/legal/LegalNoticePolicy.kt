package com.ruben.launcherruby.ui.legal

/** A pre-existing installation must not gain a startup dialog when this feature arrives. */
internal object LegalNoticePolicy {
    fun shouldShow(acknowledged: Boolean, firstInstallTime: Long, lastUpdateTime: Long): Boolean =
        !acknowledged && firstInstallTime > 0L && lastUpdateTime <= firstInstallTime
}
