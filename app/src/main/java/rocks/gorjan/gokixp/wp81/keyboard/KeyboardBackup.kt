package rocks.gorjan.gokixp.wp81.keyboard

import android.content.Context
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import rocks.gorjan.gokixp.PrefsBackup
import rocks.gorjan.gokixp.wp81.WP81Settings
import rocks.gorjan.gokixp.wp81.keyboard.text.UserDictionary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The keyboard's settings alone, as one JSON file: theme, languages, typing, size, tools,
 * and the words added to the dictionary on purpose.
 *
 * Not the clipboard history. The words picked up from typing only when asked for: they are
 * what was typed, not how the keyboard is set up, so they stay out of a file unless the user
 * chooses to carry them to a new phone or a reinstall.
 * Runs in the `:keyboard` process, which owns the keyboard's preference file.
 */
object KeyboardBackup {

    private const val KIND = "keyboard-settings"
    private const val FORMAT = 1

    /** Entries that are this phone's content rather than settings. */
    private val DEVICE_KEYS = setOf("wp81_kb_clipboard")

    private fun prefs(context: Context) =
        context.getSharedPreferences(WP81Settings.KEYBOARD_PREFS_FILE, Context.MODE_PRIVATE)

    /** The languages with something learned, and the ones switched on that have nothing yet. */
    private fun languages(context: Context): List<String> =
        (UserDictionary.languages(context) +
            KeyboardLanguages.enabled(WP81Settings(context)).map { it.language.ifEmpty { "en" } })
            .distinct()

    /**
     * @param withLearned also write what the keyboard learned from typing.
     *
     * Words added on purpose go in per language under `addedByLanguage`, and all together
     * under `words` as well, which is what a file from before languages were kept apart
     * holds and what an older build still reads.
     */
    fun snapshot(context: Context, withLearned: Boolean = false): String {
        val byLanguage = languages(context).associateWith { UserDictionary.open(context, it) }
        val doc = linkedMapOf<String, Any>(
            "kind" to KIND,
            "format" to FORMAT,
            "created" to System.currentTimeMillis(),
            "prefs" to PrefsBackup.toMap(prefs(context), skip = DEVICE_KEYS),
            "words" to byLanguage.values.flatMap { it.addedWords() }.distinct().sorted(),
            "addedByLanguage" to byLanguage.mapValues { it.value.addedWords() }
        )
        if (withLearned) doc["learned"] = byLanguage.mapValues { it.value.exportLearned() }
        return GsonBuilder().setPrettyPrinting().create().toJson(doc)
    }

    /** Puts the file's settings in place of the current ones. Throws on a file that is not one. */
    fun apply(context: Context, json: String) {
        val doc = Gson().fromJson(json, Map::class.java) as? Map<*, *>
            ?: throw IllegalArgumentException("not a settings file")
        require(doc["kind"] == KIND) { "not a keyboard settings file" }
        val parsed = doc["prefs"] as? Map<*, *> ?: throw IllegalArgumentException("no settings in it")
        PrefsBackup.restore(prefs(context), parsed, keep = DEVICE_KEYS)

        val byLanguage = doc["addedByLanguage"] as? Map<*, *>
        if (byLanguage != null) {
            for ((language, words) in byLanguage) {
                val dictionary = UserDictionary.open(context, language as? String ?: continue)
                (words as? List<*>)?.filterIsInstance<String>()?.forEach { dictionary.addWord(it) }
            }
        } else {
            // A file from before: one list for every language, shared out by alphabet.
            val words = (doc["words"] as? List<*>)?.filterIsInstance<String>().orEmpty()
            for (language in languages(context)) {
                val dictionary = UserDictionary.open(context, language)
                words.filter { UserDictionary.fits(it, language) }.forEach { dictionary.addWord(it) }
            }
        }
        (doc["learned"] as? Map<*, *>)?.forEach { (language, learned) ->
            val code = language as? String ?: return@forEach
            (learned as? Map<*, *>)?.let { UserDictionary.open(context, code).mergeLearned(it) }
        }
        UserDictionary.flushAll()
    }

    fun fileName(): String =
        "keyboard-settings-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"
}
