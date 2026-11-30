package rocks.gorjan.gokixp.wp81.keyboard

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.sqrt

/** The native half: whisper.cpp behind three calls. See app/src/main/cpp/whisper_jni.cpp. */
internal object WhisperNative {
    val available: Boolean = try {
        System.loadLibrary("whisper_jni")
        true
    } catch (e: Throwable) {
        false
    }

    external fun load(path: String): Long
    external fun free(handle: Long)
    external fun transcribe(
        handle: Long, samples: FloatArray, language: String, threads: Int, prompt: String, beam: Int
    ): ByteArray
}

/**
 * Dictation through Whisper, on the phone.
 *
 * Whisper reads a whole utterance at once rather than streaming, so this records until the
 * speaker stops (or the mic is tapped again), then transcribes and hands back the sentence.
 * The language is the keyboard's, never guessed, which is what keeps it to en / az / ru.
 */
internal class WhisperVoiceInput(
    private val model: File,
    private val language: String,
    /** Shown on the candidate bar: "listening", "transcribing", or null to clear. */
    private val onStatus: (String?) -> Unit,
) : VoiceInput {

    override var isListening = false
        private set

    private var listener: VoiceInput.Listener? = null
    private var recorder: AudioRecord? = null
    private var recordThread: Thread? = null
    @Volatile private var stopRequested = false

    private val main = Handler(Looper.getMainLooper())

    @SuppressLint("MissingPermission") // asked for by the service before any engine starts
    override fun start(listener: VoiceInput.Listener) {
        this.listener = listener
        if (!WhisperNative.available) {
            listener.onStopped("whisper is not available on this phone")
            return
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, CHUNK * 4))
        } catch (e: Throwable) {
            null
        }
        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            record?.release()
            listener.onStopped("the microphone could not be opened")
            return
        }
        recorder = record
        stopRequested = false
        isListening = true
        onStatus("listening...")
        // The model loads while the speaker talks, so it is ready when they stop.
        worker.execute { ensureModel() }
        record.startRecording()
        recordThread = Thread({ recordLoop(record) }, "wp81-whisper-mic").also { it.start() }
    }

    override fun stop() {
        stopRequested = true
    }

    /** The model stays loaded across engines (one per language); see [scheduleRelease]. */
    override fun destroy() {
        stopRequested = true
        listener = null
    }

    private fun recordLoop(record: AudioRecord) {
        val audio = ShortArray(SAMPLE_RATE * MAX_SECONDS)
        var length = 0
        val chunk = ShortArray(CHUNK)
        var noise = -1.0
        var heardSpeech = false
        var speechStart = 0
        var speechEnd = 0
        var silentChunks = 0
        var chunks = 0

        while (!stopRequested && length + CHUNK <= audio.size) {
            val n = record.read(chunk, 0, CHUNK)
            if (n <= 0) break
            System.arraycopy(chunk, 0, audio, length, n)
            chunks++
            var sum = 0.0
            for (i in 0 until n) sum += chunk[i].toDouble() * chunk[i]
            val rms = sqrt(sum / n)
            if (chunks <= CALIBRATE_CHUNKS) {
                noise = if (noise < 0) rms else (noise + rms) / 2
            } else {
                val speaking = rms > maxOf(noise * 3, MIN_SPEECH_RMS)
                if (speaking) {
                    if (!heardSpeech) speechStart = length
                    heardSpeech = true
                    silentChunks = 0
                    speechEnd = length + n
                } else if (heardSpeech) {
                    silentChunks++
                    if (silentChunks >= END_SILENCE_CHUNKS) { length += n; break }
                } else if (chunks >= NO_SPEECH_CHUNKS) {
                    length += n
                    break
                }
            }
            length += n
        }
        try { record.stop() } catch (e: Throwable) {}
        record.release()
        recorder = null

        main.post {
            isListening = false
            if (!heardSpeech) {
                onStatus(null)
                listener?.onStopped(null)
                return@post
            }
            onStatus("transcribing...")
            // The spoken part with a little air either side: silence is where Whisper invents.
            val from = (speechStart - SAMPLE_RATE / 4).coerceAtLeast(0)
            val to = (speechEnd + SAMPLE_RATE / 4).coerceAtMost(length)
            val samples = FloatArray(to - from) { audio[from + it] / 32768f }
            worker.execute { transcribe(samples) }
        }
    }

    private fun transcribe(samples: FloatArray) {
        val text = try {
            if (ensureModel()) {
                val began = System.currentTimeMillis()
                String(WhisperNative.transcribe(
                    handle, samples, language, THREADS, PROMPTS[language] ?: "", BEAM), Charsets.UTF_8)
                    .trim().also {
                        android.util.Log.d("WP81Whisper", "${samples.size / 16}ms audio, " +
                            "${System.currentTimeMillis() - began}ms to transcribe, ${it.length} chars")
                    }
            } else null
        } catch (e: Throwable) {
            null
        }
        main.post {
            scheduleRelease()
            onStatus(null)
            when {
                text == null -> listener?.onStopped("the whisper model could not be loaded")
                text.isEmpty() || text.matches(NOISE) -> listener?.onStopped(null)
                else -> {
                    listener?.onFinal(text)
                    listener?.onStopped(null)
                }
            }
        }
    }

    /** On the worker thread only. */
    private fun ensureModel(): Boolean {
        releaser.removeCallbacks(release)
        if (handle != 0L && loadedPath == model.absolutePath) return true
        if (handle != 0L) WhisperNative.free(handle)
        handle = if (model.exists()) WhisperNative.load(model.absolutePath) else 0L
        loadedPath = model.absolutePath
        return handle != 0L
    }

    private companion object {
        /** Gives the model's memory back after a couple of idle minutes. */
        val releaser = Handler(Looper.getMainLooper())
        val release = Runnable {
            worker.execute {
                if (handle != 0L) WhisperNative.free(handle)
                handle = 0L
                loadedPath = null
            }
        }

        fun scheduleRelease() {
            releaser.removeCallbacks(release)
            releaser.postDelayed(release, 120_000L)
        }

        /** Candidates kept while decoding; 1 would be greedy. */
        const val BEAM = 5

        /**
         * Starting hints. Azerbaijani's shares most of its spelling with Turkish, and Whisper
         * drifts toward e for ə and i for ı without a sentence showing it the alphabet.
         */
        val PROMPTS = mapOf(
            "az" to "Salam, necəsən? Bu gün hava çox gözəldir. Mən Azərbaycan dilində " +
                "danışıram, ağıllı və şən insanlarla görüşürəm."
        )

        const val SAMPLE_RATE = 16_000
        const val CHUNK = SAMPLE_RATE / 10 // 100 ms
        const val MAX_SECONDS = 30 // Whisper's window
        const val CALIBRATE_CHUNKS = 3
        const val MIN_SPEECH_RMS = 500.0
        const val END_SILENCE_CHUNKS = 16 // 1.6 s of quiet ends it
        const val NO_SPEECH_CHUNKS = 60 // 6 s without a word gives up
        val THREADS = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)

        /** What Whisper writes for non-speech: "[Music]", "(silence)" and the like. */
        val NOISE = Regex("""^[\[(*].*[\])*]$""")

        // Shared across instances so switching language does not reload the model.
        @Volatile var handle = 0L
        @Volatile var loadedPath: String? = null
        val worker = Executors.newSingleThreadExecutor { r ->
            Thread(r, "wp81-whisper").apply { isDaemon = true }
        }
    }
}
