package com.ruben.launcherruby.ui.common.image

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.util.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageDecodeBehaviorTest {

    @Test
    fun isValidImageDetectsValidAndCorruptFilesWithoutDecodingFullBitmap() {
        val dir = File(RuntimeEnvironment.getApplication().cacheDir, "img-valid-${System.nanoTime()}").apply { mkdirs() }
        try {
            val valid = File(dir, "valid.png")
            val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
            try { valid.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
            finally { bmp.recycle() }

            val corrupt = File(dir, "corrupt.jpg").apply { writeText("not-an-image") }
            val missing = File(dir, "missing.jpg")

            assertTrue(ImageDecode.isValidImage(valid.path))
            assertFalse(ImageDecode.isValidImage(corrupt.path))
            assertFalse(ImageDecode.isValidImage(missing.path))
            assertFalse(ImageDecode.isValidImage(""))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun decodeForDisplayHonorsConfigPixelBudgetAndExifSwap() {
        val dir = File(RuntimeEnvironment.getApplication().cacheDir, "img-decode-${System.nanoTime()}").apply { mkdirs() }
        try {
            val file = File(dir, "wide.jpg")
            val bmp = Bitmap.createBitmap(400, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
            try { file.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG, 90, it)) } }
            finally { bmp.recycle() }
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }

            val decoded = ImageDecode.decodeForDisplay(
                path = file.path,
                reqPx = 200,
                config = Bitmap.Config.RGB_565,
                maxPixels = 25_000L
            )
            assertNotNull(decoded)
            try {
                assertEquals(Bitmap.Config.RGB_565, decoded!!.config)
                assertTrue("90-deg EXIF should swap width and height", decoded.height > decoded.width)
                assertTrue("Pixel budget cap should apply", decoded.width * decoded.height <= 25_000)
            } finally {
                decoded?.recycle()
            }

            val cropped = requireNotNull(ImageDecode.decodeForDisplay(file.path, 1024, cropSize = Size(50, 180)))
            try {
                assertEquals(50, cropped.width)
                assertEquals(200, cropped.height)
            } finally { cropped.recycle() }

            assertNull(ImageDecode.decodeForDisplay(file.path, reqPx = 0))
            assertNull(ImageDecode.decodeForDisplay(File(dir, "missing.jpg").path, reqPx = 100))
        } finally {
            dir.deleteRecursively()
        }
    }
}
