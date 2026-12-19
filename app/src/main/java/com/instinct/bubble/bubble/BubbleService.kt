package com.instinct.bubble.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.graphics.PathParser
import com.instinct.bubble.MainActivity
import com.instinct.bubble.PickPhotosActivity
import com.instinct.bubble.R
import com.instinct.bubble.chat.ChatStore
import com.instinct.bubble.chat.ContextDraft
import com.instinct.bubble.chat.ContextItem
import com.instinct.bubble.instinct.HttpInstinctClient
import com.instinct.bubble.instinct.InstinctClients
import com.instinct.bubble.instinct.InstinctConfig
import com.instinct.bubble.instinct.InstinctReply
import com.instinct.bubble.instinct.InstinctTurn
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * The floating bubble.
 *
 *  - Runs as a foreground service (microphone type) so Android keeps it alive behind other apps.
 *  - Draws a small draggable window using the "Display over other apps" permission.
 *  - TAP  -> opens [ChatPanel] with the keyboard up.
 *  - HOLD -> records a voice note; release stages it in relay mode, dragging far away cancels.
 *  - DRAG -> moves the bubble; it snaps to the nearest screen edge.
 *
 * It talks to Instinct only through [InstinctClients] and keeps history in [ChatStore].
 */
class BubbleService : Service() {

    companion object {
        const val ACTION_STOP = "com.instinct.bubble.action.STOP"
        const val ACTION_SHOW_DRAFT = "com.instinct.bubble.action.SHOW_DRAFT"

        private const val CHANNEL_ID = "instinct_bubble"
        private const val NOTIF_ID = 1001

        private const val BUBBLE_WINDOW_DP = 76 // visible bubble is 56dp; the rest is room for shadow + pulse
        private const val BUBBLE_PATH_VIEWPORT = 56f
        private const val EDGE_MARGIN_DP = 2
        private const val HOLD_MS = 350L
        private const val MAX_RECORDING_MS = 120_000L
        private const val CANCEL_DISTANCE_DP = 110

        private const val KEY_X = "bubble_x"
        private const val KEY_Y = "bubble_y"

        private var activeRef: WeakReference<BubbleService>? = null
        internal val active: BubbleService? get() = activeRef?.get()

        @Volatile
        var isRunning = false
            private set
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var themed: Context

    // Bubble window
    private var bubbleRoot: View? = null
    private var bubbleCore: View? = null
    private var logo: ImageView? = null
    private var timerText: TextView? = null
    private var pulse: View? = null
    private var badge: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var bubbleAttached = false
    private var dropTarget: BubbleDropTarget? = null
    private var pinchDrop: PinchDropOverlay? = null

    internal val canPinchDrop: Boolean
        get() = bubbleAttached && bubbleRoot?.visibility == View.VISIBLE &&
            recorder == null && panel?.isShowing != true && pinchDrop == null

    // "Release to send" chip shown above the bubble while recording
    private var hintView: TextView? = null
    private var hintParams: WindowManager.LayoutParams? = null
    private var hintAttached = false

    private var panel: ChatPanel? = null
    private var recorder: VoiceRecorder? = null
    private var snapAnimator: ValueAnimator? = null
    private var pulseAnimator: ObjectAnimator? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        themed = ContextThemeWrapper(this, R.style.Theme_InstinctOverlay)
        isRunning = true
        activeRef = WeakReference(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } catch (e: Exception) {
            // Mic permission missing, or Android refused a start from the background.
            stopSelf()
            return START_NOT_STICKY
        }
        val starting = bubbleRoot == null
        if (starting) showBubble()
        if (ContextDraft.items.isNotEmpty() && (starting || intent?.action == ACTION_SHOW_DRAFT)) {
            bubbleRoot?.post { openPanel(showKeyboard = false) }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation or fold: the screen size changed, so pull the bubble back on screen.
        main.post {
            val lp = bubbleParams
            if (lp != null && bubbleAttached) {
                dropTarget?.restore()
                cancelPinchDrop()
                clampToArea(lp)
                updateBubble()
                snapToEdge()
            }
        }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        recorder?.cancel()
        recorder = null
        snapAnimator?.cancel()
        pulseAnimator?.cancel()
        panel?.dispose()
        panel = null
        cancelPinchDrop()
        if (active === this) activeRef = null
        hideHint()
        val root = bubbleRoot
        if (root != null && bubbleAttached) {
            try {
                wm.removeView(root)
            } catch (e: IllegalArgumentException) {
                // already gone
            }
        }
        bubbleRoot = null
        bubbleAttached = false
        isRunning = false
        super.onDestroy()
    }

    // ---------------------------------------------------------------- bubble window

    private fun showBubble() {
        val view = LayoutInflater.from(themed).inflate(R.layout.overlay_bubble, null)
        bubbleRoot = view
        bubbleCore = view.findViewById<View>(R.id.bubbleCore).apply {
            val path = PathParser.createPathFromPathData(getString(R.string.bubble_squircle_path))
            outlineProvider = object : ViewOutlineProvider() {
                private val scale = Matrix()
                private val scaledPath = Path()

                override fun getOutline(view: View, outline: Outline) {
                    scale.setScale(view.width / BUBBLE_PATH_VIEWPORT, view.height / BUBBLE_PATH_VIEWPORT)
                    path.transform(scale, scaledPath)
                    outline.setPath(scaledPath)
                    outline.alpha = 1f
                }
            }
        }
        logo = view.findViewById(R.id.logo)
        timerText = view.findViewById(R.id.timer)
        pulse = view.findViewById(R.id.pulse)
        badge = view.findViewById(R.id.badge)

        val size = dp(BUBBLE_WINDOW_DP)
        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START

        val area = usableArea()
        val prefs = InstinctConfig.prefs(this)
        lp.x = prefs.getInt(KEY_X, area.right - size - dp(EDGE_MARGIN_DP))
        lp.y = prefs.getInt(KEY_Y, area.top + (area.height() * 0.55f).roundToInt())
        clampToArea(lp)
        bubbleParams = lp

        view.setOnClickListener { openPanel(showKeyboard = true) }
        view.setOnTouchListener(BubbleTouchListener())
        val target = BubbleDropTarget(
            root = view,
            core = checkNotNull(bubbleCore),
            params = lp,
            area = ::usableArea,
            updateWindow = ::updateBubble,
            canStart = { recorder == null && panel?.isShowing != true },
            onExpanded = { snapAnimator?.cancel() },
            onReceived = ::receiveContext
        )
        dropTarget = target
        view.setOnDragListener(target)
        wm.addView(view, lp)
        bubbleAttached = true
    }

    private fun updateBubble() {
        val view = bubbleRoot
        val lp = bubbleParams
        if (view != null && lp != null && bubbleAttached) wm.updateViewLayout(view, lp)
    }

    private fun savePosition() {
        val lp = bubbleParams ?: return
        InstinctConfig.prefs(this).edit().putInt(KEY_X, lp.x).putInt(KEY_Y, lp.y).apply()
    }

    private fun snapToEdge() {
        val lp = bubbleParams ?: return
        val area = usableArea()
        val margin = dp(EDGE_MARGIN_DP)
        val startX = lp.x
        val startY = lp.y
        val left = area.left + margin
        val top = area.top + margin
        val right = maxOf(left, area.right - lp.width - margin)
        val bottom = maxOf(top, area.bottom - lp.height - margin)
        val (targetX, targetY) = listOf(
            left to startY, right to startY, startX to top, startX to bottom
        ).minBy { (x, y) -> abs(x - startX) + abs(y - startY) }

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                val progress = animator.animatedValue as Float
                lp.x = (startX + (targetX - startX) * progress).roundToInt()
                lp.y = (startY + (targetY - startY) * progress).roundToInt()
                updateBubble()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    savePosition()
                }
            })
            start()
        }
    }

    /** Screen minus status bar, navigation bar and cutouts. Coordinates are in full-screen space. */
    private fun usableArea(): Rect {
        val metrics = wm.currentWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        )
        return Rect(
            insets.left,
            insets.top,
            bounds.width() - insets.right,
            bounds.height() - insets.bottom
        )
    }

    private fun clampToArea(lp: WindowManager.LayoutParams) {
        val a = usableArea()
        lp.x = lp.x.coerceIn(a.left, maxOf(a.left, a.right - lp.width))
        lp.y = lp.y.coerceIn(a.top, maxOf(a.top, a.bottom - lp.height))
    }

    // ---------------------------------------------------------------- touch: tap / drag / hold

    private inner class BubbleTouchListener : View.OnTouchListener {
        private val slop = ViewConfiguration.get(this@BubbleService).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false
        private var longPressFired = false
        private var cancelZone = false

        private val holdRunnable = Runnable {
            longPressFired = true
            beginRecording()
        }

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            val lp = bubbleParams ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    longPressFired = false
                    cancelZone = false
                    bubbleCore?.animate()?.scaleX(0.92f)?.scaleY(0.92f)?.setDuration(80L)?.start()
                    main.postDelayed(holdRunnable, HOLD_MS)
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (longPressFired) {
                        // Recording: moving far from the touch-down point arms "cancel".
                        if (recorder != null) {
                            val far = hypot(dx, dy) > dp(CANCEL_DISTANCE_DP)
                            if (far != cancelZone) {
                                cancelZone = far
                                showRecordingUi(cancelling = far)
                            }
                        }
                        return true
                    }
                    if (!dragging && hypot(dx, dy) > slop) {
                        dragging = true
                        main.removeCallbacks(holdRunnable)
                    }
                    if (dragging) {
                        lp.x = startX + dx.roundToInt()
                        lp.y = startY + dy.roundToInt()
                        clampToArea(lp)
                        updateBubble()
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(holdRunnable)
                    bubbleCore?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(80L)?.start()
                    val aborted = event.actionMasked == MotionEvent.ACTION_CANCEL
                    when {
                        longPressFired -> {
                            if (recorder != null) finishRecording(cancel = aborted || cancelZone)
                        }
                        dragging -> {
                            if (!aborted) {
                                lp.x = startX + (event.rawX - downX).roundToInt()
                                lp.y = startY + (event.rawY - downY).roundToInt()
                                clampToArea(lp)
                            }
                            snapToEdge()
                        }
                        !aborted -> v.performClick()
                    }
                    dragging = false
                    longPressFired = false
                    cancelZone = false
                    return true
                }
            }
            return false
        }
    }

    // ---------------------------------------------------------------- voice

    private val ticker = object : Runnable {
        override fun run() {
            val r = recorder ?: return
            val elapsed = r.elapsedMs()
            timerText?.text = formatDuration(elapsed)
            if (elapsed >= VoiceRecorder.MIN_RECORDING_MS &&
                hintView?.text == getString(R.string.hint_keep_recording)
            ) {
                showRecordingUi(cancelling = false)
            }
            if (elapsed >= MAX_RECORDING_MS) {
                finishRecording(cancel = false)
                return
            }
            main.postDelayed(this, 200L)
        }
    }

    private fun beginRecording() {
        if (recorder != null || panel?.isShowing == true) return
        val r = VoiceRecorder(this) { failure ->
            recorder = null
            main.removeCallbacks(ticker)
            resetBubbleUi()
            toast(failure.message)
        }
        val failure = r.start()
        if (failure != null) {
            toast(failure.message)
            return
        }
        recorder = r
        bubbleRoot?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        timerText?.text = formatDuration(0L)
        showRecordingUi(cancelling = false)
        startPulse()
        main.postDelayed(ticker, 200L)
    }

    private fun finishRecording(cancel: Boolean) {
        main.removeCallbacks(ticker)
        val r = recorder ?: return
        recorder = null
        resetBubbleUi()

        if (cancel) {
            r.cancel()
            toast(R.string.toast_cancelled)
            return
        }
        when (val result = r.stop()) {
            is VoiceRecordingResult.Failed -> toast(result.reason.message)
            is VoiceRecordingResult.Saved -> sendVoice(result.recording)
        }
    }

    private fun showRecordingUi(cancelling: Boolean) {
        bubbleCore?.setBackgroundResource(
            if (cancelling) R.drawable.bg_bubble_cancel else R.drawable.bg_bubble_recording
        )
        logo?.visibility = View.GONE
        timerText?.visibility = View.VISIBLE
        val hint = when {
            cancelling -> R.string.hint_release_cancel
            (recorder?.elapsedMs() ?: 0L) < VoiceRecorder.MIN_RECORDING_MS -> R.string.hint_keep_recording
            ContextDraft.items.isNotEmpty() || InstinctConfig.load(this).usesOpenAiRelay -> R.string.hint_release_draft
            else -> R.string.hint_release_send
        }
        showHint(getString(hint))
    }

    private fun resetBubbleUi() {
        bubbleCore?.setBackgroundResource(R.drawable.bg_bubble)
        logo?.visibility = View.VISIBLE
        timerText?.visibility = View.GONE
        stopPulse()
        hideHint()
    }

    private fun startPulse() {
        val p = pulse ?: return
        p.visibility = View.VISIBLE
        pulseAnimator?.cancel()
        pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            p,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.35f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.35f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.6f, 0f)
        ).apply {
            duration = 900L
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        pulse?.visibility = View.INVISIBLE
    }

    // ---------------------------------------------------------------- hint chip

    private fun showHint(text: String) {
        val bubble = bubbleParams ?: return
        val tv = hintView ?: TextView(themed).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundResource(R.drawable.bg_hint)
        }.also { hintView = it }
        tv.text = text
        tv.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val w = tv.measuredWidth
        val h = tv.measuredHeight

        val area = usableArea()
        val pad = dp(8)
        val x = (bubble.x + bubble.width / 2 - w / 2).coerceIn(area.left + pad, maxOf(area.left + pad, area.right - w - pad))
        val above = bubble.y - h
        val y = if (above >= area.top) above else bubble.y + bubble.height

        val lp = hintParams ?: WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).also {
            it.gravity = Gravity.TOP or Gravity.START
            hintParams = it
        }
        lp.x = x
        lp.y = y
        if (hintAttached) {
            wm.updateViewLayout(tv, lp)
        } else {
            wm.addView(tv, lp)
            hintAttached = true
        }
    }

    private fun hideHint() {
        val tv = hintView
        if (tv != null && hintAttached) {
            try {
                wm.removeView(tv)
            } catch (e: IllegalArgumentException) {
                // already gone
            }
        }
        hintAttached = false
    }

    // ---------------------------------------------------------------- chat

    private fun openPanel(showKeyboard: Boolean) {
        val p = panel ?: ChatPanel(
            context = themed,
            windowManager = wm,
            bubbleCenter = ::bubbleCenterOnScreen,
            onOpening = {
                clearBadge()
                bubbleRoot?.visibility = View.INVISIBLE
            },
            onSend = ::sendText,
            onPickPhotos = {
                startActivity(Intent(this, PickPhotosActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            onClosed = { bubbleRoot?.visibility = View.VISIBLE }
        ).also { panel = it }
        p.show(showKeyboard)
    }

    private fun bubbleCenterOnScreen(): PointF {
        val bubble = checkNotNull(bubbleCore)
        val location = IntArray(2)
        bubble.getLocationOnScreen(location)
        return PointF(location[0] + bubble.width / 2f, location[1] + bubble.height / 2f)
    }

    internal fun discardComposer() {
        panel?.dispose()
        panel = null
    }

    internal fun bubbleTouchBounds(): Rect? = bubbleRoot?.takeIf { it.isShown }?.let { root ->
        val location = IntArray(2)
        root.getLocationOnScreen(location)
        Rect(location[0], location[1], location[0] + root.width, location[1] + root.height)
    }

    internal fun beginPinchDrop(text: String, x: Float, y: Float): Boolean {
        if (!canPinchDrop) return false
        snapAnimator?.cancel()
        val preview = PinchDropOverlay(themed, wm, bubbleCenterOnScreen(), usableArea(), text)
        return try {
            preview.show(x, y)
            pinchDrop = preview
            bubbleRoot?.visibility = View.INVISIBLE
            true
        } catch (_: WindowManager.BadTokenException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    internal fun movePinchDrop(x: Float, y: Float) {
        pinchDrop?.move(x, y)
    }

    internal fun releasePinchDrop() {
        val preview = pinchDrop ?: return
        preview.release { accepted ->
            if (pinchDrop === preview) {
                cancelPinchDrop()
                if (accepted) receiveContext(listOf(ContextItem.Text(preview.text)), skipped = false)
            }
        }
    }

    internal fun cancelPinchDrop() {
        val preview = pinchDrop ?: return
        pinchDrop = null
        preview.remove()
        if (panel?.isShowing != true) bubbleRoot?.visibility = View.VISIBLE
    }

    internal fun receiveContext(items: List<ContextItem>, skipped: Boolean) {
        if (!isRunning) {
            items.filterIsInstance<ContextItem.Media>().forEach { it.file.delete() }
            return
        }
        val added = ContextDraft.add(items)
        if (added == 0) toast(R.string.context_import_failed)
        else {
            if (skipped || added < items.size) toast(R.string.context_import_partial)
            bubbleRoot?.post { openPanel(showKeyboard = false) }
        }
    }

    private fun sendText(text: String, onContextDelivered: () -> Unit) {
        val history = ChatStore.messages.takeLast(12)
            .filter { it.voiceMs == 0L && !it.isError && it.text.isNotBlank() }
            .map { InstinctTurn(fromUser = it.fromUser, text = it.text.take(4000)) }
        val items = ContextDraft.items
        if (ChatStore.typing || ContextDraft.sending) return
        val config = InstinctConfig.load(this)
        if (items.isEmpty()) {
            if (text.isBlank()) return
            ChatStore.requestStarted()
            InstinctClients.create(this).sendText(text, history) { result ->
                if (active === this && result.isSuccess) {
                    ChatStore.add(ChatStore.Message(fromUser = true, text = text))
                    onContextDelivered()
                }
                handleReply(result)
            }
            return
        }

        if (!config.usesOpenAiRelay) {
            toast(R.string.context_requires_relay)
            return
        }
        ContextDraft.sending = true
        ChatStore.requestStarted()
        HttpInstinctClient(config).sendContext(text, history, items) { result ->
            if (result.isSuccess && active === this) {
                val summary = items.map {
                    when (it) {
                        is ContextItem.Text -> it.value
                        is ContextItem.Media -> getString(if (it.isImage) R.string.context_image else R.string.context_audio)
                    }
                }
                ChatStore.add(ChatStore.Message(fromUser = true, text = (listOf(text) + summary)
                    .filter(String::isNotBlank).joinToString("\n")))
                onContextDelivered()
            }
            if (result.isSuccess || active == null) items.forEach(ContextDraft::remove)
            ContextDraft.sending = false
            handleReply(result)
        }
    }

    private fun sendVoice(rec: Recording) {
        if (ContextDraft.items.isNotEmpty() || InstinctConfig.load(this).usesOpenAiRelay) {
            receiveContext(listOf(ContextItem.Media(rec.file, "audio/mp4", "m4a")), skipped = false)
            return
        }
        ChatStore.add(ChatStore.Message(fromUser = true, text = "", voiceMs = rec.durationMs))
        ChatStore.requestStarted()
        openPanel(showKeyboard = false) // "the chat appears" right after you let go
        InstinctClients.create(this).sendVoice(rec.file, rec.durationMs) { result ->
            rec.file.delete()
            handleReply(result)
        }
    }

    private fun handleReply(result: Result<InstinctReply>) {
        ChatStore.requestFinished()
        if (active !== this) return
        result.fold(
            onSuccess = { reply ->
                ChatStore.add(ChatStore.Message(fromUser = false, text = reply.text))
            },
            onFailure = { error ->
                val reason = error.message ?: error.javaClass.simpleName
                ChatStore.add(
                    ChatStore.Message(
                        fromUser = false,
                        text = getString(R.string.err_prefix, reason),
                        isError = true
                    )
                )
            }
        )
        if (panel?.isShowing != true) showBadge()
    }

    private fun showBadge() {
        badge?.visibility = View.VISIBLE
    }

    private fun clearBadge() {
        badge?.visibility = View.GONE
    }

    // ---------------------------------------------------------------- misc

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BubbleService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_instinct_logo)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(open)
            .addAction(0, getString(R.string.notif_action_off), stop)
            .setOngoing(true)
            .build()
    }

    private fun toast(@StringRes id: Int) {
        Toast.makeText(this, id, Toast.LENGTH_SHORT).show()
    }

    private fun formatDuration(ms: Long): String {
        val s = ms / 1000L
        return String.format(Locale.US, "%d:%02d", s / 60L, s % 60L)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
}
