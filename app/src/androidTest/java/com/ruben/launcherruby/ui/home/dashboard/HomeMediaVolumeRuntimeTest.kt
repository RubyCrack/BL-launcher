package com.ruben.launcherruby.ui.home.dashboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.os.Handler
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class HomeMediaVolumeRuntimeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun enteringClassicAndChangingVolumeNeverUseAudioBinderOnMain() {
        Fixture().use { f ->
            f.main { f.controller.start() }
            f.awaitVolume(5)
            assertFalse("Entering Classic must not query audio on Main", f.calls.any { it.second })
            f.main { f.increase.performClick() }
            f.awaitVolume(6)
            f.main {
                f.seek.progress = 12
                f.seek.changes!!.onProgressChanged(f.seek, 12, true)
            }
            f.drain()
            f.awaitVolume(12)
            assertEquals(12, f.current)
            assertFalse("Volume changes must not use audio Binder on Main", f.calls.any { it.second })
        }
    }

    @Test fun pausedControlsCannotSendAudioCommands() {
        Fixture().use { f ->
            f.main { f.controller.start() }
            f.awaitVolume(5)
            f.main { f.controller.stop(); f.calls.clear(); f.increase.performClick(); f.decrease.performClick() }
            f.drain()
            assertTrue("Paused controls must ignore delayed input", f.calls.isEmpty())
        }
    }

    @Test fun anotherStreamsBroadcastDoesNotQueryMusicVolume() {
        Fixture().use { f ->
            f.main { f.controller.start() }
            f.awaitVolume(5)
            f.main { activity ->
                f.calls.clear()
                val receiver = f.field("volumeReceiver").get(f.controller) as BroadcastReceiver
                receiver.onReceive(activity, Intent("android.media.VOLUME_CHANGED_ACTION")
                    .putExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", AudioManager.STREAM_ALARM))
            }
            f.drain()
            assertTrue("Alarm volume events must not query music", f.calls.isEmpty())
        }
    }

    @Test fun restartRejectsALateReadingFromThePreviousSession() {
        val firstEntered = CountDownLatch(1)
        val firstRelease = CountDownLatch(1)
        val secondEntered = CountDownLatch(1)
        val secondRelease = CountDownLatch(1)
        val reads = AtomicInteger()
        Fixture().use { f ->
            try {
                f.beforeRead = {
                    if (reads.incrementAndGet() == 1) {
                        firstEntered.countDown(); check(firstRelease.await(5, TimeUnit.SECONDS))
                    } else {
                        secondEntered.countDown(); check(secondRelease.await(5, TimeUnit.SECONDS))
                    }
                }
                f.main { f.controller.start() }
                assertTrue(firstEntered.await(3, TimeUnit.SECONDS))
                f.current = 7
                f.main { f.controller.stop(); f.seek.progress = 11; f.controller.start() }
                firstRelease.countDown()
                assertTrue(secondEntered.await(3, TimeUnit.SECONDS))
                instrumentation.waitForIdleSync()
                f.main { assertEquals("The retired session must not publish", 11, f.seek.progress) }
                secondRelease.countDown()
                f.awaitVolume(7)
            } finally { firstRelease.countDown(); secondRelease.countDown() }
        }
    }

    @Test fun relativeCommandsRemainOrderedBehindASlowReading() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        Fixture().use { f ->
            try {
                f.beforeRead = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                f.main { f.controller.start() }
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                f.main { f.increase.performClick(); f.decrease.performClick(); f.increase.performClick() }
                release.countDown()
                f.awaitVolume(6)
                assertEquals(listOf("adjust:1", "adjust:-1", "adjust:1"),
                    f.calls.map { it.first }.filter { it.startsWith("adjust:") })
            } finally { release.countDown() }
        }
    }

    @Test fun sliderBurstsConflateWithoutReorderingRelativeCommands() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        Fixture().use { f ->
            try {
                f.beforeRead = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                f.main { f.controller.start() }
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                f.main {
                    for (value in 1..10) f.seek.changes!!.onProgressChanged(f.seek, value, true)
                    f.increase.performClick()
                    for (value in 11..14) f.seek.changes!!.onProgressChanged(f.seek, value, true)
                }
                release.countDown()
                f.awaitVolume(14)
                assertEquals(listOf("set:10", "adjust:1", "set:14"),
                    f.calls.map { it.first }.filter { it != "read" })
            } finally { release.countDown() }
        }
    }

    @Test fun releaseDiscardsQueuedCommandsAndCannotPublishTheBlockedRead() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        Fixture().use { f ->
            try {
                f.beforeRead = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                f.main { f.seek.progress = 11; f.controller.start() }
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                lateinit var thread: Thread
                f.main {
                    thread = f.field("workerThread").get(f.controller) as Thread
                    f.increase.performClick()
                    f.controller.release()
                }
                release.countDown()
                thread.join(3_000L)
                assertFalse(thread.isAlive)
                instrumentation.waitForIdleSync()
                f.main { assertEquals(11, f.seek.progress); assertNull(f.seek.changes) }
                assertFalse(f.calls.any { it.first.startsWith("adjust:") })
            } finally { release.countDown() }
        }
    }

    @Test fun liveReadingsDoNotMoveTheSliderWhileTheUserIsDragging() {
        Fixture().use { f ->
            f.main { f.controller.start() }
            f.awaitVolume(5)
            f.main {
                f.seek.changes!!.onStartTrackingTouch(f.seek)
                f.seek.progress = 9
                f.current = 6
                f.broadcastMusic()
            }
            f.drain()
            f.main { assertEquals(9, f.seek.progress); f.seek.changes!!.onStopTrackingTouch(f.seek) }
            f.awaitVolume(6)
        }
    }

    @Test fun readAndCommandFailuresCanRecoverWithoutRestartingTheController() {
        Fixture().use { f ->
            f.beforeRead = { throw IllegalStateException("Controlled read failure") }
            f.main { f.controller.start() }
            f.drain()
            f.beforeRead = {}
            f.main { f.broadcastMusic() }
            f.awaitVolume(5)
            f.failCommands = true
            f.main {
                f.seek.progress = 12
                f.seek.changes!!.onProgressChanged(f.seek, 12, true)
            }
            f.awaitVolume(5)
            f.failCommands = false
            f.main { f.increase.performClick() }
            f.awaitVolume(6)
        }
    }

    private inner class Fixture : AutoCloseable {
        val scenario = ActivityScenario.launch(MapSettingsTestActivity::class.java)
        val calls = CopyOnWriteArrayList<Pair<String, Boolean>>()
        @Volatile var current = 5
        @Volatile var beforeRead: () -> Unit = {}
        @Volatile var failCommands = false
        lateinit var seek: TestSeekBar
        lateinit var decrease: View
        lateinit var increase: View
        lateinit var controller: HomeMediaVolumeController
        private val audio = object : MediaVolumeAccess {
            override fun read(): MediaVolumeState {
                record("read")
                val sample = current
                beforeRead()
                return MediaVolumeState.normalize(sample, 15)
            }
            override fun set(value: Int) {
                record("set:$value"); check(!failCommands); current = value.coerceIn(0, 15)
            }
            override fun adjust(direction: Int) {
                record("adjust:$direction"); check(!failCommands); current = (current + direction).coerceIn(0, 15)
            }
        }
        init {
            main { activity ->
                seek = TestSeekBar(activity)
                decrease = View(activity)
                increase = View(activity)
                activity.setContentView(LinearLayout(activity).apply {
                    addView(seek); addView(decrease); addView(increase)
                })
                controller = HomeMediaVolumeController(activity, seek, decrease, increase, audio)
            }
        }
        fun main(block: (MapSettingsTestActivity) -> Unit) { scenario.onActivity(block) }
        fun field(name: String) = controller.javaClass.getDeclaredField(name).apply { isAccessible = true }
        fun broadcastMusic() {
            (field("volumeReceiver").get(controller) as BroadcastReceiver)
                .onReceive(null, Intent("android.media.VOLUME_CHANGED_ACTION"))
        }
        fun drain() {
            val completed = CountDownLatch(1)
            val handler = field("workerHandler").get(controller) as Handler
            assertTrue(handler.post { completed.countDown() })
            assertTrue(completed.await(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
        }
        fun awaitVolume(expected: Int) {
            var matches = false
            val deadline = System.nanoTime() + 3_000_000_000L
            while (!matches && System.nanoTime() < deadline) {
                main { matches = seek.progress == expected && seek.max == 15 }
                if (!matches) Thread.sleep(10L)
            }
            assertTrue("Expected volume $expected", matches)
        }
        private fun record(name: String) { calls += name to (Looper.myLooper() == Looper.getMainLooper()) }
        override fun close() {
            val thread = field("workerThread").get(controller) as? Thread
            main { controller.release() }
            thread?.join(3_000L)
            assertFalse("Release must retire its worker", thread?.isAlive == true)
            scenario.close()
        }
    }

    private class TestSeekBar(context: Context) : SeekBar(context) {
        var changes: OnSeekBarChangeListener? = null
        override fun setOnSeekBarChangeListener(listener: OnSeekBarChangeListener?) {
            changes = listener
            super.setOnSeekBarChangeListener(listener)
        }
    }
}
