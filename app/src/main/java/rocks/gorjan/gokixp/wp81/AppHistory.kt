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

    /**
     * The recent apps, newest first.
     *
     * Only the accessibility service can watch apps come to the front, and Android turns it
     * off without asking - Samsung does on every update of this app. With it off and usage
     * access granted, the list comes from Android's own record of what was used instead, so
     * holding Start still shows something.
     */
    @Synchronized
    fun list(context: Context): List<String> {
        load(context)
        val watched = recent.filter { isLaunchable(context, it) }
        if (rocks.gorjan.gokixp.LockScreenAccessibilityService.isServiceEnabled()) return watched
        val used = fromUsage(context)
        return (used + watched).distinct().take(MAX)
    }

    /** What Android says was used in the last day, newest first. Empty without usage access. */
    private fun fromUsage(context: Context): List<String> {
        if (!rocks.gorjan.gokixp.apps.battery.AppDrain.granted(context)) return emptyList()
        val usage = context.getSystemService(android.app.usage.UsageStatsManager::class.java)
            ?: return emptyList()
        val now = System.currentTimeMillis()
        return try {
            usage.queryUsageStats(android.app.usage.UsageStatsManager.INTERVAL_DAILY, now - DAY_MS, now)
                .filter { it.lastTimeUsed > now - DAY_MS && it.totalTimeInForeground > 0 }
                .sortedByDescending { it.lastTimeUsed }
                .map { it.packageName }
                .filter {
                    it != context.packageName && it != "com.android.systemui" &&
                        isLaunchable(context, it)
                }
                .distinct()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private const val DAY_MS = 24L * 60 * 60 * 1000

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
        AppSnapshots.remove(pkg)
    }
}
