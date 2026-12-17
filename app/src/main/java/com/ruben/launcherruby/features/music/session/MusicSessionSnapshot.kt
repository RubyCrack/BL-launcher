package com.ruben.launcherruby.features.music.session

import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.support.v4.media.session.MediaControllerCompat
import com.ruben.launcherruby.features.music.queue.QueueTrack

internal fun PlaybackState?.seekAction(): Long = (this?.actions ?: 0L) and PlaybackState.ACTION_SEEK_TO

/** Mutable only on Main after delivery from the Binder reader. */
internal data class MusicSessionSnapshot(
    @Volatile var metadata: MediaMetadata? = null,
    @Volatile var playback: PlaybackState? = null,
    @Volatile var queue: List<QueueTrack> = emptyList(),
    @Volatile var compatActions: Long? = null,
    @Volatile var shuffle: Int? = null,
    @Volatile var repeat: Int? = null
) {
    val actions: Long?
        get() {
            val native = playback
            val compat = compatActions ?: return native?.actions
            return (compat and PlaybackState.ACTION_SEEK_TO.inv()) or native.seekAction()
        }

    companion object {
        const val METADATA = 1
        const val PLAYBACK = 2
        const val QUEUE = 4
        const val COMPAT_PLAYBACK = 8
        const val SHUFFLE = 16
        const val REPEAT = 32

        fun read(controller: MediaController, compat: MediaControllerCompat?) = MusicSessionSnapshot(
            metadata = controller.metadata,
            playback = controller.playbackState,
            queue = queueTracks(controller.queue),
            compatActions = runCatching { compat?.playbackState?.actions }.getOrNull(),
            shuffle = runCatching { compat?.shuffleMode }.getOrNull(),
            repeat = runCatching { compat?.repeatMode }.getOrNull()
        )

        fun queueTracks(queue: List<MediaSession.QueueItem>?): List<QueueTrack> =
            queue.orEmpty().map { item ->
                QueueTrack(
                    queueId = item.queueId,
                    mediaId = item.description.mediaId.orEmpty(),
                    title = item.description.title?.toString().orEmpty(),
                    artist = item.description.subtitle?.toString().orEmpty()
                )
            }
    }

    fun mergeSeed(seed: MusicSessionSnapshot, receivedDuringRead: Int) {
        if (receivedDuringRead and METADATA == 0) metadata = seed.metadata
        if (receivedDuringRead and PLAYBACK == 0) playback = seed.playback
        if (receivedDuringRead and QUEUE == 0) queue = seed.queue
        if (receivedDuringRead and COMPAT_PLAYBACK == 0) compatActions = seed.compatActions
        if (receivedDuringRead and SHUFFLE == 0) shuffle = seed.shuffle
        if (receivedDuringRead and REPEAT == 0) repeat = seed.repeat
    }
}
