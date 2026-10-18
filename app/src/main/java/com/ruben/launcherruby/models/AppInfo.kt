package com.ruben.launcherruby.models

import android.os.Parcel
import android.os.Parcelable
import androidx.annotation.Keep

// FIX-A: @Keep protege los campos de R8/ProGuard.
// Sin @Keep los nombres se ofuscan y cualquier serialización implícita
// (Intent extras, Bundle) rompe silenciosamente en builds de release.
//
// FIX-B: Parcelable manual en lugar de @Parcelize para no depender del
// plugin kotlin-parcelize en un proyecto donde ya es pesado. El overhead
// es mínimo: tres strings y la revisión del icono por objeto.
//
// FIX-C: DiffUtil.ItemCallback incluido como companion para que el
// adapter no lo cree en cada bind. La identidad de componente combina
// packageName y activityName; solo actualiza la celda cuando cambia el contenido.
@Keep
data class AppInfo(
    val label: String,
    val packageName: String,
    val activityName: String,
    val iconRevision: Long = 0L
) : Parcelable {

    constructor(parcel: Parcel) : this(
        label       = parcel.readString() ?: "",
        packageName = parcel.readString() ?: "",
        activityName = parcel.readString() ?: "",
        iconRevision = parcel.readLong()
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(label)
        parcel.writeString(packageName)
        parcel.writeString(activityName)
        parcel.writeLong(iconRevision)
    }

    override fun describeContents(): Int = 0

    /** Returns whether both entries refer to the same launchable component. */
    fun isSameComponent(other: AppInfo): Boolean =
        packageName == other.packageName && activityName == other.activityName

    /** Stable RecyclerView ID formed from the two component hash codes. */
    fun componentStableId(): Long =
        (packageName.hashCode().toLong() shl 32) or
            (activityName.hashCode().toLong() and 0xFFFFFFFFL)

    companion object CREATOR : Parcelable.Creator<AppInfo> {

        override fun createFromParcel(parcel: Parcel): AppInfo = AppInfo(parcel)
        override fun newArray(size: Int): Array<AppInfo?> = arrayOfNulls(size)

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
