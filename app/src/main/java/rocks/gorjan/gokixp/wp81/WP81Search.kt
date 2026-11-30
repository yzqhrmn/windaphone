package rocks.gorjan.gokixp.wp81

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.core.content.edit
import rocks.gorjan.gokixp.MainActivity

/**
 * Search settings and actions for the shell's search: which web engine to use, which
 * installed AI apps to offer, and whether web/AI rows come before or after app results.
 */
object WP81Search {

    enum class Engine(val id: String, val label: String, val template: String) {
        GOOGLE("google", "Google", "https://www.google.com/search?q=%s"),
        BING("bing", "Bing", "https://www.bing.com/search?q=%s"),
        DUCKDUCKGO("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
        BRAVE("brave", "Brave", "https://search.brave.com/search?q=%s"),
        ECOSIA("ecosia", "Ecosia", "https://www.ecosia.org/search?q=%s"),
        STARTPAGE("startpage", "Startpage", "https://www.startpage.com/do/search?q=%s"),
        YANDEX("yandex", "Yandex", "https://yandex.com/search/?text=%s"),
        CUSTOM("custom", "Custom", "");
    }

    /**
     * An AI assistant app. [webTemplate] is used when the app is not installed or will not
     * take shared text; those sites read the query from the URL and submit it themselves.
     */
    enum class Assistant(
        val id: String,
        val label: String,
        val packages: List<String>,
        val webTemplate: String?
    ) {
        CHATGPT("chatgpt", "ChatGPT", listOf("com.openai.chatgpt"), "https://chatgpt.com/?q=%s"),
        CLAUDE("claude", "Claude", listOf("com.anthropic.claude"), "https://claude.ai/new?q=%s"),
        GEMINI("gemini", "Gemini", listOf("com.google.android.apps.bard"), null),
        COPILOT("copilot", "Copilot", listOf("com.microsoft.copilot"), "https://copilot.microsoft.com/?q=%s"),
        PERPLEXITY("perplexity", "Perplexity", listOf("ai.perplexity.app.android"), "https://www.perplexity.ai/search?q=%s"),
        GROK("grok", "Grok", listOf("ai.x.grok"), "https://grok.com/?q=%s"),
        DEEPSEEK("deepseek", "DeepSeek", listOf("com.deepseek.chat"), null),
    }

    private const val KEY_ENGINE = "wp81_search_engine"
    private const val KEY_CUSTOM = "wp81_search_custom_url"
    private const val KEY_WEB_FIRST = "wp81_search_web_first"
    private const val KEY_AI_PREFIX = "wp81_search_ai_"
    private const val KEY_AI_ENABLED = "wp81_search_ai_enabled"

    private fun prefs(context: Context) =
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)

    fun engine(context: Context): Engine {
        val id = prefs(context).getString(KEY_ENGINE, Engine.GOOGLE.id)
        return Engine.entries.firstOrNull { it.id == id } ?: Engine.GOOGLE
    }

    fun setEngine(context: Context, engine: Engine) =
        prefs(context).edit { putString(KEY_ENGINE, engine.id) }

    fun customUrl(context: Context): String =
        prefs(context).getString(KEY_CUSTOM, "").orEmpty()

    fun setCustomUrl(context: Context, url: String) =
        prefs(context).edit { putString(KEY_CUSTOM, url.trim()) }

    fun webFirst(context: Context): Boolean = prefs(context).getBoolean(KEY_WEB_FIRST, false)

    fun setWebFirst(context: Context, on: Boolean) =
        prefs(context).edit { putBoolean(KEY_WEB_FIRST, on) }

    fun aiEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_AI_ENABLED, true)

    fun setAiEnabled(context: Context, on: Boolean) =
        prefs(context).edit { putBoolean(KEY_AI_ENABLED, on) }

    fun assistantShown(context: Context, a: Assistant): Boolean =
        prefs(context).getBoolean(KEY_AI_PREFIX + a.id, true)

    fun setAssistantShown(context: Context, a: Assistant, on: Boolean) =
        prefs(context).edit { putBoolean(KEY_AI_PREFIX + a.id, on) }

    /** The installed package for [a], or null. */
    fun installedPackage(context: Context, a: Assistant): String? =
        a.packages.firstOrNull { pkg ->
            try {
                context.packageManager.getPackageInfo(pkg, 0); true
            } catch (e: Exception) {
                false
            }
        }

    /** Assistants that are installed and switched on, in display order. */
    fun offeredAssistants(context: Context): List<Assistant> {
        if (!aiEnabled(context)) return emptyList()
        return Assistant.entries.filter {
            assistantShown(context, it) && installedPackage(context, it) != null
        }
    }

    /** The URL the chosen engine would open for [query]. */
    fun webUrl(context: Context, query: String): String {
        val engine = engine(context)
        var template = if (engine == Engine.CUSTOM) customUrl(context) else engine.template
        if (template.isBlank()) template = Engine.GOOGLE.template
        if (!template.contains("%s")) template += "%s"
        if (!template.startsWith("http://") && !template.startsWith("https://")) {
            template = "https://$template"
        }
        return template.replace("%s", Uri.encode(query))
    }

    /** Opens the chosen engine's results for [query]. */
    fun searchWeb(context: Context, query: String) {
        val term = query.trim()
        if (term.isEmpty()) return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl(context, term))).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            Log.e("WP81Search", "No browser for web search", e)
            Toast.makeText(context, "No browser to search with", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Hands [query] to an AI app. Tries a text share into that app (most open a new chat
     * with the text filled in), then its website, then just opens the app with the query
     * on the clipboard.
     */
    fun ask(context: Context, a: Assistant, query: String) {
        val term = query.trim()
        val pkg = installedPackage(context, a)
        if (pkg != null && term.isNotEmpty()) {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, term)
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (share.resolveActivity(context.packageManager) != null) {
                try {
                    context.startActivity(share); return
                } catch (e: Exception) {
                    Log.w("WP81Search", "${a.label} refused the share: ${e.message}")
                }
            }
        }
        val web = a.webTemplate
        if (web != null && term.isNotEmpty() && pkg == null) {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(web.replace("%s", Uri.encode(term))))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return
            } catch (_: Exception) {
            }
        }
        val launch = pkg?.let { context.packageManager.getLaunchIntentForPackage(it) }
        if (launch != null) {
            if (term.isNotEmpty()) {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("question", term))
                Toast.makeText(context, "Question copied - paste it into ${a.label}", Toast.LENGTH_SHORT).show()
            }
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            Toast.makeText(context, "${a.label} is not installed", Toast.LENGTH_SHORT).show()
        }
    }
}
