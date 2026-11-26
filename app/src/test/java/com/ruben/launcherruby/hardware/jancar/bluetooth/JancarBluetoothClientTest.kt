package com.ruben.launcherruby.hardware.jancar.bluetooth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JancarBluetoothClientTest {

    private val source = File(
        "src/main/java/com/ruben/launcherruby/hardware/jancar/bluetooth/JancarBluetoothClient.kt"
    ).readText()

    @Test fun snapshotDiagnosticLines_conDatos_soloExponePresencia() {
        val snapshot = JancarBluetoothClient.BtSnapshot(
            callStatus = 1,
            callNumber = "+34600111222",
            callName = "Mamá",
            connStatus = 2,
            connDeviceName = "iPhone de Ruben",
            a2dpConnected = true,
            musicTitle = "The Pretender",
            musicArtist = "Foo Fighters",
            musicAlbum = "Echoes",
            musicDurationMs = 269_000L,
            battery = 80,
            signal = 4,
            lastSampleAtMs = 1_000L,
            lastEvent = "onCallStatus"
        )

        assertEquals(
            listOf(
                "callStatus=1",
                "callNumberPresent=true",
                "callNamePresent=true",
                "connStatus=2",
                "connDeviceNamePresent=true",
                "a2dpConnected=true",
                "musicTitlePresent=true",
                "musicArtistPresent=true",
                "musicAlbumPresent=true",
                "musicDurationMs=269000",
                "battery=80",
                "signal=4",
                "lastEventAgeMs=500",
                "lastEvent=onCallStatus"
            ),
            snapshot.toDiagnosticLines(nowMs = 1_500L)
        )
    }

    @Test fun diagnosticBluetoothLogs_usePresenceStateAndDurationOnly() {
        val logs = source.substringAfter("private fun createCallback")
            .substringBefore("private val connection")
        assertTrue(logs.contains("BT_CONNECT_STATUS status=${'$'}status namePresent=") && logs.contains("addrPresent="))
        assertTrue(logs.contains("BT_CALL_STATUS status=${'$'}status numberPresent=") && logs.contains("namePresent="))
        assertTrue(logs.contains("BT_MUSIC_ID3 titlePresent=") && logs.contains("durationMs="))
        assertTrue(source.contains("BT_CALL_PREVIEW status=${'$'}{next.first} namePresent="))
        assertFalse(logs.contains(" addr=${'$'}{"))
        assertFalse(logs.contains(" number=${'$'}{"))
        assertFalse(logs.contains(" title=${'$'}{"))
        assertFalse(source.contains("BT_CALL_PREVIEW status=${'$'}{next.first} name="))
    }

    @Test fun serviceLifecycle_clearsAndSchedulesBoundedRecovery() {
        val connection = source.substringAfter("private val connection")
        val disconnected = connection.substringAfter("override fun onServiceDisconnected")
            .substringBefore("override fun onBindingDied")
        val bindingDied = connection.substringAfter("override fun onBindingDied")
            .substringBefore("override fun onNullBinding")
        val nullBinding = connection.substringAfter("override fun onNullBinding")
            .substringBefore("private fun releaseDeadBinding")
        val releaseDead = connection.substringAfter("private fun releaseDeadBinding")
            .substringBefore("fun start(")
        assertTrue(disconnected.contains("""clearConnection("serviceDisconnected")"""))
        assertTrue(source.substringAfter("private fun clearConnection").substringBefore("private val connection").contains("clearedForServiceLoss()"))
        assertFalse(disconnected.contains("bound = false"))
        assertTrue(bindingDied.contains("""releaseDeadBinding("bindingDied")"""))
        assertTrue(nullBinding.contains("""releaseDeadBinding("nullBinding")"""))
        assertTrue(releaseDead.contains("synchronized(snapshotLock)"))
        assertTrue(releaseDead.contains("if (!bound) return@synchronized"))
        assertTrue(releaseDead.contains("clearConnection(event)"))
        assertTrue(releaseDead.contains("unbindService(connection)"))
        assertTrue(releaseDead.contains("bound = false"))
        assertTrue(releaseDead.contains("reconnect.schedule()"))
        assertTrue(disconnected.contains("reconnect.schedule()"))
    }

    @Test fun isCallActive_matchesIviCallStatusCodes() {
        val activeCodes = setOf(1, 2, 4, 5, 6, 7, 8, 9)
        for (status in -1..12) {
            assertEquals(status in activeCodes, JancarBluetoothClient.isCallActive(status))
            assertEquals(status in activeCodes, JancarBluetoothClient.BtSnapshot(callStatus = status).isCallActive)
        }
    }

    @Test fun snapshotDiagnosticLines_sinDatos_todoMarcadoNoDisponible() {
        val snapshot = JancarBluetoothClient.BtSnapshot()

        assertEquals(
            listOf(
                "callStatus=--",
                "callNumberPresent=false",
                "callNamePresent=false",
                "connStatus=--",
                "connDeviceNamePresent=false",
                "a2dpConnected=--",
                "musicTitlePresent=false",
                "musicArtistPresent=false",
                "musicAlbumPresent=false",
                "musicDurationMs=--",
                "battery=--",
                "signal=--",
                "lastEventAgeMs=--",
                "lastEvent=idle"
            ),
            snapshot.toDiagnosticLines(nowMs = 1_500L)
        )
    }

    @Test fun clearedForServiceLoss_restoresDefaultsAndHidesCall() {
        val snapshot = JancarBluetoothClient.BtSnapshot(
            callStatus = 4,
            callNumber = "+34600111222",
            callName = "Mamá",
            connStatus = 2,
            connDeviceName = "iPhone de Ruben",
            a2dpConnected = true,
            musicTitle = "The Pretender",
            musicArtist = "Foo Fighters",
            musicAlbum = "Echoes",
            musicDurationMs = 269_000L,
            battery = 80,
            signal = 4
        )

        val cleared = snapshot.clearedForServiceLoss()

        assertEquals(JancarBluetoothClient.BtSnapshot(), cleared)
        assertFalse(cleared.callNumber.isNotBlank())
        assertFalse(cleared.callName.isNotBlank())
        assertTrue(cleared.toDiagnosticLines(nowMs = 1_500L).contains("callNumberPresent=false"))
    }
}
