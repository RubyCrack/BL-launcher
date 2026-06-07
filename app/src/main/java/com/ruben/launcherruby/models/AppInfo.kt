package com.ruben.launcherruby.models

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.os.Parcel
import android.os.Parcelable
import androidx.annotation.Keep

// FIX-A: @Keep protege los campos de R8/ProGuard.
// Sin @Keep los nombres se ofuscan y cualquier serialización implícita
// (Intent extras, Bundle) rompe silenciosamente en builds de release.
//
// FIX-B: Parcelable manual en lugar de @Parcelize para no depender del
// plugin kotlin-parcelize en un proyecto donde ya es pesado. El overhead
// es mínimo: tres strings por objeto.
//
// FIX-C: DiffUtil.ItemCallback incluido como companion para que el
// adapter no lo cree en cada bind. Compara por packageName (estable)
// y solo actualiza la celda cuando label cambia — evita rebind completo.
@Keep
data class AppInfo(
    val label: String,
    val packageName: String,
    val activityName: String
) : Parcelable {

    constructor(parcel: Parcel) : this(
        label       = parcel.readString() ?: "",
        packageName = parcel.readString() ?: "",
        activityName = parcel.readString() ?: ""
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(label)
        parcel.writeString(packageName)
        parcel.writeString(activityName)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<AppInfo> {

        override fun createFromParcel(parcel: Parcel): AppInfo = AppInfo(parcel)
        override fun newArray(size: Int): Array<AppInfo?> = arrayOfNulls(size)

        // Usar en RecyclerView.Adapter:
        //   val differ = AsyncListDiffer(this, AppInfo.DIFF_CALLBACK)
        val DIFF_CALLBACK = object : androidx.recyclerview.widget.DiffUtil.ItemCallback<AppInfo>() {
            // packageName es el identificador estable — nunca cambia para la misma app
            override fun areItemsTheSame(old: AppInfo, new: AppInfo): Boolean =
                old.packageName == new.packageName

            // La actividad puede cambiar si el firmware modifica qué entrada es lanzable.
            override fun areContentsTheSame(old: AppInfo, new: AppInfo): Boolean =
                old.label == new.label && old.activityName == new.activityName
        }
    }
}
