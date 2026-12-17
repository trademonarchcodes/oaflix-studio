package com.devlyon.oaflixstudio

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale

/**
 * OAFLIX's single, locked storyteller preset.
 *
 * There is intentionally no voice picker: every trailer uses the same English
 * locale and delivery settings. The Android TTS engine supplies the installed
 * voice; pitch/rate are fixed here so the app does not drift between presets.
 */
class TrailerAiActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var tts: TextToSpeech
    private lateinit var script: EditText
    private lateinit var status: TextView
    private var ready = false
    private var outputFile: File? = null
    private var player: MediaPlayer? = null
    private var saveUri: Uri? = null

    companion object {
        private const val CREATE_AUDIO_FILE = 7401
        private const val UTTERANCE_ID = "oaflix_fixed_storyteller"
        private const val NARRATOR_PITCH = 0.82f
        private const val NARRATOR_RATE = 0.90f
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 28, 28, 28)
            setBackgroundColor(Color.rgb(10, 13, 22))
        }
        val scroll = ScrollView(this).apply { addView(page) }
        setContentView(scroll)

        page.addView(TextView(this).apply {
            text = "OAFLIX TRAILER AI"
            textSize = 23f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        page.addView(TextView(this).apply {
            text = "One signature male-style storyteller. The narrator preset is locked for every trailer."
            textSize = 14f
            setTextColor(Color.LTGRAY)
            setPadding(0, 10, 0, 20)
        })
        page.addView(TextView(this).apply {
            text = "FIXED NARRATOR  •  CINEMATIC STORYTELLER"
            textSize = 12f
            setTextColor(Color.rgb(76, 164, 255))
            setPadding(0, 0, 0, 12)
        })
        script = EditText(this).apply {
            hint = "Paste or write the spoiler-free trailer narration here…"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.TOP or Gravity.START
            minLines = 7
            setPadding(16, 16, 16, 16)
            setBackgroundColor(Color.rgb(28, 34, 48))
        }
        page.addView(script, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            height = 240
            bottomMargin = 18
        })
        status = TextView(this).apply {
            text = "Preparing the fixed narrator…"
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(0, 0, 0, 14)
        }
        page.addView(status)
        page.addView(actionButton("GENERATE NARRATION") { generateNarration() })
        page.addView(actionButton("PREVIEW NARRATION") { previewNarration() })
        page.addView(actionButton("SAVE AUDIO FILE") { requestSave() })
        page.addView(TextView(this).apply {
            text = "Spoiler check: review the script before generating. Do not include endings, deaths, twists or major reveals."
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(0, 18, 0, 0)
        })
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(24, 105, 220))
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, 54).apply { bottomMargin = 10 }
    }

    override fun onInit(result: Int) {
        runOnUiThread {
            if (result == TextToSpeech.SUCCESS) {
                val language = tts.setLanguage(Locale.US)
                if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED) {
                    status.text = "English voice data is unavailable. Install an English voice in your phone's speech settings."
                    ready = false
                } else {
                    // This is the one locked OAFLIX delivery preset; no user voice switching.
                    tts.setPitch(NARRATOR_PITCH)
                    tts.setSpeechRate(NARRATOR_RATE)
                    ready = true
                    status.text = "Fixed OAFLIX storyteller ready."
                }
            } else {
                status.text = "The phone's text-to-speech engine could not start."
            }
        }
    }

    private fun generateNarration() {
        if (!ready) {
            toast("The narrator is still preparing or the English voice is unavailable.")
            return
        }
        val words = script.text.toString().trim()
        if (words.isBlank()) {
            script.error = "Add the approved trailer narration first."
            return
        }
        val file = File(cacheDir, "oaflix_trailer_narration.wav")
        outputFile = file
        status.text = "Generating narration with the fixed OAFLIX storyteller…"
        val params = Bundle()
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        val result = tts.synthesizeToFile(words, params, file, UTTERANCE_ID)
        if (result == TextToSpeech.ERROR) {
            status.text = "Narration could not be generated. Check that your speech engine has an English voice installed."
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                runOnUiThread {
                    status.text = "Narration generated. Preview it or save the WAV audio file."
                    saveUri?.let { copyAudioTo(it) }
                }
            }
            override fun onError(utteranceId: String?) {
                runOnUiThread { status.text = "Narration generation failed. Please try again." }
            }
        })
    }

    private fun previewNarration() {
        val file = outputFile
        if (file == null || !file.exists()) {
            toast("Generate the narration first.")
            return
        }
        try {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { it.release(); player = null }
                prepare()
                start()
            }
        } catch (_: Exception) {
            toast("The narration preview could not be played.")
        }
    }

    private fun requestSave() {
        val file = outputFile
        if (file == null || !file.exists()) {
            toast("Generate the narration first.")
            return
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/wav"
            putExtra(Intent.EXTRA_TITLE, "OAFLIX-Trailer-Narration.wav")
        }
        startActivityForResult(intent, CREATE_AUDIO_FILE)
    }

    @Deprecated("Uses the platform document picker for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CREATE_AUDIO_FILE && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            copyAudioTo(uri)
        }
    }

    private fun copyAudioTo(uri: Uri) {
        val file = outputFile ?: return
        if (!file.exists()) return
        try {
            contentResolver.openOutputStream(uri)?.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            }
            saveUri = null
            runOnUiThread { status.text = "Narration saved successfully." }
        } catch (_: Exception) {
            runOnUiThread { status.text = "Could not save the narration file. Try another location." }
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        player?.release()
        tts.stop()
        tts.shutdown()
        super.onDestroy()
    }
}
