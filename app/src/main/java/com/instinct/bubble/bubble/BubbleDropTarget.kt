package com.instinct.bubble.bubble

import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.DragEvent
import android.view.View
import android.view.WindowManager
import com.instinct.bubble.MainActivity
import com.instinct.bubble.R
import com.instinct.bubble.chat.ContextImporter
import com.instinct.bubble.chat.ContextItem
import com.instinct.bubble.chat.IncomingContext
import kotlin.math.roundToInt

internal class BubbleDropTarget(
    private val root: View,
    private val core: View,
    private val params: WindowManager.LayoutParams,
    private val area: () -> Rect,
    private val updateWindow: () -> Unit,
    private val canStart: () -> Boolean,
    private val onExpanded: () -> Unit,
    private val onReceived: (List<ContextItem>, Boolean) -> Unit
) : View.OnDragListener {
    private val target = root.findViewById<View>(R.id.dropTarget)
    private var original: Rect? = null

    override fun onDrag(view: View, event: DragEvent): Boolean = when (event.action) {
        DragEvent.ACTION_DRAG_STARTED -> {
            val supported = event.clipDescription?.let(IncomingContext::accepts) == true
            if (!supported || !canStart()) {
                false
            } else {
                onExpanded()
                expand()
                true
            }
        }
        DragEvent.ACTION_DRAG_ENTERED -> {
            paintTarget(active = true)
            true
        }
        DragEvent.ACTION_DRAG_EXITED -> {
            paintTarget(active = false)
            true
        }
        DragEvent.ACTION_DROP -> {
            val accepted = ContextImporter.copyDrop(root.context, event, {
                MainActivity.requestDropPermissions(event)
            }, onReceived)
            restore()
            accepted
        }
        DragEvent.ACTION_DRAG_ENDED -> {
            restore()
            true
        }
        else -> true
    }

    private fun expand() {
        if (original != null) return
        original = Rect(params.x, params.y, params.x + params.width, params.y + params.height)
        val bounds = area()
        val centerX = params.x + params.width / 2
        val centerY = params.y + params.height / 2
        params.width = minOf(dp(258), bounds.width()).coerceAtLeast(1)
        params.height = minOf(dp(136), bounds.height()).coerceAtLeast(1)
        params.x = (centerX - params.width / 2).coerceIn(bounds.left, maxOf(bounds.left, bounds.right - params.width))
        params.y = (centerY - params.height / 2).coerceIn(bounds.top, maxOf(bounds.top, bounds.bottom - params.height))
        paintTarget(active = false)
        core.visibility = View.INVISIBLE
        target.visibility = View.VISIBLE
        target.alpha = 0f
        target.scaleX = 0.83f
        target.scaleY = 0.83f
        updateWindow()
        target.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(190L).start()
    }

    fun restore() {
        val saved = original ?: return
        original = null
        params.x = saved.left
        params.y = saved.top
        params.width = saved.width()
        params.height = saved.height()
        target.animate().cancel()
        target.visibility = View.GONE
        core.visibility = View.VISIBLE
        updateWindow()
    }

    private fun paintTarget(active: Boolean) {
        val context = root.context
        target.background = GradientDrawable().apply {
            cornerRadius = dp(25).toFloat()
            setColor(context.getColor(if (active) R.color.msg_bot_bg else R.color.white))
            setStroke(dp(if (active) 3 else 2), context.getColor(R.color.accent), dp(6).toFloat(), dp(4).toFloat())
        }
    }

    private fun dp(value: Int): Int = (value * root.resources.displayMetrics.density).roundToInt()
}
