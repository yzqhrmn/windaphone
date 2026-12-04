package rocks.gorjan.gokixp.wp81

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import rocks.gorjan.gokixp.MainActivity
import rocks.gorjan.gokixp.apps.alarms.AlarmStore
import rocks.gorjan.gokixp.apps.notepad.Note
import java.text.DateFormat
import java.util.Date

/**
 * The rest of the phone, searched from the app list's box.
 *
 * Every source is read here, off the main thread, and answers with a few hits at most:
 * the box is for getting somewhere, and each app has its own search for going through
 * everything it holds. A source the launcher has not been allowed to read is skipped
 * rather than asked for - a permission dialog in the middle of typing a word is not
 * something anybody wants.
 */
object PhoneSearch {

    /** The sections, in the order they are listed under the apps. */
    enum class Kind(val title: String) {
        SETTINGS("settings"),
        PEOPLE("people"),
        MESSAGES("messages"),
        EVENTS("calendar"),
        NOTES("notes"),
        ALARMS("alarms"),
        MUSIC("music"),
        FILES("files"),
    }

    /** Where a hit goes when it is tapped. The host does the opening. */
    sealed class Target {
        data class Contact(val id: Long, val name: String) : Target()
        data class Thread(val address: String) : Target()
        data class FileAt(val path: String?, val uri: Uri, val mime: String?) : Target()
        data class SystemSetting(val action: String) : Target()
        data class LauncherSetting(val text: String) : Target()
        data class Event(val eventId: Long, val begin: Long, val end: Long) : Target()
        data class NoteAt(val id: String) : Target()
        data class AlarmAt(val id: Long) : Target()
        data class Song(val id: Long) : Target()
    }

    data class Hit(val kind: Kind, val title: String, val detail: String, val target: Target)

    /** A line of the launcher's own settings, gathered on the main thread. */
    data class LauncherRow(val text: String, val page: String)

    private const val PER_SOURCE = 4
    private const val TAG = "PhoneSearch"

    /** Everything that answers [query]. Blocking: call it off the main thread. */
    fun search(context: Context, query: String, launcher: List<LauncherRow>): List<Hit> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val hits = mutableListOf<Hit>()
        fun guarded(source: () -> List<Hit>) {
            try {
                hits += source()
            } catch (e: Exception) {
                Log.w(TAG, "A source failed", e)
            }
        }
        guarded { settings(q, launcher) }
        guarded { people(context, q) }
        guarded { messages(context, q) }
        guarded { events(context, q) }
        guarded { notes(context, q) }
        guarded { alarms(context, q) }
        guarded { music(context, q) }
        guarded { files(context, q) }
        return hits
    }

    private fun allowed(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun like(q: String) = "%" + q.replace("\\", "\\\\")
        .replace("%", "\\%").replace("_", "\\_") + "%"

    /** Better hits first: a word that starts with the query beats one merely holding it. */
    private fun score(text: String, q: String): Int {
        val t = text.lowercase()
        val n = q.lowercase()
        return when {
            t.startsWith(n) -> 0
            t.split(' ', '-', '_', '.', ',').any { it.startsWith(n) } -> 1
            t.contains(n) -> 2
            else -> 3
        }
    }

    // ---------------------------------------------------------------- settings

    private class SystemEntry(val label: String, val words: String, val action: String)

    /** The phone's own settings screens worth jumping straight to. */
    private val systemEntries = listOf(
        SystemEntry("wi-fi", "wifi wireless network internet", Settings.ACTION_WIFI_SETTINGS),
        SystemEntry("bluetooth", "pair headphones", Settings.ACTION_BLUETOOTH_SETTINGS),
        SystemEntry("mobile data", "cellular sim network roaming apn", Settings.ACTION_DATA_ROAMING_SETTINGS),
        SystemEntry("airplane mode", "flight mode aeroplane", Settings.ACTION_AIRPLANE_MODE_SETTINGS),
        SystemEntry("hotspot & tethering", "internet sharing tether", "android.settings.TETHER_SETTINGS"),
        SystemEntry("vpn", "private network", Settings.ACTION_VPN_SETTINGS),
        SystemEntry("nfc", "tap pay contactless", Settings.ACTION_NFC_SETTINGS),
        SystemEntry("display", "screen brightness dark mode font size", Settings.ACTION_DISPLAY_SETTINGS),
        SystemEntry("sound & vibration", "volume ringtone notification sound", Settings.ACTION_SOUND_SETTINGS),
        SystemEntry("do not disturb", "quiet hours silent", Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS),
        SystemEntry("notifications", "alerts", "android.settings.NOTIFICATION_SETTINGS"),
        SystemEntry("battery", "power saver", Settings.ACTION_BATTERY_SAVER_SETTINGS),
        SystemEntry("storage", "space disk free", Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
        SystemEntry("apps", "applications installed uninstall", Settings.ACTION_APPLICATION_SETTINGS),
        SystemEntry("default apps", "browser launcher sms phone", Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        SystemEntry("location", "gps", Settings.ACTION_LOCATION_SOURCE_SETTINGS),
        SystemEntry("security", "lock screen fingerprint face unlock pin password", Settings.ACTION_SECURITY_SETTINGS),
        SystemEntry("privacy", "permissions", Settings.ACTION_PRIVACY_SETTINGS),
        SystemEntry("accounts", "sync google email", Settings.ACTION_SYNC_SETTINGS),
        SystemEntry("accessibility", "talkback magnify", Settings.ACTION_ACCESSIBILITY_SETTINGS),
        SystemEntry("language & input", "keyboard locale", Settings.ACTION_LOCALE_SETTINGS),
        SystemEntry("keyboards", "input method ime", Settings.ACTION_INPUT_METHOD_SETTINGS),
        SystemEntry("date & time", "clock time zone", Settings.ACTION_DATE_SETTINGS),
        SystemEntry("developer options", "usb debugging adb", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        SystemEntry("about phone", "device info model android version", Settings.ACTION_DEVICE_INFO_SETTINGS),
        SystemEntry("cast", "screen mirroring chromecast", Settings.ACTION_CAST_SETTINGS),
        SystemEntry("usage access", "screen time", Settings.ACTION_USAGE_ACCESS_SETTINGS),
        SystemEntry("system settings", "android settings", Settings.ACTION_SETTINGS),
    )

    private fun settings(q: String, launcher: List<LauncherRow>): List<Hit> {
        val n = q.lowercase()
        val system = systemEntries
            .filter { it.label.contains(n) || it.words.split(' ').any { w -> w.startsWith(n) } }
            .sortedBy { score(it.label, q) }
            .map { Hit(Kind.SETTINGS, it.label, "phone settings", Target.SystemSetting(it.action)) }
        val own = launcher
            .filter { it.text.lowercase().contains(n) }
            .sortedBy { score(it.text, q) }
            .map { Hit(Kind.SETTINGS, it.text, "launcher · ${it.page}", Target.LauncherSetting(it.text)) }
        return (system.take(3) + own).take(PER_SOURCE + 1)
    }

    // ---------------------------------------------------------------- people

    private fun people(context: Context, q: String): List<Hit> {
        if (!allowed(context, Manifest.permission.READ_CONTACTS)) return emptyList()
        val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(q))
        val hits = mutableListOf<Hit>()
        context.contentResolver.query(
            uri,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
            null, null, null
        )?.use { c ->
            while (c.moveToNext() && hits.size < 20) {
                val name = c.getString(1) ?: continue
                hits += Hit(Kind.PEOPLE, name, "", Target.Contact(c.getLong(0), name))
            }
        }
        return hits.sortedBy { score(it.title, q) }.take(PER_SOURCE)
    }

    // ---------------------------------------------------------------- messages

    private fun messages(context: Context, q: String): List<Hit> {
        if (!allowed(context, Manifest.permission.READ_SMS)) return emptyList()
        val found = mutableListOf<Pair<String, String>>()
        context.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.BODY} LIKE ? ESCAPE '\\'",
            arrayOf(like(q)),
            "${Telephony.Sms.DATE} DESC"
        )?.use { c ->
            while (c.moveToNext() && found.size < PER_SOURCE) {
                val address = c.getString(0) ?: continue
                val body = c.getString(1) ?: continue
                found += address to body
            }
        }
        if (found.isEmpty()) return emptyList()
        val names = try {
            PeopleStore.nameNumbers(context, found.map { it.first })
        } catch (e: Exception) {
            emptyMap()
        }
        return found.map { (address, body) ->
            Hit(Kind.MESSAGES, names[address]?.name ?: address, snippet(body, q),
                Target.Thread(address))
        }
    }

    /** The part of a long message around the words looked for, on one line. */
    private fun snippet(text: String, q: String): String {
        val flat = text.replace('\n', ' ')
        val at = flat.lowercase().indexOf(q.lowercase())
        if (at <= 24) return flat
        return "…" + flat.substring(at - 20)
    }

    // ---------------------------------------------------------------- calendar

    private fun events(context: Context, q: String): List<Hit> {
        if (!allowed(context, Manifest.permission.READ_CALENDAR)) return emptyList()
        val now = System.currentTimeMillis()
        val day = 24L * 60 * 60 * 1000
        val uri = CalendarContract.Instances.CONTENT_SEARCH_URI.buildUpon()
            .appendPath((now - 30 * day).toString())
            .appendPath((now + 366 * day).toString())
            .appendPath(q)
            .build()
        val found = mutableListOf<Hit>()
        context.contentResolver.query(
            uri,
            arrayOf(
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY
            ),
            null, null, "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { c ->
            val upcoming = mutableListOf<Hit>()
            val past = mutableListOf<Hit>()
            val seen = mutableSetOf<Long>()
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val title = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                val begin = c.getLong(2)
                val end = c.getLong(3)
                val allDay = c.getInt(4) == 1
                if (end >= now) {
                    // One sitting of a weekly meeting is enough to find it.
                    if (!seen.add(id)) continue
                    upcoming += Hit(Kind.EVENTS, title, whenText(begin, allDay),
                        Target.Event(id, begin, end))
                } else {
                    past += Hit(Kind.EVENTS, title, whenText(begin, allDay),
                        Target.Event(id, begin, end))
                }
                if (upcoming.size >= PER_SOURCE) break
            }
            found += upcoming
            found += past.asReversed().filter { h -> found.none { it.target == h.target } }
        }
        return found.take(PER_SOURCE)
    }

    private fun whenText(at: Long, allDay: Boolean): String {
        val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))
        return if (allDay) date
        else date + " " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
    }

    // ---------------------------------------------------------------- notes

    private fun notes(context: Context, q: String): List<Hit> {
        val json = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            .getString("notepad_notes", null) ?: return emptyList()
        val type = object : TypeToken<List<Note>>() {}.type
        val all: List<Note> = Gson().fromJson(json, type) ?: return emptyList()
        val n = q.lowercase()
        return all.filter {
            it.title.lowercase().contains(n) || it.content.lowercase().contains(n)
        }.sortedBy { if (it.title.lowercase().contains(n)) score(it.title, q) else 3 }
            .take(PER_SOURCE)
            .map { note ->
                val title = note.title.ifBlank { note.content.lineSequence().firstOrNull().orEmpty() }
                    .ifBlank { "note" }
                val detail = if (note.content.lowercase().contains(n)) snippet(note.content, q)
                else note.content.replace('\n', ' ')
                Hit(Kind.NOTES, title, detail, Target.NoteAt(note.id))
            }
    }

    // ---------------------------------------------------------------- alarms

    private fun alarms(context: Context, q: String): List<Hit> {
        val n = q.lowercase()
        return AlarmStore.all(context).mapNotNull { alarm ->
            val time = "%d:%02d".format(alarm.hour, alarm.minute)
            val name = alarm.name.ifBlank { "alarm" }
            if (!name.lowercase().contains(n) && !time.startsWith(n)) return@mapNotNull null
            val state = if (alarm.enabled) alarm.repeatText() else "off"
            Hit(Kind.ALARMS, "$time  $name", state, Target.AlarmAt(alarm.id))
        }.take(PER_SOURCE)
    }

    // ---------------------------------------------------------------- music

    private fun music(context: Context, q: String): List<Hit> {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (!allowed(context, permission)) return emptyList()
        val pattern = like(q)
        val hits = mutableListOf<Hit>()
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM
            ),
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND (" +
                "${MediaStore.Audio.Media.TITLE} LIKE ? ESCAPE '\\' OR " +
                "${MediaStore.Audio.Media.ARTIST} LIKE ? ESCAPE '\\' OR " +
                "${MediaStore.Audio.Media.ALBUM} LIKE ? ESCAPE '\\')",
            arrayOf(pattern, pattern, pattern),
            "${MediaStore.Audio.Media.TITLE} ASC"
        )?.use { c ->
            while (c.moveToNext() && hits.size < 30) {
                val title = c.getString(1) ?: continue
                val artist = c.getString(2)?.takeUnless { it == "<unknown>" }.orEmpty()
                val album = c.getString(3).orEmpty()
                hits += Hit(Kind.MUSIC, title,
                    listOf(artist, album).filter { it.isNotBlank() }.joinToString(" · "),
                    Target.Song(c.getLong(0)))
            }
        }
        return hits.sortedBy { minOf(score(it.title, q), score(it.detail, q) + 1) }.take(PER_SOURCE)
    }

    // ---------------------------------------------------------------- files

    private fun files(context: Context, q: String): List<Hit> {
        val everything = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            android.os.Environment.isExternalStorageManager()
        val media = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            allowed(context, Manifest.permission.READ_MEDIA_IMAGES) ||
                allowed(context, Manifest.permission.READ_MEDIA_VIDEO)
        else allowed(context, Manifest.permission.READ_EXTERNAL_STORAGE)
        if (!everything && !media) return emptyList()
        val base = MediaStore.Files.getContentUri("external")
        val hits = mutableListOf<Hit>()
        @Suppress("DEPRECATION")
        context.contentResolver.query(
            base,
            arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.DATA,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.DATE_MODIFIED
            ),
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? ESCAPE '\\' AND " +
                "${MediaStore.Files.FileColumns.MIME_TYPE} IS NOT NULL",
            arrayOf(like(q)),
            "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
        )?.use { c ->
            while (c.moveToNext() && hits.size < 20) {
                val name = c.getString(1) ?: continue
                val path = c.getString(2)
                val folder = path?.substringBeforeLast('/', "")?.substringAfterLast('/').orEmpty()
                val uri = Uri.withAppendedPath(base, c.getLong(0).toString())
                val date = DateFormat.getDateInstance(DateFormat.MEDIUM)
                    .format(Date(c.getLong(4) * 1000))
                hits += Hit(Kind.FILES, name,
                    listOf(folder, date).filter { it.isNotBlank() }.joinToString(" · "),
                    Target.FileAt(path, uri, c.getString(3)))
            }
        }
        return hits.sortedBy { score(it.title, q) }.take(PER_SOURCE)
    }
}
