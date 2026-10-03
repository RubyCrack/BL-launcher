package com.ruben.launcherruby.features.music.queue

/** Main-confined cache; queue callbacks explicitly invalidate results, including cached nulls. */
internal class MusicNextTrackPublicationCache {
    private data class Key(val sessionToken: Any, val current: CurrentTrack)

    private var key: Key? = null
    private var result: NextTrack? = null

    fun resolve(
        sessionToken: Any,
        current: CurrentTrack,
        queueChanged: Boolean = false,
        queue: () -> List<QueueTrack>
    ): NextTrack? {
        val previous = key
        if (!queueChanged && previous != null &&
            previous.sessionToken == sessionToken && previous.current == current
        ) {
            return result
        }
        val resolved = MusicNextTrackResolver.resolve(current, queue())
        key = Key(sessionToken, current)
        result = resolved
        return resolved
    }

    fun clear() {
        key = null
        result = null
    }
}
