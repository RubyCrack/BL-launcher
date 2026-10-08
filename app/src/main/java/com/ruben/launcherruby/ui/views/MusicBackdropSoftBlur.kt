package com.ruben.launcherruby.ui.views

/** Separable box blur for the opaque, <=384px backdrop; never used in a drawing loop. */
internal object MusicBackdropSoftBlur {
    fun apply(pixels: IntArray, width: Int, height: Int, radius: Int) {
        require(width > 0 && height > 0 && pixels.size == width * height && radius in 1..12)
        val temporary = IntArray(pixels.size)
        pass(pixels, temporary, width, height, radius, horizontal = true)
        pass(temporary, pixels, width, height, radius, horizontal = false)
    }

    private fun pass(source: IntArray, target: IntArray, width: Int, height: Int, radius: Int, horizontal: Boolean) {
        val length = if (horizontal) width else height
        val count = if (horizontal) height else width
        val window = radius * 2 + 1
        for (line in 0 until count) {
            fun index(position: Int): Int = if (horizontal) line * width + position else position * width + line
            var red = 0
            var green = 0
            var blue = 0
            for (offset in -radius..radius) {
                val color = source[index(offset.coerceIn(0, length - 1))]
                red += (color ushr 16) and 255
                green += (color ushr 8) and 255
                blue += color and 255
            }
            for (position in 0 until length) {
                target[index(position)] = (0xFF shl 24) or ((red / window) shl 16) or ((green / window) shl 8) or (blue / window)
                val remove = source[index((position - radius).coerceIn(0, length - 1))]
                val add = source[index((position + radius + 1).coerceIn(0, length - 1))]
                red += ((add ushr 16) and 255) - ((remove ushr 16) and 255)
                green += ((add ushr 8) and 255) - ((remove ushr 8) and 255)
                blue += (add and 255) - (remove and 255)
            }
        }
    }
}
