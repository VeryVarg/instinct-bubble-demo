package com.instinct.bubble.bubble

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.TouchInteractionController
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import kotlin.math.hypot
import kotlin.math.roundToInt

/** An explicit Android Accessibility opt-in for direct pinching of visible WhatsApp message text. */
class PinchAccessibilityService : AccessibilityService() {
    private var input: WhatsAppPinchInput? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            input?.dispose()
            input = WhatsAppPinchInput(this)
        } else {
            disableSelf()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && event != null) {
            input?.windowChanged(event)
        }
    }

    override fun onInterrupt() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) input?.cancel()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) input?.dispose()
        input = null
        super.onDestroy()
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class WhatsAppPinchInput(private val service: PinchAccessibilityService) :
    TouchInteractionController.Callback {
    private val controller = service.getTouchInteractionController(Display.DEFAULT_DISPLAY)
    private val manager = service.getSystemService(AccessibilityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val windows = service.getSystemService(WindowManager::class.java)
    private val touchSlop = ViewConfiguration.get(service).scaledTouchSlop
    private val first = PointF()
    private val middle = PointF()
    private var node: AccessibilityNodeInfo? = null
    private var overlayOwner: BubbleService? = null
    private var armed = false
    private var listening = false
    private var checkPending = false
    private var passthrough = Region()
    private var appliedPassthrough: Region? = null
    private var gestureRegion = Region()
    private var pointers = 0
    private var released = false
    private val passSingleFinger = Runnable { passThrough() }
    private val confirmPinch = Runnable { recognize() }

    private val checkWindow = Runnable {
        checkPending = false
        updateRouting()
    }

    private val explorationChanged = AccessibilityManager.TouchExplorationStateChangeListener {
        updateListener()
    }

    init {
        manager.addTouchExplorationStateChangeListener(explorationChanged)
        windowChanged()
    }

    fun windowChanged(event: AccessibilityEvent? = null) {
        if (event?.eventType in CONTENT_EVENTS && event?.packageName?.toString() != WhatsAppMessageLine.PACKAGE) {
            return
        }
        if (event?.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED &&
            event.packageName?.toString() == WhatsAppMessageLine.PACKAGE &&
            event.source?.isEditable == true
        ) {
            setArmed(false)
        }
        if (!checkPending) {
            checkPending = true
            main.postDelayed(checkWindow, 32L)
        }
    }

    private fun updateRouting() {
        val visible = service.windows
        val foreground = foregroundApp(visible)
        val otherTouchService = manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.id != service.serviceInfo.id && it.flags and TOUCH_EXPLORATION != 0 }
        val imeVisible = visible.any {
            it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && it.root?.isVisibleToUser == true
        }
        val canListen = foreground?.packageName?.toString() == WhatsAppMessageLine.PACKAGE &&
            !imeVisible && !otherTouchService && (overlayOwner != null || BubbleService.active?.canPinchDrop == true)
        if (!canListen) {
            setArmed(false)
            return
        }

        val eligible = WhatsAppMessageLine.hitRegion(foreground)
        BubbleService.active?.bubbleTouchBounds()?.let { eligible.op(it, Region.Op.DIFFERENCE) }
        if (eligible.isEmpty && overlayOwner == null) {
            setArmed(false)
            return
        }

        gestureRegion = eligible
        passthrough = Region(windows.maximumWindowMetrics.bounds).apply {
            op(eligible, Region.Op.DIFFERENCE)
        }
        setArmed(true)
    }

    private fun setArmed(enabled: Boolean) {
        if (armed != enabled) {
            armed = enabled
            if (!enabled) {
                cancel()
                updateListener()
            }
            service.serviceInfo = service.serviceInfo.apply {
                flags = if (enabled) flags or TOUCH_EXPLORATION else flags and TOUCH_EXPLORATION.inv()
            }
        }
        updateListener()
    }

    private fun updateListener() {
        val shouldListen = armed && manager.isTouchExplorationEnabled
        if (shouldListen) {
            if (appliedPassthrough != passthrough) {
                service.setTouchExplorationPassthroughRegion(Display.DEFAULT_DISPLAY, passthrough)
                appliedPassthrough = Region(passthrough)
            }
            if (!listening) controller.registerCallback(service.mainExecutor, this)
        } else if (listening) {
            controller.unregisterCallback(this)
            appliedPassthrough = null
        }
        listening = shouldListen
    }

    override fun onMotionEvent(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancel()
                pointers = 1
                first.set(event.rawX, event.rawY)
                val bubble = BubbleService.active
                val eligible = gestureRegion.contains(first.x.toInt(), first.y.toInt())
                node = if (armed && eligible && bubble?.canPinchDrop == true) {
                    WhatsAppMessageLine.at(foregroundApp(), first.x.toInt(), first.y.toInt())
                } else {
                    null
                }
                if (node == null) passThrough()
                else main.postDelayed(passSingleFinger, SECOND_FINGER_MS)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                main.removeCallbacks(passSingleFinger)
                pointers = event.pointerCount
                if (overlayOwner != null) {
                    cancel()
                    return
                }
                val bounds = node?.let { Rect().also(it::getBoundsInScreen) }
                if (pointers != 2 || bounds == null) {
                    passThrough()
                    return
                }
                updateMiddle(event)
                if (!bounds.contains(middle.x.toInt(), middle.y.toInt())) {
                    passThrough()
                    return
                }
                main.postDelayed(confirmPinch, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                if (pointers == 1 && node != null &&
                    hypot(event.rawX - first.x, event.rawY - first.y) > touchSlop
                ) {
                    passThrough()
                } else if (pointers == 2 && event.pointerCount == 2) {
                    updateMiddle(event)
                    overlayOwner?.movePinchDrop(middle.x, middle.y)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                pointers = event.pointerCount - 1
                main.removeCallbacks(confirmPinch)
                if (overlayOwner != null) released = true
                node = null
            }
            MotionEvent.ACTION_UP -> {
                if (released) finishDrop() else cancel()
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
    }

    override fun onStateChanged(state: Int) {
        if (state == TouchInteractionController.STATE_CLEAR) {
            if (released) finishDrop() else cancel()
        } else if (state == TouchInteractionController.STATE_DELEGATING) {
            cancel()
        }
    }

    private fun recognize() {
        if (!armed || pointers != 2 || controller.state != TouchInteractionController.STATE_TOUCH_INTERACTING) return
        val candidate = node ?: return
        val bounds = Rect().also(candidate::getBoundsInScreen)
        if (!bounds.contains(middle.x.toInt(), middle.y.toInt())) {
            passThrough()
            return
        }
        val limit = (32 * service.resources.displayMetrics.density).roundToInt()
        val text = WhatsAppMessageLine.selectedLine(candidate, middle.y, limit)
        val owner = BubbleService.active
        node = null
        if (text != null && owner?.beginPinchDrop(text, middle.x, middle.y) == true) {
            overlayOwner = owner
        } else {
            passThrough()
        }
    }

    private fun foregroundApp(windows: List<AccessibilityWindowInfo> = service.windows): AccessibilityNodeInfo? =
        windows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && (it.isFocused || it.isActive)
        }?.root

    private fun updateMiddle(event: MotionEvent) {
        middle.set((event.getRawX(0) + event.getRawX(1)) / 2f, (event.getRawY(0) + event.getRawY(1)) / 2f)
    }

    private fun passThrough() {
        main.removeCallbacks(passSingleFinger)
        main.removeCallbacks(confirmPinch)
        node = null
        if (pointers > 0 && controller.state == TouchInteractionController.STATE_TOUCH_INTERACTING) {
            runCatching { controller.requestDelegating() }
        }
    }

    private fun finishDrop() {
        val owner = overlayOwner
        overlayOwner = null
        cancel()
        owner?.releasePinchDrop()
    }

    fun cancel() {
        main.removeCallbacks(passSingleFinger)
        main.removeCallbacks(confirmPinch)
        node = null
        pointers = 0
        released = false
        overlayOwner?.cancelPinchDrop()
        overlayOwner = null
    }

    fun dispose() {
        main.removeCallbacks(checkWindow)
        manager.removeTouchExplorationStateChangeListener(explorationChanged)
        setArmed(false)
        cancel()
    }

    private companion object {
        val CONTENT_EVENTS = setOf(
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        )
        const val TOUCH_EXPLORATION = AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE
        const val SECOND_FINGER_MS = 125L
        const val HOLD_MS = 130L
    }
}
