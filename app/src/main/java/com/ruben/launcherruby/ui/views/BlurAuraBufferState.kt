package com.ruben.launcherruby.ui.views

/** Tracks the shared aura buffer currently safe to regard as presented. */
internal class BlurAuraBufferState {
    private var presentedIndex = INITIAL_PRESENTED_INDEX

    fun nextCandidateIndex(): Int = (presentedIndex + 1) % BUFFER_COUNT

    fun markPresented(index: Int) {
        require(index in 0 until BUFFER_COUNT)
        presentedIndex = index
    }

    fun reset() {
        presentedIndex = INITIAL_PRESENTED_INDEX
    }

    private companion object {
        const val BUFFER_COUNT = 2
        const val INITIAL_PRESENTED_INDEX = 0
    }
}
