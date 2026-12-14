package com.ikari.ridelamp

import android.app.Activity
import android.view.View
import android.view.animation.PathInterpolator

object UiMotion {
    /** Strong ease-out: cubic-bezier(0.23, 1, 0.32, 1) */
    val EaseOut = PathInterpolator(0.23f, 1f, 0.32f, 1f)

    const val ENTER_MS = 250L
    const val EXIT_MS = 220L
    const val PRESS_MS = 120L

    fun openForward(activity: Activity) {
        activity.overridePendingTransition(R.anim.slide_in_end, R.anim.slide_out_start)
    }

    fun closeBack(activity: Activity) {
        activity.overridePendingTransition(R.anim.slide_in_start, R.anim.slide_out_end)
    }

    /** HUD / status content enter: slight rise + fade, no bounce, no delay. */
    fun playEnter(view: View) {
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = 10f
        view.visibility = View.VISIBLE
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(ENTER_MS)
            .setInterpolator(EaseOut)
            .setStartDelay(0)
            .start()
    }

    fun playFadeSwap(hide: View, show: View) {
        hide.animate().cancel()
        show.animate().cancel()
        hide.animate()
            .alpha(0f)
            .setDuration(EXIT_MS)
            .setInterpolator(EaseOut)
            .withEndAction {
                hide.visibility = View.GONE
                hide.alpha = 1f
            }
            .start()
        playEnter(show)
    }
}
