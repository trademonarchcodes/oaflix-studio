package com.devlyon.oaflixstudio

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.*
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.abs

/** Private on-device movie/series promo workflow. Originals are never written to. */
@UnstableApi
class NarratedPromoActivity : Activity() {
    private data class Video(val label: String, val uri: Uri, val duration: Long)
    private val bg = Color.rgb(8, 8, 10)
    private val panel = Color.rgb(25, 25, 30)
    private val red = Color.rgb(215, 25, 32)
    private val muted = Color.rgb(170, 170, 180)
    private val handler = Handler(Looper.getMainLooper())
    private val workspace by lazy { File(cacheDir, "oa-promo-work-" + UUID.randomUUID()).apply { mkdirs() } }
    private val catalog by lazy { PromoCatalog(intent.getStringExtra("studio_access_token").orEmpty(),
        intent.getStringExtra("studio_user_id").orEmpty(), intent.getBooleanExtra("studio_admin", false)) }
    private lateinit var sourceLabel: TextView
    private lateinit var status: TextView
    private lateinit var ranges: EditText
    private lateinit var script: EditText
    private lateinit var style: Spinner
    private lateinit var length: Spinner
    private lateinit var portrait: CheckBox
    private lateinit var narrationEnabled: CheckBox
    private lateinit var keepAudio: CheckBox
    private lateinit var musicLabel: TextView
    private lateinit var preview: VideoView
    private lateinit var progress: ProgressBar
    private lateinit var cancel: Button
    private lateinit var review: CheckBox
    private lateinit var useButton: Button
    private lateinit var saveButton: Button
    private val controls = mutableListOf<View>()
    private var videos = emptyList<Video>()
    private var title = ""
    private var synopsis = ""
    private var music: Uri? = null
    private var output: File? = null
    private var outputDuration = 0L
    private var transformer: Transformer? = null
    private var worker: Thread? = null
    private var busy = false
    private var generation = 0
    private var transferred = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var narrationFile: File? = null
    private var narrationTimeout: Runnable? = null
    private val styles = arrayOf("Cinematic teaser", "Storytelling", "Best moments", "Recap", "Character spotlight")
    private val lengths = arrayOf("15 seconds", "30 seconds", "45 seconds", "60 seconds")
    private val lengthValues = longArrayOf(15000, 30000, 45000, 60000)

    companion object {
        private const val PICK_VIDEOS = 7611
        private const val PICK_MUSIC = 7612
        private const val SAVE = 7613
        private const val CACHE_BUDGET = 3L * 1024 * 1024 * 1024
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun text(value: String, size: Float = 13f, color: Int = muted) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color); setPadding(0, dp(6), 0, dp(6))
    }
    private fun button(label: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(if (primary) red else panel) }
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) }
        setOnClickListener { action() }
    }
    private fun edit(hint: String, lines: Int) = EditText(this).apply {
        this.hint = hint; setHintTextColor(muted); setTextColor(Color.WHITE); textSize = 15f
        gravity = Gravity.TOP; minLines = lines; setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(panel) }
    }
    private fun checkbox(label: String, checked: Boolean) = CheckBox(this).apply {
        text = label; isChecked = checked; setTextColor(Color.WHITE); buttonTintList = ColorStateList.valueOf(red)
    }
    private fun spinner(values: Array<String>) = Spinner(this).apply {
        adapter = ArrayAdapter(this@NarratedPromoActivity, android.R.layout.simple_spinner_dropdown_item, values)
        backgroundTintList = ColorStateList.valueOf(Color.WHITE)
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = bg; window.navigationBarColor = bg
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(dp(20), dp(18), dp(20), dp(28))
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(bg); addView(page) })
        fun control(view: View) { controls += view; page.addView(view) }
        page.addView(text("OAFLIX STUDIO", 12f, red).apply { typeface = Typeface.DEFAULT_BOLD })
        page.addView(text("Narrated Promo Creator", 27f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD })
        page.addView(text("Create a vertical Short or wide promo from your movies, parts and episodes. Review the suggested moments and narration before exporting."))
        control(button("Choose uploaded movie or series", true) { openCatalog() })
        control(button("Choose local videos") { picker(PICK_VIDEOS, "video/*", true) })
        sourceLabel = text("No videos selected"); page.addView(sourceLabel)
        page.addView(text("Promo style", 14f, Color.WHITE)); style = spinner(styles); control(style)
        page.addView(text("Target duration", 14f, Color.WHITE)); length = spinner(lengths); length.setSelection(1); control(length)
        control(button("Suggest clips & narration", true) { suggest() })
        page.addView(text("Clip plan · video number: start-end seconds", 14f, Color.WHITE))
        ranges = edit("1: 10-16\n2: 32-38", 4); control(ranges)
        page.addView(text("Suggested clips use visual changes, not story understanding. Check each range for context, spoilers and rights; reorder lines to change the cut order."))
        control(button("Preview selected clip") { previewClip() })
        narrationEnabled = checkbox("Add English device narration", true); control(narrationEnabled)
        script = edit("Write or revise the voiceover…", 4); control(script)
        page.addView(text("The script is editable. Install an offline English text-to-speech voice if narration is unavailable."))
        keepAudio = checkbox("Keep original sound (quieter under narration/music)", false); control(keepAudio)
        control(button("Choose optional soundtrack") { picker(PICK_MUSIC, "audio/*", false) })
        musicLabel = text("No soundtrack selected"); page.addView(musicLabel)
        control(button("Remove soundtrack") { music = null; musicLabel.text = "No soundtrack selected"; invalidateOutput() })
        portrait = checkbox("Vertical 9:16 Short (720 × 1280)", true); control(portrait)
        control(button("Render MP4", true) { render() })
        status = text("Choose your source videos to begin."); page.addView(status)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.GONE }
        page.addView(progress)
        cancel = button("Cancel current task") { cancelTask() }.apply { visibility = View.GONE }; page.addView(cancel)
        preview = VideoView(this).apply { visibility = View.GONE; setBackgroundColor(Color.BLACK) }
        page.addView(preview, LinearLayout.LayoutParams(-1, dp(265)))
        control(button("Preview rendered promo") { playOutput() })
        review = checkbox("I reviewed the rendered video for accuracy, spoilers and rights.", false)
        page.addView(review)
        saveButton = button("Save MP4") { save() }; page.addView(saveButton)
        useButton = button("Use in Shorts approval workflow", true) { handoff() }; page.addView(useButton)
        page.addView(text("Nothing is published automatically. Review and submit it through the existing admin approval queue."))
        page.addView(button("Back to Shorts Editor") { onBackPressed() })
        review.setOnCheckedChangeListener { _, _ -> refresh() }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { if (!busy) invalidateOutput() }
            override fun afterTextChanged(s: Editable?) {}
        }
        ranges.addTextChangedListener(watcher); script.addTextChangedListener(watcher)
        listOf(portrait, narrationEnabled, keepAudio).forEach { it.setOnCheckedChangeListener { _, _ -> if (!busy) invalidateOutput() } }
        refresh()
        tts = TextToSpeech(this) { code ->
            handler.post {
                if (!isDestroyed && code == TextToSpeech.SUCCESS) {
                    val engine = tts
                    val voice = runCatching { engine?.voices?.filter { v -> v.locale.language == "en" && !v.isNetworkConnectionRequired }
                        ?.sortedByDescending { it.quality }?.firstOrNull() }.getOrNull()
                    ttsReady = voice != null && engine?.setVoice(voice) == TextToSpeech.SUCCESS
                    if (ttsReady) { engine?.setSpeechRate(0.92f); engine?.setPitch(0.85f) }
                }
            }
        }
    }
    private fun refresh() {
        controls.forEach { it.isEnabled = !busy }
        val rendered = output?.isFile == true
        saveButton.isEnabled = !busy && rendered
        review.isEnabled = !busy && rendered
        useButton.isEnabled = !busy && rendered && review.isChecked && portrait.isChecked
        cancel.visibility = if (busy && saving.not()) View.VISIBLE else View.GONE
        progress.visibility = if (busy) View.VISIBLE else View.GONE
    }
    private var saving = false
    private fun invalidateOutput() {
        if (busy) return
        val hadOutput = output != null
        preview.stopPlayback(); preview.visibility = View.GONE
        output?.delete(); output = null; outputDuration = 0
        review.isChecked = false
        if (hadOutput) status.text = "Plan changed. Render again to preview the current version."
        refresh()
    }
    private fun start(message: String): Int {
        busy = true; generation++; status.text = message
        progress.isIndeterminate = true; refresh()
        return generation
    }
    private fun complete(id: Int, message: String) {
        if (id != generation || isDestroyed) return
        busy = false; saving = false; worker = null; status.text = message; refresh()
    }
    private fun <T> work(message: String, task: (Int) -> T, done: (T) -> Unit) {
        if (busy) return
        val id = start(message)
        worker = thread {
            try {
                val result = task(id)
                handler.post {
                    if (!isDestroyed && generation == id) {
                        complete(id, "Ready.")
                        done(result)
                    }
                }
            } catch (e: Exception) {
                handler.post { complete(id, safeMessage(e)) }
            }
        }
    }
    private fun safeMessage(e: Exception): String {
        // Network exceptions can contain signed URLs; never surface those in UI.
        val raw = e.message.orEmpty()
        return if (raw.contains("://") || raw.contains("token=", true)) "Media could not be prepared. Check your connection or choose local videos."
        else raw.take(200).ifBlank { "Could not complete this operation. Try again." }
    }
    private fun note(id: Int, message: String) { handler.post { if (generation == id && !isDestroyed) status.text = message } }
    private fun picker(code: Int, type: String, multiple: Boolean) {
        if (busy) return
        try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); this.type = type
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }, code) } catch (_: Exception) { status.text = "Could not open the file picker." }
    }
    private fun openCatalog() {
        work("Loading your uploaded movies and series…", { catalog.list() }) { groups ->
            if (groups.isEmpty()) { status.text = "No accessible uploaded videos found. You can use local videos."; return@work }
            status.text = "Choose a title."
            AlertDialog.Builder(this).setTitle("Choose movie or series")
                .setItems(groups.map { it.title + "  ·  " + it.videos.size + " video(s)" }.toTypedArray()) { _, index ->
                    selectGroup(groups[index])
                }.setNegativeButton("Cancel", null).show()
        }
    }
    private fun selectGroup(group: PromoPlanner.Group) {
        val checked = BooleanArray(group.videos.size) { group.videos.size <= 12 }
        val dialog = AlertDialog.Builder(this).setTitle(group.title)
            .setMultiChoiceItems(group.videos.map { item ->
                when (item.type) {
                    "episode" -> "S" + item.season + " E" + item.episode + " · " + item.title
                    "movie_part" -> "Part " + item.part + " · " + item.title
                    else -> item.title
                }
            }.toTypedArray(), checked) { _, index, value -> checked[index] = value }
            .setNegativeButton("Cancel", null).setPositiveButton("Use selected", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val picked = group.videos.filterIndexed { i, _ -> checked[i] }
                if (picked.size !in 1..12) { toast("Select 1–12 videos."); return@setOnClickListener }
                dialog.dismiss()
                prepareUploads(group, picked)
            }
        }; dialog.show()
    }
    private fun prepareUploads(group: PromoPlanner.Group, picked: List<PromoPlanner.Source>) {
        invalidateOutput()
        val previous = videos
        work("Preparing private source videos…", { id ->
            val folder = File(workspace, UUID.randomUUID().toString()).apply { mkdirs() }
            try {
                var bytes = 0L
                picked.mapIndexed { index, item ->
                    note(id, "Preparing video " + (index + 1) + " of " + picked.size + "…")
                    val file = File(folder, "source-" + index + ".video")
                    catalog.download(item.path, file, CACHE_BUDGET - bytes)
                    bytes += file.length()
                    val uri = Uri.fromFile(file)
                    val d = duration(uri)
                    require(d >= 500L) { "An uploaded video has an unreadable duration." }
                    Video(item.title, uri, d)
                }
            } catch (e: Exception) { folder.deleteRecursively(); throw e }
        }) { result -> cleanupPrevious(previous); setVideos(result, group.title, group.synopsis) }
    }
    private fun cleanupPrevious(previous: List<Video>) {
        previous.filter { it.uri.scheme == "file" }.forEach {
            val file = File(it.uri.path.orEmpty())
            if (file.parentFile?.parentFile == workspace) file.delete()
        }
    }
    private fun setVideos(result: List<Video>, name: String, description: String) {
        videos = result; title = name; synopsis = description
        sourceLabel.text = result.mapIndexed { i, v -> (i + 1).toString() + ". " + v.label + " · " + (v.duration / 1000) + "s" }.joinToString("\n")
        ranges.setText(""); script.setText("")
        status.text = "Videos ready. Suggest clips or enter your own ranges."
    }
    private fun duration(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try { retriever.setDataSource(this, uri); retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0 }
        finally { retriever.release() }
    }
    private fun signature(retriever: MediaMetadataRetriever, time: Long): IntArray? {
        val frame = if (Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 32, 32)
            else retriever.getFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        if (frame == null) return null
        return try {
            IntArray(16 * 16) { i ->
                val pixel = frame.getPixel((i % 16) * frame.width / 16, (i / 16) * frame.height / 16)
                (Color.red(pixel) * 30 + Color.green(pixel) * 59 + Color.blue(pixel) * 11) / 100
            }
        } finally { frame.recycle() }
    }
    private fun suggest() {
        if (videos.isEmpty()) { toast("Choose videos first."); return }
        invalidateOutput()
        val selected = videos.toList()
        val target = lengthValues[length.selectedItemPosition]
        val mode = style.selectedItemPosition
        work("Analyzing visual moments…", { id ->
            val candidates = mutableListOf<PromoPlanner.Candidate>()
            val clipSize = (target / maxOf(4, selected.size)).coerceIn(2000, 8000)
            selected.forEachIndexed { index, video ->
                check(!Thread.currentThread().isInterrupted)
                note(id, "Scanning video " + (index + 1) + " of " + selected.size + "…")
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this, video.uri)
                    val size = minOf(clipSize, video.duration)
                    val latest = (video.duration - size).coerceAtLeast(0)
                    // Teasers avoid the ending; recap can sample the full timeline.
                    val upper = if (mode == 3) latest else latest * 3 / 4
                    val lower = minOf(latest / 10, upper)
                    val points = (0..11).map { lower + (upper - lower) * it / 11 }.distinct()
                    for (at in points) {
                        check(!Thread.currentThread().isInterrupted)
                        val a = signature(retriever, at)
                        val b = signature(retriever, minOf(video.duration - 1, at + size / 2))
                        if (a != null && b != null) {
                            val score = a.indices.sumOf { abs(a[it] - b[it]) }.toDouble() / a.size
                            candidates += PromoPlanner.Candidate(index, at, at + size, score)
                        }
                    }
                } finally { retriever.release() }
            }
            PromoPlanner.suggest(candidates, target).also { require(it.isNotEmpty()) { "No usable frames found. Enter clip ranges manually." } }
        }) { clips ->
            ranges.setText(clips.joinToString("\n") { (it.source + 1).toString() + ": " + it.start / 1000.0 + "-" + it.end / 1000.0 })
            if (script.text.isBlank()) script.setText(draft(mode, clips.sumOf { it.end - it.start }))
            status.text = "Suggested " + clips.size + " clips · " + clips.sumOf { it.end - it.start } / 1000.0 + " seconds. Edit and review before rendering."
        }
    }
    private fun draft(mode: Int, lengthMs: Long): String {
        val name = title.ifBlank { "this story" }.take(100)
        val metadata = synopsis.trim().split(Regex("\\s+")).take((lengthMs / 1000 * 2 - 9).coerceIn(0, 55).toInt()).joinToString(" ").trim()
        return when (mode) {
            1, 3 -> if (metadata.isNotBlank()) name + ". " + metadata + ". Watch on OAFLIX." else "Discover " + name + ". Watch on OAFLIX."
            2 -> "A few moments from " + name + ". Watch the full story on OAFLIX."
            4 -> "Step into the world of " + name + ". Discover the characters on OAFLIX."
            else -> "Discover " + name + ". Every story starts somewhere. Watch on OAFLIX."
        }
    }
    private fun plan() = PromoPlanner.parse(ranges.text.toString(), videos.map { it.duration })
    private fun previewClip() {
        try {
            val clips = plan()
            AlertDialog.Builder(this).setTitle("Preview a clip")
                .setItems(clips.mapIndexed { i, c -> (i + 1).toString() + ". " + videos[c.source].label + " · " + c.start / 1000.0 + "–" + c.end / 1000.0 + "s" }.toTypedArray()) { _, index ->
                    val clip = clips[index]
                    val video = VideoView(this)
                    val dialog = AlertDialog.Builder(this).setTitle(videos[clip.source].label).setView(video)
                        .setNegativeButton("Close", null).create()
                    val controller = MediaController(this).apply { setAnchorView(video) }
                    video.setMediaController(controller)
                    video.setOnPreparedListener { video.seekTo(clip.start.toInt()); video.start() }
                    val poll = object : Runnable {
                        override fun run() {
                            if (!dialog.isShowing) return
                            if (video.currentPosition >= clip.end) video.pause()
                            handler.postDelayed(this, 150)
                        }
                    }
                    dialog.setOnDismissListener { handler.removeCallbacks(poll); video.stopPlayback() }
                    dialog.show(); video.setVideoURI(videos[clip.source].uri); handler.post(poll)
                }.setNegativeButton("Cancel", null).show()
        } catch (e: Exception) { toast(safeMessage(e)) }
    }
    private fun render() {
        if (busy) return
        try {
            val clips = plan()
            val words = if (narrationEnabled.isChecked) script.text.toString().trim() else ""
            require(!narrationEnabled.isChecked || words.isNotBlank()) { "Enter narration or turn narration off." }
            require(words.length <= minOf(1500, TextToSpeech.getMaxSpeechInputLength())) { "Shorten the narration." }
            require(words.isBlank() || ttsReady) { "Install an offline English voice in Android text-to-speech settings, then reopen the creator." }
            invalidateOutput()
            val id = start(if (words.isBlank()) "Preparing MP4…" else "Generating offline narration…")
            if (words.isBlank()) { startRender(id, clips, null); return }
            val audio = File(workspace, "narration-" + UUID.randomUUID() + ".wav")
            narrationFile = audio
            val utterance = UUID.randomUUID().toString()
            val engine = tts ?: error("Narrator is unavailable.")
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (utteranceId != utterance) return
                    handler.post {
                        if (generation != id || isDestroyed || !busy) { audio.delete(); return@post }
                        narrationTimeout?.let { handler.removeCallbacks(it) }; narrationTimeout = null
                        try {
                            require(audio.isFile && audio.length() > 0) { "Narration file is empty." }
                            val audioDuration = duration(Uri.fromFile(audio))
                            require(audioDuration > 0 && audioDuration <= clips.sumOf { it.end - it.start }) {
                                "Narration is longer than the selected clips. Shorten the script or extend the clip plan."
                            }
                            startRender(id, clips, audio)
                        } catch (e: Exception) { audio.delete(); complete(id, safeMessage(e)) }
                    }
                }
                override fun onError(utteranceId: String?) {
                    if (utteranceId != utterance) return
                    handler.post {
                        if (generation == id) { narrationTimeout?.let { handler.removeCallbacks(it) }; narrationTimeout = null; audio.delete(); complete(id, "Narration failed. Check the installed offline voice.") }
                    }
                }
            })
            val timeout = Runnable {
                if (generation == id && busy) {
                    generation++; engine.stop(); audio.delete(); complete(generation, "Narration timed out. Try again.")
                }
            }
            narrationTimeout = timeout
            handler.postDelayed(timeout, 120000L)
            if (engine.synthesizeToFile(words, Bundle(), audio, utterance) == TextToSpeech.ERROR) {
                handler.removeCallbacks(timeout); narrationTimeout = null; audio.delete(); complete(id, "Narration could not start.")
            }
        } catch (e: Exception) {
            if (busy) complete(generation, safeMessage(e)) else toast(safeMessage(e))
        }
    }
    private fun volume(amount: Float) = ChannelMixingAudioProcessor().apply {
        putChannelMixingMatrix(ChannelMixingMatrix.create(1, 1).scaleBy(amount))
        putChannelMixingMatrix(ChannelMixingMatrix.create(2, 2).scaleBy(amount))
    }
    private fun startRender(id: Int, clips: List<PromoPlanner.Clip>, audio: File?) {
        if (id != generation || isDestroyed) return
        val file = File(cacheDir, "oa-promo-export-" + UUID.randomUUID() + ".mp4")
        try {
            val hasExtraAudio = audio != null || music != null
            val total = clips.sumOf { it.end - it.start }
            val portraitMode = portrait.isChecked
            val videoItems = clips.map { clip ->
                val item = MediaItem.Builder().setUri(videos[clip.source].uri)
                    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.start).setEndPositionMs(clip.end).build()).build()
                val processors: List<androidx.media3.common.audio.AudioProcessor> =
                    if (hasExtraAudio && keepAudio.isChecked) listOf(volume(0.18f)) else emptyList()
                EditedMediaItem.Builder(item).setRemoveAudio(hasExtraAudio && !keepAudio.isChecked)
                    .setEffects(Effects(processors, listOf(Presentation.createForWidthAndHeight(
                        if (portraitMode) 720 else 1280, if (portraitMode) 1280 else 720,
                        if (portraitMode) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT))))
                    .build()
            }
            val sequences = mutableListOf(EditedMediaItemSequence.Builder(videoItems).build())
            if (audio != null) sequences.add(EditedMediaItemSequence.Builder(
                EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(audio))).setRemoveVideo(true).build()).build())
            music?.let { uri ->
                val track = EditedMediaItem.Builder(MediaItem.fromUri(uri)).setRemoveVideo(true)
                    .setEffects(Effects(listOf(volume(if (audio != null) 0.18f else 0.7f)), emptyList())).build()
                sequences.add(EditedMediaItemSequence.Builder(track).setIsLooping(true).build())
            }
            val composition = Composition.Builder(sequences).build()
            status.text = "Rendering MP4… keep Studio open."
            val job = Transformer.Builder(this).setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (generation != id || isDestroyed) { file.delete(); return }
                        transformer = null; renderingFile = null; audio?.delete()
                        if (!file.isFile || file.length() <= 0) { complete(id, "The renderer produced no video."); return }
                        output = file; outputDuration = total; review.isChecked = false
                        complete(id, if (file.length() > 45L * 1024 * 1024) "MP4 ready, but exceeds the 45 MB Shorts limit. Save it or shorten the plan."
                        else "MP4 ready. Preview it, confirm your review, then save or submit for approval.")
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        file.delete(); audio?.delete()
                        if (generation != id || isDestroyed) return
                        transformer = null; renderingFile = null
                        complete(id, "Rendering failed. Try shorter clips, remove the soundtrack, or use compatible MP4 source files.")
                    }
                }).build()
            transformer = job; renderingFile = file
            job.start(composition, file.absolutePath)
            val holder = ProgressHolder()
            handler.post(object : Runnable {
                override fun run() {
                    if (generation != id || transformer !== job || !busy) return
                    if (job.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        progress.isIndeterminate = false; progress.progress = holder.progress
                        status.text = "Rendering MP4… " + holder.progress + "%"
                    }
                    handler.postDelayed(this, 350L)
                }
            })
        } catch (e: Exception) {
            transformer?.cancel(); transformer = null; renderingFile = null; file.delete(); audio?.delete()
            complete(id, safeMessage(e))
        }
    }
    private var renderingFile: File? = null
    private fun playOutput() {
        val file = output?.takeIf { it.isFile } ?: run { toast("Render the promo first."); return }
        preview.visibility = View.VISIBLE
        preview.setMediaController(MediaController(this).apply { setAnchorView(preview) })
        preview.setVideoURI(Uri.fromFile(file)); preview.start()
    }
    private fun save() {
        if (busy || output?.isFile != true) return
        try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "video/mp4"; putExtra(Intent.EXTRA_TITLE, "OAFLIX-Promo.mp4")
        }, SAVE) } catch (_: Exception) { toast("No file saver available.") }
    }
    private fun handoff() {
        val file = output?.takeIf { it.isFile && it.length() in 1L..(45L * 1024 * 1024) } ?: run {
            toast("Render a vertical Short under 45 MB first."); return
        }
        if (busy || !review.isChecked || !portrait.isChecked) return
        transferred = true
        setResult(RESULT_OK, Intent().putExtra("promo_cache_path", file.absolutePath)
            .putExtra("promo_duration_ms", outputDuration).putExtra("promo_title", title.take(120)))
        finish()
    }
    @Deprecated("Platform document picker")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (result != RESULT_OK || data == null || busy) return
        when (request) {
            PICK_VIDEOS -> {
                val selected = mutableListOf<Uri>()
                data.clipData?.let { clip -> for (i in 0 until clip.itemCount) selected += clip.getItemAt(i).uri }
                data.data?.let { if (it !in selected) selected += it }
                if (selected.size !in 1..12) { toast("Select 1–12 videos."); return }
                selected.forEach { runCatching { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
                invalidateOutput()
                val previous = videos
                work("Reading selected videos…", { _ -> selected.map { uri ->
                    val d = duration(uri); require(d >= 500L) { "A selected video has an unreadable duration." }
                    Video(StudioDocumentInfo.displayName(contentResolver, uri), uri, d)
                } }) { resultVideos ->
                    cleanupPrevious(previous); setVideos(resultVideos, if (resultVideos.size == 1) resultVideos.first().label.substringBeforeLast('.') else "Your selection", "")
                }
            }
            PICK_MUSIC -> data.data?.let { uri ->
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                invalidateOutput(); music = uri; musicLabel.text = "Soundtrack selected"
            }
            SAVE -> {
                val uri = data.data ?: return
                val file = output ?: return
                saving = true
                work("Saving MP4…", { _ ->
                    contentResolver.openOutputStream(uri, "w")?.use { out -> file.inputStream().use { it.copyTo(out) }; out.flush() }
                        ?: error("Could not open the selected destination.")
                }) { status.text = "MP4 saved successfully." }
            }
        }
    }
    private fun cancelTask() {
        if (saving) return
        generation++
        worker?.interrupt(); worker = null
        narrationTimeout?.let { handler.removeCallbacks(it) }; narrationTimeout = null
        tts?.stop()
        transformer?.cancel(); transformer = null
        renderingFile?.delete(); renderingFile = null
        narrationFile?.delete(); narrationFile = null
        complete(generation, "Cancelled. Your source videos are unchanged.")
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    @Deprecated("Platform back navigation")
    override fun onBackPressed() {
        if (saving) { toast("Wait for the MP4 copy to finish."); return }
        if (busy) AlertDialog.Builder(this).setTitle("Cancel this task?").setNegativeButton("Keep working", null)
            .setPositiveButton("Cancel and leave") { _, _ -> cancelTask(); finish() }.show()
        else super.onBackPressed()
    }
    override fun onDestroy() {
        generation++; handler.removeCallbacksAndMessages(null); worker?.interrupt()
        transformer?.cancel(); renderingFile?.delete(); preview.stopPlayback()
        tts?.stop(); tts?.shutdown()
        // A successfully transferred MP4 belongs to the parent Shorts editor.
        if (!transferred) output?.delete()
        workspace.deleteRecursively()
        super.onDestroy()
    }
}
