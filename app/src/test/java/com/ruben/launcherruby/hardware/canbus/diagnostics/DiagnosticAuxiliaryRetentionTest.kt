package com.ruben.launcherruby.hardware.canbus.diagnostics

import java.io.File
import java.io.FileFilter
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticAuxiliaryRetentionTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun `count retention preserves newest and touches only matching ordinary logs`() {
        val logs = (0 until 97).map { index -> createLog("diagnostic_$index.txt", index.toLong()) }
        val otherCategory = createLog("oem_logcat_other.txt", 0L)
        val otherExtension = createLog("diagnostic_other.bin", 0L)
        val directory = temporaryFolder.newFolder("diagnostic_directory.txt")

        DiagnosticLogStorage.pruneAuxiliaryLogs(temporaryFolder.root, "diagnostic_")

        assertFalse(logs.first().exists())
        assertTrue(logs.last().exists())
        assertEquals(96, logs.count { it.exists() })
        assertTrue(otherCategory.exists())
        assertTrue(otherExtension.exists())
        assertTrue(directory.exists())
    }

    @Test fun `byte retention removes older files while keeping newest`() {
        val older = createLog("oem_logcat_old.txt", 1L, 40L * MIB)
        val newest = createLog("oem_logcat_new.txt", 2L, 30L * MIB)

        DiagnosticLogStorage.pruneAuxiliaryLogs(temporaryFolder.root, "oem_logcat_")

        assertFalse(older.exists())
        assertTrue(newest.exists())
    }

    @Test fun `oversized newest file is preserved`() {
        val older = createLog("diagnostic_old.txt", 1L, MIB)
        val newest = createLog("diagnostic_new.txt", 2L, 65L * MIB)

        DiagnosticLogStorage.pruneAuxiliaryLogs(temporaryFolder.root, "diagnostic_")

        assertFalse(older.exists())
        assertTrue(newest.exists())
    }

    @Test fun `explicit preserved file survives an older modification time`() {
        val preserved = createLog("frames_preserved.txt", 0L)
        val logs = (1 until 97).map { index -> createLog("frames_$index.txt", index.toLong()) }

        DiagnosticLogStorage.pruneAuxiliaryLogs(temporaryFolder.root, "frames_", preserved.name)

        assertTrue(preserved.exists())
        assertTrue(logs.last().exists())
        assertFalse(logs.first().exists())
        assertEquals(96, temporaryFolder.root.listFiles()!!.size)
    }

    @Test fun `bl-obd prefix is a valid auxiliary log category and preserves newest`() {
        val older = createLog("bl-obd-1.txt", 1L)
        val newest = createLog("bl-obd-2.txt", 2L)

        DiagnosticLogStorage.pruneAuxiliaryLogs(temporaryFolder.root, "bl-obd-")

        assertTrue(newest.exists())
        assertTrue(older.exists())
    }

    @Test fun `unflushed active CAN file survives concurrent retention until released`() {
        val active = DiagnosticLogStorage.allocatePinned(temporaryFolder.root, "canbus_active")
        active.setLastModified(1L)
        repeat(96) { index -> createLog("canbus_completed_$index.txt", 100L + index) }
        try {
            DiagnosticLogStorage.pruneOldLogs(temporaryFolder.root, protectInterrupted = true)
            assertTrue(active.exists())
        } finally {
            DiagnosticLogStorage.unpin(active)
        }
        assertEquals(96, temporaryFolder.root.listFiles()!!.size)
    }

    @Test fun `overlapping exports retain auxiliary source until every pin is released`() {
        val source = createLog("diagnostic_source.txt", 1L)
        repeat(96) { index -> createLog("diagnostic_other_$index.txt", 100L + index) }
        DiagnosticLogStorage.pin(source)
        DiagnosticLogStorage.pin(source)
        try {
            DiagnosticLogStorage.unpin(source)
            DiagnosticLogStorage.pruneAuxiliaryLogs(temporaryFolder.root, "diagnostic_")
            assertTrue(source.exists())
        } finally {
            DiagnosticLogStorage.unpin(source)
        }
        assertEquals(96, temporaryFolder.root.listFiles()!!.size)
    }

    @Test fun `obd prefix retention caps completed files while keeping newest`() {
        val logs = (0 until 97).map { index ->
            createLog("obd_$index.txt", index.toLong()).apply {
                writeText("SESSION_START\nSESSION_STOP_MANUAL\n")
                check(setLastModified(index.toLong()))
            }
        }
        val canSibling = createLog("canbus_keep.txt", 0L).apply {
            writeText("SESSION_START\nSESSION_STOP_MANUAL\n")
            check(setLastModified(0L))
        }

        DiagnosticLogStorage.pruneOldLogs(temporaryFolder.root, protectInterrupted = true, prefix = "obd_")

        assertFalse(logs.first().exists())
        assertTrue(logs.last().exists())
        assertEquals(96, logs.count { it.exists() })
        assertTrue(canSibling.exists())
    }

    @Test fun `protected CAN saturation rejects new recording without deleting pending files`() {
        val pending = (0 until 96).map { index ->
            createLog("canbus_$index.txt", index.toLong()).apply {
                writeText("SESSION_START\nEXPORT_RETRY_PENDING attempt=0\nSESSION_STOP_MANUAL\n")
            }
        }
        val completed = createLog("canbus_completed.txt", 0L).apply {
            writeText("SESSION_START\nSESSION_STOP_MANUAL\n")
        }

        val error = assertThrows(IllegalStateException::class.java) {
            DiagnosticLogStorage.pruneAndEnsureCanCapacity(capacityDirectory(64L * MIB))
        }

        assertTrue(error.message.orEmpty().contains("96 registros CAN pendientes"))
        assertTrue(error.message.orEmpty().contains("copias locales se conservan"))
        assertTrue(pending.all { it.exists() })
        assertFalse(completed.exists())
    }

    @Test fun `unreadable CAN log remains protected across pruning and capacity check`() {
        repeat(95) { index ->
            createLog("canbus_pending_$index.txt", index.toLong()).writeText("SESSION_START\n")
        }
        val pending = temporaryFolder.root.listFiles()!!
        val unreadable = object : File(temporaryFolder.root, "canbus_unreadable.txt") {
            override fun isFile(): Boolean = true
            override fun delete(): Boolean = error("Unreadable log must be preserved")
        }
        val dir = object : File(temporaryFolder.root.path) {
            override fun listFiles(filter: FileFilter?): Array<File> =
                (pending + unreadable).filter { filter?.accept(it) != false }.toTypedArray()

            override fun getUsableSpace(): Long = 64L * MIB
        }

        val error = assertThrows(IllegalStateException::class.java) {
            DiagnosticLogStorage.pruneAndEnsureCanCapacity(dir)
        }

        assertTrue(error.message.orEmpty().contains("96 registros CAN pendientes"))
    }

    @Test fun `completed logs and autosaves do not consume pending capacity`() {
        repeat(95) { index ->
            createLog("canbus_pending_$index.txt", index.toLong()).writeText("SESSION_START\n")
        }
        createLog("canbus_completed.txt", 100L).writeText("SESSION_START\nSESSION_STOP_MANUAL\n")
        createLog("canbus_latest_autosave.txt", 100L).writeText("SESSION_START\n")

        DiagnosticLogStorage.ensureCanCapacity(capacityDirectory(16L * MIB))
    }

    @Test fun `low free space rejects CAN recording`() {
        val error = assertThrows(IllegalStateException::class.java) {
            DiagnosticLogStorage.ensureCanCapacity(capacityDirectory(16L * MIB - 1L))
        }

        assertTrue(error.message.orEmpty().contains("16 MiB libres"))
    }

    private fun createLog(name: String, modifiedAt: Long, bytes: Long = 0L): File =
        temporaryFolder.newFile(name).apply {
            RandomAccessFile(this, "rw").use { it.setLength(bytes) }
            check(setLastModified(modifiedAt))
        }

    private fun capacityDirectory(bytes: Long) = object : File(temporaryFolder.root.path) {
        override fun getUsableSpace(): Long = bytes
    }

    private companion object { const val MIB = 1024L * 1024L }
}
