package com.ruben.launcherruby.core.storage

import android.content.ContextWrapper
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FileUtilsTest {
    @Test fun concurrentCopiesAreAtomicAndFailedCopiesPreserveThePreviousFile() = runBlocking {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(target.cacheDir, "copy-${UUID.randomUUID()}").apply { mkdirs() }
        val context = object : ContextWrapper(target) {
            override fun getFilesDir(): File = directory
        }
        try {
            val a = File(directory, "a").apply { writeBytes(ByteArray(64000) { 1 }) }
            val b = File(directory, "b").apply { writeBytes(ByteArray(64000) { 2 }) }
            val copyA = async { FileUtils.guardarImagenLocal(context, Uri.fromFile(a), "destination") }
            val copyB = async { FileUtils.guardarImagenLocal(context, Uri.fromFile(b), "destination") }
            assertNotNull(copyA.await())
            assertNotNull(copyB.await())
            val destination = File(directory, "destination")
            val before = destination.readBytes()
            assertTrue(before.contentEquals(a.readBytes()) || before.contentEquals(b.readBytes()))
            assertNull(FileUtils.guardarImagenLocal(context, Uri.fromFile(File(directory, "missing")), "destination"))
            assertArrayEquals(before, destination.readBytes())
            assertFalse(directory.listFiles()!!.any { it.extension == "tmp" })

            val unavailable = object : ContextWrapper(target) {
                override fun getFilesDir(): File = destination // A file cannot contain a temporary file.
            }
            assertNull(FileUtils.guardarImagenLocal(unavailable, Uri.fromFile(a), "destination"))
        } finally { directory.deleteRecursively() }
    }
}
