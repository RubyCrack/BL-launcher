package com.ruben.launcherruby.models

data class AppInfo(
    val label: String,
    val packageName: String,
    val activityName: String,
    val iconRevision: Long = 0L
) {

    /** Returns whether both entries refer to the same launchable component. */
    fun isSameComponent(other: AppInfo): Boolean =
        packageName == other.packageName && activityName == other.activityName

    /** Stable RecyclerView ID formed from the two component hash codes. */
    fun componentStableId(): Long =
        (packageName.hashCode().toLong() shl 32) or
            (activityName.hashCode().toLong() and 0xFFFFFFFFL)

    companion object {
        val DIFF_CALLBACK = object : androidx.recyclerview.widget.DiffUtil.ItemCallback<AppInfo>() {
            // A package may expose several launchable activities.
            override fun areItemsTheSame(old: AppInfo, new: AppInfo): Boolean =
                old.isSameComponent(new)

            // Component identity is handled above; this compares display content.
            override fun areContentsTheSame(old: AppInfo, new: AppInfo): Boolean =
                old == new
        }
    }
}
