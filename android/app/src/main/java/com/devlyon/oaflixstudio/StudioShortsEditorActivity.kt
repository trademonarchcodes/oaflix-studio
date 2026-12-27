package com.devlyon.oaflixstudio

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItemSequence
import java.util.Locale
import java.util.UUID
import android.content.Intent
import android.graphics.Color
import android.graphics.Bitmap
import android.provider.OpenableColumns
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.MediaController
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.effect.Presentation
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.common.util.UnstableApi
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.concurrent.thread

/** A local, review-before-export Shorts cutter. The selected source is never modified. */
@UnstableApi
class StudioShortsEditorActivity : Activity() {
    private val pickRequest = 7301
    private val saveRequest = 7302
    private val uploadRequest = 7303
    private val saveRenderedRequest = 7304
    private val musicPickRequest = 7305
    private var busy = false
    private var submitting = false
    private var draftId: String? = null
    private var renderedFile: File? = null
    private var narrationFile: File? = null
    private var promoMusicUri: Uri? = null
    private lateinit var audioMode: RadioGroup
    private lateinit var musicStatus: TextView
    private lateinit var narrationVolumeLabel: TextView
    private lateinit var narrationVolume: SeekBar
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private lateinit var generatorPanel: LinearLayout
    private lateinit var trimPanel: LinearLayout
    private lateinit var homePanel: LinearLayout
    private lateinit var uploadPagePanel: LinearLayout
    private lateinit var sourceList: TextView
    private lateinit var ranges: EditText
    private lateinit var narrationScript: EditText
    private lateinit var generatedPreview: VideoView
    private var promoSources = emptyList<PromoSource>()
    private var promoDurations = emptyList<Long>()
    private var promoTitle = ""
    private data class PromoSource(val id: String, val title: String, val synopsis: String,
        val path: String, val status: String, val parent: String, val season: Int, val episode: Int, val part: Int) {
        val display: String get() = when {
            episode > 0 -> "S$season E$episode · $title [$status]"
            part > 0 -> "Part $part · $title [$status]"
            else -> "$title [$status]"
        }
    }
    private val handler = Handler(Looper.getMainLooper())
    private val shortUploadChannelId = "oaflix_studio_short_uploads"
    private val shortUploadNotificationId = 73110
    private val shortUploadPermissionRequest = 73111
    private var sourceUri: Uri? = null
    private var destinationUri: Uri? = null
    private var durationMs = 0L
    private var preparingPreview = false
    private var transformer: Transformer? = null
    private var progressPoll: Runnable? = null
    private var outputFile: File? = null
    private var exporting = false
    private var exportedUri: Uri? = null
    private val base = "https://ucmjkynbsuwvaqtfzrcq.supabase.co"
    private val key = "sb_publishable_M-YFR6WlHVbmPQiq6GY3Yg_-6ec8GOP"
    private val accessToken: String get() = intent.getStringExtra("studio_access_token").orEmpty()
    private val userId: String get() = intent.getStringExtra("studio_user_id").orEmpty()
    private lateinit var preview: VideoView
    private lateinit var fileLabel: TextView
    private lateinit var startInput: EditText
    private lateinit var endInput: EditText
    private lateinit var portraitCrop: CheckBox
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var exportButton: Button
    private lateinit var publishPanel: LinearLayout
    private lateinit var shortTitleInput: EditText
    private lateinit var shortDescriptionInput: EditText
    private lateinit var publishShortButton: Button

    private val bg = Color.rgb(8, 8, 10)
    private val panel = Color.rgb(25, 25, 30)
    private val red = Color.rgb(215, 25, 32)
    private val white = Color.WHITE
    private val muted = Color.rgb(170, 170, 180)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        buildScreen()
        tts = TextToSpeech(this) { result ->
            runOnUiThread {
                val engine = tts
                if (result == TextToSpeech.SUCCESS && engine != null &&
                    engine.setLanguage(Locale.US) >= TextToSpeech.LANG_AVAILABLE) {
                    engine.setPitch(0.82f); engine.setSpeechRate(0.9f); ttsReady = true
                }
            }
        }
        savedInstanceState?.getString("ready_short")?.let { saved ->
            exportedUri = Uri.parse(saved)
            if (exportedUri?.scheme == "file") renderedFile = exportedUri?.path?.let { File(it) }?.takeIf { it.isFile && it.parentFile == cacheDir }
            draftId = savedInstanceState.getString("short_draft")
            shortTitleInput.setText(savedInstanceState.getString("ready_title", ""))
            shortDescriptionInput.setText(savedInstanceState.getString("ready_description", ""))
            publishPanel.visibility = View.VISIBLE
            status.text = "Short restored. Review and submit when ready."
        }
        if (savedInstanceState == null) when (intent.getStringExtra("shorts_mode")) {
            "upload" -> { showUploadPage(); requestShortUploadNotificationPermission(); handler.post { if (!isFinishing && !isDestroyed) pickReadyShort() } }
            "generate" -> { showGeneratePage(); status.text = "Choose uploaded content to begin." }
            "trim" -> showTrimPage()
        }
        if (savedInstanceState != null) savedInstanceState.getString("short_source")?.let { saved ->
            sourceUri = Uri.parse(saved)
            trimPanel.visibility = View.VISIBLE
            durationMs = savedInstanceState.getLong("short_duration", 0L)
            fileLabel.text = "Video selected"
            startInput.setText(savedInstanceState.getString("short_start", "0"))
            endInput.setText(savedInstanceState.getString("short_end", "0"))
            portraitCrop.isChecked = savedInstanceState.getBoolean("short_portrait", true)
            status.text = if (durationMs > 0L) "Video restored. Preview or export when ready." else "Video selected. Tap Load video preview to read duration."
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        exportedUri?.let { outState.putString("ready_short", it.toString()) }
        outState.putString("short_draft", draftId)
        outState.putString("ready_title", shortTitleInput.text.toString())
        outState.putString("ready_description", shortDescriptionInput.text.toString())
        sourceUri?.let { outState.putString("short_source", it.toString()) }
        outState.putLong("short_duration", durationMs)
        outState.putString("short_start", startInput.text.toString())
        outState.putString("short_end", endInput.text.toString())
        outState.putBoolean("short_portrait", portraitCrop.isChecked)
        super.onSaveInstanceState(outState)
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        val scroller = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(28))
        }
        body.addView(label("OAFLIX STUDIO", 11f, red, true))
        body.addView(label("SHORTS EDITOR", 28f, white, true).apply { setPadding(0, dp(4), 0, dp(5)) })
        body.addView(label("Upload a finished Short, or create one from your catalogue with original audio, optional narration or music.", 13f, muted, false))
        homePanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        homePanel.addView(label("CHOOSE WHAT YOU WANT TO DO", 11f, red, true), params(top = 18, bottom = 6))
        homePanel.addView(actionButton("↑  UPLOAD A FINISHED SHORT", true) { showUploadPage() }, params(top = 6))
        homePanel.addView(actionButton("✦  GENERATE A SHORT FROM MY UPLOADS", false) { showGeneratePage() }, params(top = 8))
        homePanel.addView(actionButton("✂  TRIM A VIDEO ON MY DEVICE", false) { showTrimPage() }, params(top = 8, bottom = 14))
        body.addView(homePanel)
        uploadPagePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(panel); setStroke(dp(1), Color.rgb(76, 76, 84)) }
        }
        uploadPagePanel.addView(label("UPLOAD A FINISHED SHORT", 19f, white, true))
        uploadPagePanel.addView(label("For a Short you have already created: select its MP4, preview it, add a title and submit it for admin approval. No clip generation is needed here.", 12f, muted, false), params(top = 6, bottom = 10))
        uploadPagePanel.addView(actionButton("SELECT SHORT VIDEO (MP4)", true) { pickReadyShort() }, params(top = 6))
        uploadPagePanel.addView(actionButton("BACK TO SHORTS MENU", false) { showHomePage() }, params(top = 8))
        body.addView(uploadPagePanel, params(top = 12))
        generatorPanel = buildGeneratorPanel()
        body.addView(generatorPanel)
        trimPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        body.addView(trimPanel)
        trimPanel.addView(label("TRIM A VIDEO ON YOUR DEVICE", 18f, white, true), params(top = 16))
        trimPanel.addView(actionButton("BACK TO SHORTS MENU", false) { showHomePage() }, params(top = 8, bottom = 8))
        trimPanel.addView(actionButton("CHOOSE VIDEO", true) { chooseVideo() }, params(top = 8))
        fileLabel = label("No video selected", 12f, muted, false)
        trimPanel.addView(fileLabel, params(top = 8, bottom = 10))
        preview = VideoView(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(-1, dp(220))
        }
        trimPanel.addView(preview)
        trimPanel.addView(actionButton("LOAD VIDEO PREVIEW", false) { loadSelectedPreview() }, params(top = 8))
        trimPanel.addView(label("TRIM RANGE · SECONDS", 10f, red, true).apply { setPadding(0, dp(18), 0, dp(7)) })
        val range = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startInput = edit("0")
        endInput = edit("0")
        range.addView(startInput, LinearLayout.LayoutParams(0, dp(54), 1f).apply { rightMargin = dp(8) })
        range.addView(endInput, LinearLayout.LayoutParams(0, dp(54), 1f))
        trimPanel.addView(range)
        portraitCrop = CheckBox(this).apply {
            text = "Crop to portrait 9:16 (centre crop)"
            setTextColor(white)
            buttonTintList = android.content.res.ColorStateList.valueOf(red)
            isChecked = true
        }
        trimPanel.addView(portraitCrop, params(top = 8))
        trimPanel.addView(label("The crop fills a 1080 × 1920 frame. Wide footage is centre-cropped; review the preview before exporting.", 11f, muted, false), params(bottom = 12))
        exportButton = actionButton("EXPORT MP4", true) { requestDestination() }
        trimPanel.addView(exportButton, params(top = 12))
        publishPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(panel); setStroke(dp(1), Color.rgb(76, 76, 84)) }
            visibility = View.GONE
        }
        publishPanel.addView(label("SUBMIT YOUR SELECTED / RENDERED SHORT", 16f, white, true))
        publishPanel.addView(label("Your selected or generated Short goes to the admin review queue. It appears in OAFLIX Shorts only after approval.", 11f, muted, false), params(top = 5, bottom = 10))
        shortTitleInput = EditText(this).apply {
            hint = "Short title"; setTextColor(white); setHintTextColor(muted); setSingleLine(true)
            setPadding(dp(12), dp(10), dp(12), dp(10)); background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(bg); setStroke(dp(1), Color.rgb(74,74,82)) }
        }
        shortDescriptionInput = EditText(this).apply {
            hint = "Short description (optional)"; setTextColor(white); setHintTextColor(muted); minLines = 2; gravity = Gravity.TOP
            setPadding(dp(12), dp(10), dp(12), dp(10)); background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(bg); setStroke(dp(1), Color.rgb(74,74,82)) }
        }
        publishPanel.addView(actionButton("PREVIEW READY SHORT", false) {
            if (!working()) previewReadyShort()
        }, params(top = 8))
        publishPanel.addView(shortTitleInput, params(top = 6))
        publishPanel.addView(shortDescriptionInput, params(top = 8))
        publishShortButton = actionButton("SUBMIT SHORT FOR ADMIN APPROVAL", true) { submitShortForApproval() }
        publishPanel.addView(publishShortButton, params(top = 10))
        body.addView(publishPanel, params(top = 14))
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        body.addView(progress, params(top = 12))
        status = label("Choose Upload Short, Generate a Short, or Trim Local Video.", 12f, muted, false)
        body.addView(status, params(top = 8))
        body.addView(actionButton("BACK TO STUDIO", false) { finish() }, params(top = 18))
        scroller.addView(body)
        root.addView(scroller)
        setContentView(root)
    }

    private fun chooseVideo() {
        if (working()) return
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "video/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }, pickRequest)
        } catch (_: Exception) { toast("Could not open the video picker. Please try again.") }
    }

    private fun requestDestination() {
        val source = sourceUri ?: run { toast("Choose a video first."); return }
        if (durationMs <= 0L) { toast("Load the video preview first to check its duration."); return }
        val start = startInput.text.toString().toDoubleOrNull()
        val end = endInput.text.toString().toDoubleOrNull()
        if (start == null || end == null || start < 0 || end <= start || end * 1000.0 > durationMs) {
            toast("Enter a valid start and end time within the video duration.")
            return
        }
        if (working()) return
        val save = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            type = "video/mp4"
            putExtra(Intent.EXTRA_TITLE, "OAFLIX-Short.mp4")
        }
        startActivityForResult(save, saveRequest)
    }

    @Deprecated("Uses document picker results for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            musicPickRequest -> {
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                promoMusicUri = uri
                musicStatus.text = "Music selected: ${StudioDocumentInfo.displayName(contentResolver, uri)}"
                status.text = "Music selected. Choose Music only and render your Short."
            }
            uploadRequest -> {
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                validateReadyShort(uri)
            }
            saveRenderedRequest -> {
                val file = renderedFile ?: return
                busy = true
                thread {
                    try {
                        contentResolver.openOutputStream(uri, "w")?.use { out -> file.inputStream().use { it.copyTo(out) } }
                            ?: error("Could not open save location.")
                        runOnUiThread { busy = false; status.text = "MP4 saved. Submit when ready." }
                    } catch (_: Exception) { runOnUiThread { busy = false; status.text = "Could not save MP4. Try again." } }
                }
            }
            pickRequest -> {
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                // Keep the URI, not a decoder or an in-memory video. Opening the
                // preview is an explicit action, particularly on low-RAM devices.
                runCatching { preview.stopPlayback() }
                clearReadyShort()
                sourceUri = uri
                durationMs = 0L
                preparingPreview = false
                fileLabel.text = "Video selected"
                startInput.setText("0")
                endInput.setText("0")
                status.text = "Video selected. Tap Load video preview to read duration."
                thread {
                    val label = StudioDocumentInfo.displayName(contentResolver, uri)
                    runOnUiThread { if (!isDestroyed && sourceUri == uri) fileLabel.text = label }
                }
            }
            saveRequest -> {
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                destinationUri = uri
                beginExport()
            }
        }
    }

    private fun loadSelectedPreview() {
        val uri = sourceUri ?: run { toast("Choose a video first."); return }
        if (preparingPreview || working()) return
        preparingPreview = true
        status.text = "Reading video duration…"
        thread {
            val duration = try {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this, uri)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                } finally { runCatching { retriever.release() } }
            } catch (_: Exception) { 0L }
            runOnUiThread {
                if (isDestroyed || isFinishing || sourceUri != uri) return@runOnUiThread
                preparingPreview = false
                if (duration <= 0L) {
                    status.text = "Could not read video duration. Choose another MP4 or try loading again."
                    return@runOnUiThread
                }
                if (durationMs <= 0L) {
                    startInput.setText("0")
                    endInput.setText("%.2f".format(java.util.Locale.US, duration / 1000.0))
                }
                durationMs = duration
                status.text = "Video ready • " + "%.1f".format(java.util.Locale.US, durationMs / 1000.0) + " seconds"
                try {
                    preview.setMediaController(MediaController(this))
                    preview.setOnPreparedListener { player -> player.isLooping = true; preview.seekTo(1) }
                    preview.setOnErrorListener { _, _, _ ->
                        status.text = "Preview unavailable on this device. You can still try exporting the selected range."
                        true
                    }
                    preview.setVideoURI(uri)
                } catch (_: Exception) {
                    status.text = "Preview unavailable. You can still try exporting the selected range."
                }
            }
        }
    }

    private fun beginExport() {
        val source = sourceUri ?: return
        val destination = destinationUri ?: return
        val startMs = ((startInput.text.toString().toDoubleOrNull() ?: 0.0) * 1000.0).toLong()
        val endMs = ((endInput.text.toString().toDoubleOrNull() ?: 0.0) * 1000.0).toLong()
        clearReadyShort()
        exporting = true
        exportButton.isEnabled = false
        progress.visibility = View.VISIBLE
        progress.progress = 0
        status.text = "Preparing MP4 export…"
        try {
            val output = File.createTempFile("oaflix-studio-short-", ".mp4", cacheDir)
            outputFile = output
            val mediaItem = MediaItem.Builder().setUri(source)
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs).setEndPositionMs(endMs).build()).build()
            val edited = if (portraitCrop.isChecked) {
                val crop = Presentation.createForWidthAndHeight(1080, 1920, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
                EditedMediaItem.Builder(mediaItem).setEffects(Effects(emptyList(), listOf(crop))).build()
            } else EditedMediaItem.Builder(mediaItem).build()
            val listener = object : Transformer.Listener {
                override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: ExportResult) {
                    stopProgressPolling()
                    thread {
                        try {
                            contentResolver.openOutputStream(destination, "w")?.use { out ->
                                output.inputStream().use { input -> input.copyTo(out) }
                            } ?: throw IOException("Could not open the selected save location.")
                            output.delete()
                            outputFile = null
                            runOnUiThread {
                                exporting = false
                                exportButton.isEnabled = true
                                exportedUri = destination
                                publishShortButton.isEnabled = true
                                publishShortButton.text = "SUBMIT SHORT FOR ADMIN APPROVAL" 
                                progress.progress = 100
                                status.text = "MP4 saved. Add a title below to submit it for admin approval."
                                publishPanel.visibility = View.VISIBLE
                                toast("Short exported. Ready to submit for approval.")
                            }
                        } catch (failure: Exception) {
                            output.delete()
                            runOnUiThread { finishFailure(failure.message ?: "Could not save the exported MP4.") }
                        }
                    }
                }
                override fun onError(composition: androidx.media3.transformer.Composition, exportResult: ExportResult, exportException: ExportException) {
                    stopProgressPolling()
                    output.delete()
                    outputFile = null
                    finishFailure("MP4 export failed: " + (exportException.message ?: "unsupported video format"))
                }
            }
            val job = Transformer.Builder(this).setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC).addListener(listener).build()
            transformer = job
            job.start(edited, output.absolutePath)
            startProgressPolling(job)
        } catch (failure: Exception) {
            finishFailure(failure.message ?: "Could not start MP4 export.")
        }
    }

    private fun backendRequest(path: String, method: String, body: JSONObject? = null): Pair<Int, String> {
        val connection = (URL(base + path).openConnection() as HttpURLConnection)
        connection.instanceFollowRedirects = false
        connection.requestMethod = method
        connection.connectTimeout = 20000
        connection.readTimeout = 45000
        connection.setRequestProperty("apikey", key)
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Accept", "application/json")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Prefer", "return=representation")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        val code = connection.responseCode
        val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        return code to raw
    }

    private fun uploadShortObject(uri: Uri, objectPath: String, mime: String, onProgress: (Long, Long) -> Unit = { _, _ -> }): Pair<Int, String> {
        val encoded = objectPath.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val connection = (URL("$base/storage/v1/object/oaflix-media/$encoded").openConnection() as HttpURLConnection)
        connection.instanceFollowRedirects = false
        connection.requestMethod = "POST"
        connection.connectTimeout = 30000
        connection.readTimeout = 300000
        connection.doOutput = true
        connection.setRequestProperty("apikey", key)
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Content-Type", mime)
        connection.setRequestProperty("x-upsert", "false")
        connection.setRequestProperty("cache-control", "3600")
        val bytes = if (uri.scheme == "file") File(requireNotNull(uri.path)).length() else
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1L
            } ?: -1L
        if (bytes > 0L) connection.setFixedLengthStreamingMode(bytes) else connection.setChunkedStreamingMode(64 * 1024)
        contentResolver.openInputStream(uri).use { input ->
            if (input == null) throw IOException("The exported Short could not be opened.")
            connection.outputStream.use { output ->
                val buffer = ByteArray(64 * 1024)
                var sent = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    sent += count
                    onProgress(sent, bytes)
                }
                output.flush()
            }
        }
        val code = connection.responseCode
        val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        return code to raw
    }

    private fun readVideo(uri: Uri): Triple<Long, Int, Int> {
        val reader = MediaMetadataRetriever()
        try {
            if (uri.scheme == "https") reader.setDataSource(uri.toString(), emptyMap<String, String>())
            else reader.setDataSource(this, uri)
            val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var w = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() in listOf(90, 270)) {
                val temp = w; w = h; h = temp
            }
            return Triple(duration, w, h)
        } finally { reader.release() }
    }

    private fun clearReadyShort() {
        exportedUri = null; draftId = null
        publishPanel.visibility = View.GONE
        publishShortButton.isEnabled = true
        publishShortButton.text = "SUBMIT SHORT FOR ADMIN APPROVAL"
    }

    private fun validateShort(uri: Uri): Triple<Long, Int, Int> {
        val length = if (uri.scheme == "file") File(requireNotNull(uri.path)).length() else
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1L
            } ?: -1L
        require(length in 1..(45L * 1024 * 1024)) { "Choose a readable MP4 no larger than 45 MB." }
        if (uri.scheme == "content") require(contentResolver.getType(uri) == "video/mp4" ||
            StudioDocumentInfo.displayName(contentResolver, uri).endsWith(".mp4", true)) { "Choose an MP4 video." }
        val data = readVideo(uri)
        require(data.first > 0 && data.second > 0 && data.third > data.second) { "Shorts must be readable portrait videos (9:16 recommended)." }
        return data
    }

    private fun working() = busy || exporting || submitting || preparingPreview

    private fun pickReadyShort() {
        if (working()) return
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/mp4"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }, uploadRequest)
    }

    private fun validateReadyShort(uri: Uri) {
        if (working()) return
        busy = true
        status.text = "Checking your Short…"
        thread {
            try {
                validateShort(uri)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    busy = false
                    clearReadyShort()
                    exportedUri = uri
                    trimPanel.visibility = View.GONE
                    generatorPanel.visibility = View.GONE
                    publishPanel.visibility = View.VISIBLE
                    generatedPreview.stopPlayback()
                    showUploadPage()
                    status.text = "Short selected. Preview it, add a title and submit for approval."
                    shortTitleInput.requestFocus()
                }
            } catch (e: Exception) { runOnUiThread { busy = false; status.text = e.message ?: "Could not read this Short." } }
        }
    }

    private fun previewReadyShort() {
        val uri = exportedUri ?: return
        val playerView = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            useController = true
            resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            layoutParams = LinearLayout.LayoutParams(-1, dp(360))
        }
        val dialog = AlertDialog.Builder(this).setTitle("Preview Short").setView(playerView)
            .setPositiveButton("Close", null).create()
        var player: ExoPlayer? = null
        dialog.setOnDismissListener {
            playerView.player = null
            player?.release()
            player = null
        }
        dialog.show()
        runCatching {
            player = ExoPlayer.Builder(this).build().also { exo ->
                playerView.player = exo
                exo.setMediaItem(androidx.media3.common.MediaItem.fromUri(uri))
                exo.prepare()
                exo.playWhenReady = true
            }
        }.onFailure {
            status.text = "Preview could not start: ${it.message ?: "unsupported or unreadable video"}"
            dialog.dismiss()
        }
    }

    private fun submitShortForApproval() {
        val videoUri = exportedUri ?: run { toast("Choose or generate a Short first."); return }
        val title = shortTitleInput.text.toString().trim()
        if (title.isBlank()) { toast("Enter a title for your Short."); return }
        if (accessToken.isBlank() || userId.isBlank()) { toast("Sign in again and reopen Shorts."); return }
        if (working() || !publishShortButton.isEnabled) return
        val description = shortDescriptionInput.text.toString().trim()
        AlertDialog.Builder(this).setTitle("Submit Short for review?")
            .setMessage("Confirm that you have permission to use the footage and have checked for spoilers. Your Short will not publish until an admin approves it.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Submit") { _, _ -> uploadForReview(videoUri, title, description) }.show()
    }

    private fun submissionRow(id: String): JSONObject? {
        val (code, body) = backendRequest("/rest/v1/movie_submissions?id=eq.$id&publisher_id=eq.$userId&select=id,status,poster_path,video_path", "GET")
        if (code !in 200..299) throw IOException("Could not check your Short draft (HTTP $code).")
        return JSONArray(body).optJSONObject(0)
    }

    private fun updateDraft(id: String, values: JSONObject): JSONObject {
        val (code, raw) = backendRequest("/rest/v1/movie_submissions?id=eq.$id&publisher_id=eq.$userId&status=eq.draft&archived_at=is.null&select=id,status,poster_path,video_path", "PATCH", values)
        val row = if (code in 200..299) JSONArray(raw).optJSONObject(0) else null
        return row?.takeIf { it.optString("id") == id } ?: throw IOException("Could not confirm Short draft update (HTTP $code). " + raw.take(180))
    }

    private fun uploadForReview(videoUri: Uri, title: String, description: String) {
        if (working()) return
        requestShortUploadNotificationPermission()
        submitting = true
        publishShortButton.isEnabled = false
        publishShortButton.text = "UPLOADING SHORT…"
        status.text = "Preparing your Short for admin review…"
        showShortUploadNotification("Preparing Short upload", 0, true)
        val id = draftId ?: UUID.randomUUID().toString().also { draftId = it }
        thread {
            var thumbnail: File? = null
            try {
                val (duration, width, height) = validateShort(videoUri)
                var row = submissionRow(id)
                if (row == null) {
                    val submission = JSONObject().put("id", id).put("publisher_id", userId)
                        .put("title", title).put("producer", "OAFLIX Shorts").put("synopsis", description).put("description", description)
                        .put("content_type", "short_clip").put("status", "draft")
                        .put("runtime_minutes", kotlin.math.ceil(duration / 60000.0).toInt().coerceAtLeast(1))
                        .put("genres", JSONArray()).put("content_warnings", JSONArray())
                        .put("playback_sources", JSONArray()).put("subtitle_tracks", JSONArray()).put("audio_tracks", JSONArray())
                    val (code, raw) = backendRequest("/rest/v1/movie_submissions?select=id,status,poster_path,video_path", "POST", submission)
                    if (code !in 200..299) throw IOException("Could not create Short draft: " + raw.take(200))
                    row = JSONArray(raw).optJSONObject(0) ?: error("Short draft was not confirmed.")
                }
                val reviewedStates = setOf("pending", "approved", "rejected", "published")
                var current = requireNotNull(row)
                if (current.optString("status") !in reviewedStates) {
                    require(current.optString("status") == "draft") { "This Short is no longer editable." }
                    val prefix = "$userId/studio/$id"
                    if (current.optString("poster_path").isBlank() || current.isNull("poster_path")) {
                        runOnUiThread { status.text = "Creating and uploading Short cover…" }
                        val retriever = MediaMetadataRetriever()
                        val frame = try {
                            retriever.setDataSource(this, videoUri)
                            retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                ?: error("Could not create cover artwork.")
                        } finally { retriever.release() }
                        thumbnail = File.createTempFile("oaflix-short-cover-", ".jpg", cacheDir)
                        try {
                            FileOutputStream(thumbnail).use { out -> require(frame.compress(Bitmap.CompressFormat.JPEG, 85, out)) { "Could not prepare cover." } }
                        } finally { frame.recycle() }
                        val posterPath = "$prefix/short-poster-${UUID.randomUUID()}.jpg"
                        val (code, raw) = uploadShortObject(Uri.fromFile(thumbnail), posterPath, "image/jpeg") { sent, total ->
                            val percent = if (total > 0L) (sent * 100L / total).toInt() else 0
                            showShortUploadNotification("Uploading Short cover", percent, total <= 0L)
                            runOnUiThread { progress.visibility = View.VISIBLE; progress.progress = percent; status.text = if (total > 0L) "Uploading Short cover… $percent%" else "Uploading Short cover…" }
                        }
                        if (code !in 200..299) throw IOException("Cover upload failed: " + raw.take(180))
                        current = updateDraft(id, JSONObject().put("poster_path", posterPath).put("backdrop_path", posterPath))
                    }
                    if (current.optString("video_path").isBlank() || current.isNull("video_path")) {
                        runOnUiThread { status.text = "Uploading Short video… keep Studio open." }
                        val videoPath = "$prefix/short-video-${UUID.randomUUID()}.mp4"
                        val (code, raw) = uploadShortObject(videoUri, videoPath, "video/mp4") { sent, total ->
                            val percent = if (total > 0L) (sent * 100L / total).toInt() else 0
                            val overall = if (total > 0L) 10 + (percent * 85 / 100) else 0
                            showShortUploadNotification("Uploading Short video", overall, total <= 0L)
                            runOnUiThread { progress.visibility = View.VISIBLE; progress.progress = overall; status.text = if (total > 0L) "Uploading Short video… $percent%" else "Uploading Short video…" }
                        }
                        if (code !in 200..299) throw IOException("Short upload failed: " + raw.take(180))
                        val rendition = JSONArray().put(JSONObject().put("label", "Original").put("height", JSONObject.NULL)
                            .put("path", videoPath).put("default", true).put("width", width).put("height_pixels", height)
                            .put("orientation", "portrait").put("aspect_ratio", "$width:$height"))
                        updateDraft(id, JSONObject().put("video_path", videoPath).put("playback_sources", rendition))
                    }
                    val finalPatch = JSONObject().put("status", "pending").put("requested_release_at", JSONObject.NULL)
                        .put("title", title).put("synopsis", description).put("description", description)
                    val changed = runCatching { updateDraft(id, finalPatch) }.getOrNull()
                    val confirmed = changed?.optString("status") in reviewedStates ||
                        submissionRow(id)?.optString("status") in reviewedStates
                    if (!confirmed) throw IOException("Your files are saved in Drafts, but review submission was not confirmed. Retry.")
                }
                runOnUiThread {
                    if (isDestroyed || isFinishing) return@runOnUiThread
                    submitting = false
                    publishShortButton.text = "SUBMITTED FOR REVIEW ✓"
                    status.text = "Submission successful."
                    showShortUploadNotification("Short submitted for review", 100, false, completed = true)
                    setResult(RESULT_OK, Intent().putExtra("short_submission_title", title))
                    finish()
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    if (isDestroyed || isFinishing) return@runOnUiThread
                    submitting = false
                    publishShortButton.isEnabled = true
                    publishShortButton.text = "RETRY SHORT SUBMISSION"
                    status.text = failure.message ?: "Short submission failed. Please retry."
                    showShortUploadNotification("Short upload failed", 0, false, failed = true)
                    toast(status.text.toString())
                }
            } finally { thumbnail?.delete() }
        }
    }


    private fun requestShortUploadNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), shortUploadPermissionRequest)
        }
        ensureShortUploadNotificationChannel()
    }

    private fun ensureShortUploadNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(
                shortUploadChannelId, "Short upload progress", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Progress and results for Shorts submitted from OAFLIX Studio." })
        }
    }

    private fun showShortUploadNotification(
        message: String,
        progressPercent: Int,
        indeterminate: Boolean,
        completed: Boolean = false,
        failed: Boolean = false
    ) {
        ensureShortUploadNotificationChannel()
        val builder = NotificationCompat.Builder(this, shortUploadChannelId)
            .setSmallIcon(if (failed) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_upload)
            .setContentTitle(if (completed) "OAFLIX Studio" else "OAFLIX Short upload")
            .setContentText(message)
            .setOnlyAlertOnce(true)
            .setOngoing(!completed && !failed)
            .setAutoCancel(completed || failed)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (!completed && !failed) builder.setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
        else if (completed) builder.setProgress(0, 0, false)
        runCatching { NotificationManagerCompat.from(this).notify(shortUploadNotificationId, builder.build()) }
    }

    private fun promoField(hintText: String, lines: Int) = EditText(this).apply {
        hint = hintText; setTextColor(white); setHintTextColor(muted); minLines = lines
        gravity = Gravity.TOP; setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(panel) }
    }

    private fun buildGeneratorPanel() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; visibility = View.GONE
        addView(label("GENERATE A SHORT FROM YOUR UPLOADS", 19f, white, true))
        addView(actionButton("BACK TO SHORTS MENU", false) { showHomePage() }, params(top = 8, bottom = 8))
        addView(label("SHORT CREATOR", 20f, white, true))
        addView(label("Choose uploaded movies, episodes or movie parts. Review suggested clip ranges, then decide how the Short should sound. Original audio is kept by default.", 12f, muted, false), params(top = 6))
        addView(actionButton("CHOOSE UPLOADED CONTENT", true) { loadPromoCatalogue() }, params(top = 12))
        sourceList = label("No source selected", 12f, muted, false)
        addView(sourceList, params(top = 6))
        addView(label("CLIPS · SOURCE NUMBER: START-END IN SECONDS", 10f, red, true), params(top = 14))
        ranges = promoField("1: 10-16", 4)
        addView(ranges, params(top = 6))
        addView(label("AUDIO FOR YOUR SHORT", 10f, red, true), params(top = 14))
        audioMode = RadioGroup(this@StudioShortsEditorActivity).apply { orientation = RadioGroup.VERTICAL }
        fun audioChoice(id: Int, title: String, checked: Boolean = false) {
            audioMode.addView(RadioButton(this@StudioShortsEditorActivity).apply {
                this.id = id; text = title; setTextColor(white); buttonTintList = android.content.res.ColorStateList.valueOf(red); isChecked = checked
            })
        }
        audioChoice(1, "Keep original video audio (default)", true)
        audioChoice(2, "Add voice narration (mute original audio)")
        audioChoice(3, "Music only (choose a music file)")
        addView(audioMode, params(top = 4))
        narrationScript = promoField("Write or edit your narration…", 4)
        narrationScript.visibility = View.GONE
        addView(narrationScript, params(top = 6))
        narrationVolumeLabel = label("NARRATION VOLUME · 100%", 11f, muted, true).apply { visibility = View.GONE }
        addView(narrationVolumeLabel, params(top = 10))
        narrationVolume = SeekBar(this@StudioShortsEditorActivity).apply {
            max = 100
            progress = 100
            progressTintList = android.content.res.ColorStateList.valueOf(red)
            thumbTintList = android.content.res.ColorStateList.valueOf(red)
            visibility = View.GONE
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                    narrationVolumeLabel.text = "NARRATION VOLUME · $value%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        addView(narrationVolume, params(top = 2))
        addView(actionButton("CHOOSE MUSIC FILE", false) { choosePromoMusic() }, params(top = 6))
        musicStatus = label("No music selected", 11f, muted, false)
        addView(musicStatus, params(top = 4))
        audioMode.setOnCheckedChangeListener { _, checkedId ->
            narrationScript.visibility = if (checkedId == 2) View.VISIBLE else View.GONE
            narrationVolumeLabel.visibility = if (checkedId == 2) View.VISIBLE else View.GONE
            narrationVolume.visibility = if (checkedId == 2) View.VISIBLE else View.GONE
            musicStatus.visibility = if (checkedId == 3) View.VISIBLE else View.GONE
        }
        addView(label("Original audio stays on unless you choose narration or music-only. Voice uses an installed offline English device voice. Nothing changes in your original uploads.", 11f, muted, false), params(top = 6))
        addView(actionButton("RENDER VERTICAL SHORT", true) { renderSelectedPromo() }, params(top = 10))
        generatedPreview = VideoView(this@StudioShortsEditorActivity).apply { visibility = View.GONE; setBackgroundColor(Color.BLACK) }
        addView(generatedPreview, LinearLayout.LayoutParams(-1, dp(320)))
        addView(actionButton("PREVIEW RENDERED SHORT", false) {
            if (!working()) renderedFile?.takeIf { it.isFile }?.let {
                generatedPreview.visibility = View.VISIBLE
                generatedPreview.setMediaController(MediaController(this@StudioShortsEditorActivity))
                generatedPreview.setVideoURI(Uri.fromFile(it)); generatedPreview.start()
            } ?: toast("Render your Short first.")
        }, params(top = 8))
        addView(actionButton("SAVE MP4 TO DEVICE", false) {
            if (!working()) {
                if (renderedFile?.isFile != true) toast("Render your Short first.")
                else startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "video/mp4"; putExtra(Intent.EXTRA_TITLE, "OAFLIX-Narrated-Short.mp4")
                }, saveRenderedRequest)
            }
        }, params(top = 8))
    }

    private fun showHomePage() {
        if (working()) return
        homePanel.visibility = View.VISIBLE
        uploadPagePanel.visibility = View.GONE
        generatorPanel.visibility = View.GONE
        trimPanel.visibility = View.GONE
        publishPanel.visibility = View.GONE
        status.text = "Choose Upload a finished Short or Generate a Short."
    }

    private fun showUploadPage() {
        if (working()) return
        homePanel.visibility = View.GONE
        uploadPagePanel.visibility = View.VISIBLE
        generatorPanel.visibility = View.GONE
        trimPanel.visibility = View.GONE
        publishPanel.visibility = if (exportedUri != null) View.VISIBLE else View.GONE
        status.text = "Upload a finished MP4 Short, then preview and submit it for approval."
    }

    private fun showGeneratePage() {
        if (working()) return
        homePanel.visibility = View.GONE
        uploadPagePanel.visibility = View.GONE
        generatorPanel.visibility = View.VISIBLE
        trimPanel.visibility = View.GONE
        publishPanel.visibility = View.GONE
        status.text = "Choose a movie, series or movie parts from your uploads."
    }

    private fun showTrimPage() {
        if (working()) return
        homePanel.visibility = View.GONE
        uploadPagePanel.visibility = View.GONE
        generatorPanel.visibility = View.GONE
        trimPanel.visibility = View.VISIBLE
        publishPanel.visibility = View.GONE
        status.text = "Choose a video stored on your device and set the trim range."
    }

    private fun loadPromoCatalogue() {
        if (working()) return
        if (accessToken.isBlank() || userId.isBlank()) { toast("Sign in again first."); return }
        busy = true; sourceList.text = "Loading your available uploads…"; status.text = sourceList.text
        thread {
            try {
                val admin = intent.getBooleanExtra("studio_super_admin", false)
                val owner = if (admin) "" else "&publisher_id=eq.$userId"
                val rows = mutableListOf<JSONObject>()
                var offset = 0
                // Fetch parent metadata too, including entries with no video.
                while (true) {
                    val (code, raw) = backendRequest("/rest/v1/movie_submissions?select=id,movie_id,title,synopsis,video_path,status,content_type,parent_content_id,parent_submission_id,season_number,episode_number,part_number&archived_at=is.null&content_type=in.(movie,series,episode,movie_part)$owner&order=id.asc&limit=100&offset=$offset", "GET")
                    if (code !in 200..299) error("Could not load uploaded content (HTTP $code).")
                    val array = JSONArray(raw)
                    repeat(array.length()) { rows.add(array.getJSONObject(it)) }
                    if (array.length() < 100) break
                    offset += array.length()
                }
                // Super Admins can also use legacy catalogue videos not associated with a Studio submission.
                if (admin) {
                    val includedMovies = rows.filter { !it.isNull("movie_id") }.map { it.optString("movie_id") }.toSet()
                    var catalogueOffset = 0
                    while (true) {
                        val (code, raw) = backendRequest("/rest/v1/movies?select=id,title,synopsis,video_path,status,content_type,parent_content_id,season_number,episode_number,part_number&archived_at=is.null&content_type=in.(movie,series,episode,movie_part)&order=id.asc&limit=100&offset=$catalogueOffset", "GET")
                        if (code !in 200..299) error("Could not load catalogue videos (HTTP $code).")
                        val array = JSONArray(raw)
                        repeat(array.length()) { index ->
                            val movie = array.getJSONObject(index)
                            val movieId = movie.optString("id")
                            if (movieId !in includedMovies) rows.add(movie.put("movie_id", movieId))
                        }
                        if (array.length() < 100) break
                        catalogueOffset += array.length()
                    }
                }
                fun field(row: JSONObject, name: String) = if (row.isNull(name)) "" else row.optString(name)
                val byId = rows.associateBy { it.optString("id") }
                val byMovie = rows.filter { field(it,"movie_id").isNotBlank() }.associateBy { field(it,"movie_id") }
                val groupTitles = mutableMapOf<String, Pair<String,String>>()
                val groups = linkedMapOf<String, MutableList<PromoSource>>()
                for (row in rows) {
                    val path = field(row, "video_path")
                    if (path.isBlank()) continue
                    val id = field(row,"id")
                    val parentSubmission = field(row, "parent_submission_id")
                    val parentMovie = field(row, "parent_content_id")
                    val parent = byId[parentSubmission] ?: byMovie[parentMovie]
                    val groupId = when {
                        parent != null -> field(parent,"movie_id").ifBlank { field(parent,"id") }
                        parentMovie.isNotBlank() -> parentMovie
                        parentSubmission.isNotBlank() -> parentSubmission
                        else -> field(row,"movie_id").ifBlank { id }
                    }
                    val title = field(row,"title")
                    val synopsis = field(row,"synopsis")
                    val groupTitle = field(parent ?: row,"title")
                    val groupSynopsis = field(parent ?: row,"synopsis")
                    groupTitles[groupId] = groupTitle to groupSynopsis
                    val source = PromoSource(id, title, synopsis, path, field(row,"status"), groupId,
                        row.optInt("season_number",0), row.optInt("episode_number",0), row.optInt("part_number",0))
                    groups.getOrPut(groupId) { mutableListOf() }.add(source)
                }
                val displayGroups = groups.entries.sortedBy { groupTitles[it.key]?.first.orEmpty() }
                runOnUiThread {
                    if (isDestroyed || isFinishing) return@runOnUiThread
                    busy = false
                    if (displayGroups.isEmpty()) { status.text = "No accessible uploaded movies, episodes or parts found."; sourceList.text = status.text; return@runOnUiThread }
                    status.text = "Choose a title or series."
                    if (promoSources.isEmpty()) sourceList.text = status.text
                    val labels = displayGroups.map { entry -> "${groupTitles[entry.key]?.first.orEmpty()} · ${entry.value.size} video(s)" }.toTypedArray()
                    AlertDialog.Builder(this).setTitle("Choose a movie or series")
                        .setItems(labels) { _, index ->
                            val entry = displayGroups[index]
                            val meta = groupTitles[entry.key] ?: ("OAFLIX" to "")
                            choosePromoVideos(entry.value.sortedWith(compareBy<PromoSource>({ it.season }, { it.episode }, { it.part }, { it.title })), meta.first, meta.second)
                        }.setNegativeButton("Cancel", null).show()
                }
            } catch (e: Exception) { runOnUiThread { busy = false; status.text = e.message ?: "Could not load uploaded content." } }
        }
    }

    private fun choosePromoVideos(sources: List<PromoSource>, title: String, synopsis: String) {
        val checked = BooleanArray(sources.size) { true }
        val dialog = AlertDialog.Builder(this).setTitle("Select videos • $title")
            .setMultiChoiceItems(sources.map { it.display }.toTypedArray(), checked) { _, i, value -> checked[i] = value }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Suggest clips") { _, _ ->
                val selected = sources.filterIndexed { index, _ -> checked[index] }
                if (selected.isEmpty()) toast("Select at least one uploaded video.")
                else preparePromo(selected, title, synopsis)
            }.create()
        dialog.show()
    }

    private fun secureSourceUri(path: String): Uri {
        val encoded = path.trimStart('/').split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val (code, raw) = backendRequest("/storage/v1/object/sign/oaflix-media/$encoded", "POST", JSONObject().put("expiresIn", 3600))
        if (code !in 200..299) error("One selected video is not available to your Studio account (HTTP $code).")
        val obj = JSONObject(raw)
        val signed = obj.optString("signedURL").ifBlank { obj.optString("signedUrl") }
        require(signed.isNotBlank()) { "A secure video link was not returned." }
        val relative = "/" + signed.trimStart('/')
        val result = Uri.parse(when {
            signed.startsWith("https://") -> signed
            relative.startsWith("/storage/v1/") -> base + relative
            else -> "$base/storage/v1$relative"
        })
        require(result.scheme == "https" && result.host == Uri.parse(base).host) { "Invalid secure video link." }
        return result
    }

    private fun preparePromo(selected: List<PromoSource>, title: String, synopsis: String) {
        if (working()) return
        busy = true; status.text = "Reading source video metadata…"
        val sampled = if (selected.size <= 12) selected else (0 until 12).map { selected[it * (selected.size - 1) / 11] }
        thread {
            try {
                val durations = sampled.mapIndexed { index, source ->
                    runOnUiThread { status.text = "Reading video ${index + 1} of ${sampled.size}…"; sourceList.text = status.text }
                    val (length, width, height) = readVideo(secureSourceUri(source.path))
                    require(length >= 1000 && width > 0 && height > 0) { "Could not read ${source.title}. Try another selection." }
                    length
                }
                val clips = StudioShortPromoPlan.suggest(durations)
                val sourceNote = sampled.mapIndexed { index, source -> "${index + 1}. ${source.display} · ${durations[index]/1000}s" }.joinToString("\n")
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    busy = false
                    clearReadyShort()
                    generatedPreview.stopPlayback(); generatedPreview.visibility = View.GONE
                    renderedFile?.delete(); renderedFile = null
                    promoSources = sampled; promoDurations = durations; promoTitle = title
                    sourceList.text = (if (sampled.size < selected.size) "Sampled 12 of ${selected.size} selected videos across the title.\n" else "") + sourceNote
                    ranges.setText(StudioShortPromoPlan.format(clips))
                    narrationScript.setText(StudioShortPromoPlan.narration(title, synopsis, clips.sumOf { it.endMs - it.startMs }))
                    status.text = "Review the suggested clips and narration, then render your Short."
                }
            } catch (e: Exception) { runOnUiThread { busy = false; status.text = "Could not read a selected video. Check your connection or choose a different upload." } }
        }
    }

    private fun choosePromoMusic() {
        if (working()) return
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "audio/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }, musicPickRequest)
    }

    private fun renderSelectedPromo() {
        if (working()) return
        val clips = try { StudioShortPromoPlan.parse(ranges.text.toString(), promoDurations) }
            catch (e: Exception) { toast(e.message ?: "Choose valid clips."); return }
        when (audioMode.checkedRadioButtonId) {
            1 -> renderPromoWithOriginalAudio(clips)
            2 -> renderNarratedShort()
            3 -> {
                val music = promoMusicUri ?: run { toast("Choose a music file first."); return }
                renderPromoWithMusic(clips, music)
            }
            else -> toast("Choose an audio option.")
        }
    }

    private fun renderPromoWithOriginalAudio(clips: List<StudioShortPromoPlan.Clip>) {
        busy = true; status.text = "Preparing original-audio Short…"
        thread {
            try {
                val urls = clips.map { it.source }.distinct().associateWith { secureSourceUri(promoSources[it].path) }
                runOnUiThread { if (!isFinishing && !isDestroyed) startPromoRender(clips, urls, null, true) }
            } catch (_: Exception) { runOnUiThread { busy = false; status.text = "Could not prepare source videos. Check your connection and try again." } }
        }
    }

    private fun renderPromoWithMusic(clips: List<StudioShortPromoPlan.Clip>, music: Uri) {
        busy = true; status.text = "Preparing music-only Short…"
        thread {
            try {
                val musicLength = readVideo(music).first
                require(musicLength >= 1000) { "Choose a readable audio file." }
                val urls = clips.map { it.source }.distinct().associateWith { secureSourceUri(promoSources[it].path) }
                runOnUiThread { if (!isFinishing && !isDestroyed) startPromoRender(clips, urls, music, false) }
            } catch (_: Exception) { runOnUiThread { busy = false; status.text = "Could not read the music or source videos. Choose another file." } }
        }
    }

    private fun renderNarratedShort() {
        if (working()) return
        if (!ttsReady) { toast("Install or enable an English text-to-speech voice on this device."); return }
        val clips = try { StudioShortPromoPlan.parse(ranges.text.toString(), promoDurations) }
            catch (e: Exception) { toast(e.message ?: "Choose valid clips."); return }
        val words = narrationScript.text.toString().trim()
        if (words.isBlank() || words.length > 1200) { toast("Enter a concise narration (1–1200 characters)."); return }
        val engine = tts ?: return
        val offline = engine.voices?.filter { !it.isNetworkConnectionRequired && it.locale.language == "en" }?.let { voices ->
            voices.firstOrNull { it.locale == Locale.US } ?: voices.firstOrNull()
        }
        if (offline == null || engine.setVoice(offline) == TextToSpeech.ERROR) {
            toast("Download an offline English text-to-speech voice in Android settings first."); return
        }
        busy = true; status.text = "Generating voice narration…"
        val audio = File(cacheDir, "oa-short-voice-${UUID.randomUUID()}.wav")
        narrationFile?.delete(); narrationFile = audio
        val utterance = UUID.randomUUID().toString()
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onError(utteranceId: String?) {
                if (utteranceId != utterance) return
                runOnUiThread { busy = false; audio.delete(); status.text = "Narration failed. Try again." }
            }
            override fun onDone(utteranceId: String?) {
                if (utteranceId != utterance) return
                thread {
                    try {
                        val length = readVideo(Uri.fromFile(audio)).first
                        require(length in 1L..(clips.sumOf { it.endMs - it.startMs } + 100)) { "Narration is longer than the clips. Shorten the script or extend the selected clips." }
                        val urls = clips.map { it.source }.distinct().associateWith { secureSourceUri(promoSources[it].path) }
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            startPromoRender(clips, urls, Uri.fromFile(audio), false)
                        }
                    } catch (e: Exception) { runOnUiThread { busy = false; status.text = if (e is IllegalArgumentException) e.message ?: "Check narration duration." else "Could not prepare narration or secure source links. Try again." } }
                }
            }
        })
        val narrationParams = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, narrationVolume.progress / 100f)
        }
        if (engine.synthesizeToFile(words, narrationParams, audio, utterance) == TextToSpeech.ERROR) {
            busy = false; audio.delete(); status.text = "Narration could not start."
        }
    }

    private fun startPromoRender(clips: List<StudioShortPromoPlan.Clip>, urls: Map<Int,Uri>, soundtrackUri: Uri?, preserveOriginalAudio: Boolean) {
        clearReadyShort()
        generatedPreview.stopPlayback(); generatedPreview.visibility = View.GONE
        renderedFile?.delete(); renderedFile = null
        val output = File(cacheDir, "oa-short-${UUID.randomUUID()}.mp4")
        outputFile = output
        try {
            val items = clips.map { clip ->
                val item = MediaItem.Builder().setUri(requireNotNull(urls[clip.source]))
                    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(clip.startMs).setEndPositionMs(clip.endMs).build()).build()
                EditedMediaItem.Builder(item).setRemoveAudio(!preserveOriginalAudio)
                    .setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(720, 1280, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))))
                    .build()
            }
            val videoSequence = EditedMediaItemSequence.Builder(items).build()
            val composition = if (soundtrackUri != null) {
                val soundtrack = EditedMediaItem.Builder(MediaItem.fromUri(soundtrackUri)).setRemoveVideo(true).build()
                Composition.Builder(listOf(videoSequence, EditedMediaItemSequence.Builder(soundtrack).build())).build()
            } else Composition.Builder(listOf(videoSequence)).build()
            busy = false; exporting = true
            progress.visibility = View.VISIBLE; progress.progress = 0
            status.text = if (preserveOriginalAudio) "Rendering Short with original audio… keep Studio open." else if (soundtrackUri != null && soundtrackUri.scheme != "file") "Rendering music-only Short… keep Studio open." else "Rendering narrated Short… keep Studio open."
            val job = Transformer.Builder(this).setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        stopProgressPolling(); exporting = false; transformer = null; outputFile = null
                        renderedFile = output; exportedUri = Uri.fromFile(output)
                        publishPanel.visibility = View.VISIBLE; progress.progress = 100
                        shortTitleInput.setText("$promoTitle · Short")
                        shortDescriptionInput.setText("")
                        status.text = "Short ready. Preview, save or submit it for review."
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        stopProgressPolling(); output.delete(); outputFile = null; transformer = null
                        finishFailure("Short render failed. Check your network and try a shorter selection.")
                    }
                }).build()
            transformer = job
            job.start(composition, output.absolutePath)
            startProgressPolling(job)
        } catch (e: Exception) {
            output.delete(); outputFile = null; busy = false; finishFailure("Could not start the narrated Short render.")
        }
    }

    private fun startProgressPolling(job: Transformer) {
        val holder = ProgressHolder()
        val runnable = object : Runnable {
            override fun run() {
                if (!exporting || transformer !== job) return
                val state = runCatching { job.getProgress(holder) }.getOrDefault(0)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    val value = holder.progress.coerceIn(0, 99)
                    runOnUiThread {
                        progress.progress = value
                        status.text = "Rendering MP4… $value%"
                    }
                }
                handler.postDelayed(this, 400)
            }
        }
        progressPoll = runnable
        handler.post(runnable)
    }

    private fun stopProgressPolling() {
        progressPoll?.let { handler.removeCallbacks(it) }
        progressPoll = null
    }

    private fun finishFailure(message: String) {
        exporting = false
        exportButton.isEnabled = true
        status.text = message
        toast(message)
    }

    private fun edit(value: String) = EditText(this).apply {
        setText(value)
        setTextColor(white)
        setHintTextColor(muted)
        textSize = 15f
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(panel); setStroke(dp(1), Color.rgb(74, 74, 82)) }
        setPadding(dp(13), 0, dp(13), 0)
    }

    private fun actionButton(title: String, primary: Boolean, action: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        textSize = 13f
        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        setTextColor(white)
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(if (primary) red else panel)
            setStroke(dp(1), if (primary) Color.rgb(255, 75, 84) else Color.rgb(75, 75, 83))
        }
        setOnClickListener { action() }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-black" else "sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun params(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(top)
        bottomMargin = dp(bottom)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun toast(message: String) = android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        stopProgressPolling()
        runCatching { preview.stopPlayback() }
        if (exporting) runCatching { transformer?.cancel() }
        outputFile?.delete()
        if (!isChangingConfigurations) renderedFile?.delete()
        narrationFile?.delete()
        tts?.stop(); tts?.shutdown()
        runCatching { generatedPreview.stopPlayback() }
        super.onDestroy()
    }
}
