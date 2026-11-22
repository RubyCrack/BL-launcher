package com.ruben.launcherruby.hardware.jancar.connection

import android.os.DeadObjectException
import android.os.IBinder
import android.os.Parcel

/** Single-shot Binder transaction with guaranteed Parcel recycling and DeadObject isolation. */
internal inline fun <T> IBinder.transactParcel(
    descriptor: String,
    code: Int,
    onDeadObject: () -> Unit = {},
    onError: (Throwable) -> Unit = {},
    write: (Parcel) -> Unit = {},
    read: (Parcel) -> T
): T? {
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    return try {
        data.writeInterfaceToken(descriptor)
        write(data)
        if (!transact(code, data, reply, 0)) return null
        reply.readException()
        read(reply)
    } catch (error: DeadObjectException) {
        onError(error)
        onDeadObject()
        null
    } catch (error: Exception) {
        onError(error)
        null
    } finally {
        reply.recycle()
        data.recycle()
    }
}
