package com.ruben.launcherruby.ui.home.dashboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Binder
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 28, maxSdkVersion = 28)
class HomeMediaVolumeRuntimeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun enteringClassicAndChangingVolumeNeverUseAudioBinderOnMain() {
        Fixture().use { f ->
            f.main { f.controller.start() }
            f.awaitVolume(5)
            assertFalse("Entering Classic must not query audio on Main", f.calls.any { it.second })
            f.main { f.increase.performClick() }
            f.awaitVolume(6)
            assertFalse("Volume changes must not use audio Binder on Main", f.calls.any { it.second })
        }
    }

    @Test fun pausedControlsCannotSendAudioCommands() {
        Fixture().use { f ->
            f.main { f.controller.start() }
            f.awaitVolume(5)
            f.main { f.controller.stop(); f.calls.clear(); f.increase.performClick(); f.decrease.performClick() }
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
            assertTrue("Alarm volume events must not query music", f.calls.isEmpty())
        }
    }

    private inner class Fixture : AutoCloseable {
        val scenario = ActivityScenario.launch(MapSettingsTestActivity::class.java)
        val calls = CopyOnWriteArrayList<Pair<String, Boolean>>()
        @Volatile var current = 5
        lateinit var seek: SeekBar
        lateinit var decrease: View
        lateinit var increase: View
        lateinit var controller: HomeMediaVolumeController
        private val audio = instrumentation.targetContext.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        private val serviceField = AudioManager::class.java.getDeclaredField("sService").apply { isAccessible = true }
        private val original = run { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC); serviceField.get(null) }
        private val service = Proxy.newProxyInstance(serviceField.type.classLoader, arrayOf(serviceField.type)) { _, method, args ->
            when (method.name) {
                "getStreamVolume" -> { record(method.name); current }
                "getStreamMaxVolume" -> { record(method.name); 15 }
                "setStreamVolume" -> { record(method.name); current = args!![1] as Int; null }
                "adjustStreamVolume" -> { record(method.name); current = (current + (args!![1] as Int)).coerceIn(0, 15); null }
                "playSoundEffect", "playSoundEffectVolume" -> null
                "asBinder" -> Binder()
                else -> method.invoke(original, *(args ?: emptyArray()))
            }
        }
        init {
            serviceField.set(null, service)
            main { activity ->
                seek = SeekBar(activity)
                decrease = View(activity)
                increase = View(activity)
                activity.setContentView(LinearLayout(activity).apply {
                    addView(seek); addView(decrease); addView(increase)
                })
                controller = HomeMediaVolumeController(activity, seek, decrease, increase)
            }
        }
        fun main(block: (MapSettingsTestActivity) -> Unit) { scenario.onActivity(block) }
        fun field(name: String) = controller.javaClass.getDeclaredField(name).apply { isAccessible = true }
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
            main { controller.release() }
            serviceField.set(null, original)
            scenario.close()
        }
    }
}
