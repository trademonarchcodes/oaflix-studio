package com.devlyon.oaflixstudio

import android.os.Bundle
import java.io.File

/** Binder messages carry URI references and small metadata, never video bytes. */
internal object StudioCompressionProtocol {
    const val PREPARE = 1
    const val INSPECT = 2
    const val CANCEL = 3
    const val PROGRESS = 4
    const val SUCCESS = 5
    const val FAILURE = 6

    const val ID = "id"
    const val URI = "uri"
    const val LANDSCAPE = "landscape"
    const val COMPATIBILITY = "compatibility"
    const val STATUS = "status"
    const val RETRYABLE = "retryable"
    const val PASSTHROUGH = "passthrough"
    const val WIDTH = "width"
    const val HEIGHT = "height"
    const val DURATION = "duration"

    fun output(cacheDir: File, id: String): File {
        // Restrict worker paths to its own cache, including on malformed IPC.
        val safeId = java.util.UUID.fromString(id).toString()
        return File(cacheDir, "oaflix-upload-$safeId.mp4")
    }

    fun metadata(info: StudioVideoInfo) = Bundle().apply {
        putInt(WIDTH, info.width); putInt(HEIGHT, info.height); putLong(DURATION, info.durationMs)
    }

    fun readMetadata(bundle: Bundle) = StudioVideoInfo(
        bundle.getInt(WIDTH), bundle.getInt(HEIGHT), bundle.getLong(DURATION)
    )
}
