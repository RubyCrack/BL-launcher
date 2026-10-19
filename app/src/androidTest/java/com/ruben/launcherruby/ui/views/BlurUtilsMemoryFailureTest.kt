package com.ruben.launcherruby.ui.views

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropGeometry
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropProfile
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BlurUtilsMemoryFailureTest {
    private val geometry = HomeMusicBackdropGeometry(HomeMusicBackdropProfile.CLASSIC, 320, 180)

    @Test fun memoryFailureRecyclesTemporaryWithoutRecyclingSourceAndNextRenderSucceeds() {
        val source = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        var temporary: Bitmap? = null
        try {
            val failed = BlurUtils.createMusicBackdrop(source, geometry) {
                temporary = it
                throw OutOfMemoryError("Simulated output allocation failure")
            }
            assertNull(failed)
            assertTrue(requireNotNull(temporary).isRecycled)
            assertFalse(source.isRecycled)
            val recovered = requireNotNull(BlurUtils.createMusicBackdrop(source, geometry))
            try {
                assertFalse(recovered.isRecycled)
                assertFalse(recovered.isMutable)
                assertEquals(320, recovered.width)
                assertEquals(180, recovered.height)
            } finally { recovered.recycle() }
        } finally { source.recycle() }
    }

    @Test fun unrelatedFatalErrorStillRecyclesTemporaryAndPropagates() {
        val source = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        var temporary: Bitmap? = null
        val failure = AssertionError("Unexpected renderer failure")
        try {
            try {
                BlurUtils.createMusicBackdrop(source, geometry) {
                    temporary = it
                    throw failure
                }
                fail("Unexpected fatal errors must propagate")
            } catch (caught: AssertionError) {
                assertSame(failure, caught)
            }
            assertTrue(requireNotNull(temporary).isRecycled)
            assertFalse(source.isRecycled)
        } finally { source.recycle() }
    }
}
