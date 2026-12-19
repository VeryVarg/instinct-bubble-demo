package com.instinct.bubble

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.instinct.bubble.chat.IncomingContext

/** The system picker grants read access only to the photos the user chooses. */
class PickPhotosActivity : ComponentActivity() {
    private val photos = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(5)) { uris ->
        if (uris.isEmpty()) {
            finish()
        } else {
            stageIncoming(IncomingContext(emptyList(), uris.take(5), "image/*"), finishAfter = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
}
