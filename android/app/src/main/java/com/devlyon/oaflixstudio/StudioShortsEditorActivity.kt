package com.devlyon.oaflixstudio

import android.app.Activity
import android.app.AlertDialog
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
    private val promoRequest = 7303
    private var promoFile: File? = null
    private var submittingShort = false
    private var exportedDurationMs: Long? = null
    private val handler = Handler(Looper.getMainLooper())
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
        if (savedInstanceState != null) savedInstanceState.getString("short_source")?.let { saved ->
            sourceUri = Uri.parse(saved)
            durationMs = savedInstanceState.getLong("short_duration", 0L)
            fileLabel.text = "Video selected"
            startInput.setText(savedInstanceState.getString("short_start", "0"))
            endInput.setText(savedInstanceState.getString("short_end", "0"))
            portraitCrop.isChecked = savedInstanceState.getBoolean("short_portrait", true)
            status.text = if (durationMs > 0L) "Video restored. Preview or export when ready." else "Video selected. Tap Load video preview to read duration."
        }
        savedInstanceState?.getString("promo_cache_path")?.let { path ->
            acceptPromo(path, savedInstanceState.getLong("promo_duration_ms"), savedInstanceState.getString("promo_title").orEmpty())
            shortDescriptionInput.setText(savedInstanceState.getString("promo_description").orEmpty())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        sourceUri?.let { outState.putString("short_source", it.toString()) }
        outState.putLong("short_duration", durationMs)
        outState.putString("short_start", startInput.text.toString())
        outState.putString("short_end", endInput.text.toString())
        outState.putBoolean("short_portrait", portraitCrop.isChecked)
        promoFile?.takeIf { exportedUri == Uri.fromFile(it) }?.let {
            outState.putString("promo_cache_path", it.absolutePath)
            outState.putLong("promo_duration_ms", exportedDurationMs ?: 0L)
            outState.putString("promo_title", shortTitleInput.text.toString())
            outState.putString("promo_description", shortDescriptionInput.text.toString())
        }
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
        body.addView(label("Trim a moment, frame it vertically and export a share-ready MP4. Your original video stays untouched.", 13f, muted, false))
        body.addView(actionButton("NARRATED PROMO CREATOR", true) {
            if (!exporting && !submittingShort) startActivityForResult(Intent(this, NarratedPromoActivity::class.java)
                .putExtra("studio_access_token", accessToken)
                .putExtra("studio_user_id", userId)
                .putExtra("studio_admin", intent.getBooleanExtra("studio_admin", false)), promoRequest)
        }, params(top = 18))
        body.addView(label("Combine clips from uploaded movies, parts or episodes with an editable voiceover.", 12f, muted, false))
        body.addView(actionButton("CHOOSE VIDEO", true) { chooseVideo() }, params(top = 18))
        fileLabel = label("No video selected", 12f, muted, false)
        body.addView(fileLabel, params(top = 8, bottom = 10))
        preview = VideoView(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(-1, dp(220))
        }
        body.addView(preview)
        body.addView(actionButton("LOAD VIDEO PREVIEW", false) { loadSelectedPreview() }, params(top = 8))
        body.addView(label("TRIM RANGE · SECONDS", 10f, red, true).apply { setPadding(0, dp(18), 0, dp(7)) })
        val range = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startInput = edit("0")
        endInput = edit("0")
        range.addView(startInput, LinearLayout.LayoutParams(0, dp(54), 1f).apply { rightMargin = dp(8) })
        range.addView(endInput, LinearLayout.LayoutParams(0, dp(54), 1f))
        body.addView(range)
        portraitCrop = CheckBox(this).apply {
            text = "Crop to portrait 9:16 (centre crop)"
            setTextColor(white)
            buttonTintList = android.content.res.ColorStateList.valueOf(red)
            isChecked = true
        }
        body.addView(portraitCrop, params(top = 8))
        body.addView(label("The crop fills a 1080 × 1920 frame. Wide footage is centre-cropped; review the preview before exporting.", 11f, muted, false), params(bottom = 12))
        exportButton = actionButton("EXPORT MP4", true) { requestDestination() }
        body.addView(exportButton, params(top = 12))
        publishPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(panel); setStroke(dp(1), Color.rgb(76, 76, 84)) }
            visibility = View.GONE
        }
        publishPanel.addView(label("SUBMIT YOUR SHORT FOR APPROVAL", 16f, white, true))
        publishPanel.addView(label("Your exported Short will go to the admin review queue. It will appear in OAFLIX Shorts as soon as an admin approves it.", 11f, muted, false), params(top = 5, bottom = 10))
        shortTitleInput = EditText(this).apply {
            hint = "Short title"; setTextColor(white); setHintTextColor(muted); setSingleLine(true)
            setPadding(dp(12), dp(10), dp(12), dp(10)); background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(bg); setStroke(dp(1), Color.rgb(74,74,82)) }
        }
        shortDescriptionInput = EditText(this).apply {
            hint = "Short description (optional)"; setTextColor(white); setHintTextColor(muted); minLines = 2; gravity = Gravity.TOP
            setPadding(dp(12), dp(10), dp(12), dp(10)); background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(bg); setStroke(dp(1), Color.rgb(74,74,82)) }
        }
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
        status = label("Choose a video to begin. You control the start and end points.", 12f, muted, false)
        body.addView(status, params(top = 8))
        body.addView(actionButton("BACK TO STUDIO", false) { finish() }, params(top = 18))
        scroller.addView(body)
        root.addView(scroller)
        setContentView(root)
    }

    private fun chooseVideo() {
        if (exporting || submittingShort) return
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
        if (exporting || submittingShort) return
        val save = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/mp4"
            putExtra(Intent.EXTRA_TITLE, "OAFLIX-Short.mp4")
        }
        startActivityForResult(save, saveRequest)
    }

    @Deprecated("Uses document picker results for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == promoRequest) {
            acceptPromo(data?.getStringExtra("promo_cache_path").orEmpty(),
                data?.getLongExtra("promo_duration_ms", 0L) ?: 0L,
                data?.getStringExtra("promo_title").orEmpty())
            return
        }
        val uri = data?.data ?: return
        when (requestCode) {
            pickRequest -> {
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                // Keep the URI, not a decoder or an in-memory video. Opening the
                // preview is an explicit action, particularly on low-RAM devices.
                runCatching { preview.stopPlayback() }
                promoFile?.delete(); promoFile = null
                exportedUri = null; exportedDurationMs = null; publishPanel.visibility = View.GONE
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
                destinationUri = uri
                beginExport()
            }
        }
    }

    private fun loadSelectedPreview() {
        val uri = sourceUri ?: run { toast("Choose a video first."); return }
        if (preparingPreview || exporting) return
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

    private fun acceptPromo(path: String, renderedDurationMs: Long, title: String) {
        val file = runCatching { File(path).canonicalFile }.getOrNull()
        if (file == null || file.parentFile != cacheDir.canonicalFile ||
            !file.name.startsWith("oa-promo-export-") || file.extension != "mp4" ||
            !file.isFile || file.length() !in 1L..(45L * 1024 * 1024) ||
            renderedDurationMs !in 1000L..90000L) {
            toast("The rendered promo is unavailable. Please render it again.")
            return
        }
        runCatching { preview.stopPlayback() }
        if (promoFile != file) promoFile?.delete()
        promoFile = file
        val uri = Uri.fromFile(file)
        sourceUri = uri; exportedUri = uri; exportedDurationMs = renderedDurationMs; durationMs = renderedDurationMs
        fileLabel.text = "Rendered OAFLIX promo"
        startInput.setText("0"); endInput.setText((renderedDurationMs / 1000.0).toString())
        shortTitleInput.setText(title.ifBlank { "OAFLIX Promo" }); shortDescriptionInput.setText("")
        publishPanel.visibility = View.VISIBLE
        publishShortButton.isEnabled = true; publishShortButton.text = "SUBMIT SHORT FOR ADMIN APPROVAL"
        status.text = "Narrated promo ready. Add a title and submit it for admin approval."
        runCatching {
            preview.setMediaController(MediaController(this).apply { setAnchorView(preview) })
            preview.setVideoURI(uri)
        }
    }

    private fun beginExport() {
        val source = sourceUri ?: return
        val destination = destinationUri ?: return
        val startMs = ((startInput.text.toString().toDoubleOrNull() ?: 0.0) * 1000.0).toLong()
        val endMs = ((endInput.text.toString().toDoubleOrNull() ?: 0.0) * 1000.0).toLong()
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
                                exportedDurationMs = endMs - startMs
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

    private fun uploadShortObject(uri: Uri, objectPath: String, mime: String): Pair<Int, String> {
        val encoded = objectPath.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val connection = (URL("$base/storage/v1/object/oaflix-media/$encoded").openConnection() as HttpURLConnection)
        connection.requestMethod = "POST"
        connection.connectTimeout = 20000
        connection.readTimeout = 120000
        connection.doOutput = true
        connection.setRequestProperty("apikey", key)
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Content-Type", mime)
        connection.setRequestProperty("x-upsert", "false")
        connection.setRequestProperty("cache-control", "3600")
        contentResolver.openInputStream(uri).use { input ->
            if (input == null) throw IOException("The exported Short could not be opened.")
            connection.outputStream.use { output -> input.copyTo(output, 64 * 1024) }
        }
        val code = connection.responseCode
        val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        return code to raw
    }

    private fun submitShortForApproval() {
        val videoUri = exportedUri ?: run { toast("Export your Short first."); return }
        val title = shortTitleInput.text.toString().trim()
        if (title.isBlank()) { toast("Enter a title for your Short."); return }
        if (accessToken.isBlank() || userId.isBlank()) { toast("Your Studio session is missing. Sign in again and reopen Shorts Editor."); return }
        if (publishShortButton.isEnabled.not() || exporting || submittingShort) return
        submittingShort = true
        val runtime = exportedDurationMs ?: (((endInput.text.toString().toDoubleOrNull() ?: 0.0) - (startInput.text.toString().toDoubleOrNull() ?: 0.0)) * 1000).toLong()
        val description = shortDescriptionInput.text.toString().trim()
        publishShortButton.isEnabled = false
        publishShortButton.text = "UPLOADING SHORT…"
        status.text = "Preparing your Short for admin review…"
        thread {
            var thumbnail: File? = null
            try {
                val videoBytes = if (videoUri.scheme == "file") File(videoUri.path.orEmpty()).length() else contentResolver.query(videoUri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                    if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1L
                } ?: -1L
                if (videoBytes <= 0L) throw IOException("Could not read the exported MP4 size.")
                if (videoBytes > 45L * 1024 * 1024) throw IOException("This Short is larger than the 45 MB upload limit. Trim it shorter and export again.")
                val retriever = MediaMetadataRetriever()
                val frame: Bitmap = try {
                    retriever.setDataSource(this, videoUri)
                    retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: throw IOException("Could not create Short cover artwork from this video.")
                } finally { retriever.release() }
                thumbnail = File.createTempFile("oaflix-short-cover-", ".jpg", cacheDir)
                FileOutputStream(thumbnail).use { out ->
                    if (!frame.compress(Bitmap.CompressFormat.JPEG, 88, out)) throw IOException("Could not prepare Short cover artwork.")
                }
                frame.recycle()
                val submission = JSONObject()
                    .put("publisher_id", userId)
                    .put("title", title)
                    .put("producer", "OAFLIX Shorts")
                    .put("synopsis", description)
                    .put("description", description)
                    .put("content_type", "short_clip")
                    .put("status", "draft")
                    .put("runtime_minutes", kotlin.math.ceil(runtime / 60000.0).toInt().coerceAtLeast(1))
                    .put("genres", JSONArray())
                    .put("content_warnings", JSONArray())
                    .put("playback_sources", JSONArray())
                    .put("subtitle_tracks", JSONArray())
                    .put("audio_tracks", JSONArray())
                val (createCode, createRaw) = backendRequest("/rest/v1/movie_submissions?select=id", "POST", submission)
                if (createCode !in 200..299) throw IOException("Could not create your Short submission: $createRaw")
                val submissionId = JSONArray(createRaw).getJSONObject(0).getString("id")
                val prefix = "$userId/studio/$submissionId"
                val posterPath = "$prefix/short-poster.jpg"
                val videoPath = "$prefix/short-video.mp4"
                val (posterCode, posterRaw) = uploadShortObject(Uri.fromFile(thumbnail), posterPath, "image/jpeg")
                if (posterCode !in 200..299) throw IOException("Short cover upload failed: $posterRaw")
                val (videoCode, videoRaw) = uploadShortObject(videoUri, videoPath, "video/mp4")
                if (videoCode !in 200..299) throw IOException("Short video upload failed: $videoRaw")
                val renditions = JSONArray().put(JSONObject().put("label", "Original").put("height", JSONObject.NULL).put("path", videoPath).put("default", true))
                val patch = JSONObject()
                    .put("poster_path", posterPath)
                    .put("backdrop_path", posterPath)
                    .put("video_path", videoPath)
                    .put("playback_sources", renditions)
                    .put("status", "pending")
                    .put("requested_release_at", JSONObject.NULL)
                val (patchCode, patchRaw) = backendRequest("/rest/v1/movie_submissions?id=eq.$submissionId&publisher_id=eq.$userId", "PATCH", patch)
                if (patchCode !in 200..299) throw IOException("Your files uploaded, but the Short could not enter the admin queue: $patchRaw")
                runOnUiThread {
                    submittingShort = false
                    publishShortButton.text = "SUBMITTED FOR REVIEW ✓"
                    status.text = "Your Short is now in the admin approval queue. It will appear in OAFLIX Shorts immediately after approval."
                    toast("Short submitted for admin approval.")
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    submittingShort = false
                    publishShortButton.isEnabled = true
                    publishShortButton.text = "RETRY SHORT SUBMISSION"
                    status.text = failure.message ?: "Short submission failed. Please retry."
                    toast(status.text.toString())
                }
            } finally { thumbnail?.delete(); if (isFinishing) promoFile?.delete() }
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
        if (!isChangingConfigurations && !submittingShort) promoFile?.delete()
        super.onDestroy()
    }
}

