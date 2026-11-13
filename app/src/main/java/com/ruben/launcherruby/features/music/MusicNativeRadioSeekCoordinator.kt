package com.ruben.launcherruby.features.music

/**
 * Immutable identity captured when a native-radio seek is dispatched.
 *
 * The fallback is deliberately checked against a fresh snapshot on Main.  The OEM seek request
 * runs in JancarRadioClient's independent scope, so its failure callback may outlive the
 * MusicManager instance that initiated it. Source identity is the published OEM source integer;
 * an away/back transition that occurs entirely between two source samples remains undetectable.
 */
internal data class MusicNativeRadioSeekSnapshot(
    val lifecycleGeneration: Long,
    val mediaSource: Int,
    val sessionToken: Any?,
    val profileId: String?,
    val powerAwake: Boolean,
    val powerRevision: Long
)

/** Coordinates Binder failure and the external FmService fallback without Android dependencies. */
internal class MusicNativeRadioSeekCoordinator<C>(
    private val currentSnapshot: () -> MusicNativeRadioSeekSnapshot,
    private val postToMain: ((() -> Unit) -> Unit),
    private val beginSeekFeedback: () -> Unit,
    private val requestSeek: (Boolean, () -> Unit) -> Boolean,
    private val startFmService: (Boolean) -> Boolean,
    private val fallbackToController: (Boolean, C?) -> Unit
) {

    private data class RequestLease<C>(
        val id: Long,
        val snapshot: MusicNativeRadioSeekSnapshot,
        val originalController: C?,
        val forward: Boolean
    )

    private val lock = Any()
    private var nextRequestId = 0L
    private var activeRequestId = 0L
    private var consumedFailureRequestId: Long? = null

    /** Starts one seek attempt after the caller route has established native-radio validity. */
    fun seek(forward: Boolean, originalController: C?) {
        val lease = synchronized(lock) {
            val snapshot = currentSnapshot()
            if (!snapshot.powerAwake) return
            val id = ++nextRequestId
            activeRequestId = id
            consumedFailureRequestId = null
            RequestLease(
                id = id,
                snapshot = snapshot,
                originalController = originalController,
                forward = forward
            )
        }

        beginSeekFeedback()
        val accepted = requestSeek(forward) { scheduleFallback(lease) }
        if (!accepted) scheduleFallback(lease)
    }

    private fun scheduleFallback(lease: RequestLease<C>) {
        val shouldSchedule = synchronized(lock) {
            if (activeRequestId != lease.id || consumedFailureRequestId == lease.id) {
                false
            } else {
                consumedFailureRequestId = lease.id
                true
            }
        }
        if (shouldSchedule) {
            postToMain { executeFallback(lease) }
        }
    }

    private fun executeFallback(lease: RequestLease<C>) {
        // This is the first point at which an async failure is allowed to touch Android state.
        // Recheck both the lease and every captured identity before starting FmService.
        if (!isCurrent(lease)) return
        if (startFmService(lease.forward)) return

        // startService may block or trigger a lifecycle/source/profile transition synchronously.
        // Only the controller that existed for this request may receive the final fallback.
        if (!isCurrent(lease)) return
        lease.originalController?.let { controller ->
            fallbackToController(lease.forward, controller)
        }
    }

    private fun isCurrent(lease: RequestLease<C>): Boolean = synchronized(lock) {
        activeRequestId == lease.id && lease.snapshot == currentSnapshot()
    }
}
