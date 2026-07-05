package com.ruben.launcherruby.hardware.jancar.bluetooth

import org.junit.Assert.assertEquals
import org.junit.Test

class JancarBluetoothClientTest {

    @Test fun snapshotDiagnosticLines_conLlamadaEntrante_exponeNombreYNumero() {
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
                "callNumber=+34600111222",
                "callName=Mamá",
                "connStatus=2",
                "connDeviceName=iPhone de Ruben",
                "a2dpConnected=true",
                "musicTitle=The Pretender",
                "musicArtist=Foo Fighters",
                "musicAlbum=Echoes",
                "musicDurationMs=269000",
                "battery=80",
                "signal=4",
                "lastEventAgeMs=500",
                "lastEvent=onCallStatus"
            ),
            snapshot.toDiagnosticLines(nowMs = 1_500L)
        )
    }

    @Test fun snapshotDiagnosticLines_sinDatos_todoMarcadoNoDisponible() {
        val snapshot = JancarBluetoothClient.BtSnapshot()

        assertEquals(
            listOf(
                "callStatus=--",
                "callNumber=--",
                "callName=--",
                "connStatus=--",
                "connDeviceName=--",
                "a2dpConnected=--",
                "musicTitle=--",
                "musicArtist=--",
                "musicAlbum=--",
                "musicDurationMs=--",
                "battery=--",
                "signal=--",
                "lastEventAgeMs=--",
                "lastEvent=idle"
            ),
            snapshot.toDiagnosticLines(nowMs = 1_500L)
        )
    }
}
