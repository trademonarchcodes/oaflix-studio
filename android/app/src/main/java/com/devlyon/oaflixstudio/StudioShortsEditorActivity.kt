package com.devlyon.oaflixstudio

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaController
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
import androidx.media3.transformer.Presentation
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** A local, review-before-export Shorts cutter. The selected source is never modified. */
class StudioShortsEditorActivity : Activity() {
    private val pickRequest = 7301
    private val saveRequest = 7302
    private val handler = Handler(Looper.getMainLooper())
    private var sourceUri: Uri? = null
    private var destinationUri: Uri? = null
    private var durationMs = 0L
    private var transformer: Transformer? = null
    private var progressPoll: Runnable? = null
    private var outputFile: File? = null
    private var exporting = false
    private lateinit var preview: VideoView
    private lateinit var fileLabel: TextView
    private lateinit var startInput: EditText
    private lateinit var endInput: EditText
    private lateinit var portraitCrop: CheckBox
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var exportButton: Button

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
        body.addView(actionButton("CHOOSE VIDEO", true) { chooseVideo() }, params(top = 18))
        fileLabel = label("No video selected", 12f, muted, false)
        body.addView(fileLabel, params(top = 8, bottom = 10))
        preview = VideoView(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(-1, dp(220))
        }
        body.addView(preview)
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
        if (exporting) return
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }, pickRequest)
    }

    private fun requestDestination() {
        val source = sourceUri ?: run { toast("Choose a video first."); return }
        val start = startInput.text.toString().toDoubleOrNull()
        val end = endInput.text.toString().toDoubleOrNull()
        if (start == null || end == null || start < 0 || end <= start || end * 1000.0 > durationMs) {
            toast("Enter a valid start and end time within the video duration.")
            return
        }
        if (exporting) return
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
        val uri = data?.data ?: return
        when (requestCode) {
            pickRequest -> {
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                sourceUri = uri
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this, uri)
                    durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                } catch (failure: Exception) {
                    durationMs = 0L
                } finally { retriever.release() }
                if (durationMs <= 0L) {
                    sourceUri = null
                    toast("This video duration could not be read.")
                    return
                }
                fileLabel.text = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected video"
                startInput.setText("0")
                endInput.setText("%.2f".format(java.util.Locale.US, durationMs / 1000.0))
                preview.setVideoURI(uri)
                preview.setMediaController(MediaController(this))
                preview.seekTo(1)
                status.text = "Video ready • " + "%.1f".format(java.util.Locale.US, durationMs / 1000.0) + " seconds"
            }
            saveRequest -> {
                destinationUri = uri
                beginExport()
            }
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
        thread {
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
                runOnUiThread { status.text = "Rendering selected clip…" }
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
                                    progress.progress = 100
                                    status.text = "MP4 saved successfully. Your original video was not changed."
                                    toast("Short exported successfully.")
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
                        runOnUiThread { finishFailure("MP4 export failed: " + (exportException.message ?: "unsupported video format")) }
                    }
                }
                val job = Transformer.Builder(this).setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC).addListener(listener).build()
                transformer = job
                job.start(edited, output.absolutePath)
                startProgressPolling(job)
            } catch (failure: Exception) {
                runOnUiThread { finishFailure(failure.message ?: "Could not start MP4 export.") }
            }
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
        if (exporting) runCatching { transformer?.cancel() }
        outputFile?.delete()
        super.onDestroy()
    }
}
