package rocks.gorjan.gokixp.wp81

import android.app.ActivityManager
import android.content.Context
import android.content.Intent

/**
 * Which apps were on screen, most recent first, as the accessibility service saw them.
 *
 * Feeds the task switcher (hold Start), "previous app" (double-tap back) and closing the app
 * on screen (hold back). Only apps with a launcher entry are kept, so system overlays, the
 * keyboard and this launcher never show up in it.
 */
object AppHistory {
    private const val PREFS = "wp81_app_history"
    private const val KEY = "recent"
    private const val MAX = 20

    private val recent = ArrayList<String>()
    private var loaded = false
    private val launchable = HashMap<String, Boolean>()

    /** The app on screen now, or null when it is the launcher or something unlisted. */
    @Volatile
    var current: String? = null
        private set

    private fun load(context: Context) {
        if (loaded) return
        loaded = true
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?.split(",")?.filter { it.isNotBlank() }?.let { recent.addAll(it) }
    }

    private fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, recent.joinToString(",")).apply()
    }

    private fun isLaunchable(context: Context, pkg: String): Boolean =
        launchable.getOrPut(pkg) { context.packageManager.getLaunchIntentForPackage(pkg) != null }

    /** Told by the accessibility service whenever a window comes to the front. */
    @Synchronized
    fun noteForeground(context: Context, pkg: String) {
        load(context)
        if (pkg == context.packageName) { current = null; return }
        if (pkg == "com.android.systemui" || !isLaunchable(context, pkg)) return
        current = pkg
        recent.remove(pkg)
        recent.add(0, pkg)
        while (recent.size > MAX) recent.removeAt(recent.size - 1)
        save(context)
    }

    @Synchronized
    fun list(context: Context): List<String> {
        load(context)
        return recent.filter { isLaunchable(context, it) }
    }

    /** The app before the one on screen; from the launcher, the last one used. */
    @Synchronized
    fun previous(context: Context): String? {
        load(context)
        return recent.firstOrNull { it != current }
    }

    @Synchronized
    fun remove(context: Context, pkg: String) {
        load(context)
        recent.remove(pkg)
        if (current == pkg) current = null
        save(context)
    }

    fun launch(context: Context, pkg: String) {
        context.packageManager.getLaunchIntentForPackage(pkg)?.let {
            context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /**
     * Drops an app from the list, and asks Android to end it. Android 14 and later only let an
     * app end its own processes, so on those this only tidies the list; a real force-stop
     * needs system privileges.
     */
    fun close(context: Context, pkg: String) {
        try {
            context.getSystemService(ActivityManager::class.java)?.killBackgroundProcesses(pkg)
        } catch (e: Exception) {
            // Nothing to do about an app that will not go.
        }
        remove(context, pkg)
    }
}
