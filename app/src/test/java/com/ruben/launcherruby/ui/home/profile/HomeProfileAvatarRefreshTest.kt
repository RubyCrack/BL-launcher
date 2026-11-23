package com.ruben.launcherruby.ui.home.profile

import android.app.Application
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.widget.FrameLayout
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
        val defaultTint = ColorStateList.valueOf(Color.YELLOW)
        button.imageTintList = defaultTint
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
            assertNull(button.imageTintList)

            profiles.putString(Prefs.Key.FOTO_PAPA, files.last().path)
            controller.renderAvatar(button)
            scope.coroutineContext[Job]!!.children.toList().forEach { it.join() }
            delivered += (button.drawable as BitmapDrawable).bitmap
            assertEquals(Color.BLUE, delivered.last().getPixel(0, 0))
            assertNull(button.imageTintList)
            assertTrue(button.hasOnClickListeners())

            profiles.remove(Prefs.Key.FOTO_PAPA)
            controller.renderAvatar(button)
            assertEquals(ImageView.ScaleType.CENTER_INSIDE, button.scaleType)
            assertEquals(defaultTint, button.imageTintList)
            assertTrue(button.hasOnClickListeners())

            // Hot theme update re-tints the fallback icon; subsequent fallback preserves the updated theme tint.
            val themedTint = ColorStateList.valueOf(Color.CYAN)
            button.imageTintList = themedTint
            controller.renderAvatar(button)
            assertEquals(themedTint, button.imageTintList)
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

    @Test fun detachedOrSwappedButtonDropsStaleAvatarDecode() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = owner.get()
        val context = RuntimeEnvironment.getApplication()
        val profiles = ProfilePrefsManager(context)
        profiles.setActiveProfile("PAPA")
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val controller = HomeProfileSwitchController(activity, profiles, scope)
        val container = FrameLayout(activity)
        val button1 = ImageView(activity)
        val button2 = ImageView(activity)
        container.addView(button1)
        container.addView(button2)
        activity.setContentView(container)
        val file = File(context.cacheDir, "avatar-guard.png")
        try {
            val image = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            try {
                image.eraseColor(Color.GREEN)
                file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { image.recycle() }
            profiles.putString(Prefs.Key.FOTO_PAPA, file.path)

            // Detaching an attached button before decode finishes must drop the result.
            controller.renderAvatar(button1)
            container.removeView(button1)
            scope.coroutineContext[Job]!!.children.toList().forEach { it.join() }
            assertNull(button1.drawable)

            // Swapping to button2 cancels/ignores button1's work and renders only button2.
            container.addView(button1)
            controller.renderAvatar(button1)
            controller.renderAvatar(button2)
            scope.coroutineContext[Job]!!.children.toList().forEach { it.join() }
            assertNull(button1.drawable)
            assertTrue(button2.drawable is BitmapDrawable)
        } finally {
            controller.close()
            scope.cancel()
            owner.pause().stop().destroy()
            button1.setImageDrawable(null)
            (button2.drawable as? BitmapDrawable)?.bitmap?.recycle()
            button2.setImageDrawable(null)
            file.delete()
            Dispatchers.resetMain()
        }
    }
}
