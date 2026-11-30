package rocks.gorjan.gokixp.wp81

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import rocks.gorjan.gokixp.R
import rocks.gorjan.gokixp.wp81.keyboard.VoiceInput
import rocks.gorjan.gokixp.wp81.keyboard.WhisperModels
import rocks.gorjan.gokixp.wp81.keyboard.WhisperVoiceInput

/**
 * Hold search: say a question, and it goes to the first AI app switched on in search settings.
 *
 * Transcribed on the phone with the keyboard's Whisper model, in the keyboard's current
 * language (English, Azerbaijani or Russian).
 */
@SuppressLint("ViewConstructor")
class WP81VoiceAsk(context: Context, private var palette: WP81Palette) : FrameLayout(context) {

    private val title = TextView(context)
    private val status = TextView(context)
    private var engine: VoiceInput? = null

    init {
        visibility = GONE
        isClickable = true
        setOnClickListener { cancel() }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(28))
        }
        title.textSize = 30f
        title.typeface = ResourcesCompat.getFont(context, R.font.segoeui_light)
        status.textSize = 17f
        status.typeface = ResourcesCompat.getFont(context, R.font.segoeui_regular)
        box.addView(title)
        box.addView(status, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(10) })
        addView(box, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        applyPalette(palette)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun isShowing() = visibility == VISIBLE

    fun start() {
        val assistant = WP81Search.offeredAssistants(context).firstOrNull()
        if (assistant == null) {
            show("ask ai", "no AI app is installed and switched on in settings > search")
            return
        }
        val models = WhisperModels(context)
        val size = WhisperModels.Size.of(WP81Settings(context).getWP81KeyboardWhisperModel())
        if (size == null || !models.isDownloaded(size)) {
            show("ask ai", "download a whisper model first: tap the mic once on the keyboard")
            return
        }
        val language = keyboardLanguage()
        show("ask ${assistant.label.lowercase()}", "listening...")
        val voice = WhisperVoiceInput(models.file(size), language) { s ->
            if (s != null) status.text = s
        }
        engine = voice
        voice.start(object : VoiceInput.Listener {
            override fun onPartial(text: String) {}
            override fun onFinal(text: String) {
                // Tapped away while it was still listening: nothing is sent.
                if (engine !== voice) return
                status.text = text
                WP81Search.ask(context, assistant, text)
                postDelayed({ hide() }, 600)
            }
            override fun onStopped(error: String?) {
                if (error != null) status.text = error
                else if (status.text == "listening..." || status.text == "transcribing...") hide()
            }
        })
    }

    private fun keyboardLanguage(): String {
        val code = try {
            val imm = context.getSystemService(InputMethodManager::class.java)
            val subtype = imm?.currentInputMethodSubtype
            @Suppress("DEPRECATION")
            (subtype?.languageTag?.ifEmpty { subtype.locale } ?: "")
                .substringBefore('-').substringBefore('_').lowercase()
        } catch (e: Exception) {
            ""
        }
        return if (code in WhisperModels.LANGUAGES) code else "en"
    }

    fun cancel() {
        engine?.stop()
        engine = null
        hide()
    }

    private fun show(head: String, line: String) {
        title.text = head
        status.text = line
        visibility = VISIBLE
    }

    private fun hide() {
        visibility = GONE
    }

    fun applyPalette(p: WP81Palette) {
        palette = p
        setBackgroundColor((p.background and 0x00FFFFFF) or (0xCC shl 24))
        getChildAt(0)?.setBackgroundColor(p.accent)
        title.setTextColor(p.onAccent())
        status.setTextColor(p.onAccent())
    }
}
