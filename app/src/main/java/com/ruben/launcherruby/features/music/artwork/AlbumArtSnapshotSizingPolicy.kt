package com.ruben.launcherruby.features.music.artwork

data class AlbumArtSnapshotSize(
    val width: Int,
    val height: Int,
    val estimatedBytes: Int
)

object AlbumArtSnapshotSizingPolicy {

    fun resolve(width: Int, height: Int): AlbumArtSnapshotSize? {
        if (width <= 0 || height <= 0) return null

        val largestSide = maxOf(width.toLong(), height.toLong())
        val scaleNumerator = minOf(largestSide, MAX_SNAPSHOT_SIDE_PX.toLong())
        val targetWidth = ((width.toLong() * scaleNumerator) / largestSide).toInt().coerceAtLeast(1)
        val targetHeight = ((height.toLong() * scaleNumerator) / largestSide).toInt().coerceAtLeast(1)
        val estimatedBytes = targetWidth.toLong() * targetHeight.toLong() * BYTES_PER_PIXEL

        return AlbumArtSnapshotSize(
            width = targetWidth,
            height = targetHeight,
            estimatedBytes = estimatedBytes.toInt()
        )
    }

    fun sampleSizeFor(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return 1

        val largestSide = maxOf(width.toLong(), height.toLong())
        var sampleSize = 1
        while (largestSide / (sampleSize.toLong() * 2L) >= MAX_SNAPSHOT_SIDE_PX) {
            sampleSize *= 2
        }
        return sampleSize
    }

    fun requiresCopy(decodedWidth: Int, decodedHeight: Int, targetSize: AlbumArtSnapshotSize): Boolean =
        decodedWidth != targetSize.width || decodedHeight != targetSize.height

    private const val MAX_SNAPSHOT_SIDE_PX = 512
    private const val BYTES_PER_PIXEL = 2L
}
