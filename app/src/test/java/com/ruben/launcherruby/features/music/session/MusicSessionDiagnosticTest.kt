package com.ruben.launcherruby.features.music.session

import android.content.ComponentName
import android.media.MediaMetadata
import android.os.Handler
import android.os.Looper
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import io.mockk.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class MusicSessionDiagnosticTest {
    @Test fun diagnosticIsOptInBoundedAndContainsNoRawMetadata() {
        val context = RuntimeEnvironment.getApplication()
        val controller = MusicSessionConnectionController(context, ComponentName(context, "Listener"), Handler(Looper.getMainLooper()),
            { null }, {}, {}, {}, {}, {}, {})
        val record = controller.javaClass.getDeclaredMethod("recordCallback", String::class.java, MediaMetadata::class.java,
            Int::class.javaObjectType).apply { isAccessible = true }
        val metadata = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "private-title")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "private-artist").putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "private-id").build()
        val lines = mutableListOf<String>()
        mockkObject(CanBusDiagnosticLogger)
        try {
            every { CanBusDiagnosticLogger.isAcceptingEvents } returns false
            every { CanBusDiagnosticLogger.activeSessionToken } returns 1L
            every { CanBusDiagnosticLogger.log(any()) } answers { lines += firstArg<String>() }
            record.invoke(controller, "metadata", metadata, null)
            assertTrue(lines.isEmpty())
            every { CanBusDiagnosticLogger.isAcceptingEvents } returns true
            repeat(150) { record.invoke(controller, "metadata", metadata, null) }
            assertEquals(120, lines.size)
            assertTrue(lines.all { it.contains("artistPresent=true") && !it.contains("private-") })
            every { CanBusDiagnosticLogger.activeSessionToken } returns 2L
            record.invoke(controller, "queue", null, 3)
            assertEquals(121, lines.size)
            assertTrue(lines.last().contains("seq=1")); assertTrue(lines.last().contains("queueSize=3"))
        } finally { unmockkObject(CanBusDiagnosticLogger) }
    }
}
