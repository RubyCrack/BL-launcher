package com.ruben.launcherruby.hardware.canbus.client

import android.content.Context
import android.content.ContextWrapper
import android.os.Parcel
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfig
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.diagnostics.PsaHvacSetpointCalibration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class PsaHvacParcelTest {
    @Test fun psaParcelUsesSharedRangeAndUnitsAndKeepsUnmodifiedOemValuesInTheLog() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val previousStopped = CountDownLatch(1)
        CanBusDiagnosticLogger.stopSession(silent = true, onExport = { previousStopped.countDown() })
        assertTrue(previousStopped.await(8, TimeUnit.SECONDS))
        val directory = File(target.cacheDir, "hvac-${UUID.randomUUID()}").apply { mkdirs() }
        val context = object : ContextWrapper(target.applicationContext) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = directory
        }
        val client = JancarCanBusClient
        val calibration = client.javaClass.getDeclaredField("hvacSetpointCalibration").apply { isAccessible = true }
        val originalCalibration = calibration.get(client)
        val read = client.javaClass.getDeclaredMethod("readHvac", Parcel::class.java).apply { isAccessible = true }
        assertFalse(CanBusDiagnosticLogger.state.value.active)
        try {
            calibration.set(client, PsaHvacSetpointCalibration.from(
                JancarCanBoxConfig(brand = "Citroen", model = "C4L", year = "2010~2012", canbox = "Raise")
            ))
            assertTrue(CanBusDiagnosticLogger.startSession(context, silent = true))
            await { CanBusDiagnosticLogger.state.value.active }
            fun receive(left: Float, right: Float, unit: Int, min: Float, max: Float) {
                val parcel = Parcel.obtain()
                try {
                    // Exact HvacInfo.writeToParcel prefix: 24 ints, 16 floats, airflow ints.
                    val flags = IntArray(24) { Int.MIN_VALUE }.apply { this[0] = 1; this[20] = unit }
                    val temperatures = FloatArray(16) { Int.MIN_VALUE.toFloat() }.apply {
                        this[0] = max; this[1] = min
                        this[10] = left; this[11] = right; this[14] = -2f
                    }
                    flags.forEach(parcel::writeInt)
                    temperatures.forEach(parcel::writeFloat)
                    repeat(10) { parcel.writeInt(0) }
                    parcel.setDataPosition(0)
                    read.invoke(client, parcel)
                } finally { parcel.recycle() }
            }
            receive(0f, 127.5f, 0, 14f, 32f)
            receive(68f, 69.8f, 1, 57.2f, 89.6f)
            receive(20f, 21f, 7, 14f, 32f)
            val fileName = CanBusDiagnosticLogger.state.value.fileName
            val stopped = CountDownLatch(1)
            CanBusDiagnosticLogger.stopSession(silent = true, onExport = { stopped.countDown() })
            assertTrue(stopped.await(8, TimeUnit.SECONDS))
            val lines = File(directory, "CanBusLogs/$fileName").readLines().filter { it.contains("PSA_HVAC ") }
            assertTrue(lines.any { it.contains("leftC=LO rightC=HI oemLeft=0.0 oemRight=127.5") })
            assertTrue(lines.any { it.contains("leftC=18.0 rightC=19.0 oemLeft=68.0 oemRight=69.8") &&
                it.contains("leftUnit=1 rightUnit=1") })
            assertTrue(lines.any { it.contains("leftC=-- rightC=-- oemLeft=20.0 oemRight=21.0") })
            assertTrue(lines.all { it.contains("outsideC=-2.0") })
        } finally {
            if (CanBusDiagnosticLogger.state.value.active) {
                val stopped = CountDownLatch(1)
                CanBusDiagnosticLogger.stopSession(silent = true, onExport = { stopped.countDown() })
                stopped.await(8, TimeUnit.SECONDS)
            }
            calibration.set(client, originalCalibration)
            directory.deleteRecursively()
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 5_000L
        while (!condition() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20L)
        assertTrue("Timed out waiting for CAN logger", condition())
    }
}
