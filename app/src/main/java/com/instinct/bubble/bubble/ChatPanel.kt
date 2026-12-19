package com.instinct.bubble.bubble

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Typeface
import android.net.Uri
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.doOnPreDraw
import com.instinct.bubble.R
import com.instinct.bubble.chat.ChatStore
import com.instinct.bubble.chat.ContextDraft
import com.instinct.bubble.chat.ContextItem
import com.instinct.bubble.instinct.InstinctConfig
import java.util.Locale
import kotlin.math.roundToInt

/** Focusable overlay that keeps the underlying app in place while Instinct chat is open. */
class ChatPanel(
    private val context: Context,
    private val windowManager: WindowManager,
    private val bubbleCenter: () -> PointF,
    private val onOpening: () -> Unit,
    private val onSend: (String, () -> Unit) -> Unit,
    private val onPickPhotos: () -> Unit,
    private val onClosed: () -> Unit
) {
    private var sheet: Sheet? = null
    private var closing = false
    private var draft = ""

    val isShowing: Boolean get() = sheet != null && !closing

    fun show(showKeyboard: Boolean) {
        if (sheet != null) return

        val view = LayoutInflater.from(context).inflate(R.layout.overlay_panel, null) as PanelRoot
        val config = InstinctConfig.load(context)
        val opening = Sheet(view, config.usesOpenAiRelay)
        view.onBack = ::hide
        view.findViewById<View>(R.id.scrim).apply {
            setOnClickListener { hide() }
            isFocusable = false
        }
        view.findViewById<View>(R.id.close).setOnClickListener { hide() }
        opening.send.setOnClickListener { submit(opening) }
        opening.record.setOnClickListener {
            if (!opening.isRecording) opening.root.windowInsetsController?.hide(WindowInsets.Type.ime())
            opening.toggleRecording()
        }
        opening.addPhotos.setOnClickListener {
            dispose()
            onPickPhotos()
        }
        opening.expand.setOnClickListener { opening.toggleExpanded() }
        opening.input.apply {
            setText(draft)
            setSelection(length())
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId != EditorInfo.IME_ACTION_SEND) return@setOnEditorActionListener false
                submit(opening)
                true
            }
        }

        opening.status.text = when {
            config.useMock -> context.getString(R.string.status_demo)
            config.usesOpenAiRelay -> context.getString(R.string.status_openai_relay)
            else -> context.getString(R.string.status_live, Uri.parse(config.baseUrl).host ?: config.baseUrl)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            setFitInsetsTypes(0)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }

        opening.bindInsets()
        opening.layoutCard()
        view.requestFocus()
        try {
            windowManager.addView(view, params)
        } catch (_: WindowManager.BadTokenException) {
            return
        } catch (_: SecurityException) {
            return
        }
        sheet = opening
        ChatStore.onChanged = { render(opening) }
        ContextDraft.onChanged = { renderDraft(opening) }
        render(opening)
        renderDraft(opening)

        view.doOnPreDraw {
            if (sheet === opening && !closing) {
                onOpening()
                opening.motion.open {
                    if (showKeyboard) {
                        opening.input.requestFocus()
                        opening.input.windowInsetsController?.show(WindowInsets.Type.ime())
                    }
                }
            }
        }
    }

    private fun hide() {
        val open = sheet ?: return
        if (closing) return
        closing = true
        open.finishRecording()
        open.sizeAnimation?.cancel()
        open.root.windowInsetsController?.hide(WindowInsets.Type.ime())
        open.motion.close(::dispose)
    }

    fun dispose() {
        val open = sheet ?: return
        sheet = null
        closing = false
        draft = open.input.text.toString()
        ChatStore.onChanged = null
        ContextDraft.onChanged = null
        open.cancelRecording()
        open.sizeAnimation?.cancel()
        open.motion.cancel()
        open.root.windowInsetsController?.hide(WindowInsets.Type.ime())
        try {
            windowManager.removeViewImmediate(open.root)
        } catch (_: IllegalArgumentException) {
            // The window manager may already have detached the overlay.
        }
        onClosed()
    }

    private fun submit(open: Sheet) {
        if (closing || !open.send.isEnabled) return
        val text = open.input.text.toString().trim()
        if (text.isEmpty() && ContextDraft.items.isEmpty()) return
        onSend(text) {
            if (draft.trim() == text) draft = ""
            sheet?.input?.let { if (it.text.toString().trim() == text) it.setText("") }
        }
    }

    private fun updateActions(open: Sheet) {
        open.send.isEnabled = !open.isRecording && !ContextDraft.sending && !ChatStore.typing
        open.send.alpha = if (open.send.isEnabled) 1f else 0.5f
        open.addPhotos.isEnabled = !ContextDraft.sending && !open.isRecording
        open.record.isEnabled = !ContextDraft.sending
        open.record.imageTintList = ColorStateList.valueOf(
            context.getColor(if (open.isRecording) R.color.rec_red else R.color.text_primary)
        )
        open.record.contentDescription = context.getString(
            if (open.isRecording) R.string.context_stop_recording else R.string.context_record
        )
        open.recordingStatus.visibility = if (open.isRecording) View.VISIBLE else View.GONE
    }

    private fun renderDraft(open: Sheet) {
        val items = ContextDraft.items
        open.input.setHint(if (items.isEmpty()) R.string.panel_input_hint else R.string.context_compose_hint)
        open.attachmentTray.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        open.attachmentHeading.text = context.resources.getQuantityString(
            R.plurals.context_draft_count, items.size, items.size
        )
        open.attachments.removeAllViews()
        for (item in items) {
            val chip = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(9), 0, 0, 0)
                setBackgroundResource(R.drawable.bg_input)
                layoutParams = LinearLayout.LayoutParams(-2, dp(48)).apply {
                    marginEnd = dp(8)
                }
            }
            if (item is ContextItem.Media && item.isImage) {
                chip.addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    setImageBitmap(BitmapFactory.decodeFile(
                        item.file.path,
                        BitmapFactory.Options().apply { inSampleSize = 6 }
                    ))
                }, dp(30), dp(30))
            }
            chip.addView(TextView(context).apply {
                text = when (item) {
                    is ContextItem.Text -> item.value.replace('\n', ' ')
                    is ContextItem.Media -> context.getString(if (item.isImage) R.string.context_image else R.string.context_audio)
                }
                maxWidth = dp(if (item is ContextItem.Text) 240 else 150)
                maxLines = if (item is ContextItem.Text) 2 else 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(context.getColor(R.color.text_primary))
                setPadding(dp(6), 0, 0, 0)
            })
            chip.addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_close)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(14), dp(14), dp(14), dp(14))
                background = null
                contentDescription = context.getString(R.string.context_remove)
                isEnabled = !ContextDraft.sending
                setOnClickListener { if (!ContextDraft.sending) ContextDraft.remove(item) }
            }, dp(48), dp(48))
            open.attachments.addView(chip)
        }
        updateActions(open)
    }

    private fun render(open: Sheet) {
        val box = open.messages
        updateActions(open)
        box.removeAllViews()

        if (ChatStore.messages.isEmpty() && !ChatStore.typing) {
            box.addView(label(context.getString(R.string.panel_empty), fromUser = false, muted = true))
        }
        for (message in ChatStore.messages) {
            val text = if (message.voiceMs > 0L) {
                context.getString(R.string.voice_note_label, formatDuration(message.voiceMs))
            } else {
                message.text
            }
            box.addView(label(text, fromUser = message.fromUser, error = message.isError))
        }
        if (ChatStore.typing) {
            box.addView(label(context.getString(R.string.panel_typing), fromUser = false, muted = true))
        }
        open.scroll.doOnPreDraw { open.scroll.scrollTo(0, box.height) }
    }

    private inner class Sheet(val root: PanelRoot, val useOpenAiRelay: Boolean) {
        val input: EditText = root.findViewById(R.id.input)
        val send: ImageButton = root.findViewById(R.id.send)
        val record: ImageButton = root.findViewById(R.id.recordContext)
        val addPhotos: ImageButton = root.findViewById(R.id.addPhotos)
        val recordingStatus: View = root.findViewById(R.id.contextRecording)
        val attachmentTray: View = root.findViewById(R.id.contextTray)
        val attachmentHeading: TextView = root.findViewById(R.id.contextHeading)
        val attachments: LinearLayout = root.findViewById(R.id.contextItems)
        private var recorder: VoiceRecorder? = null
        private val stopRecording = Runnable { finishRecording() }
        val isRecording: Boolean get() = recorder != null
        val scroll: ScrollView = root.findViewById(R.id.scroll)
        val messages: LinearLayout = root.findViewById(R.id.messages)
        val status: TextView = root.findViewById(R.id.status)
        val expand: ImageButton = root.findViewById(R.id.expand)
        private val card: View = root.findViewById(R.id.card)
        val motion = PanelMotion(
            root,
            card,
            root.findViewById(R.id.scrim),
            root.findViewById(R.id.headerLogo),
            root.findViewById(R.id.movingLogo),
            bubbleCenter
        )

        var sizeAnimation: ValueAnimator? = null
        private var expanded = false
        private var expansion = 0f
        private val initialMetrics = windowManager.currentWindowMetrics
        private var insets = initialMetrics.windowInsets
        private var imeAnimating = false

        fun toggleRecording() {
            if (recorder != null) {
                finishRecording()
                return
            }
            val note = VoiceRecorder(context) { failure ->
                recorder = null
                root.removeCallbacks(stopRecording)
                Toast.makeText(context, failure.message, Toast.LENGTH_SHORT).show()
                updateActions(this)
            }
            val failure = note.start()
            if (failure != null) {
                Toast.makeText(context, failure.message, Toast.LENGTH_SHORT).show()
                return
            }
            recorder = note
            root.postDelayed(stopRecording, 120_000L)
            updateActions(this)
        }

        fun finishRecording() {
            val active = recorder ?: return
            recorder = null
            root.removeCallbacks(stopRecording)
            when (val result = active.stop()) {
                is VoiceRecordingResult.Failed ->
                    Toast.makeText(context, result.reason.message, Toast.LENGTH_SHORT).show()
                is VoiceRecordingResult.Saved -> {
                    val voice = ContextItem.Media(result.recording.file, "audio/mp4", "m4a")
                    if (ContextDraft.add(listOf(voice)) == 0) {
                        Toast.makeText(context, R.string.context_import_partial, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            updateActions(this)
        }

        fun cancelRecording() {
            root.removeCallbacks(stopRecording)
            recorder?.cancel()
            recorder = null
        }

        fun bindInsets() {
            root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                    layoutCard()
                }
            }
            root.setOnApplyWindowInsetsListener { _, value ->
                if (!imeAnimating) updateInsets(value)
                value
            }
            root.setWindowInsetsAnimationCallback(
                object : WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
                    override fun onPrepare(animation: WindowInsetsAnimation) {
                        if (animation.typeMask and WindowInsets.Type.ime() != 0) imeAnimating = true
                    }

                    override fun onProgress(
                        insets: WindowInsets,
                        runningAnimations: MutableList<WindowInsetsAnimation>
                    ): WindowInsets {
                        if (imeAnimating) updateInsets(insets)
                        return insets
                    }

                    override fun onEnd(animation: WindowInsetsAnimation) {
                        if (animation.typeMask and WindowInsets.Type.ime() != 0) {
                            imeAnimating = false
                            root.rootWindowInsets?.let(::updateInsets)
                        }
                    }
                }
            )
            scroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                val previousHeight = oldBottom - oldTop
                if (scroll.scrollY + previousHeight >= messages.height - scroll.paddingBottom) {
                    scroll.scrollTo(0, messages.height)
                }
            }
        }

        private fun updateInsets(value: WindowInsets) {
            insets = value
            layoutCard()
        }

        fun layoutCard() {
            if (closing) return
            val width = root.width.takeIf { it > 0 } ?: initialMetrics.bounds.width()
            val height = root.height.takeIf { it > 0 } ?: initialMetrics.bounds.height()
            val safe = insets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            val bottom = maxOf(safe.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom)
            val available = (height - safe.top - bottom).coerceAtLeast(0)
            val fullHeightWithoutIme = (height - safe.top - safe.bottom).coerceAtLeast(0)
            val outsideSpace = (available - dp(170)).coerceIn(0, dp(48))
            val fullHeight = available
            val partialHeight = minOf(
                (fullHeightWithoutIme * PEEK_HEIGHT).roundToInt(),
                (available - outsideSpace - dp(12)).coerceAtLeast(0)
            )
            val sideMargin = maxOf(dp(12), (width - safe.left - safe.right - dp(560)) / 2)
            val horizontalMargin = (sideMargin * (1f - expansion)).roundToInt()
            val bottomMargin = bottom + (dp(12) * (1f - expansion)).roundToInt()
            val cardHeight = (partialHeight + (fullHeight - partialHeight) * expansion).roundToInt()
            val params = card.layoutParams as FrameLayout.LayoutParams
            val leftMargin = safe.left + horizontalMargin
            val rightMargin = safe.right + horizontalMargin
            if (params.height != cardHeight || params.bottomMargin != bottomMargin ||
                params.leftMargin != leftMargin || params.rightMargin != rightMargin
            ) {
                params.height = cardHeight
                params.bottomMargin = bottomMargin
                params.leftMargin = leftMargin
                params.rightMargin = rightMargin
                card.layoutParams = params
            }
            status.visibility = if (available < dp(230)) View.GONE else View.VISIBLE
        }

        fun toggleExpanded() {
            if (closing) return
            expanded = !expanded
            expand.setImageResource(if (expanded) R.drawable.ic_collapse else R.drawable.ic_expand)
            expand.contentDescription = context.getString(
                if (expanded) R.string.cd_collapse_chat else R.string.cd_expand_chat
            )
            sizeAnimation?.cancel()
            sizeAnimation = ValueAnimator.ofFloat(expansion, if (expanded) 1f else 0f).apply {
                duration = 340L
                interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
                addUpdateListener {
                    expansion = it.animatedValue as Float
                    layoutCard()
                }
                start()
            }
        }
    }

    private companion object {
        const val PEEK_HEIGHT = 0.67f
    }

    private fun label(
        text: String,
        fromUser: Boolean,
        muted: Boolean = false,
        error: Boolean = false
    ): TextView {
        val maxWidth = (context.resources.displayMetrics.widthPixels * 0.72f).roundToInt()
        return TextView(context).apply {
            this.text = text
            textSize = 15f
            this.maxWidth = maxWidth
            setPadding(dp(14), dp(9), dp(14), dp(9))
            setBackgroundResource(if (fromUser) R.drawable.bg_msg_user else R.drawable.bg_msg_bot)
            setTextColor(
                context.getColor(
                    when {
                        fromUser -> R.color.white
                        error -> R.color.rec_red
                        muted -> R.color.text_secondary
                        else -> R.color.text_primary
                    }
                )
            )
            if (muted) setTypeface(typeface, Typeface.ITALIC)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (fromUser) Gravity.END else Gravity.START
                topMargin = dp(6)
            }
        }
    }

    private fun formatDuration(ms: Long): String {
        val s = (ms + 500L) / 1000L
        return String.format(Locale.US, "%d:%02d", s / 60L, s % 60L)
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).roundToInt()
}
