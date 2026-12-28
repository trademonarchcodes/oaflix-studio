package com.devlyon.oaflixstudio

import android.app.Activity
import kotlin.concurrent.thread
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

/** Render reviewed Analyst scene suggestions locally; never publish automatically. */
@UnstableApi
class TrailerAiActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var tts: TextToSpeech
    private lateinit var script: EditText
    private lateinit var ranges: EditText
    private lateinit var status: TextView
    private lateinit var sourceStatus: TextView
    private lateinit var musicStatus: TextView
    private lateinit var videoPreview: VideoView
    private var ready = false
    private var narration: File? = null
    private var narrationScript: String? = null
    private var narratorRunning = false
    private var source: Uri? = null
    private var music: Uri? = null
    private var plannedDuration: Long? = null
    private var finishedTrailer: File? = null
    private var rendering = false
    private var transformer: Transformer? = null
    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())

    companion object {
        private const val CREATE_AUDIO_FILE = 7401
        private const val CHOOSE_SOURCE = 7402
        private const val CHOOSE_MUSIC = 7403
        private const val CREATE_TRAILER_FILE = 7404
        private const val UTTERANCE_ID = "oaflix_fixed_storyteller"
        private const val NARRATOR_PITCH = 0.82f
        private const val NARRATOR_RATE = 0.90f
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(20))
            setBackgroundColor(Color.rgb(10, 13, 22))
        }
        setContentView(ScrollView(this).apply { addView(page) })
        fun label(value: String, size: Float = 13f) = TextView(this).apply {
            text = value; textSize = size; setTextColor(Color.LTGRAY); setPadding(0, dp(8), 0, dp(6))
        }
        fun field(hintText: String, lines: Int) = EditText(this).apply {
            hint = hintText; setHintTextColor(Color.GRAY); setTextColor(Color.WHITE); textSize = 15f
            gravity = Gravity.TOP or Gravity.START; minLines = lines
            setPadding(dp(12), dp(10), dp(12), dp(10)); setBackgroundColor(Color.rgb(28,34,48))
        }
        page.addView(label("MANIFEST TRAILER AI", 23f).apply { setTextColor(Color.WHITE); setTypeface(null, android.graphics.Typeface.BOLD) })
        page.addView(label("Analyze your film in Analyst, copy its trailer plan, and review the suggested clips and narration here. Nothing is published automatically."))
        page.addView(actionButton("IMPORT ANALYST PLAN") { importPlan() })
        sourceStatus = label("No original film selected")
        page.addView(actionButton("CHOOSE ORIGINAL FILM") { choose(CHOOSE_SOURCE, "video/*") })
        page.addView(sourceStatus)
        page.addView(label("Scene ranges · start-end in seconds (one per line)"))
        ranges = field("Example: 10-16\n32.5-39\n70-76", 4)
        page.addView(ranges)
        page.addView(label("Spoiler-free narration draft · review before rendering"))
        script = field("Write or import the trailer narration…", 5)
        page.addView(script)
        page.addView(label("Fixed cinematic storyteller · no voice picker"))
        page.addView(actionButton("GENERATE NARRATION") { generateNarration() })
        page.addView(actionButton("PREVIEW NARRATION") { previewNarration() })
        page.addView(actionButton("SAVE NARRATION WAV") { requestSave(true) })
        page.addView(label("Optional soundtrack · select music you have permission to use"))
        musicStatus = label("No soundtrack selected")
        page.addView(actionButton("CHOOSE SOUNDTRACK") { choose(CHOOSE_MUSIC, "audio/*") })
        page.addView(musicStatus)
        page.addView(actionButton("REMOVE SOUNDTRACK") { if (!rendering) { music = null; musicStatus.text = "No soundtrack selected" } })
        status = label("Choose a film and import or enter scene ranges.")
        page.addView(status)
        page.addView(actionButton("GENERATE TRAILER VIDEO") { renderTrailer() })
        videoPreview = VideoView(this).apply { visibility = android.view.View.GONE }
        page.addView(videoPreview, LinearLayout.LayoutParams(-1, dp(210)))
        page.addView(actionButton("PREVIEW TRAILER") { previewTrailer() })
        page.addView(actionButton("SAVE MP4 TRAILER") { requestSave(false) })
        page.addView(actionButton("SUBMIT TRAILER FOR APPROVAL") { submitTrailer() })
        page.addView(label("Review every scene for spoilers, permission, and accurate narration. A generated trailer remains private until you submit it and an administrator approves it."))
        tts = TextToSpeech(this, this)
    }
    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(25, 105, 216)); setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) }
    }

    private fun importPlan() {
        if (rendering || narratorRunning) return
        try {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val raw = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: error("Copy a trailer plan from Analyst first.")
            val plan = JSONObject(raw)
            require(plan.optString("format") == "oaflix-trailer-plan-1") { "Copy a valid Manifest trailer plan from Analyst." }
            val list = plan.getJSONArray("ranges")
            require(list.length() in 1..12) { "The plan must include 1–12 clips." }
            val converted = (0 until list.length()).map { index ->
                val range = list.getJSONObject(index)
                "${range.getLong("startMs") / 1000.0}-${range.getLong("endMs") / 1000.0}"
            }
            ranges.setText(converted.joinToString("\n"))
            script.setText(plan.optString("narration"))
            plannedDuration = plan.optLong("durationMs").takeIf { it > 0 }
            status.text = "Imported plan for ${plan.optString("sourceName", "your film")}. Choose the same original film and check every clip."
        } catch (e: Exception) { toast("Could not import plan. Copy the Trailer Plan from Analyst first.") }
    }

    private fun choose(request: Int, mime: String) {
        if (rendering) return
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = mime
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }, request)
    }
    private fun name(uri: Uri): String = StudioDocumentInfo.displayName(contentResolver, uri)
    private fun duration(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally { retriever.release() }
    }
    override fun onInit(result: Int) {
        runOnUiThread {
            if (result == TextToSpeech.SUCCESS && tts.setLanguage(Locale.US) >= TextToSpeech.LANG_AVAILABLE) {
                tts.setPitch(NARRATOR_PITCH); tts.setSpeechRate(NARRATOR_RATE); ready = true
            } else toast("English device narration is unavailable. Install an English text-to-speech voice, or render without narration.")
        }
    }
    private fun generateNarration() {
        if (rendering || narratorRunning) return
        if (!ready) { toast("The narrator is not ready."); return }
        val words = script.text.toString().trim()
        if (words.isBlank()) { script.error = "Write or import a narration first."; return }
        if (words.length > 1500) { script.error = "Keep trailer narration concise."; return }
        val file = File(cacheDir, "oa-trailer-narration-${UUID.randomUUID()}.wav")
        narratorRunning = true; narrationScript = null
        status.text = "Generating narration…"
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { runOnUiThread {
                narratorRunning = false; narration = file; narrationScript = words
                status.text = "Narration ready. Preview it, then generate your trailer."
            } }
            override fun onError(utteranceId: String?) { runOnUiThread {
                narratorRunning = false; file.delete(); status.text = "Narration failed. Try again."
            } }
        })
        if (tts.synthesizeToFile(words, Bundle(), file, UTTERANCE_ID) == TextToSpeech.ERROR) {
            narratorRunning = false; file.delete(); status.text = "Narration generation could not start."
        }
    }
    private fun previewNarration() {
        val file = narration?.takeIf { it.exists() && narrationScript == script.text.toString().trim() }
        if (file == null) { toast("Generate current narration first."); return }
        try {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath); setOnCompletionListener { it.release(); player = null }; prepare(); start()
            }
        } catch (_: Exception) { toast("Could not preview narration.") }
    }
    private fun renderTrailer() {
        if (rendering || narratorRunning) return
        val uri = source ?: run { toast("Choose the original film."); return }
        try {
            val sourceDuration = duration(uri)
            require(sourceDuration > 0L) { "Could not read original film duration." }
            if (plannedDuration != null) require(abs(sourceDuration - plannedDuration!!) < 3000L) { "Choose the original film used in Analyst, or edit the ranges and import the correct plan." }
            val clips = ranges.text.toString().lineSequence().map { it.trim() }.filter { it.isNotBlank() }.map {
                val parts = it.split("-")
                require(parts.size == 2) { "Enter each range as start-end seconds." }
                val start = ((parts[0].trim().toDoubleOrNull() ?: error("Invalid start time.")) * 1000).roundToLong()
                val end = ((parts[1].trim().toDoubleOrNull() ?: error("Invalid end time.")) * 1000).roundToLong()
                require(start >= 0 && end > start && end <= sourceDuration && end - start >= 500L) { "Every range must fit inside the film and last at least half a second." }
                start to end
            }.toList()
            require(clips.size in 1..12) { "Choose 1–12 reviewed scene ranges." }
            val total = clips.sumOf { it.second - it.first }
            require(total in 1000L..90000L) { "Keep a trailer between 1 and 90 seconds." }
            val words = script.text.toString().trim()
            val audio = if (words.isBlank()) { null } else { narration?.takeIf { it.exists() && narrationScript == words }
                ?: error("Generate narration for the current script first.") }
            if (audio != null) require(duration(Uri.fromFile(audio)) <= total + 100L) { "Narration is longer than your selected clips. Shorten it or extend the trailer." }
            val musicUri = music
            val removeOriginalAudio = audio != null || musicUri != null
            val videoItems = clips.map { (start, end) ->
                val item = MediaItem.Builder().setUri(uri)
                    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build())
                    .build()
                EditedMediaItem.Builder(item).setRemoveAudio(removeOriginalAudio)
                    .setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(1280,720,Presentation.LAYOUT_SCALE_TO_FIT))))
                    .build()
            }
            val sequences = mutableListOf(EditedMediaItemSequence.Builder(videoItems).build())
            if (audio != null) sequences.add(EditedMediaItemSequence.Builder(
                EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(audio))).setRemoveVideo(true).build()
            ).build())
            if (musicUri != null) {
                val mixer = ChannelMixingAudioProcessor()
                val volume = if (audio != null) 0.20f else 0.85f
                mixer.putChannelMixingMatrix(ChannelMixingMatrix.create(1,1).scaleBy(volume))
                mixer.putChannelMixingMatrix(ChannelMixingMatrix.create(2,2).scaleBy(volume))
                val soundtrack = EditedMediaItem.Builder(MediaItem.fromUri(musicUri)).setRemoveVideo(true)
                    .setEffects(Effects(listOf(mixer), emptyList())).build()
                sequences.add(EditedMediaItemSequence.Builder(soundtrack).setIsLooping(true).build())
            }
            val composition = Composition.Builder(sequences).build()
            val output = File(cacheDir, "oa-trailer-${UUID.randomUUID()}.mp4")
            rendering = true; finishedTrailer = null; status.text = "Rendering trailer… keep Studio open."
            videoPreview.stopPlayback()
            val job = Transformer.Builder(this).setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        rendering = false; transformer = null; finishedTrailer = output
                        status.text = "Trailer ready. Preview it, save MP4, or submit for approval."
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        rendering = false; transformer = null; output.delete()
                        status.text = "Trailer render failed: " + (exportException.message ?: "unsupported media").take(180)
                    }
                }).build()
            transformer = job
            job.start(composition, output.absolutePath)
            val progress = ProgressHolder()
            handler.post(object : Runnable {
                override fun run() {
                    if (!rendering || transformer !== job) return
                    if (job.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE) status.text = "Rendering trailer… ${progress.progress}%"
                    handler.postDelayed(this, 350L)
                }
            })
        } catch (e: Exception) {
            rendering = false; transformer = null
            status.text = e.message ?: "Could not prepare trailer."
        }
    }
    private fun previewTrailer() {
        val output = finishedTrailer?.takeIf { it.isFile && it.length() > 0 } ?: run { toast("Generate the trailer first."); return }
        videoPreview.visibility = android.view.View.VISIBLE
        videoPreview.setMediaController(MediaController(this).apply { setAnchorView(videoPreview) })
        videoPreview.setVideoURI(Uri.fromFile(output)); videoPreview.start()
    }
    private fun submitTrailer() {
        val output = finishedTrailer?.takeIf { it.isFile && it.length() > 0 } ?: run { toast("Generate and preview the trailer first."); return }
        AlertDialog.Builder(this).setTitle("Submit reviewed trailer?")
            .setMessage("Confirm that you have watched the entire rendered trailer and checked it for spoilers and music rights. Choose an existing title on the next screen. It will not publish automatically.")
            .setNegativeButton("Keep editing", null).setPositiveButton("Choose title") { _, _ ->
                setResult(RESULT_OK, Intent().putExtra("trailer_cache_path", output.absolutePath))
                finish()
            }.show()
    }
    private fun requestSave(audio: Boolean) {
        val file = if (audio) narration else finishedTrailer
        if (file == null || !file.isFile || file.length() == 0L) { toast("Generate the file first."); return }
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = if (audio) "audio/wav" else "video/mp4"
            putExtra(Intent.EXTRA_TITLE, if (audio) "Manifest-Trailer-Narration.wav" else "Manifest-Trailer.mp4")
        }, if (audio) CREATE_AUDIO_FILE else CREATE_TRAILER_FILE)
    }
    @Deprecated("Uses the platform document picker for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == CHOOSE_SOURCE || requestCode == CHOOSE_MUSIC) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            if (requestCode == CHOOSE_SOURCE) { source = uri; sourceStatus.text = "Video selected" }
            else { music = uri; musicStatus.text = "Music selected" }
            thread {
                val label = name(uri)
                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        if (requestCode == CHOOSE_SOURCE && source == uri) sourceStatus.text = label
                        else if (requestCode == CHOOSE_MUSIC && music == uri) musicStatus.text = label
                    }
                }
            }
        } else if (requestCode == CREATE_AUDIO_FILE || requestCode == CREATE_TRAILER_FILE) {
            val file = if (requestCode == CREATE_AUDIO_FILE) narration else finishedTrailer
            if (file == null) return
            try {
                contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("Can't open destination.")
                status.text = "Saved successfully."
            } catch (_: Exception) { status.text = "Could not save the file. Try another location." }
        }
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        transformer?.cancel(); videoPreview.stopPlayback(); player?.release()
        if (::tts.isInitialized) { tts.stop(); tts.shutdown() }
        super.onDestroy()
    }
}
