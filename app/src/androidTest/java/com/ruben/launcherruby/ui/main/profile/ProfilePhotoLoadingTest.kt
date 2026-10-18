package com.ruben.launcherruby.ui.main.profile

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.StrictMode
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

@RunWith(AndroidJUnit4::class)
class ProfilePhotoLoadingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private class Queue : CoroutineDispatcher() {
        private val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.add(block) }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    @Test fun cancellationBeforeMainDeliveryRecyclesTheUnpublishedBitmap() = withPhoto { path ->
        val main = Queue()
        val io = Queue()
        val scope = CoroutineScope(SupervisorJob() + main)
        lateinit var bitmap: Bitmap
        lateinit var controller: MainProfilePhotoController
        instrumentation.runOnMainSync {
            controller = MainProfilePhotoController(scope, io) { _, _ ->
                Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).also { bitmap = it }
            }
            controller.show(ProfilePhotoSlot.PAPA, path, 8, ImageView(instrumentation.targetContext),
                R.drawable.ic_sidebar_user) { true }
            main.drain()
        }
        io.drain()
        instrumentation.runOnMainSync { main.drain() }
        io.drain()
        assertFalse(bitmap.isRecycled)
        instrumentation.runOnMainSync { controller.release(); main.drain(); scope.cancel() }
        assertTrue(bitmap.isRecycled)
    }

    @Test fun pendingPhotoIsSharedAndFileMetadataIsReadOutsideMain() = withPhoto { path ->
        val main = Queue()
        val io = Queue()
        val scope = CoroutineScope(SupervisorJob() + main)
        var decodes = 0
        lateinit var controller: MainProfilePhotoController
        lateinit var view: ImageView
        try {
            instrumentation.runOnMainSync {
                controller = MainProfilePhotoController(scope, io) { _, _ ->
                    assertNotEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
                    decodes++
                    Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
                }
                view = ImageView(instrumentation.targetContext)
                val violations = mutableListOf<String>()
                val oldPolicy = StrictMode.getThreadPolicy()
                StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads()
                    .penaltyListener({ it.run() }) { violations.add(it.toString()) }.build())
                try {
                    repeat(20) { controller.show(ProfilePhotoSlot.PAPA, path, 8, view, R.drawable.ic_sidebar_user) { true } }
                    main.drain()
                } finally { StrictMode.setThreadPolicy(oldPolicy) }
                assertTrue("Main performed disk reads: $violations", violations.isEmpty())
                assertEquals(1, scope.coroutineContext[Job]!!.children.count())
            }
            io.drain()
            instrumentation.runOnMainSync { main.drain() }
            io.drain()
            instrumentation.runOnMainSync {
                main.drain()
                assertEquals(Color.BLUE, (view.drawable as BitmapDrawable).bitmap.getPixel(0, 0))
            }
            assertEquals(1, decodes)
        } finally {
            instrumentation.runOnMainSync { controller.release(); scope.cancel(); main.drain() }
        }
    }

    private fun withPhoto(test: (String) -> Unit) {
        val file = File(instrumentation.targetContext.cacheDir, "photo-${UUID.randomUUID()}.png")
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            test(file.path)
        } finally { bitmap.recycle(); file.delete() }
    }
}
