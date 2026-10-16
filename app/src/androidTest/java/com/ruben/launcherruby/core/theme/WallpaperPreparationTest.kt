package com.ruben.launcherruby.core.theme

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WallpaperPreparationTest {
    @Test fun panoramaIsCroppedAtTheCenterAndExifRotationIsPreserved() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(target.cacheDir, "panorama-${UUID.randomUUID()}").apply { mkdirs() }
        val context = object : ContextWrapper(target) {
            override fun getFilesDir(): File = directory
        }
        try {
            for (rotation in listOf(ExifInterface.ORIENTATION_NORMAL, ExifInterface.ORIENTATION_ROTATE_90)) {
                val source = File(directory, "source-$rotation.jpg")
                val original = Bitmap.createBitmap(6000, 600, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.BLUE)
                    Canvas(this).drawRect(2000f, 0f, 4000f, 600f, Paint().apply { color = Color.RED })
                }
                try { source.outputStream().use { assertTrue(original.compress(Bitmap.CompressFormat.JPEG, 95, it)) } }
                finally { original.recycle() }
                ExifInterface(source.path).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, rotation.toString())
                    saveAttributes()
                }
                val path = LauncherBackgrounds.prepareForFramebuffer(context, source.path)
                assertNotNull(path)
                val bitmap = BitmapFactory.decodeFile(path)
                try {
                    assertTrue(bitmap.width <= 1280)
                    assertTrue(bitmap.height <= 720)
                    val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                    assertTrue(Color.red(pixel) > 240 && Color.blue(pixel) < 15)
                    assertTrue(bitmap.width > bitmap.height)
                } finally { bitmap.recycle() }
            }
        } finally { directory.deleteRecursively() }
    }
}
