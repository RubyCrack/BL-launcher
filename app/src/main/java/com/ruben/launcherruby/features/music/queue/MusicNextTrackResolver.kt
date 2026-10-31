package com.ruben.launcherruby.features.music.queue

import java.util.Locale

data class CurrentTrack(
    val activeQueueItemId: Long? = null,
    val mediaId: String = "",
    val title: String = "",
    val artist: String = ""
)

data class QueueTrack(
    val queueId: Long,
    val mediaId: String = "",
    val title: String = "",
    val artist: String = ""
)

data class NextTrack(val title: String, val artist: String)

object MusicNextTrackResolver {
    fun resolve(current: CurrentTrack, queue: List<QueueTrack>): NextTrack? {
        if (queue.size < 2) return null

        val queueIndex = uniqueIndex(queue) { item ->
            current.activeQueueItemId != null && item.queueId == current.activeQueueItemId
        }
        if (queueIndex != null && current.mediaId.isNotBlank() && queue[queueIndex].mediaId.isNotBlank() &&
            queue[queueIndex].mediaId != current.mediaId) return null
        val currentIndex = queueIndex ?: uniqueIndex(queue) { item ->
            current.mediaId.isNotBlank() && item.mediaId == current.mediaId
        } ?: metadataIndex(current, queue)

        if (currentIndex == null || currentIndex >= queue.lastIndex) return null
        val next = queue[currentIndex + 1]
        val title = next.title.trim()
        val artist = next.artist.trim()
        return if (title.isBlank() && artist.isBlank()) null else NextTrack(title, artist)
    }

    private fun metadataIndex(current: CurrentTrack, queue: List<QueueTrack>): Int? {
        val title = normalize(current.title)
        val artist = normalize(current.artist)
        if (title.isBlank() && artist.isBlank()) return null
        return uniqueIndex(queue) { item ->
            (title.isBlank() || normalize(item.title) == title) &&
                (artist.isBlank() || normalize(item.artist) == artist)
        }
    }

    private inline fun uniqueIndex(
        queue: List<QueueTrack>,
        predicate: (QueueTrack) -> Boolean
    ): Int? {
        var match = -1
        queue.forEachIndexed { index, item ->
            if (predicate(item)) {
                if (match >= 0) return null
                match = index
            }
        }
        return match.takeIf { it >= 0 }
    }

    private fun normalize(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace(WHITESPACE, " ")

    private val WHITESPACE = Regex("\\s+")
}
