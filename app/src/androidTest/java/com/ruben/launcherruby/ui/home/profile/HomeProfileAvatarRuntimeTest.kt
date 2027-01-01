package com.ruben.launcherruby.ui.home.profile

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.widget.ImageView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeProfileAvatarRuntimeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun fallbackSupersedesTheQueuedPhoto() = Fixture().use { f ->
        lateinit var previous: Job
        f.main {
            f.controller.renderAvatar(f.view)
            previous = f.scope.coroutineContext[Job]!!.children.single()
            f.profiles.remove(Prefs.Key.FOTO_PAPA)
            f.controller.renderAvatar(f.view)
        }
        f.await(previous)
        f.main { assertEquals("A superseded photo replaced the fallback", ImageView.ScaleType.CENTER_INSIDE, f.view.scaleType) }
    }

    @Test fun changingProfileBeforeDeliveryShowsTheNewDriversPhoto() = Fixture().use { f ->
        lateinit var pending: Job
        f.main {
            f.profiles.putString(Prefs.Key.FOTO_RUBEN, f.secondPhoto.path)
            f.controller.renderAvatar(f.view)
            pending = f.scope.coroutineContext[Job]!!.children.single()
            f.profiles.putString(Prefs.Key.PERFIL_ACTIVO, ProfilePrefsManager.PROFILE_RUBEN)
        }
        f.await(pending)
        f.scope.coroutineContext[Job]!!.children.toList().forEach(f::await)
        f.main {
            assertEquals(ProfilePrefsManager.PROFILE_RUBEN, f.profiles.activeProfile)
            assertEquals(Color.BLUE, (f.view.drawable as BitmapDrawable).bitmap.getPixel(0, 0))
        }
    }

    @Test fun deletingPhotoBeforeDeliveryPreventsItFromReappearing() = Fixture().use { f ->
        lateinit var pending: Job
        f.main {
            f.controller.renderAvatar(f.view)
            pending = f.scope.coroutineContext[Job]!!.children.single()
            f.profiles.remove(Prefs.Key.FOTO_PAPA)
        }
        f.await(pending)
        f.main {
            assertNotNull(f.view.drawable)
            assertEquals(ImageView.ScaleType.CENTER_INSIDE, f.view.scaleType)
        }
    }

    @Test fun closingCancelsTheQueuedPhotoAndPreservesTheView() = Fixture().use { f ->
        lateinit var pending: Job
        f.main {
            f.controller.renderAvatar(f.view)
            pending = f.scope.coroutineContext[Job]!!.children.single()
            f.controller.close()
        }
        f.await(pending)
        assertTrue("Closing must cancel the pending avatar", pending.isCancelled)
        f.main { assertNull("Closed controller published an avatar", f.view.drawable) }
    }

    @Test fun cancellationOfThePresentationScopePreventsDelivery() = Fixture().use { f ->
        lateinit var pending: Job
        f.main {
            f.controller.renderAvatar(f.view)
            pending = f.scope.coroutineContext[Job]!!.children.single()
            f.scope.cancel()
        }
        f.await(pending)
        f.main { assertNull(f.view.drawable) }
    }

    @Test fun deliveredPhotoRemainsValidAfterClosing() = Fixture().use { f ->
        lateinit var pending: Job
        f.main {
            f.controller.renderAvatar(f.view)
            pending = f.scope.coroutineContext[Job]!!.children.single()
        }
        f.await(pending)
        f.main {
            val bitmap = (f.view.drawable as BitmapDrawable).bitmap
            assertEquals(Color.RED, bitmap.getPixel(0, 0))
            assertEquals(ImageView.ScaleType.CENTER_CROP, f.view.scaleType)
            assertNull(f.view.imageTintList)
            f.controller.close()
            assertFalse("The view owns its delivered bitmap", bitmap.isRecycled)
        }
    }

    private inner class Fixture : AutoCloseable {
        private val target = instrumentation.targetContext
        private val prefix = "avatar-${UUID.randomUUID()}-"
        private val stores = mutableSetOf<String>()
        private val photo = File(target.cacheDir, "${prefix}photo.png")
        val secondPhoto = File(target.cacheDir, "${prefix}second.png")
        private val scenario = ActivityScenario.launch(MapSettingsTestActivity::class.java)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        lateinit var profiles: ProfilePrefsManager
        lateinit var controller: HomeProfileSwitchController
        lateinit var view: ImageView

        init {
            val source = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            try {
                source.eraseColor(Color.RED)
                photo.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                source.eraseColor(Color.BLUE)
                secondPhoto.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { source.recycle() }
            main { activity ->
                val context = object : ContextWrapper(target) {
                    override fun getApplicationContext(): Context = this
                    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                        stores += prefix + name
                        return target.getSharedPreferences(prefix + name, mode)
                    }
                }
                context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
                    .putString(Prefs.Key.PERFIL_ACTIVO, "PAPA").commit()
                profiles = ProfilePrefsManager(context)
                profiles.putString(Prefs.Key.FOTO_PAPA, photo.path)
                view = ImageView(activity)
                controller = HomeProfileSwitchController(activity, profiles, scope)
            }
        }

        fun main(action: (MapSettingsTestActivity) -> Unit) { scenario.onActivity(action) }
        fun await(job: Job) { runBlocking { withTimeout(3_000L) { job.join() } } }

        override fun close() {
            var delivered: Bitmap? = null
            main {
                controller.close()
                scope.cancel()
                delivered = (view.drawable as? BitmapDrawable)?.bitmap
                view.setImageDrawable(null)
            }
            await(scope.coroutineContext[Job]!!)
            scenario.close()
            delivered?.takeUnless { it.isRecycled }?.recycle()
            photo.delete()
            secondPhoto.delete()
            stores.forEach { target.deleteSharedPreferences(it) }
        }
    }
}
