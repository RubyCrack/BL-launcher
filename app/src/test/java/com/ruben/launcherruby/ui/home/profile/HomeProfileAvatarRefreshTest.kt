package com.ruben.launcherruby.ui.home.profile

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.widget.ImageView
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeProfileAvatarRefreshTest {
    @Test fun refreshedPhotoReplacesTheOldBitmapAndKeepsTheBoundAction() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = owner.get()
        val context = RuntimeEnvironment.getApplication()
        val profiles = ProfilePrefsManager(context)
        profiles.setActiveProfile("PAPA")
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val controller = HomeProfileSwitchController(activity, profiles, scope)
        val button = ImageView(activity)
        val delivered = mutableListOf<Bitmap>()
        val files = listOf(File(context.cacheDir, "avatar-before.png"), File(context.cacheDir, "avatar-after.png"))
        try {
            for ((file, color) in files.zip(listOf(Color.RED, Color.BLUE))) {
                val image = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                try {
                    image.eraseColor(color)
                    file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                } finally { image.recycle() }
            }
            profiles.putString(Prefs.Key.FOTO_PAPA, files.first().path)
            controller.bind(button)
            scope.coroutineContext[Job]!!.children.toList().forEach { it.join() }
            delivered += (button.drawable as BitmapDrawable).bitmap
            assertEquals(Color.RED, delivered.last().getPixel(0, 0))

            profiles.putString(Prefs.Key.FOTO_PAPA, files.last().path)
            controller.renderAvatar(button)
            scope.coroutineContext[Job]!!.children.toList().forEach { it.join() }
            delivered += (button.drawable as BitmapDrawable).bitmap
            assertEquals(Color.BLUE, delivered.last().getPixel(0, 0))
            assertTrue(button.hasOnClickListeners())

            profiles.remove(Prefs.Key.FOTO_PAPA)
            controller.renderAvatar(button)
            assertEquals(ImageView.ScaleType.CENTER_INSIDE, button.scaleType)
            assertTrue(button.hasOnClickListeners())
        } finally {
            controller.close()
            scope.cancel()
            owner.pause().stop().destroy()
            button.setImageDrawable(null)
            delivered.forEach { it.recycle() }
            files.forEach { it.delete() }
            Dispatchers.resetMain()
        }
    }
}
