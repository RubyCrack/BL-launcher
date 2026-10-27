package com.ruben.launcherruby.hardware.obd

import org.junit.Assert.*
import org.junit.Test

class ObdDeviceTest {
    @Test fun recognizableAdapterNamesAreHintsAndOrdinaryBluetoothDevicesAreNot() {
        for (name in listOf("VGATE iCar Pro 2S", "IOS-Vlink", "Android-Vlink", "OBDII", "OBD2", "OBDLink MX+",
            "ELM327", "ELM 327", "vLinker MC+", "iCarPro2S", "Veepeak")) {
            assertTrue(name, ObdDevice("", name, null, false).isObdCandidate)
        }
        for (name in listOf(null, "", "MY CAR", "iPhone", "JBL", "Car Audio", "Nobody", "MyVgatePhone")) {
            assertFalse(name, ObdDevice("", name, null, false).isObdCandidate)
        }
    }
}
