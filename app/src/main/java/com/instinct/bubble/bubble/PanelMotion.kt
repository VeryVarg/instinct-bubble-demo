package com.instinct.bubble.bubble

import android.animation.ValueAnimator
import android.graphics.PointF
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.animation.doOnEnd
import kotlin.math.roundToInt

internal class PanelMotion(
    private val root: View,
    private val card: View,
    private val scrim: View,
    private val logo: View,
    private val movingLogo: View,
    private val bubbleCenter: () -> PointF
) {
    private val rootLocation = IntArray(2)
    private val logoLocation = IntArray(2)
    private var anchor = PointF()
    private var progress = 0f
    private var animator: ValueAnimator? = null

    fun open(onEnd: () -> Unit) = animateTo(1f, ENTER_MS, onEnd)

    fun close(onEnd: () -> Unit) = animateTo(0f, EXIT_MS, onEnd)

    fun cancel() {
        val previous = animator
        animator = null
        previous?.cancel()
    }

    private fun animateTo(target: Float, durationMs: Long, onEnd: () -> Unit) {
        cancel()
        anchor = bubbleCenter()
        val next = ValueAnimator.ofFloat(progress, target).apply {
            duration = (durationMs * kotlin.math.abs(target - progress)).roundToInt().toLong()
            interpolator = if (target == 1f) {
                PathInterpolator(0.2f, 0f, 0f, 1f)
            } else {
                PathInterpolator(0.4f, 0f, 0.4f, 1f)
            }
            addUpdateListener { drawFrame(it.animatedValue as Float) }
            doOnEnd {
                if (animator === it) {
                    animator = null
                    onEnd()
                }
            }
        }
        animator = next
        drawFrame(progress)
        next.start()
    }

    private fun drawFrame(value: Float) {
        progress = value
        card.translationY = card.height * 0.10f * (1f - value)
        card.alpha = ((value - 0.10f) / 0.75f).coerceIn(0f, 1f)
        scrim.alpha = value

        val logoBlend = ((value - 0.76f) / 0.24f).coerceIn(0f, 1f)
        logo.alpha = logoBlend
        movingLogo.alpha = 1f - logoBlend
        if (logoBlend == 1f || movingLogo.width == 0) return

        root.getLocationOnScreen(rootLocation)
        logo.getLocationOnScreen(logoLocation)
        val startX = anchor.x - rootLocation[0]
        val startY = anchor.y - rootLocation[1]
        val endX = logoLocation[0] - rootLocation[0] + logo.width / 2f
        val endY = logoLocation[1] - rootLocation[1] + logo.height / 2f
        // Bend toward the horizontal center before settling into the header.
        val horizontal = 1f - (1f - value) * (1f - value)
        val vertical = value * value * (3f - 2f * value)
        val scale = lerp(1f, logo.width.toFloat() / movingLogo.width, value)
        movingLogo.scaleX = scale
        movingLogo.scaleY = scale
        movingLogo.translationX = lerp(startX, endX, horizontal) - movingLogo.width / 2f - movingLogo.left
        movingLogo.translationY = lerp(startY, endY, vertical) - movingLogo.height / 2f - movingLogo.top
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction

    private companion object {
        const val ENTER_MS = 420L
        const val EXIT_MS = 340L
    }
}
