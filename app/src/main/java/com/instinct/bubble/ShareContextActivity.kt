package com.instinct.bubble

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.DragAndDropPermissions
import android.widget.Toast
import com.instinct.bubble.bubble.BubbleService
import com.instinct.bubble.chat.ContextDraft
import com.instinct.bubble.chat.ContextImporter
import com.instinct.bubble.chat.ContextItem
import com.instinct.bubble.chat.IncomingContext

/** The sharesheet grants file access. Incoming data always opens a local draft for review. */
class ShareContextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = runCatching { IncomingContext.fromShare(intent) }.getOrNull()
        if (incoming == null) {
            Toast.makeText(this, R.string.context_import_failed, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        stageIncoming(incoming, finishAfter = true)
    }
}

internal fun Activity.stageIncoming(
    incoming: IncomingContext,
    permissions: DragAndDropPermissions? = null,
    finishAfter: Boolean = false
) {
    ContextImporter.copy(this, incoming, permissions) { items, skipped ->
        stageImported(items, skipped, openSetup = finishAfter)
        if (finishAfter && !isFinishing && !isDestroyed) finish()
    }
}

internal fun Activity.stageImported(items: List<ContextItem>, skipped: Boolean, openSetup: Boolean = false) {
    val service = BubbleService.active
    if (service != null) {
        service.receiveContext(items, skipped)
        return
    }
    val count = ContextDraft.add(items)
    when {
        count == 0 -> Toast.makeText(this, R.string.context_import_failed, Toast.LENGTH_SHORT).show()
        skipped || count < items.size ->
            Toast.makeText(this, R.string.context_import_partial, Toast.LENGTH_SHORT).show()
    }
    if (count > 0 && openSetup && !isFinishing && !isDestroyed) {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }
}
