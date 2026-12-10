package rocks.gorjan.gokixp

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import rocks.gorjan.gokixp.wp81.AppHistory
import rocks.gorjan.gokixp.wp81.WP81NavBar
import rocks.gorjan.gokixp.wp81.WP81Palette
import rocks.gorjan.gokixp.wp81.WP81Settings

/**
 * The launcher's accessibility service.
 *
 * Locks the screen and opens the power menu for the shell, notes which app is on screen for
 * the task switcher and "previous app", and draws the Windows keys over other apps.
 */
class LockScreenAccessibilityService : AccessibilityService() {

    companion object {
        private var instance: LockScreenAccessibilityService? = null

        fun lockScreen(): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val result = instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
                Log.d("AccessibilityService", "Lock screen attempt: $result")
                result
            } else {
                Log.w("AccessibilityService", "Lock screen requires Android 9+")
                false
            }
        }

        /** Android's power menu (power off, restart, emergency). */
        fun powerDialog(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG) == true

        fun isServiceEnabled(): Boolean {
            return instance != null
        }

        /**
         * Whether the switch in Android's accessibility settings is on, running or not.
         *
         * The two differ after an update of this app: Samsung keeps the switch on but never
         * starts the service again, and it sits "binding" until the switch is turned off and
         * on. Telling the user it is off then sends them to a switch that already says on.
         */
        fun isSwitchedOn(context: android.content.Context): Boolean {
            val enabled = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val me = android.content.ComponentName(context, LockScreenAccessibilityService::class.java)
            return enabled.split(':').any {
                android.content.ComponentName.unflattenFromString(it) == me
            }
        }

        /** What to tell the user when the service is not running, and why. */
        fun notRunningMessage(context: android.content.Context): String =
            if (isSwitchedOn(context))
                "WindaPhone's accessibility service is switched on, but Android has not " +
                    "started it - Samsung leaves it like this after an update. Turn it off " +
                    "and on again in accessibility settings."
            else
                "Android switched off WindaPhone's accessibility service."

        /** Re-reads the bar's settings (shown, size, style, colours). */
        fun refreshBar() {
            instance?.let { it.main.post { it.rebuildBar(); it.updateBar() } }
        }

        /** Long enough for an app to finish drawing after it comes to the front. */
        private const val SNAPSHOT_SETTLE_MS = 900L

        /** How often a picture is retaken while an app stays in front. */
        private const val SNAPSHOT_EVERY_MS = 4_000L

        /** Kept small: a card is a third of the screen, and these live in memory. */
        private const val SNAPSHOT_WIDTH = 420

        const val ACTION_TASKS = "rocks.gorjan.gokiwp.TASKS"
        const val ACTION_SEARCH = "rocks.gorjan.gokiwp.SEARCH"
        const val ACTION_VOICE_ASK = "rocks.gorjan.gokiwp.VOICE_ASK"
    }

    private val main = Handler(Looper.getMainLooper())
    private var bar: WP81NavBar? = null
    private var barAdded = false
    private var foreground: String? = null
    private var keyboardUp = false
    private var tucked = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.d("AccessibilityService", "LockScreenAccessibilityService connected")
        rebuildBar()
    }

    // ------------------------------------------------------------------ snapshots

    private val snapshotTick = Runnable { takeSnapshot() }

    /** Takes a picture of the app on screen after [delayMs], and every so often after that. */
    private fun scheduleSnapshot(delayMs: Long) {
        main.removeCallbacks(snapshotTick)
        main.postDelayed(snapshotTick, delayMs)
    }

    /**
     * Pictures the app in front for its card in the task switcher. See [AppSnapshots].
     *
     * Repeated while the same app stays in front, so the card shows roughly where it was
     * left rather than where it was opened; never for this launcher, which has no card.
     */
    private fun takeSnapshot() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val pkg = foreground ?: return
        if (pkg == packageName) return
        val power = getSystemService(android.os.PowerManager::class.java)
        if (power?.isInteractive != true) return
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val buffer = result.hardwareBuffer
                        try {
                            // Still the same app: a switch while the picture was being taken
                            // would file the new app's screen under the old one's name.
                            if (foreground == pkg) {
                                val hardware = android.graphics.Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                                if (hardware != null) {
                                    val width = SNAPSHOT_WIDTH
                                    val height = hardware.height * width / hardware.width
                                    val small = android.graphics.Bitmap.createScaledBitmap(hardware, width, height, true)
                                        .copy(android.graphics.Bitmap.Config.RGB_565, false)
                                    hardware.recycle()
                                    if (small != null) rocks.gorjan.gokixp.wp81.AppSnapshots.put(pkg, small)
                                }
                            }
                        } catch (e: Exception) {
                            Log.w("AccessibilityService", "Could not keep a snapshot", e)
                        } finally {
                            buffer.close()
                        }
                        if (foreground == pkg) scheduleSnapshot(SNAPSHOT_EVERY_MS)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (foreground == pkg) scheduleSnapshot(SNAPSHOT_EVERY_MS)
                    }
                })
        } catch (e: Exception) {
            // Not granted the capability - an older grant from before it was asked for.
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        main.removeCallbacks(snapshotTick)
        removeBar()
        instance = null
        Log.d("AccessibilityService", "LockScreenAccessibilityService disconnected")
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = event.packageName?.toString() ?: return
                // A keyboard or the shade reports itself too; only real apps change the front.
                if (pkg == "com.android.systemui" || isKeyboardPackage(pkg)) return
                // The bar's own window reports itself as this package coming to the front;
                // only one of this app's activities really is.
                if (pkg == packageName && event.className?.toString()?.endsWith("Activity") != true) return
                // A pop-up or toast from another app reports itself too; only trust an event
                // from the app whose window is actually on top.
                val top = topApplication()
                if (top != null && top != pkg) {
                    refreshFromWindows()
                    return
                }
                foreground = pkg
                AppHistory.noteForeground(this, pkg)
                scheduleSnapshot(SNAPSHOT_SETTLE_MS)
                tucked = false
                updateBar()
            }
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> refreshFromWindows()
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
                val dy = event.scrollDeltaY
                if (dy > 0) tuck(true) else if (dy < 0) tuck(false)
            }
        }
    }

    override fun onInterrupt() {
        // Required override, but we don't need to handle interruptions
    }

    /** The package of the topmost ordinary app window on the main display, if it can be read. */
    private fun topApplication(): String? = try {
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }
            ?.let { w -> w.root?.packageName?.toString().also { @Suppress("DEPRECATION") w.recycle() } }
    } catch (e: Exception) {
        null
    }

    /** Re-reads what is on top and whether a keyboard is up, and redraws the bar to match. */
    private fun refreshFromWindows() {
        val up = try {
            windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        } catch (e: Exception) {
            false
        }
        val top = topApplication()
        var changed = up != keyboardUp
        keyboardUp = up
        if (top != null && top != foreground && !isKeyboardPackage(top) && top != "com.android.systemui") {
            foreground = top
            changed = true
            scheduleSnapshot(SNAPSHOT_SETTLE_MS)
        }
        if (changed) updateBar()
    }

    private val keyboards: Set<String> by lazy {
        try {
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.inputMethodList?.map { it.packageName }?.toSet() ?: emptySet()
        } catch (e: Exception) {
            emptySet()
        }
    }

    private fun isKeyboardPackage(pkg: String): Boolean = pkg != packageName && pkg in keyboards

    // ------------------------------------------------------------------ the bar

    private fun settings() = WP81Settings(this)

    private fun rebuildBar() {
        removeBar()
        val s = settings()
        val nav = WP81NavBar(this, WP81Palette.from(s))
        // The same bar as the launcher's: same size setting, same keys, same see-through ground.
        nav.applyStyle(s.getWP81NavBarSize(), s.getWP81NavBarThin())
        nav.onBack = { performGlobalAction(GLOBAL_ACTION_BACK) }
        nav.onBackDoubleTap = { AppHistory.previous(this)?.let { AppHistory.launch(this, it) } }
        nav.onBackLongPress = { closeForeground() }
        nav.onStart = { performGlobalAction(GLOBAL_ACTION_HOME) }
        nav.onStartDoubleTap = { lockScreen() }
        nav.onStartLongPress = { openLauncher(ACTION_TASKS) }
        nav.onSearch = { openLauncher(ACTION_SEARCH) }
        nav.onSearchLongPress = { openLauncher(ACTION_VOICE_ASK) }
        bar = nav
    }

    private fun wanted(): Boolean {
        val pkg = foreground ?: return false
        return !settings().getWP81HideNavBar() && settings().getWP81NavBarEverywhere() &&
            pkg != packageName && pkg != "com.android.systemui" && !keyboardUp
    }

    private fun updateBar() {
        val nav = bar ?: return
        val wm = getSystemService(WindowManager::class.java) ?: return
        if (wanted()) {
            if (!barAdded) {
                val height = (settings().getWP81NavBarSize().heightDp * resources.displayMetrics.density).toInt()
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, height,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply { gravity = Gravity.BOTTOM }
                try {
                    wm.addView(nav, lp)
                    barAdded = true
                } catch (e: Exception) {
                    Log.w("AccessibilityService", "Could not add the bar", e)
                }
            }
            // A slide still running would otherwise finish where it was headed, leaving the
            // keys off screen while the window, thinking them up, kept taking taps.
            nav.animate().cancel()
            slidingTo = null
            nav.translationY = if (tucked) nav.height.toFloat() else 0f
            setBarTouchable(!tucked)
        } else {
            removeBar(keep = true)
        }
    }

    private fun removeBar(keep: Boolean = false) {
        val nav = bar ?: return
        if (barAdded) {
            try {
                getSystemService(WindowManager::class.java)?.removeView(nav)
            } catch (e: Exception) {
                // Already gone.
            }
            barAdded = false
        }
        if (!keep) bar = null
    }

    private val untuck = Runnable { tuck(false) }

    /** Where the keys are sliding to, while they are. */
    private var slidingTo: Float? = null

    /** Slides the bar away while the app scrolls down, and back after a pause or on scroll up. */
    private fun tuck(hide: Boolean) {
        val nav = bar ?: return
        if (!barAdded) return
        main.removeCallbacks(untuck)
        if (hide) main.postDelayed(untuck, 1800L)
        val target = if (hide) nav.height.toFloat() else 0f
        // Judged by where the keys are, not only by the flag: the two have come apart before.
        if (tucked == hide && (nav.translationY == target || slidingTo == target)) return
        tucked = hide
        setBarTouchable(!hide)
        nav.animate().cancel()
        slidingTo = target
        nav.animate().translationY(target)
            .setDuration(if (hide) 200L else 160L)
            .withEndAction { slidingTo = null }
            .start()
    }

    /**
     * Lets touches through the bar's window while its keys are slid away.
     *
     * Sliding the keys down moves only what is drawn: the window stays where it was, a strip
     * across the foot of the screen, and would go on taking every tap there - the app's own
     * bottom row, its send button - while showing nothing.
     */
    private fun setBarTouchable(touchable: Boolean) {
        val nav = bar ?: return
        if (!barAdded) return
        val lp = nav.layoutParams as? WindowManager.LayoutParams ?: return
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val want = if (touchable) lp.flags and flag.inv() else lp.flags or flag
        if (want == lp.flags) return
        lp.flags = want
        try {
            getSystemService(WindowManager::class.java)?.updateViewLayout(nav, lp)
        } catch (e: Exception) {
            Log.w("AccessibilityService", "Could not update the bar", e)
        }
    }

    private fun closeForeground() {
        val pkg = AppHistory.current ?: return
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0))
        } catch (e: Exception) {
            pkg
        }
        performGlobalAction(GLOBAL_ACTION_HOME)
        // Once it is in the background its processes may be ended.
        main.postDelayed({
            AppHistory.close(this, pkg)
            Toast.makeText(this, "$label sent to the background", Toast.LENGTH_SHORT).show()
        }, 700L)
    }

    private fun openLauncher(action: String) {
        startActivity(Intent(this, MainActivity::class.java).setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
