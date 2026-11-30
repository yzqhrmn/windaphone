package rocks.gorjan.gokixp.wp81.keyboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The Whisper models dictation can use, and fetching them.
 *
 * One multilingual model serves every language, so there is one file per size rather than one
 * per language. Files come from the whisper.cpp project's own Hugging Face repository and are
 * checked against their published SHA-256 before they are used.
 */
internal class WhisperModels(private val context: Context) {

    enum class Size(
        val id: String,
        val title: String,
        val file: String,
        val bytes: Long,
        val sha256: String,
        val note: String,
    ) {
        BASE("base", "base - 60 MB", "ggml-base-q5_1.bin", 59_707_625L,
            "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898",
            "fastest, weakest on Azerbaijani."),
        SMALL("small", "small - 190 MB", "ggml-small-q5_1.bin", 190_085_487L,
            "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb",
            "a balance of speed and accuracy."),
        TURBO("turbo", "large-v3 turbo - 575 MB", "ggml-large-v3-turbo-q5_0.bin", 574_041_195L,
            "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2",
            "most accurate, slowest to transcribe.");

        val url: String get() = "$BASE_URL$file"
        val megabytes: Int get() = (bytes / 1_000_000L).toInt()

        companion object {
            fun of(id: String): Size? = entries.firstOrNull { it.id == id }
        }
    }

    fun file(size: Size): File = File(File(context.noBackupFilesDir, DIR), size.file)

    fun isDownloaded(size: Size): Boolean = file(size).let { it.exists() && it.length() == size.bytes }

    /** Deletes every model file except [keep], so switching size does not leave 500 MB behind. */
    fun deleteOthers(keep: Size?) {
        File(context.noBackupFilesDir, DIR).listFiles()?.forEach {
            if (keep == null || it.name != keep.file) it.delete()
        }
    }

    val isBusy: Boolean get() = working.get()

    fun fetch(size: Size, onProgress: (Int) -> Unit, onDone: (String?) -> Unit) {
        if (isDownloaded(size)) { onDone(null); return }
        if (!working.compareAndSet(false, true)) { onDone("already downloading"); return }
        worker.execute {
            val error = try {
                download(size) { percent -> main.post { onProgress(percent) } }
                null
            } catch (e: Exception) {
                "the whisper model could not be downloaded"
            }
            working.set(false)
            main.post { onDone(error) }
        }
    }

    private fun download(size: Size, onProgress: (Int) -> Unit) {
        val target = file(size)
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        part.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        val connection = (URL(size.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
        }
        try {
            var read = 0L
            var last = -1
            connection.inputStream.buffered().use { input ->
                part.outputStream().buffered().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        out.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        read += n
                        val percent = ((read * 100) / size.bytes).toInt().coerceIn(0, 99)
                        if (percent != last) { last = percent; onProgress(percent) }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (hash != size.sha256) {
            part.delete()
            throw SecurityException("checksum mismatch")
        }
        if (!part.renameTo(target)) throw java.io.IOException("could not move model into place")
        onProgress(100)
    }

    private val working = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "wp81-whisper-model").apply { isDaemon = true }
    }

    companion object {
        const val DIR = "whisper"
        const val BASE_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/"
        const val TIMEOUT_MS = 30_000

        /** The languages Whisper dictates here; others keep the previous engines. */
        val LANGUAGES = setOf("en", "az", "ru")
    }
}
