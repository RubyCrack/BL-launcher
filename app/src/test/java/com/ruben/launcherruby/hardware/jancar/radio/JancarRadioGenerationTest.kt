package com.ruben.launcherruby.hardware.jancar.radio

import android.app.Application
import android.os.IBinder
import com.ruben.launcherruby.hardware.jancar.connection.BinderSession
import io.mockk.mockk
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class JancarRadioGenerationTest {
    @Test fun delayedDeadObjectCannotDisconnectReusedBinder() {
        val client = JancarRadioClient
        val session = client.javaClass.getDeclaredField("binderSession").apply { isAccessible = true }
            .get(client) as BinderSession
        assumeTrue("Do not replace an active radio Binder", session.binder == null)
        val reused = mockk<IBinder>(relaxed = true)
        try {
            val stale = session.attach(reused) {}!!
            session.invalidate()
            val current = session.attach(reused) {}!!
            client.javaClass.getDeclaredMethod("handleDeadBinder", IBinder::class.java, Long::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(client, reused, stale.generation)
            assertSame(reused, session.binder)
            assertSame(reused, current.binder)
        } finally {
            session.invalidate()
        }
    }
}
