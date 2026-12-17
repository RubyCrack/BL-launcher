package com.ruben.launcherruby.core.updater

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OtaStartupRuntimeTest {
    @Test fun automaticPreparationUsesRealServiceAndLeavesVerifiedReadyNotification() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val cache = File(context.filesDir, "updates")
        assumeTrue("Do not touch existing update payloads", cache.listFiles().orEmpty().isEmpty())
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val savedEnabled = if (prefs.contains(Prefs.Key.OTA_PREPARE_ON_START)) prefs.getBoolean(Prefs.Key.OTA_PREPARE_ON_START, false) else null
        val savedChannel = prefs.getString(Prefs.Key.OTA_CHANNEL, null)
        @Suppress("UNCHECKED_CAST")
        val state = OtaUpdater.javaClass.getDeclaredField("mutableState").apply { isAccessible = true }
            .get(null) as MutableStateFlow<OtaState>
        val previousState = state.value
        val previousChannel = OtaUpdater.channel
        assumeTrue(previousState.phase != OtaState.Phase.DOWNLOADING)
        val clientField = OtaUpdater.javaClass.getDeclaredField("client").apply { isAccessible = true }
        val originalClient = clientField.get(null) as OkHttpClient
        val bytes = instrumentation.context.assets.open("ota-update.apk").use { it.readBytes() }
        val code = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode + 1
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val url = "https://github.com/RubyCrack/BL-launcher-releases/releases/download/v99.0.0/update.apk"
        val json = JSONObject().put("tag_name", "v99.0.0").put("body", "versionCode: $code")
            .put("draft", false).put("prerelease", false).put("assets", JSONArray().put(JSONObject()
                .put("name", "update.apk").put("browser_download_url", url).put("size", bytes.size)
                .put("digest", "sha256:$digest"))).toString()
        val catalogCalls = AtomicInteger()
        val apkCalls = AtomicInteger()
        clientField.set(null, originalClient.newBuilder().addInterceptor { chain ->
            val body = if (chain.request().url.host == "api.github.com") {
                assertEquals(
                    "https://api.github.com/repos/RubyCrack/BL-launcher-releases/releases/latest",
                    chain.request().url.toString()
                )
                catalogCalls.incrementAndGet()
                json.toResponseBody()
            } else {
                assertEquals(url, chain.request().url.toString())
                apkCalls.incrementAndGet()
                bytes.toResponseBody()
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("local signed fixture").body(body).build()
        }.build())
        val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            state.value = OtaState()
            assertTrue(OtaUpdater.selectChannel(OtaChannel.STABLE))
            prefs.edit().putBoolean(Prefs.Key.OTA_PREPARE_ON_START, true)
                .putString(Prefs.Key.OTA_CHANNEL, "stable").commit()
            notifications.cancel(OtaUpdateNotifications.STATUS_ID)
            ActivityScenario.launch(MapSettingsTestActivity::class.java).use {
                val startup = OtaStartupUpdates(scope)
                instrumentation.runOnMainSync { startup.start(context); startup.start(context) }
                val deadline = System.nanoTime() + 15_000_000_000L
                var ready: Notification? = null
                while (System.nanoTime() < deadline) {
                    instrumentation.waitForIdleSync()
                    ready = notifications.activeNotifications.firstOrNull { entry ->
                        entry.id == OtaUpdateNotifications.STATUS_ID && entry.notification.extras
                            .getCharSequence(Notification.EXTRA_TITLE)?.toString() == "Actualización lista para instalar"
                    }?.notification
                    if (state.value.phase == OtaState.Phase.READY && ready != null &&
                        scope.coroutineContext[Job]!!.children.none()) break
                    Thread.sleep(10)
                }
                assertEquals(state.value.message, OtaState.Phase.READY, state.value.phase)
                assertNotNull(ready)
                assertEquals(0, ready!!.flags and Notification.FLAG_ONGOING_EVENT)
                assertTrue(File(cache, "$digest.apk").isFile)
                assertEquals(1, catalogCalls.get())
                assertEquals(1, apkCalls.get())
            }
        } finally {
            scope.cancel()
            context.stopService(android.content.Intent(context, OtaDownloadService::class.java))
            instrumentation.waitForIdleSync()
            clientField.set(null, originalClient)
            prefs.edit().apply {
                if (savedEnabled == null) remove(Prefs.Key.OTA_PREPARE_ON_START) else putBoolean(Prefs.Key.OTA_PREPARE_ON_START, savedEnabled)
                if (savedChannel == null) remove(Prefs.Key.OTA_CHANNEL) else putString(Prefs.Key.OTA_CHANNEL, savedChannel)
            }.commit()
            notifications.cancel(OtaUpdateNotifications.STATUS_ID)
            notifications.cancel(OtaUpdateNotifications.PROGRESS_ID)
            state.value = OtaState()
            OtaUpdater.selectChannel(previousChannel)
            state.value = previousState
            listOf("apk", "part", "json", "json.tmp").forEach { File(cache, "$digest.$it").delete() }
        }
    }
}
