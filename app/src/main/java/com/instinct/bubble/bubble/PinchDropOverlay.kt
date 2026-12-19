package com.instinct.bubble.bubble

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.instinct.bubble.R
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Renders a preview of the selected line and the nearby target. No screen pixels are used. */
internal class PinchDropOverlay(
    private val context: Context,
    private val windows: WindowManager,
    anchor: PointF,
    private val safeArea: Rect,
    val text: String
) {
    private val width = minOf(dp(240), safeArea.width()).coerceAtLeast(1)
    private val height = minOf(dp(112), safeArea.height()).coerceAtLeast(1)
    private val left = (anchor.x.roundToInt() - width / 2)
        .coerceIn(safeArea.left, maxOf(safeArea.left, safeArea.right - width))
    private val top = (anchor.y.roundToInt() - height / 2)
        .coerceIn(safeArea.top, maxOf(safeArea.top, safeArea.bottom - height))
    private val targetBounds = Rect(left, top, left + width, top + height)

    private val root = FrameLayout(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    private val title = TextView(context).apply {
        gravity = Gravity.CENTER
        setText(R.string.pinch_drop_target)
        setTextColor(context.getColor(R.color.white))
        textSize = 16f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val hint = TextView(context).apply {
        gravity = Gravity.CENTER
        setText(R.string.pinch_move_near)
        setTextColor(0xffddd9ec.toInt())
        textSize = 12f
    }
    private val target = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), 0, dp(12), dp(8))
        addView(title)
        addView(hint)
        elevation = dp(8).toFloat()
    }
    private val chip = TextView(context).apply {
        setText(this@PinchDropOverlay.text)
        setTextColor(context.getColor(R.color.ink))
        setPadding(dp(14), dp(9), dp(14), dp(9))
        maxWidth = minOf(dp(266), safeArea.width()).coerceAtLeast(1)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        textSize = 14f
        background = shape(context.getColor(R.color.white), context.getColor(R.color.accent), 1)
        elevation = dp(14).toFloat()
        measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    }
    private var attached = false
    private var snapped = false

    fun show(x: Float, y: Float) {
        paintTarget()
        root.addView(target, FrameLayout.LayoutParams(width, height).apply {
            leftMargin = targetBounds.left
            topMargin = targetBounds.top
        })
        root.addView(chip, FrameLayout.LayoutParams(chip.measuredWidth, chip.measuredHeight))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            setFitInsetsTypes(0)
            alpha = 0.8f
        }

        target.alpha = 0f
        target.scaleX = 0.72f
        target.scaleY = 0.72f
        windows.addView(root, params)
        attached = true
        target.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200L).start()
        move(x, y)
    }

    fun move(x: Float, y: Float) {
        val dx = x - x.coerceIn(targetBounds.left.toFloat(), targetBounds.right.toFloat())
        val dy = y - y.coerceIn(targetBounds.top.toFloat(), targetBounds.bottom.toFloat())
        val withinReach = hypot(dx, dy) <= dp(if (snapped) 104 else 76)
        if (withinReach != snapped) {
            snapped = withinReach
            paintTarget()
            title.setText(if (snapped) R.string.pinch_release else R.string.pinch_drop_target)
            hint.setText(if (snapped) R.string.context_drop_hint else R.string.pinch_move_near)
            updateChip(x, y, animate = true)
        } else if (!snapped) {
            updateChip(x, y, animate = false)
        }
    }

    fun release(onComplete: (Boolean) -> Unit) {
        if (!snapped || !attached) {
            remove()
            onComplete(false)
            return
        }
        chip.animate().cancel()
        chip.animate().alpha(0f).scaleX(0.38f).scaleY(0.38f)
            .setInterpolator(DecelerateInterpolator())
            .setDuration(175L)
            .withEndAction {
                remove()
                onComplete(true)
            }
            .start()
    }

    fun remove() {
        if (!attached) return
        attached = false
        chip.animate().withEndAction(null).cancel()
        target.animate().cancel()
        runCatching { windows.removeViewImmediate(root) }
    }

    private fun updateChip(x: Float, y: Float, animate: Boolean) {
        val chipWidth = chip.measuredWidth
        val chipHeight = chip.measuredHeight
        val horizontal = if (snapped) targetBounds.exactCenterX() else x
        val vertical = if (snapped) (targetBounds.bottom - dp(20)).toFloat() else y - dp(32)
        val chipX = (horizontal - chipWidth / 2f).coerceIn(
            safeArea.left.toFloat(),
            maxOf(safeArea.left, safeArea.right - chipWidth).toFloat()
        )
        val chipY = (vertical - chipHeight / 2f).coerceIn(
            safeArea.top.toFloat(),
            maxOf(safeArea.top, safeArea.bottom - chipHeight).toFloat()
        )
        chip.animate().cancel()
        if (animate) {
            chip.animate().translationX(chipX).translationY(chipY)
                .scaleX(if (snapped) 0.76f else 1f).scaleY(if (snapped) 0.76f else 1f)
                .setInterpolator(DecelerateInterpolator()).setDuration(155L).start()
        } else {
            chip.translationX = chipX
            chip.translationY = chipY
            chip.scaleX = 1f
            chip.scaleY = 1f
        }
    }

    private fun paintTarget() {
        target.background = shape(
            if (snapped) 0xff211936.toInt() else 0xff101014.toInt(),
            if (snapped) 0xffa789ff.toInt() else 0xffa39aad.toInt(),
            if (snapped) 2 else 1,
            dashed = !snapped
        )
    }

    private fun shape(fill: Int, stroke: Int, weight: Int, dashed: Boolean = false) =
        GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(fill)
            if (dashed) setStroke(dp(weight), stroke, dp(7).toFloat(), dp(5).toFloat())
            else setStroke(dp(weight), stroke)
        }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()
}
