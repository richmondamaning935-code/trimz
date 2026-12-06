package com.trimz.app

import android.app.Activity
import android.content.ContentValues
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.InputType
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var button: Button
    private lateinit var urlField: EditText
    private lateinit var startField: EditText
    private lateinit var endField: EditText
    private lateinit var formatSpinner: Spinner
    @Volatile private var ready = false

    private val bg = Color.parseColor("#0F1115")
    private val card = Color.parseColor("#181B22")
    private val accent = Color.parseColor("#7C5CFF")
    private val muted = Color.parseColor("#8B91A1")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(40), dp(20), dp(20))
            setBackgroundColor(bg)
        }

        root.addView(TextView(this).apply {
            text = "Trimz"
            textSize = 32f
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Download a video, or just the part you want."
            textSize = 14f
            setTextColor(muted)
            setPadding(0, 0, 0, dp(12))
        })

        root.addView(label("VIDEO URL"))
        urlField = field("https://...", InputType.TYPE_TEXT_VARIATION_URI)
        root.addView(urlField)

        root.addView(label("START (OPTIONAL)  e.g. 0:30"))
        startField = field("0:30", InputType.TYPE_CLASS_DATETIME)
        root.addView(startField)

        root.addView(label("END (OPTIONAL)  e.g. 1:45"))
        endField = field("1:45", InputType.TYPE_CLASS_DATETIME)
        root.addView(endField)

        root.addView(label("FORMAT"))
        formatSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Best quality (MP4)", "720p (MP4)", "480p (MP4)", "Audio only (MP3)")
            )
        }
        root.addView(formatSpinner)

        button = Button(this).apply {
            text = "Starting up..."
            isEnabled = false
            setTextColor(Color.WHITE)
            setBackgroundColor(accent)
            setOnClickListener { onDownloadClicked() }
        }
        root.addView(button, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
        ).apply { topMargin = dp(24) })

        status = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, dp(16), 0, 0)
        }
        root.addView(status)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        })

        // Load yt-dlp + ffmpeg in the background
        thread {
            try {
                YoutubeDL.getInstance().init(application)
                FFmpeg.getInstance().init(application)
                ready = true
                ui.post { button.text = "Download"; button.isEnabled = true }
            } catch (e: Exception) {
                ui.post { status.text = "Startup failed: ${e.message}" }
            }
        }

        // Support "Share" from other apps
        if (intent?.action == android.content.Intent.ACTION_SEND) {
            intent.getStringExtra(android.content.Intent.EXTRA_TEXT)?.let { urlField.setText(it) }
        }
    }

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 12f
        setTextColor(muted)
        setPadding(0, dp(14), 0, dp(6))
    }

    private fun field(hintText: String, type: Int) = EditText(this).apply {
        hint = hintText
        inputType = type
        setSingleLine(true)
        setTextColor(Color.WHITE)
        setHintTextColor(muted)
        setBackgroundColor(card)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    private fun onDownloadClicked() {
        val url = urlField.text.toString().trim()
        val start = startField.text.toString().trim()
        val end = endField.text.toString().trim()
        val timeRe = Regex("^\\d+(\\.\\d+)?(:\\d+(\\.\\d+)?){0,2}$")

        if (!url.startsWith("http")) { status.text = "Enter a valid URL."; return }
        if (start.isNotEmpty() && !timeRe.matches(start)) { status.text = "Invalid start time."; return }
        if (end.isNotEmpty() && !timeRe.matches(end)) { status.text = "Invalid end time."; return }
        if (!ready) { status.text = "Still starting up, wait a moment."; return }

        button.isEnabled = false
        button.text = "Downloading..."
        status.text = "Working, this can take a minute..."

        val fmt = formatSpinner.selectedItemPosition

        thread {
            val tmp = File(cacheDir, "dl_" + System.currentTimeMillis()).apply { mkdirs() }
            try {
                val req = YoutubeDLRequest(url)
                req.addOption("--no-playlist")
                req.addOption("--restrict-filenames")
                req.addOption("-o", tmp.absolutePath + "/%(title).80s.%(ext)s")

                when (fmt) {
                    0 -> videoFormat(req, null)
                    1 -> videoFormat(req, "720")
                    2 -> videoFormat(req, "480")
                    else -> {
                        req.addOption("-x")
                        req.addOption("--audio-format", "mp3")
                    }
                }

                if (start.isNotEmpty() || end.isNotEmpty()) {
                    val s = if (start.isEmpty()) "0" else start
                    val e = if (end.isEmpty()) "inf" else end
                    req.addOption("--download-sections", "*$s-$e")
                    req.addOption("--force-keyframes-at-cuts")
                }

                YoutubeDL.getInstance().execute(req, "trimz") { progress, _, _ ->
                    ui.post { status.text = "Downloading... ${progress.toInt().coerceAtLeast(0)}%" }
                }

                val file = tmp.listFiles()
                    ?.filter { !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                    ?.maxByOrNull { it.lastModified() }
                    ?: throw Exception("Nothing was downloaded.")

                saveToDownloads(file)
                ui.post { status.text = "Saved to Downloads/Trimz:\n${file.name}" }
            } catch (e: Exception) {
                ui.post { status.text = "Download failed: ${e.message?.take(300)}" }
            } finally {
                tmp.deleteRecursively()
                ui.post { button.isEnabled = true; button.text = "Download" }
            }
        }
    }

    private fun videoFormat(req: YoutubeDLRequest, height: String?) {
        val h = if (height == null) "" else "[height<=$height]"
        req.addOption(
            "-f",
            "bv*${h}[ext=mp4]+ba[ext=m4a]/b${h}[ext=mp4]/bv*${h}+ba/b${h}"
        )
        req.addOption("--merge-output-format", "mp4")
    }

    private fun saveToDownloads(file: File) {
        val mime = when (file.extension.lowercase()) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "webm" -> "video/webm"
            else -> "video/mp4"
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/Trimz")
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw Exception("Could not create file in Downloads.")
        contentResolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { it.copyTo(out) }
        }
    }
}
