package com.ruben.launcherruby.ui.views

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropGeometry
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropProfile
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MusicBackdropRenderingTest {
    @Test fun deterministicArtworkRemainsOpaqueBoundedAndDoesNotRecycleItsSource() {
        val fixtures = listOf("light", "dark", "saturated", "wide", "tall", "transparent")
        val sheet = Bitmap.createBitmap(768, fixtures.size * 132, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(Color.DKGRAY) }
        val label = Paint().apply { color = Color.WHITE; textSize = 14f }
        try {
            fixtures.forEachIndexed { row, name ->
                val source = fixture(name)
                try {
                    canvas.drawText(name, 4f, row * 132f + 16f, label)
                    canvas.drawBitmap(source, null, Rect(0, row * 132 + 24, 192, row * 132 + 132), null)
                    HomeMusicBackdropProfile.entries.forEachIndexed { column, profile ->
                        val output = requireNotNull(BlurUtils.createMusicBackdrop(source,
                            HomeMusicBackdropGeometry(profile, 1024, 600)))
                        try {
                            assertTrue(output.width <= 384 && output.height <= 384)
                            assertFalse(output.isMutable)
                            assertFalse(output.hasAlpha())
                            val pixels = IntArray(output.width * output.height)
                            output.getPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
                            assertTrue("$name/$profile alpha", pixels.all { Color.alpha(it) == 255 })
                            assertTrue("$name/$profile scrim", pixels.all {
                                maxOf(Color.red(it), Color.green(it), Color.blue(it)) <= 76
                            })
                            if (name == "light") {
                                assertTrue(Color.red(output.getPixel(output.width / 2, output.height / 2)) in 75..76)
                            }
                            assertFalse(source.isRecycled)
                            val left = (column + 1) * 192
                            canvas.drawText(profile.name, left + 4f, row * 132f + 16f, label)
                            canvas.drawBitmap(output, null,
                                Rect(left, row * 132 + 24, left + 192, row * 132 + 132), null)
                        } finally { output.recycle() }
                    }
                } finally { source.recycle() }
            }
            val file = File("build/reports/music-backdrop/rendering-matrix.png")
            requireNotNull(file.parentFile).mkdirs()
            file.outputStream().use { assertTrue(sheet.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { sheet.recycle() }
    }

    @Test fun vignetteShadesTheInteriorContinuouslyWithoutAFlatRectangularWindow() {
        val source = fixture("light")
        try {
            for (profile in HomeMusicBackdropProfile.entries) {
                val output = requireNotNull(BlurUtils.createMusicBackdrop(source, HomeMusicBackdropGeometry(profile, 640, 360)))
                try {
                    val center = Color.red(output.getPixel(output.width / 2, output.height / 2))
                    val interior = Color.red(output.getPixel(output.width / 4, output.height / 2))
                    assertTrue("$profile still has a large flat center", interior < center)
                    assertTrue("$profile corners look like an opaque frame", Color.red(output.getPixel(0, 0)) >= 35)
                    for (x in 1 until output.width / 2) {
                        val before = Color.red(output.getPixel(x - 1, output.height / 2))
                        val after = Color.red(output.getPixel(x, output.height / 2))
                        assertTrue("$profile abrupt shading at $x", after - before in -1..2)
                    }
                } finally { output.recycle() }
            }
        } finally { source.recycle() }
    }

    @Test fun perimeterVignetteIsSubtleAndBalancedOnAllFourSides() {
        val source = fixture("light")
        try {
            for (profile in HomeMusicBackdropProfile.entries) {
                val output = requireNotNull(BlurUtils.createMusicBackdrop(source, HomeMusicBackdropGeometry(profile, 640, 360)))
                try {
                    val center = Color.red(output.getPixel(output.width / 2, output.height / 2))
                    val edges = listOf(output.getPixel(0, output.height / 2), output.getPixel(output.width - 1, output.height / 2),
                        output.getPixel(output.width / 2, 0), output.getPixel(output.width / 2, output.height - 1)).map(Color::red)
                    assertTrue("$profile perimeter is too heavy or absent: $edges", edges.all { center - it in 20..40 })
                    assertTrue("$profile perimeter is uneven: $edges", edges.max() - edges.min() <= 2)
                } finally { output.recycle() }
            }
        } finally { source.recycle() }
    }

    @Test fun cardKeepsArtworkVisibleAtEdgesWithinTheSameContrastBudget() {
        val source = fixture("light")
        val outputs = HomeMusicBackdropProfile.entries.associateWith { profile ->
            requireNotNull(BlurUtils.createMusicBackdrop(source, HomeMusicBackdropGeometry(profile, 640, 360)))
        }
        try {
            val card = outputs.getValue(HomeMusicBackdropProfile.CARD)
            val classic = outputs.getValue(HomeMusicBackdropProfile.CLASSIC)
            val performance = outputs.getValue(HomeMusicBackdropProfile.PERFORMANCE)
            assertTrue(Color.red(card.getPixel(0, card.height / 2)) >= 45)
            assertTrue(Color.red(card.getPixel(0, 0)) >= 30)
            assertEquals(classic.getPixel(0, 0), performance.getPixel(0, 0))
            assertTrue(Color.red(classic.getPixel(0, classic.height / 2)) in 40..55)
            assertEquals(classic.getPixel(classic.width / 2, classic.height / 2),
                card.getPixel(card.width / 2, card.height / 2))
        } finally { outputs.values.forEach(Bitmap::recycle); source.recycle() }
    }

    @Test fun cardHasAClearCentralCanvasWithoutRelaxingTheContrastBound() {
        val source = fixture("light")
        val output = requireNotNull(BlurUtils.createMusicBackdrop(source,
            HomeMusicBackdropGeometry(HomeMusicBackdropProfile.CARD, 640, 360)))
        try {
            val center = Color.red(output.getPixel(output.width / 2, output.height / 2))
            val inner = Color.red(output.getPixel((output.width * .67f).toInt(), output.height / 2))
            assertEquals(center, inner)
            assertTrue(center <= 76)
            assertTrue(Color.red(output.getPixel(0, output.height / 2)) < inner)
        } finally { output.recycle(); source.recycle() }
    }

    private fun fixture(name: String): Bitmap {
        val width = if (name == "wide") 640 else 160
        val height = if (name == "tall") 640 else 160
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(when (name) {
                "light" -> Color.WHITE
                "dark" -> Color.rgb(12, 16, 24)
                "transparent" -> Color.TRANSPARENT
                else -> Color.MAGENTA
            })
            if (name !in listOf("light", "dark")) {
                Canvas(this).drawRect(width * .25f, height * .25f, width * .75f, height * .75f,
                    Paint().apply { color = if (name == "transparent") 0x8000FFFF.toInt() else Color.CYAN })
            }
        }
    }
}
