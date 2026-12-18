package com.devlyon.oaflixstudio

import android.app.ActivityManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.EncoderSelector
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.common.collect.ImmutableList
import java.io.File

/**
 * Runs in :video_compression, not Studio's UI process. A fatal native codec
 * failure is observed by the client as a disconnected service, not a UI crash.
 * The same app UID retains the chosen document's read grant.
 */
@UnstableApi
class StudioVideoCompressionService : Service() {
    private val protocol = StudioCompressionProtocol
    private val handler = Handler(Looper.getMainLooper())
    private val receiver = Messenger(Handler(Looper.getMainLooper()) { msg -> handle(msg); true })
    private var active: Job? = null

    private class Job(val id: String, val reply: Messenger, val output: File) {
        var transformer: Transformer? = null
        var progress: Runnable? = null
        val started = SystemClock.elapsedRealtime()
    }

    override fun onBind(intent: Intent?): IBinder = receiver.binder

    private fun handle(msg: Message) {
        val id = msg.data.getString(protocol.ID) ?: return
        if (msg.what == protocol.CANCEL) {
            active?.takeIf { it.id == id }?.let { abandon(it) }
            return
        }
        if (msg.what != protocol.PREPARE && msg.what != protocol.INSPECT) return
        val reply = msg.replyTo ?: return
        if (active != null) {
            send(reply, id, protocol.FAILURE, Bundle().apply { putString(protocol.STATUS, "Another video worker is busy."); putBoolean(protocol.RETRYABLE, false) })
            return
        }
        val output = try { protocol.output(cacheDir, id) } catch (_: Exception) {
            send(reply, id, protocol.FAILURE, Bundle().apply { putString(protocol.STATUS, "Invalid video job.") })
            return
        }
        val job = Job(id, reply, output)
        active = job
        val uri = msg.data.getString(protocol.URI)?.let(Uri::parse)
        if (uri == null || uri.scheme !in listOf("content", "file")) {
            fail(job, "The selected video reference is not readable.", false)
            return
        }
        val inspect = msg.what == protocol.INSPECT
        val compatibility = msg.data.getBoolean(protocol.COMPATIBILITY)
        try {
            if (!inspect) send(job.reply, job.id, protocol.PROGRESS, Bundle().apply {
                putString(protocol.STATUS, if (compatibility) "Reading video for compatibility compression…" else "Reading selected video…")
            })
            val info = inspectVideo(uri)
            if (inspect) {
                succeed(job, info, passthrough = true)
                return
            }
            val sourceBytes = StudioDocumentInfo.fileSize(contentResolver, uri)
            val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val constrained = activityManager?.let { it.isLowRamDevice || it.memoryClass <= 256 } ?: false
            val plan = StudioCompressionPolicy.plan(info, sourceBytes, msg.data.getBoolean(protocol.LANDSCAPE), constrained, compatibility)
            if (plan.passthrough) {
                succeed(job, info, passthrough = true)
                return
            }
            startExport(job, uri, plan, compatibility)
        } catch (failure: Exception) {
            val message = failure.message?.take(180) ?: "Could not read or prepare the video."
            fail(job, message, false)
        }
    }

    private fun inspectVideo(uri: Uri): StudioVideoInfo {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, uri)
            var width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val swap = width; width = height; height = swap
            }
            require(width > 0 && height > 0) { "Could not read video dimensions." }
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            return StudioVideoInfo(width, height, duration)
        } finally { runCatching { retriever.release() } }
    }

    private fun startExport(job: Job, source: Uri, plan: StudioCompressionPlan, compatibility: Boolean) {
        try {
            val encoderBuilder = DefaultEncoderFactory.Builder(this)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(plan.videoBitrate).build())
                .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(plan.audioBitrate).build())
            val decoderBuilder = DefaultDecoderFactory.Builder(this).setEnableDecoderFallback(true)
            if (compatibility) {
                // Prefer platform software AVC encoders rather than reusing the
                // vendor encoder that may have killed the first worker.
                encoderBuilder.setVideoEncoderSelector(EncoderSelector { mime ->
                    val software = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { codec ->
                        codec.isEncoder && codec.supportedTypes.any { it.equals(mime, true) } &&
                            (if (Build.VERSION.SDK_INT >= 29) codec.isSoftwareOnly else
                                codec.name.startsWith("OMX.google.") || codec.name.startsWith("c2.android.")) &&
                            runCatching { codec.getCapabilitiesForType(mime).colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface) }.getOrDefault(false)
                    }
                    if (software.isNotEmpty()) ImmutableList.copyOf(software) else EncoderSelector.DEFAULT.selectEncoderInfos(mime)
                })
                decoderBuilder.setMediaCodecSelector(MediaCodecSelector { mime, secure, tunnel ->
                    MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunnel).sortedBy { if (it.softwareOnly) 0 else 1 }
                })
            }
            val media = EditedMediaItem.Builder(MediaItem.fromUri(source))
            val effects = mutableListOf<Effect>()
            if (plan.resize) effects.add(Presentation.createForWidthAndHeight(plan.width, plan.height, Presentation.LAYOUT_SCALE_TO_FIT))
            if (compatibility) effects.add(FrameDropEffect.createDefaultFrameDropEffect(24f))
            if (effects.isNotEmpty()) media.setEffects(Effects(emptyList(), effects))
            val listener = object : Transformer.Listener {
                override fun onCompleted(composition: Composition, result: ExportResult) {
                    if (active !== job) return
                    try {
                        if (job.output.length() !in 1..StudioCompressionPolicy.MAX_BYTES) {
                            fail(job, "The prepared video exceeds the 45 MB upload limit.", true)
                        } else {
                            val info = inspectVideo(Uri.fromFile(job.output))
                            succeed(job, info, passthrough = false)
                        }
                    } catch (failure: Exception) {
                        fail(job, "Prepared video could not be verified: " + failure.message.orEmpty().take(120), true)
                    }
                }
                override fun onError(composition: Composition, result: ExportResult, exception: ExportException) {
                    if (active === job) fail(job, "Video codec failed: " + exception.message.orEmpty().take(120), true)
                }
            }
            val transformer = Transformer.Builder(this)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoderBuilder.build())
                .setAssetLoaderFactory(DefaultAssetLoaderFactory(this, decoderBuilder.build(), Clock.DEFAULT))
                .addListener(listener)
                .build()
            job.transformer = transformer
            val label = if (compatibility) "Compatibility compression" else "Compressing video"
            send(job.reply, job.id, protocol.PROGRESS, Bundle().apply { putString(protocol.STATUS, "$label · ${plan.width}×${plan.height} · keep Studio open") })
            transformer.start(media.build(), job.output.absolutePath)
            val holder = ProgressHolder()
            job.progress = object : Runnable {
                override fun run() {
                    if (active !== job) return
                    val state = runCatching { transformer.getProgress(holder) }.getOrDefault(0)
                    val percent = if (state == Transformer.PROGRESS_STATE_AVAILABLE) " ${holder.progress}%" else ""
                    val elapsed = (SystemClock.elapsedRealtime() - job.started) / 1000
                    val sent = send(job.reply, job.id, protocol.PROGRESS, Bundle().apply {
                        putString(protocol.STATUS, "$label$percent · ${elapsed}s · ${plan.width}×${plan.height} · keep Studio open")
                    })
                    if (sent) handler.postDelayed(this, 1000) else abandon(job)
                }
            }
            job.progress?.let { handler.post(it) }
        } catch (failure: Exception) {
            fail(job, "Could not start the video codec: " + failure.message.orEmpty().take(120), true)
        }
    }

    private fun send(reply: Messenger, id: String, type: Int, info: Bundle): Boolean = try {
        reply.send(Message.obtain(null, type).apply { data = Bundle(info).apply { putString(protocol.ID, id) } })
        true
    } catch (_: Exception) { false }

    private fun succeed(job: Job, info: StudioVideoInfo, passthrough: Boolean) {
        if (active !== job) return
        active = null
        job.progress?.let { handler.removeCallbacks(it) }
        val sent = send(job.reply, job.id, protocol.SUCCESS, protocol.metadata(info).apply { putBoolean(protocol.PASSTHROUGH, passthrough) })
        if (!sent || passthrough) job.output.delete()
    }

    private fun fail(job: Job, reason: String, retryable: Boolean) {
        if (active !== job) return
        abandon(job)
        send(job.reply, job.id, protocol.FAILURE, Bundle().apply {
            putString(protocol.STATUS, reason); putBoolean(protocol.RETRYABLE, retryable)
        })
    }

    private fun abandon(job: Job) {
        if (active !== job) return
        active = null
        job.progress?.let { handler.removeCallbacks(it) }
        runCatching { job.transformer?.cancel() }
        job.output.delete()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        active?.let { abandon(it) }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        active?.let { abandon(it) }
        super.onDestroy()
    }
}
