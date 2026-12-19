package com.instinct.bubble

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.DragAndDropPermissions
import android.view.DragEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.instinct.bubble.bubble.BubbleService
import com.instinct.bubble.bubble.PinchAccessibilityService
import com.instinct.bubble.chat.ChatStore
import com.instinct.bubble.chat.ContextDraft
import com.instinct.bubble.chat.ContextImporter
import com.instinct.bubble.chat.IncomingContext
import com.instinct.bubble.instinct.InstinctConfig
import com.instinct.bubble.instinct.InstinctDefaults
import java.lang.ref.WeakReference

/**
 * Setup screen: grant the three permissions, start/stop the bubble, and point the demo at Instinct.
 * In the real Instinct app this becomes a "Floating bubble" row in Settings.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private var dropPermissionHost = WeakReference<MainActivity>(null)

        internal fun requestDropPermissions(event: DragEvent): DragAndDropPermissions? =
            dropPermissionHost.get()?.takeUnless { it.isFinishing || it.isDestroyed }
                ?.requestDragAndDropPermissions(event)
    }

    private val keepDropReceiver = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (!moveTaskToBack(true)) finish()
        }
    }

    private val micLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                // Denied for good: Android won't show the dialog again, so send the user to app settings.
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
            }
            refresh()
        }

    private val notifLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    private lateinit var tvMic: TextView
    private lateinit var tvOverlay: TextView
    private lateinit var tvNotif: TextView
    private lateinit var tvHint: TextView
    private lateinit var btnMic: Button
    private lateinit var btnOverlay: Button
    private lateinit var btnNotif: Button
    private lateinit var btnToggle: Button
    private lateinit var switchMock: SwitchCompat
    private lateinit var etUrl: EditText
    private lateinit var etKey: EditText
    private lateinit var etUser: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dropPermissionHost = WeakReference(this)
        setContentView(R.layout.activity_main)
        onBackPressedDispatcher.addCallback(this, keepDropReceiver)

        tvMic = findViewById(R.id.tvMic)
        tvOverlay = findViewById(R.id.tvOverlay)
        tvNotif = findViewById(R.id.tvNotif)
        tvHint = findViewById(R.id.tvHint)
        btnMic = findViewById(R.id.btnMic)
        btnOverlay = findViewById(R.id.btnOverlay)
        btnNotif = findViewById(R.id.btnNotif)
        btnToggle = findViewById(R.id.btnToggle)
        switchMock = findViewById(R.id.switchMock)
        etUrl = findViewById(R.id.etUrl)
        etKey = findViewById(R.id.etKey)
        etUser = findViewById(R.id.etUser)

        btnMic.setOnClickListener { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        btnOverlay.setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        btnNotif.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        btnToggle.setOnClickListener { toggleBubble() }
        findViewById<View>(R.id.clearSession).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.context_clear_session)
                .setMessage(R.string.context_clear_session_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.context_clear, null)
                .show().also { dialog ->
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        if (ChatStore.typing || ContextDraft.sending) {
                            Toast.makeText(this, R.string.context_wait_to_clear, Toast.LENGTH_SHORT).show()
                        } else {
                            BubbleService.active?.discardComposer()
                            ContextDraft.clear()
                            ChatStore.clear()
                            dialog.dismiss()
                        }
                    }
                }
        }
        findViewById<View>(R.id.contextDrop).apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, PickPhotosActivity::class.java)) }
            setOnDragListener { target, event ->
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> event.clipDescription?.let(IncomingContext::accepts) == true
                    DragEvent.ACTION_DRAG_ENTERED -> true.also { target.alpha = 0.65f }
                    DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> true.also { target.alpha = 1f }
                    DragEvent.ACTION_DROP -> ContextImporter.copyDrop(
                        this@MainActivity, event, { requestDragAndDropPermissions(event) }
                    ) { items, skipped -> stageImported(items, skipped) }
                    else -> true
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            findViewById<Button>(R.id.btnPinchSettings).apply {
                visibility = View.VISIBLE
                setOnClickListener { openPinchSettings() }
            }
        }

        // Fill the connection fields first, then attach listeners so loading doesn't trigger a save.
        val config = InstinctConfig.load(this)
        switchMock.isChecked = config.useMock
        etUrl.setText(config.baseUrl)
        etKey.setText(config.apiKey)
        etUser.setText(config.userId)
        updateFieldsEnabled()

        switchMock.setOnCheckedChangeListener { _, _ ->
            saveConfig()
            updateFieldsEnabled()
        }
        etUrl.doAfterTextChanged {
            saveConfig()
            updateFieldsEnabled()
        }
        etKey.doAfterTextChanged { saveConfig() }
        etUser.doAfterTextChanged { saveConfig() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        if (dropPermissionHost.get() === this) dropPermissionHost.clear()
        super.onDestroy()
    }

    private fun openPinchSettings() {
        val settings = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        val manager = getSystemService(AccessibilityManager::class.java)
        val enabled = manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any {
                val info = it.resolveInfo.serviceInfo
                info.packageName == packageName && info.name == PinchAccessibilityService::class.java.name
            }
        if (enabled) {
            startActivity(settings)
            return
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.pinch_setup)
            .setMessage(R.string.pinch_disclosure)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.pinch_open_settings) { _, _ -> startActivity(settings) }
            .show()
    }

    private fun saveConfig() {
        InstinctConfig.save(
            this,
            InstinctConfig(
                useMock = switchMock.isChecked,
                baseUrl = etUrl.text.toString().trim(),
                apiKey = etKey.text.toString().trim(),
                userId = etUser.text.toString().trim()
            )
        )
    }

    private fun updateFieldsEnabled() {
        val live = !switchMock.isChecked
        val localRelay = InstinctDefaults.isOpenAiRelay(etUrl.text.toString())
        etUrl.isEnabled = live
        etKey.isEnabled = live && !localRelay
        etKey.setHint(if (localRelay) R.string.hint_openai_env else R.string.hint_api_key)
        etUser.isEnabled = live && !localRelay
    }

    private fun hasMic() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasOverlay() = Settings.canDrawOverlays(this)

    private fun hasNotif() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun toggleBubble() {
        if (BubbleService.isRunning) {
            stopService(Intent(this, BubbleService::class.java))
        } else {
            // Must start while this screen is visible: that is what lets the service use the mic later.
            ContextCompat.startForegroundService(this, Intent(this, BubbleService::class.java))
            Toast.makeText(this, R.string.running_hint, Toast.LENGTH_SHORT).show()
        }
        btnToggle.postDelayed({ refresh() }, 400L)
    }

    private fun refresh() {
        val mic = hasMic()
        val overlay = hasOverlay()
        val notif = hasNotif()
        val running = BubbleService.isRunning
        keepDropReceiver.isEnabled = running

        tvMic.text = mark(mic) + getString(R.string.step_mic)
        tvOverlay.text = mark(overlay) + getString(R.string.step_overlay)
        tvNotif.text = mark(notif) + getString(R.string.step_notif)

        btnMic.isEnabled = !mic
        btnMic.setText(if (mic) R.string.btn_granted else R.string.btn_grant)
        btnOverlay.isEnabled = !overlay
        btnOverlay.setText(if (overlay) R.string.btn_granted else R.string.btn_grant)
        btnNotif.isEnabled = !notif
        btnNotif.setText(if (notif) R.string.btn_granted else R.string.btn_grant)

        btnToggle.isEnabled = running || (mic && overlay)
        btnToggle.setText(if (running) R.string.stop_bubble else R.string.start_bubble)
        tvHint.setText(
            when {
                running -> R.string.running_hint
                mic && overlay -> R.string.ready_hint
                else -> R.string.not_ready_hint
            }
        )
    }

    private fun mark(done: Boolean) = if (done) "\u2705  " else "\u2B1C  "
}
