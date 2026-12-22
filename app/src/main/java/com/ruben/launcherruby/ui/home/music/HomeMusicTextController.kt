package com.ruben.launcherruby.ui.home.music

import android.widget.TextView
import android.view.View
import com.ruben.launcherruby.features.music.queue.NextTrack
import com.ruben.launcherruby.ui.home.dashboard.setTextIfChanged

internal class HomeMusicTextController(
    private val state: HomeMusicTextState = HomeMusicTextState()
) {
    private var titleView: TextView? = null
    private var subtitleView: TextView? = null

    private var nextView: TextView? = null
    private var nextText: String? = null

    fun bindViews(titleView: TextView?, subtitleView: TextView?, nextView: TextView? = null) {
        onStop()
        this.titleView = titleView
        this.subtitleView = subtitleView
        this.nextView = nextView
        applyCurrentText()
    }

    fun render(
        title: String,
        subtitle: String,
        motionAllowed: Boolean,
        isPlaying: Boolean
    ) {
        val transition = state.update(
            title = title,
            subtitle = subtitle,
            motionAllowed = motionAllowed,
            isPlaying = isPlaying
        )
        applyTitle(transition.title)
        applySubtitle(transition.subtitle)
    }

    fun setNextTrack(next: NextTrack?) {
        nextText = NextTrackTextFormatter.format(next)
        applyNextText()
    }

    private fun applyNextText() {
        val ready = (titleView == null || titleView?.text?.toString() == state.currentTitle) &&
            (subtitleView == null || subtitleView?.text?.toString() == state.currentSubtitle)
        nextView?.let { view ->
            val text = if (ready) nextText.orEmpty() else ""
            val visibility = if (ready && nextText != null) View.VISIBLE else View.GONE
            view.setTextIfChanged(text)
            if (view.visibility != visibility) view.visibility = visibility
        }
    }

    fun onStop() {
        state.invalidateAnimations()
        normalize(titleView)
        normalize(subtitleView)
        applyCurrentText()
    }

    fun clear() {
        onStop()
        titleView = null
        subtitleView = null
        nextView = null
        nextText = null
    }

    private fun applyTitle(update: MusicTextFieldUpdate) {
        applyUpdate(
            view = titleView,
            update = update,
            isCurrent = state::isTitleGenerationCurrent,
            applyText = { view, text -> view.text = text; applyNextText() }
        )
    }

    private fun applySubtitle(update: MusicTextFieldUpdate) {
        applyUpdate(
            view = subtitleView,
            update = update,
            isCurrent = state::isSubtitleGenerationCurrent,
            applyText = ::applySubtitleText
        )
    }

    private fun applyUpdate(
        view: TextView?,
        update: MusicTextFieldUpdate,
        isCurrent: (Long) -> Boolean,
        applyText: (TextView, String) -> Unit
    ) {
        when (update.mode) {
            MusicTextUpdateMode.UNCHANGED -> Unit
            MusicTextUpdateMode.IMMEDIATE -> {
                normalize(view)
                view?.let { target -> applyText(target, update.text) }
            }

            MusicTextUpdateMode.ANIMATED -> animateChange(
                view = view,
                update = update,
                isCurrent = isCurrent,
                applyText = applyText
            )
        }
    }

    private fun animateChange(
        view: TextView?,
        update: MusicTextFieldUpdate,
        isCurrent: (Long) -> Boolean,
        applyText: (TextView, String) -> Unit
    ) {
        view ?: return
        val hidden = if (view.isAttachedToWindow) !view.isShown else view.visibility != View.VISIBLE
        if (hidden) {
            normalize(view)
            applyText(view, update.text)
            return
        }
        view.animate().cancel()
        view.animate()
            .translationX(OUTGOING_TRANSLATION_X)
            .alpha(0f)
            .setDuration(OUTGOING_DURATION_MS)
            .withEndAction {
                if (!isCurrent(update.generation)) return@withEndAction
                applyText(view, update.text)
                view.translationX = INCOMING_TRANSLATION_X
                view.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(INCOMING_DURATION_MS)
                    .start()
            }
            .start()
    }

    private fun applyCurrentText() {
        state.currentTitle?.let { title -> titleView?.text = title }
        state.currentSubtitle?.let { subtitle ->
            subtitleView?.let { view -> applySubtitleText(view, subtitle) }
        }
        applyNextText()
    }

    private fun applySubtitleText(view: TextView, text: String) {
        val wasEmpty = view.text.isNullOrBlank()
        view.text = text
        if (wasEmpty != text.isBlank()) view.requestLayout()
        applyNextText()
    }

    private fun normalize(view: TextView?) {
        view ?: return
        view.animate().cancel()
        view.alpha = 1f
        view.translationX = 0f
    }

    private companion object {
        const val OUTGOING_TRANSLATION_X = -50f
        const val OUTGOING_DURATION_MS = 150L
        const val INCOMING_TRANSLATION_X = 50f
        const val INCOMING_DURATION_MS = 200L
    }
}
