package com.ruben.launcherruby.hardware.apps

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppRegistryManagerTest {

    private lateinit var previousMcuState: McuState

    @Before
    fun setUp() {
        previousMcuState = mcuStateFlow().value
        resetManagerState()
    }

    @After
    fun tearDown() {
        resetManagerState()
        mcuStateFlow().value = previousMcuState
    }

    @Test
    fun extraReplacingOnPackageRemovedDoesNotInvalidateCachesOrScheduleRescan() = runTest {
        val pkg = "com.example.updating"
        val registry = registryCache()
        registry.load { listOf(AppInfo("Updating", pkg, "$pkg.Main")) }
        AppIconCache.loadCached(pkg) { ColorDrawable(Color.RED) }

        val intent = Intent(Intent.ACTION_PACKAGE_REMOVED, Uri.parse("package:$pkg"))
            .putExtra(Intent.EXTRA_REPLACING, true)
        packageReceiver().onReceive(RuntimeEnvironment.getApplication(), intent)

        assertNotNull(AppIconCache[pkg])
        assertEquals(0L, registry.state.value!!.single().iconRevision)
        assertNull(rescanJob())
    }

    @Test
    fun packageChangesDuringAccOffRefreshThePublishedListOnWake() = runBlocking<Unit> {
        val pkg = "com.example.asleep"
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions("${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val registry = registryCache()
        registry.load { listOf(AppInfo("Asleep", pkg, "$pkg.Main")) }
        AppIconCache.loadCached(pkg) { ColorDrawable(Color.BLUE) }

        mcuStateFlow().value = McuState(accActive = true, powerAwake = true)
        packageReceiver().onReceive(context, Intent(Intent.ACTION_PACKAGE_CHANGED, Uri.parse("package:$pkg")))
        val pending = checkNotNull(rescanJob())

        mcuStateFlow().value = McuState(accActive = false, powerAwake = false)
        packageReceiver().onReceive(context, Intent(Intent.ACTION_PACKAGE_REMOVED, Uri.parse("package:$pkg")))
        assertTrue(pending.isCancelled)
        assertNull(AppIconCache[pkg])
        assertEquals(pkg, AppRegistryManager.getCachedApps()!!.single().packageName)

        mcuStateFlow().value = McuState()
        withTimeout(5_000L) {
            AppRegistryManager.state.first { apps -> apps != null && apps.none { it.packageName == pkg } }
        }
    }

    @Test
    fun prewarmRequestedDuringAccOffPublishesAppsOnWake() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions("${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        mcuStateFlow().value = McuState(accActive = false, powerAwake = false)
        AppRegistryManager.prewarm(context)
        assertTrue(isReceiverRegistered())
        assertNull(AppRegistryManager.getCachedApps())

        mcuStateFlow().value = McuState()
        withTimeout(5_000L) { AppRegistryManager.state.first { it != null } }
    }

    @Test
    fun ensureReceiverRegisteredFailureLeavesFlagFalseAndRecoversOnNextCall() = runTest {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val failingContext = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun registerReceiver(
                receiver: BroadcastReceiver?,
                filter: IntentFilter?,
                flags: Int
            ): Intent? = throw SecurityException("denied")

            override fun registerReceiver(
                receiver: BroadcastReceiver?,
                filter: IntentFilter?,
                broadcastPermission: String?,
                scheduler: Handler?,
                flags: Int
            ): Intent? = throw SecurityException("denied")

            override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? =
                throw SecurityException("denied")

            override fun registerReceiver(
                receiver: BroadcastReceiver?,
                filter: IntentFilter?,
                broadcastPermission: String?,
                scheduler: Handler?
            ): Intent? = throw SecurityException("denied")
        }

        AppRegistryManager.loadApps(failingContext)
        assertFalse(isReceiverRegistered())

        val pkg = "com.example.missed"
        AppIconCache.loadCached(pkg) { ColorDrawable(Color.RED) }
        val component = android.content.ComponentName(pkg, "$pkg.Main")
        val pm = shadowOf(app.packageManager)
        pm.addActivityIfNotPresent(component).exported = true
        pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        })
        val refreshed = AppRegistryManager.loadApps(app)
        assertTrue(isReceiverRegistered())
        assertNull("Icons from the unobserved period must be dropped", AppIconCache[pkg])
        assertTrue("Packages added during the registration gap must appear", refreshed.any { it.packageName == pkg })
        assertTrue(refreshed === AppRegistryManager.loadApps(app))
    }

    @Test fun cancelledSelectorStopsResolvingPackagesAfterTheCurrentLookup() = runTest {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        registryCache().load { List(30) { AppInfo("App $it", "example.app$it", "Main") } }
        var lookups = 0
        val request = async(Dispatchers.Default) {
            val job = currentCoroutineContext()[Job]!!
            val pm = mockk<PackageManager>()
            every { pm.getLaunchIntentForPackage(any()) } answers {
                lookups++
                job.cancel()
                null
            }
            AppRegistryManager.loadPackageApps(object : ContextWrapper(app) {
                override fun getApplicationContext(): Context = this
                override fun getPackageManager() = pm
            })
        }
        request.join()
        assertTrue(request.isCancelled)
        assertEquals(1, lookups)
    }

    @Test fun drawerOnlyQueriesDefaultsWhenAPackageHasSeveralActivities() = runTest {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val pkg = "example.nav"
        fun activity(label: String) = ResolveInfo().apply {
            nonLocalizedLabel = label
            activityInfo = ActivityInfo().apply { packageName = pkg; name = "$pkg.$label"; exported = true }
        }
        val first = activity("First")
        val preferred = activity("Preferred")
        var choices = listOf(first)
        val flags = mutableListOf<Int>()
        val pm = mockk<PackageManager>()
        every { pm.queryIntentActivities(any(), any<Int>()) } answers {
            val flag = secondArg<Int>()
            flags += flag
            if (flag == 0) choices else listOf(preferred)
        }
        every { pm.getActivityInfo(any(), 0) } throws PackageManager.NameNotFoundException()
        every { pm.getLaunchIntentForPackage(any()) } returns null
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getPackageManager() = pm
        }
        assertEquals("$pkg.First", AppRegistryManager.loadApps(context).single().activityName)
        assertEquals(listOf(0), flags)
        flags.clear()
        choices = listOf(first, preferred)
        registryCache().invalidate(pkg)
        assertEquals("$pkg.Preferred", AppRegistryManager.loadApps(context).single().activityName)
        assertEquals(listOf(0, PackageManager.MATCH_DEFAULT_ONLY), flags)
    }

    @Test fun cancellingColdDiscoveryStopsBeforeTheOemCatalog() = runTest {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        var queries = 0
        val request = async {
            val job = currentCoroutineContext()[Job]!!
            val pm = mockk<PackageManager>()
            every { pm.queryIntentActivities(any(), any<Int>()) } answers {
                queries++
                job.cancel()
                emptyList()
            }
            every { pm.getActivityInfo(any(), 0) } answers {
                queries++
                throw PackageManager.NameNotFoundException()
            }
            every { pm.getLaunchIntentForPackage(any()) } returns null
            AppRegistryManager.loadApps(object : ContextWrapper(app) {
                override fun getApplicationContext(): Context = this
                override fun getPackageManager() = pm
            })
        }
        request.join()
        assertTrue(request.isCancelled)
        assertEquals(1, queries)
        assertNull(AppRegistryManager.getCachedApps())
    }

    @Test
    fun loadPackageAppsHopsOffMainLooperWhenCalledFromMainAndRunsInlineOffMain() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val pkg = "com.jancar.radio"
        val activityName = "com.jancar.radio.activity.RadioMainActivity"
        shadowOf(app.packageManager).installPackage(
            PackageInfo().apply {
                packageName = pkg
                applicationInfo = ApplicationInfo().apply { packageName = pkg }
                activities = arrayOf(
                    ActivityInfo().apply {
                        packageName = pkg
                        name = activityName
                        exported = true
                        applicationInfo = ApplicationInfo().apply { packageName = pkg }
                    }
                )
            }
        )

        val observedLoopers = mutableListOf<Looper?>()
        val observedThreads = mutableListOf<Thread>()
        val recordingPm = mockk<PackageManager>(relaxed = true) {
            every { getActivityInfo(any<android.content.ComponentName>(), any<Int>()) } answers {
                observedLoopers += Looper.myLooper()
                observedThreads += Thread.currentThread()
                app.packageManager.getActivityInfo(firstArg<android.content.ComponentName>(), secondArg<Int>())
            }
            every { getLaunchIntentForPackage(any()) } answers {
                observedLoopers += Looper.myLooper()
                observedThreads += Thread.currentThread()
                app.packageManager.getLaunchIntentForPackage(firstArg())
            }
        }
        val recordingContext = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getPackageManager(): PackageManager = recordingPm
        }

        runBlocking {
            registryCache().load { listOf(AppInfo("Radio", pkg, activityName)) }
        }

        // 1. Invoked on Main Looper -> must hop off Main to DispatcherProvider.telemetry.
        val done = java.util.concurrent.CountDownLatch(1)
        val mainScope = CoroutineScope(Dispatchers.Main.immediate)
        try {
            mainScope.launch {
                AppRegistryManager.loadPackageApps(recordingContext)
                done.countDown()
            }
            val deadlineNs = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
            while (!done.await(10, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                check(System.nanoTime() < deadlineNs) { "Timed out waiting for loadPackageApps on Main" }
                shadowOf(Looper.getMainLooper()).idle()
            }
        } finally {
            mainScope.cancel()
        }
        assertTrue(observedLoopers.isNotEmpty())
        assertTrue(observedLoopers.all { it != Looper.getMainLooper() })

        // 2. Invoked off Main -> runs inline on caller thread without hopping.
        observedLoopers.clear()
        observedThreads.clear()
        val callerThread = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val expectedThread = callerThread.submit<Thread> {
                runBlocking { AppRegistryManager.loadPackageApps(recordingContext) }
                Thread.currentThread()
            }.get()
            assertTrue(observedThreads.isNotEmpty())
            assertTrue(observedThreads.all { it === expectedThread })
        } finally {
            callerThread.shutdownNow()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun resetManagerState() {
        rescanJob()?.cancel()
        setField(AppRegistryManager, "rescanJob", null)
        setField(AppRegistryManager, "receiverRegistered", false)
        setField(AppRegistryManager, "registrationGap", false)
        val registry = registryCache()
        (getField(registry, "mutableState") as MutableStateFlow<List<AppInfo>?>).value = null
        setField(registry, "revision", 0L)
        setField(registry, "loadedRevision", -1L)
        (getField(registry, "packageRevisions") as MutableMap<String, Long>).clear()
        AppIconCache.trim()
    }

    private fun registryCache(): AppRegistryCache =
        getField(AppRegistryManager, "registry") as AppRegistryCache

    private fun packageReceiver(): BroadcastReceiver =
        getField(AppRegistryManager, "packageReceiver") as BroadcastReceiver

    private fun rescanJob(): Job? =
        getField(AppRegistryManager, "rescanJob") as Job?

    private fun isReceiverRegistered(): Boolean =
        AppRegistryManager.javaClass.getDeclaredField("receiverRegistered").apply { isAccessible = true }
            .getBoolean(AppRegistryManager)

    @Suppress("UNCHECKED_CAST")
    private fun mcuStateFlow(): MutableStateFlow<McuState> =
        getField(JancarMcuEventMonitor, "_state") as MutableStateFlow<McuState>

    private fun getField(owner: Any, name: String): Any? =
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner)

    private fun setField(owner: Any, name: String, value: Any?) {
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(owner, value)
    }
}
