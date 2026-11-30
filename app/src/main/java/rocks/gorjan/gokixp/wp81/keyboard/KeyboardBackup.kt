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
 * Not the clipboard history, and not the words merely picked up from typing - those are what
 * was typed, not how the keyboard is set up, and do not belong in a file that gets shared.
 * Runs in the `:keyboard` process, which owns the keyboard's preference file.
 */
object KeyboardBackup {

    private const val KIND = "keyboard-settings"
    private const val FORMAT = 1

    /** Entries that are this phone's content rather than settings. */
    private val DEVICE_KEYS = setOf("wp81_kb_clipboard")

    private fun prefs(context: Context) =
        context.getSharedPreferences(WP81Settings.KEYBOARD_PREFS_FILE, Context.MODE_PRIVATE)

    fun snapshot(context: Context): String {
        val doc = linkedMapOf(
            "kind" to KIND,
            "format" to FORMAT,
            "created" to System.currentTimeMillis(),
            "prefs" to PrefsBackup.toMap(prefs(context), skip = DEVICE_KEYS),
            "words" to UserDictionary.open(context).addedWords()
        )
        return GsonBuilder().setPrettyPrinting().create().toJson(doc)
    }

    /** Puts the file's settings in place of the current ones. Throws on a file that is not one. */
    fun apply(context: Context, json: String) {
        val doc = Gson().fromJson(json, Map::class.java) as? Map<*, *>
            ?: throw IllegalArgumentException("not a settings file")
        require(doc["kind"] == KIND) { "not a keyboard settings file" }
        val parsed = doc["prefs"] as? Map<*, *> ?: throw IllegalArgumentException("no settings in it")
        PrefsBackup.restore(prefs(context), parsed, keep = DEVICE_KEYS)
        val dictionary = UserDictionary.open(context)
        (doc["words"] as? List<*>)?.filterIsInstance<String>()?.forEach { dictionary.addWord(it) }
        dictionary.flush()
    }

    fun fileName(): String =
        "keyboard-settings-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"
}
