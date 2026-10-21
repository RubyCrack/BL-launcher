package com.ruben.launcherruby.hardware.canbus

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient.CarServiceState
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TelemetrySourceSelectionTest {
    @Test fun selectedAutoAiMustNotUseRetainedIcarSpeed() = withManager { manager,prefs ->
        val now=SystemClock.elapsedRealtime()
        manager.onCarServiceState(CarServiceState(connected=true,speed=72,rpm=1900,
            lastSampleAtMs=now,lastSpeedAtMs=now,lastRpmAtMs=now))
        assertEquals(72,manager.resolvedSpeedSnapshot()!!.speedKmh)
        val deadline = SystemClock.elapsedRealtime() + 3_000L
        while (manager.state.value.canSpeed != 72 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(10)
        val original = manager.state.value
        assertEquals(72, original.canSpeed)
        prefs.putString(Prefs.Key.TELEMETRY_SOURCE,CarTelemetryManager.SOURCE_AUTOAI)
        manager.refreshTelemetrySource()
        assertNull("AutoAI selected with no AutoAI sample must not resolve ICar speed",manager.resolvedSpeedSnapshot())
        val fresh = SystemClock.elapsedRealtime()
        manager.onNativeCanState(NativeCanState(connected=true,speed=53,rpm=1700,
            lastDashboardAtMs=fresh,lastSpeedAtMs=fresh,lastRpmAtMs=fresh))
        assertEquals(53, manager.resolvedSpeedSnapshot()!!.speedKmh)
        assertNull("An old emission cannot borrow the replacement source's clock", manager.resolvedSpeedSnapshot(original))
    }

    @Test fun sourceSwitchMustRejectIcarCallbackAlreadyWaitingForStateLock() = withManager { manager,prefs ->
        val stateLock=field(manager,"stateLock").get(manager)!!
        val failure=AtomicReference<Throwable?>()
        val now=SystemClock.elapsedRealtime()
        val worker=Thread({ try {
            manager.onCarServiceState(CarServiceState(connected=true,speed=0,rpm=0,
                lastSampleAtMs=now,lastSpeedAtMs=now,lastRpmAtMs=now))
        } catch(t:Throwable) { failure.set(t) } },"icar-source-race")
        synchronized(stateLock) {
            worker.start()
            val deadline=SystemClock.elapsedRealtime()+3000
            while(worker.state!=Thread.State.BLOCKED && SystemClock.elapsedRealtime()<deadline) Thread.yield()
            assertEquals(Thread.State.BLOCKED,worker.state)
            prefs.putString(Prefs.Key.TELEMETRY_SOURCE,CarTelemetryManager.SOURCE_AUTOAI)
            manager.refreshTelemetrySource()
            manager.onNativeCanState(NativeCanState(connected=true,speed=53,rpm=1700,
                lastDashboardAtMs=now,lastSpeedAtMs=now,lastRpmAtMs=now))
        }
        worker.join(3000)
        assertFalse(worker.isAlive)
        failure.get()?.let { throw AssertionError(it) }
        assertEquals("ICar callback from disabled source replaced the AutoAI speed",53,manager.resolvedSpeedSnapshot()!!.speedKmh)
    }

    private fun withManager(body:(CarTelemetryManager,ProfilePrefsManager)->Unit) {
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        val names=mutableSetOf<String>()
        val prefix="telemetry-audit-${UUID.randomUUID()}-"
        val context=object:ContextWrapper(target.applicationContext) {
            override fun getApplicationContext():Context=this
            override fun getSharedPreferences(name:String,mode:Int)=super.getSharedPreferences(prefix+name,mode).also { names+=prefix+name }
        }
        val prefs=ProfilePrefsManager(context)
        prefs.putString(Prefs.Key.TELEMETRY_SOURCE,CarTelemetryManager.SOURCE_AUTO)
        val manager=CarTelemetryManager(context,prefs)
        try { body(manager,prefs) } finally {
            manager.desregistrar()
            (field(manager,"scope").get(manager) as CoroutineScope).cancel()
            names.forEach(target::deleteSharedPreferences)
        }
    }
    private fun field(owner:Any,name:String)=owner.javaClass.getDeclaredField(name).apply { isAccessible=true }
}
