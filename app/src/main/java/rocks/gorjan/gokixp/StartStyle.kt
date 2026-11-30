package rocks.gorjan.gokixp

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import rocks.gorjan.gokixp.wp81.CUSTOM_ICONS_KEY
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The look of the Start screen, as one file that can be saved and loaded on its own.
 *
 * Narrower than [SettingsBackup] on purpose: that carries everything the phone remembers,
 * this carries only what Start looks like - the tiles and where they sit, their sizes and
 * colours, the accent, light or dark, the background and the icons picked by hand. Loading
 * one leaves the keyboard, the alarms, the messages and every app's own settings alone, so
 * it is something to swap between rather than something to fall back on.
 *
 * The background and hand-picked icons are files, not preferences, so they travel inside
 * the document as base64. Without them a style would arrive as the right tiles on a blank
 * wall with broken icons.
 */
object StartStyle {

    private const val TAG = "StartStyle"
    private const val FORMAT = 1
    private const val KIND = "start-style"

    private const val KEY_KIND = "kind"
    private const val KEY_FORMAT = "format"
    private const val KEY_CREATED = "created"
    private const val KEY_PREFS = "prefs"
    private const val KEY_FILES = "files"

    /** The picked Start background. See MainActivity.WP81_BACKGROUND_FILE. */
    private const val BACKGROUND_FILE = "wp81_start_background.img"

    /** Exact keys of the launcher's file that are part of Start's look. */
    private val STYLE_KEYS = setOf(
        "desktop_icons",
        CUSTOM_ICONS_KEY,
        "wp81_accent",
        "wp81_accent_nav_bar",
        "wp81_background_dark",
        "wp81_columns",
        "wp81_hidden_tiles",
        "wp81_hide_tile_colors",
        "wp81_dim_all_tiles",
        "wp81_dim_amount",
        "wp81_icon_pack",
        "wp81_icon_pack_tiles",
        "wp81_custom_icons_split",
        "wp81_stylize_icons",
        "wp81_stylize_excluded",
        "wp81_tile_colors",
        "wp81_tile_no_picture",
        "wp81_tile_counts",
        "wp81_builtin_tiles",
        "wp81_builtin_tiles_landscape",
        "wp81_nav_bar_size",
        "wp81_nav_bar_thin"
    )

    /** Key families: every Start background setting, whatever gets added next. */
    private val STYLE_PREFIXES = listOf("wp81_start_background")

    private fun isStyleKey(key: String) =
        key in STYLE_KEYS || STYLE_PREFIXES.any { key.startsWith(it) }

    fun fileName(): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return "windows-phone-start-style-$stamp.json"
    }

    /** Start's look as it is right now. */
    fun snapshot(context: Context): String {
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val skip = prefs.all.keys.filterNot { isStyleKey(it) }.toSet()
        val values = PrefsBackup.toMap(prefs, skip)

        val files = linkedMapOf<String, String>()
        for (file in styleFiles(context)) {
            val relative = file.relativeTo(context.filesDir).path
            files[relative] = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        }

        val document = linkedMapOf<String, Any?>(
            KEY_KIND to KIND,
            KEY_FORMAT to FORMAT,
            KEY_CREATED to System.currentTimeMillis(),
            KEY_PREFS to values,
            KEY_FILES to files
        )
        Log.i(TAG, "Saved Start style: ${values.size - 1} settings, ${files.size} files")
        return GsonBuilder().setPrettyPrinting().create().toJson(document)
    }

    /**
     * Puts a saved style on Start.
     *
     * Start's own settings are replaced as a set - a key this phone has that the file does
     * not is removed, so a style without a custom background really has none - and nothing
     * outside that set is touched. Throws on a file that is not a style, before anything
     * has been written.
     */
    fun apply(context: Context, json: String) {
        val document = try {
            Gson().fromJson(json, Map::class.java) as? Map<*, *>
        } catch (e: Exception) {
            null
        } ?: throw IllegalArgumentException("That file is not a Start style")
        if (document[KEY_KIND] != KIND) {
            throw IllegalArgumentException("That file is not a Start style")
        }
        val values = document[KEY_PREFS] as? Map<*, *>
            ?: throw IllegalArgumentException("That Start style is empty")
        val files = document[KEY_FILES] as? Map<*, *> ?: emptyMap<String, String>()

        // Files first, so the preferences never point at an icon that is not there yet.
        val filesDir = context.filesDir.canonicalFile
        for ((rawPath, rawData) in files) {
            val path = rawPath as? String ?: continue
            val data = rawData as? String ?: continue
            val target = File(filesDir, path).canonicalFile
            // Only the two places a style keeps files: a path from a file somebody was
            // handed is otherwise a write anywhere in this app's storage.
            val allowed = target.parentFile == filesDir && target.name == BACKGROUND_FILE ||
                target.parentFile == File(filesDir, MainActivity.IMPORTED_ICONS_DIR).canonicalFile
            if (!allowed) {
                Log.w(TAG, "Skipping a style file with a suspect path: $path")
                continue
            }
            try {
                target.parentFile?.mkdirs()
                target.writeBytes(Base64.decode(data, Base64.DEFAULT))
            } catch (e: Exception) {
                Log.w(TAG, "Could not write $path from the style", e)
            }
        }

        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        PrefsBackup.replaceWhere(prefs, values) { isStyleKey(it) }

        // A style without a background of its own must not leave this phone's picture
        // pointing at a file that is still here from before.
        val background = prefs.getString("wp81_start_background", null)
        if (background != null && background.startsWith("file:")) {
            val path = Uri.parse(background).path
            val local = File(filesDir, BACKGROUND_FILE)
            if (path != null && File(path).canonicalFile == local.canonicalFile && !local.exists()) {
                prefs.edit().remove("wp81_start_background").apply()
            }
        }
        Log.i(TAG, "Applied a Start style")
    }

    /** The files Start's look depends on: the picked background and hand-picked icons. */
    private fun styleFiles(context: Context): List<File> {
        val out = mutableListOf<File>()
        File(context.filesDir, BACKGROUND_FILE).takeIf { it.length() > 0 }?.let { out += it }
        File(context.filesDir, MainActivity.IMPORTED_ICONS_DIR)
            .listFiles { file -> file.isFile }
            ?.sortedBy { it.name }
            ?.let { out += it }
        return out
    }
}
