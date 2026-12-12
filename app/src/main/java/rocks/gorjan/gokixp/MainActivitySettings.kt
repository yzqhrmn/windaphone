package rocks.gorjan.gokixp

import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.net.Uri
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.provider.Settings
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.SoundPool
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.util.Log
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.EditText
import android.widget.VideoView
import android.text.TextWatcher
import android.text.Editable
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.BackEventCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.GestureDetectorCompat
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import rocks.gorjan.gokixp.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.*
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import androidx.core.net.toUri
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.scale
import androidx.core.view.isNotEmpty
import kotlin.math.abs
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.text.SpannableString
import android.util.LruCache
import android.content.ComponentCallbacks2
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.SpannableStringBuilder
import android.text.style.ClickableSpan
import android.text.style.RelativeSizeSpan
import android.text.style.SuperscriptSpan
import android.text.util.Linkify
import java.io.File
import java.io.InputStream
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.appcompat.content.res.AppCompatResources
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.common.api.ApiException
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import rocks.gorjan.gokixp.wp81.WP81Settings
import rocks.gorjan.gokixp.wp81.CUSTOM_ICONS_KEY
import rocks.gorjan.gokixp.wp81.DESKTOP_CUSTOM_ICON_KEYS
import java.net.HttpURLConnection
import java.net.URL
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
import androidx.core.view.isEmpty
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.FoldingFeature
import kotlinx.coroutines.flow.collectLatest

// Settings on the Windows Phone shell: opening the page, wiring every row to the theme, backups and Start styles.
// Split out of MainActivity, whose members these are.

/**
 * Opens the WP8.1 settings page and populates its wallpaper strip.
 *
 * Wallpaper drawables are decoded off the main thread - there are a few dozen bundled
 * and decoding them inline visibly stutters the page-in.
 */
internal fun MainActivity.openWP81Settings() {
    val shell = wp81Shell ?: return
    // The page is part of the shell, and programs are drawn over the shell: opened with
    // Phone or Messaging on screen it came up behind them and nothing seemed to happen.
    // They are put away as holding Start puts them away - minimised, still running.
    minimiseWP81Windows()
    shell.openSettings()
    shell.settingsPage.setDefaultBrowser(isDefaultBrowser())
    shell.settingsPage.setKeyboardEnabled(isOwnKeyboardEnabled())
    refreshWP81HiddenLockRows()
    refreshWP81BackupRows()
    refreshDefaultBrowser = { shell.settingsPage.setDefaultBrowser(isDefaultBrowser()) }
    refreshWP81IconPackRow()
    refreshWP81CustomBackground()
    Thread {
        val items = try {
            val stripPx = wp81StripPreviewPx()
            loadWallpapers(previewPx = stripPx).mapNotNull { item ->
                val drawable = item.drawable ?: return@mapNotNull null
                item.filePath?.let { path -> path to drawable }
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "WP8.1: failed to load wallpapers", e)
            emptyList()
        }
        runOnUiThread {
            shell.settingsPage.setWallpapers(items, themeManager.getWP81StartBackground())
            refreshWP81BackgroundControls()
        }
    }.start()
}

internal fun MainActivity.wireWP81Settings(shell: rocks.gorjan.gokixp.wp81.WP81Shell) {
    shell.settingsPage.onKeyboard = { openKeyboardSettings() }
    shell.settingsPage.onHiddenPassword = { changeHiddenAppsPassword() }
    shell.settingsPage.onHiddenPasswordRemove = { removeHiddenAppsPassword() }
    shell.settingsPage.onHiddenBiometricChanged = { on ->
        rocks.gorjan.gokixp.wp81.HiddenAppsLock.setBiometricOn(this, on)
    }
    shell.appList.onUnlockHidden = { onUnlocked -> unlockHiddenApps(onUnlocked) }
    shell.settingsPage.onDonate = { openUrlShortcut(rocks.gorjan.gokixp.apps.welcome.WelcomeApp.COFFEE_URL) }
    // Welcome, opened over settings rather than in place of it - it is a program, and
    // it comes up in a window like every other one. Closing it leaves the user where
    // they were, which is the list they opened it from.
    shell.settingsPage.onAbout = { showWelcomeDialogWP81() }
    // The full spectrum, answered the same way a swatch is - wallpaper warning and all.
    shell.settingsPage.onCustomAccent = {
        shell.colorPicker.showForAccent(themeManager.getWP81Accent()) { color ->
            shell.settingsPage.showAccent(color)
            shell.settingsPage.onAccentPicked?.invoke(color)
        }
    }
    shell.settingsPage.onAccentPicked = { color ->
        // Behind the tiles, the picture is tinted with the accent rather than in place
        // of it, so the new colour shows and there is nothing to warn about.
        if (themeManager.getWP81StartBackground() == null ||
            themeManager.getWP81StartBackgroundMode() == "behind"
        ) {
            commitWP81Appearance(color, themeManager.isWP81Dark())
        } else {
            // The tiles that wear the accent are windows onto the wallpaper while one is
            // set, so a new accent would change nothing the user can see. Said first,
            // and the pick held back until it is agreed to: the swatch goes back to the
            // accent in use, and only "change" takes the wallpaper off and paints.
            shell.settingsPage.showAccent(themeManager.getWP81Accent())
            shell.inputDialog.confirm(
                "tile color",
                "a wallpaper is showing through the tiles, so they won't take this " +
                    "color. change the color and remove the wallpaper?",
                "change"
            ) {
                themeManager.setWP81StartBackground(null)
                applyWP81StartBackground()
                refreshWP81BackgroundControls()
                shell.settingsPage.showAccent(color)
                commitWP81Appearance(color, themeManager.isWP81Dark())
            }
        }
    }
    shell.settingsPage.onDarkPicked = { dark ->
        commitWP81Appearance(themeManager.getWP81Accent(), dark)
    }
    shell.settingsPage.onBackgroundPicked = { path ->
        themeManager.setWP81StartBackground(path)
        // A fresh pick starts centred; the preview strip is how it gets reframed.
        themeManager.setWP81StartBackgroundFocusX(0.5f)
        applyWP81StartBackground()
        refreshWP81BackgroundControls()
    }
    shell.settingsPage.onBlurChanged = { amount ->
        themeManager.setWP81StartBackgroundBlur(amount)
        refreshWP81Blur()
    }
    shell.settingsPage.onDriftChanged = { enabled ->
        themeManager.setWP81StartBackgroundDrift(enabled)
        shell.setBackgroundDrift(enabled)
    }
    shell.settingsPage.onHideTileColorsChanged = { hidden ->
        themeManager.setWP81HideTileColors(hidden)
        applyWP81TileColors()
    }
    shell.settingsPage.onDimAllTilesChanged = { dim ->
        themeManager.setWP81DimAllTiles(dim)
        applyWP81DimAllTiles()
    }
    shell.settingsPage.setPermissions(launcherPermissions())
    shell.settingsPage.onGrantAllPermissions = {
        if (!requestMissingPermissions()) {
            showNotification("Permissions",
                "Everything Android can ask for here is allowed. The rest each open their own page.")
        }
    }
    shell.settingsPage.onAnimationSpeedChanged = { value ->
        themeManager.setWP81AnimationSpeed(value)
        rocks.gorjan.gokixp.wp81.MetroMotion.setSpeed(value)
    }
    shell.settingsPage.onDimAmountChanged = { amount ->
        themeManager.setWP81DimAmount(amount)
        applyWP81DimAllTiles()
    }
    shell.settingsPage.setFolderTurns(themeManager.getWP81FolderTurns())
    shell.settingsPage.onFolderTurnsChanged = { enabled ->
        themeManager.setWP81FolderTurns(enabled)
        rocks.gorjan.gokixp.wp81.FolderPreviewView.turnsEnabled = enabled
        // Stopped where they are, the squares would be showing whichever apps the last
        // turn happened to leave there; back to the first ones, in the folder's order.
        if (!enabled) {
            shell.startScreen.resetFolderPreviews()
            shell.folderPage.contents.resetFolderPreviews()
        }
    }
    shell.settingsPage.setFolderDense(themeManager.getWP81FolderDense())
    shell.settingsPage.onFolderDenseChanged = { enabled ->
        themeManager.setWP81FolderDense(enabled)
        rocks.gorjan.gokixp.wp81.FolderPreviewView.denseGrid = enabled
        shell.startScreen.refreshFolderGrids()
        shell.folderPage.contents.refreshFolderGrids()
    }
    shell.settingsPage.onTileCountsChanged = { enabled ->
        themeManager.setWP81TileCounts(enabled)
        applyWP81TileCounts()
    }
    // The keys' own colour. Applied to the bar rather than through the palette: the
    // accent strip is the navigation bar's alone, and everything else on screen keeps
    // the page's ground. See WP81NavBar.setAccented.
    shell.settingsPage.setAccentNavBar(themeManager.getWP81AccentNavBar())
    shell.settingsPage.onAccentNavBarChanged = { enabled ->
        themeManager.setWP81AccentNavBar(enabled)
        paintWP81NavBar()
    }
    // How much of the screen the shell is given: its own keys, and the phone's bars.
    // Neither is a repaint - both change what is laid out where - so each goes to the
    // applier that owns that, rather than through the palette.
    shell.settingsPage.setScreenControls(
        hideNavBar = themeManager.getWP81HideNavBar(),
        hideSystemStatus = themeManager.getWP81HideSystemStatusBar(),
        hideSystemNav = themeManager.getWP81HideSystemNavBar()
    )
    shell.settingsPage.setNavBarAutoHide(themeManager.getWP81NavBarAutoHide())
    shell.settingsPage.setNavBarEverywhere(themeManager.getWP81NavBarEverywhere())
    shell.settingsPage.onNavBarEverywhereChanged = { on ->
        themeManager.setWP81NavBarEverywhere(on)
        if (on && !LockScreenAccessibilityService.isServiceEnabled()) {
            showNotification("Navigation bar",
                "Turn on the launcher's accessibility service to show it over other apps")
            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        LockScreenAccessibilityService.refreshBar()
    }
    shell.settingsPage.onNavBarAutoHideChanged = { on ->
        themeManager.setWP81NavBarAutoHide(on)
        applyWP81NavBarVisibility()
    }
    shell.settingsPage.setRotation(themeManager.getWP81Rotate(false), themeManager.getWP81Rotate(true))
    shell.settingsPage.onRotateChanged = { unfolded, on ->
        themeManager.setWP81Rotate(unfolded, on)
        applyWP81Rotation()
    }
    shell.settingsPage.onBackgroundModeChanged = { mode ->
        themeManager.setWP81StartBackgroundMode(mode)
        applyWP81StartBackground()
        refreshWP81Tiles()
    }
    shell.settingsPage.onHideNavBarChanged = { hidden ->
        themeManager.setWP81HideNavBar(hidden)
        // applyWP81NavBarVisibility also tells the copy over other apps.
        applyWP81NavBarVisibility()
    }
    shell.settingsPage.onSearchSettingsChanged = { shell.appList.refreshSearchExtras() }
    shell.settingsPage.setNavBarStyle(
        themeManager.getWP81NavBarSize(), themeManager.getWP81NavBarThin())
    shell.settingsPage.onNavBarStyleChanged = { size, thin ->
        themeManager.setWP81NavBarSize(size)
        themeManager.setWP81NavBarThin(thin)
        applyWP81NavBarVisibility()
        findViewById<View>(R.id.root_container)?.let {
            androidx.core.view.ViewCompat.requestApplyInsets(it)
        }
    }
    shell.settingsPage.onHideSystemStatusBarChanged = { hidden ->
        themeManager.setWP81HideSystemStatusBar(hidden)
        applyWP81Fullscreen()
    }
    shell.settingsPage.onHideSystemNavBarChanged = { hidden ->
        themeManager.setWP81HideSystemNavBar(hidden)
        applyWP81Fullscreen()
    }
    // Nothing to lay out either way - the gesture reads the setting when it fires -
    // but a panel that happens to be down while it is switched off should not stay
    // down, which is the one thing this cannot leave to the next pull.
    shell.settingsPage.setActionCenter(themeManager.getWP81ActionCenter())
    shell.settingsPage.onActionCenterChanged = { enabled ->
        themeManager.setWP81ActionCenter(enabled)
        // The strip goes with it, and takes the panel down with itself if it happens
        // to be open - see WP81Shell.setStatusBarShown.
        applyWP81ActionCenter()
    }
    shell.settingsPage.setUnfoldedColumns(themeManager.getWP81UnfoldedColumns())
    shell.settingsPage.onUnfoldedColumnsPicked = { columns ->
        themeManager.setWP81UnfoldedColumns(columns)
        shell.startScreen.unfoldedColumns = columns
        shell.folderPage.contents.unfoldedColumns = columns
    }
    shell.settingsPage.onColumnsPicked = { columns ->
        themeManager.setWP81Columns(columns)
        shell.startScreen.columns = columns
        shell.folderPage.contents.columns = columns
    }
    // Written to the same key Display Properties uses, so the answer is the launcher's
    // rather than each shell's. See openUrlShortcut.
    shell.settingsPage.setOpenLinksInIe(isOpenUrlsInIeEnabled())
    shell.settingsPage.onOpenLinksInIeChanged = { enabled ->
        getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(MainActivity.KEY_OPEN_URLS_IN_IE, enabled)
        }
    }
    // Where the rest of the phone's links go. Read from the system rather than kept
    // here - see isDefaultBrowser - and asked again when the user comes back from
    // Android's own prompt.
    shell.settingsPage.setDefaultBrowser(isDefaultBrowser())
    shell.settingsPage.onDefaultBrowser = { requestDefaultBrowser() }
    // Read from the phone in the same way, and for the same reason: it is granted and
    // revoked on Android's own screen, so the row can only report what it finds.
    // No launcher-theme row: this app is the Windows Phone shell and nothing else.
    // The desktop themes it used to offer live in the other launcher now, and a row
    // that switched to one of them would be switching to a shell that is not here.
    // What the apps are wearing. The row opens the list of installed packs; the switch
    // under it decides whether the answer reaches Start as well as the app list.
    shell.settingsPage.onIconPack = { anchorY -> showIconPackChooser(anchorY) }
    shell.settingsPage.setStylizeIcons(themeManager.getWP81StylizeIcons())
    shell.settingsPage.onStylizeIconsChanged = { on ->
        themeManager.setWP81StylizeIcons(on)
        wp81IconProvider.stylize = on
        applyWP81IconStyleChange()
    }
    shell.settingsPage.onIconsPageOpened = { loadWP81IconsPage() }
    shell.settingsPage.placeIcon = { view, d, key, box, glyph ->
        wp81IconProvider.placeInk(view, d, key, box, glyph)
    }
    shell.settingsPage.onIconAppTapped = { pkg, label, anchorY ->
        showWP81IconAppMenu(pkg, label, anchorY)
    }
    shell.settingsPage.onIconPackOnTilesChanged = { onTiles ->
        themeManager.setWP81IconPackOnTiles(onTiles)
        commitIconPack()
    }
    // How the app list opens. Held on the shell as well as in preferences because the
    // swipe reads it as the finger moves - see WP81Shell.searchOnAppListOpen - and a
    // gesture is no place to be opening a preference file.
    shell.searchOnAppListOpen = themeManager.getWP81AppListSearchFocus()
    shell.settingsPage.setAppListSearchFocus(shell.searchOnAppListOpen)
    shell.settingsPage.onAppListSearchFocusChanged = { focus ->
        themeManager.setWP81AppListSearchFocus(focus)
        shell.searchOnAppListOpen = focus
    }
    // What the Photos tile turns through. Forced, because the roll is read with the
    // answer in hand rather than filtered afterwards - see PhotoFeed.recent - so the
    // run of pictures the tile is holding was gathered under the old one.
    shell.settingsPage.setPhotoTileVideos(themeManager.getWP81PhotoTileVideos())
    shell.settingsPage.onPhotoTileVideosChanged = { show ->
        themeManager.setWP81PhotoTileVideos(show)
        refreshWP81Photos(force = true)
    }
    shell.settingsPage.onBrowse = {
        setPendingImagePick(MainActivity.PICK_TARGET_WP81_BACKGROUND)
        imagePickerLauncher.launch("image/*")
    }
    shell.settingsPage.onWallpaperLongPress = { source, anchorY ->
        showWP81WallpaperMenu(source, anchorY)
    }
    // Backup. The two dates are read from preferences here and refreshed after every
    // successful transfer; see refreshWP81BackupRows.
    refreshWP81BackupRows()
    shell.settingsPage.onBackUpToDrive = { backUpToDrive() }
    shell.settingsPage.onBackUpToFile = { backUpToFile() }
    shell.settingsPage.onRestoreFromDrive = { restoreFromDrive() }
    shell.settingsPage.onRestoreFromFile = { restoreFromFile() }
    shell.settingsPage.onSaveStartStyle = { saveStartStyle() }
    shell.settingsPage.onLoadStartStyle = { loadStartStyle() }
    shell.settingsPage.onShareStartStyle = {
        saveDesktopIcons()
        shareInBackground("Start style", StartStyle.fileName()) { StartStyle.snapshot(this) }
    }
    shell.settingsPage.onShareBackup = {
        saveDesktopIcons()
        shareInBackground("Backup", SettingsBackup.fileName()) { SettingsBackup.snapshot(this) }
    }
    shell.settingsPage.onAutoBackupChanged = { on -> setAutoBackup(on) }
}

// ---- backup and restore -----------------------------------------------------------

/** Tells the backup rows when each destination was last written to. */
internal fun MainActivity.refreshWP81BackupRows() {
    val page = wp81Shell?.settingsPage ?: return
    page.setBackupTimes(
        themeManager.getWP81LastDriveBackup(),
        themeManager.getWP81LastFileBackup()
    )
    page.setAutoBackup(themeManager.getWP81AutoBackup())
}

/**
 * The daily backup being switched on or off.
 *
 * Switched on, it makes a copy there and then rather than waiting for tomorrow. Two
 * reasons: the phone gets a backup at the moment its owner asked to be backed up, which
 * is what they think they just did - and it is the only way the switch can report
 * anything, since an automatic run says nothing in the shade. The date under "back up
 * to google drive" moving to just now is the answer.
 *
 * It goes through [backUpToDrive], which is also what signs the user in if there is no
 * account yet: turning the switch on with nothing signed in opens Google's screen and
 * makes the first copy on the way back. See [driveSignInLauncher].
 */
internal fun MainActivity.setAutoBackup(on: Boolean) {
    themeManager.setWP81AutoBackup(on)
    if (!on) return
    if (!googleDrive.isSignedIn()) {
        // Not through backUpToDrive, which would ask for the sign-in under its own
        // action: what happens if the user backs out of Google's screen is the whole
        // difference between the two. See [MainActivity.DRIVE_ACTION_AUTO_BACKUP].
        setPendingDriveAction(MainActivity.DRIVE_ACTION_AUTO_BACKUP)
        signInToDrive()
        return
    }
    backUpToDrive()
}

/**
 * Puts the daily-backup switch back off, for a sign-in that never happened.
 *
 * The switch is flipped before Google's screen opens - it has to be, since that screen
 * can take the launcher's own process down behind it - so a user who backs out of it
 * would otherwise come home to a switch claiming a daily backup that has no account to
 * be made with. This is what springs it back: the setting goes off, which takes the
 * booking down with it, and the page is re-read so the switch on screen follows.
 */
internal fun MainActivity.abandonAutoBackup() {
    themeManager.setWP81AutoBackup(false)
    refreshWP81BackupRows()
}

/**
 * Writes a backup to the user's Google Drive, signing them in first if need be.
 *
 * Signing in is a screen from another app, so it cannot be waited on - the tap that
 * wanted a backup is recorded, and the sign-in launcher picks this up again on the way
 * back. See [driveSignInLauncher].
 */
internal fun MainActivity.backUpToDrive() {
    if (!googleDrive.isSignedIn()) {
        setPendingDriveAction(MainActivity.DRIVE_ACTION_BACKUP)
        signInToDrive()
        return
    }
    showNotification("Google Drive", "Backing up your settings...")
    Thread {
        val failure = try {
            googleDrive.upload(SettingsBackup.snapshot(this))
            null
        } catch (e: Exception) {
            Log.e("MainActivity", "Could not back up to Drive", e)
            e.message ?: "Drive would not take the file"
        }
        runOnUiThread {
            if (failure == null) {
                themeManager.setWP81LastDriveBackup(System.currentTimeMillis())
                // A copy is a copy, however it was asked for: the next automatic one is
                // a day after this, not a day after whenever it was last booked.
                AutoBackup.sync(this)
                refreshWP81BackupRows()
                // Named, because a phone can have more than one Google account on it
                // and "backed up" is worth nothing to somebody who cannot tell which
                // of them is holding the copy.
                val account = googleDrive.accountEmail()
                showNotification(
                    "Google Drive",
                    if (account != null) "Your settings were backed up to $account"
                    else "Your settings were backed up"
                )
            } else {
                showNotification("Google Drive", "Could not back up: $failure")
            }
        }
    }.start()
}

/**
 * Asks where to put a backup file, and writes it there.
 *
 * The system's own document picker rather than a path of this app's choosing, so the
 * file lands wherever the user keeps things - their own Drive, a memory card, whatever
 * cloud they have - and the launcher needs no storage permission to put it there.
 */
internal fun MainActivity.backUpToFile() {
    try {
        backupExportLauncher.launch(SettingsBackup.fileName())
    } catch (e: Exception) {
        Log.e("MainActivity", "No document picker to save a backup with", e)
        showNotification("Backup", "This phone has nowhere to save the file")
    }
}

/** Builds a settings file off the main thread, then offers it to the share sheet. */
internal fun MainActivity.shareInBackground(what: String, fileName: String, build: () -> String) {
    Thread {
        val json = try {
            build()
        } catch (e: Exception) {
            Log.e("MainActivity", "Could not build $what to share", e)
            null
        }
        runOnUiThread {
            if (json == null) {
                showNotification(what, "That could not be put together")
                return@runOnUiThread
            }
            try {
                ShareFile.share(this, fileName, json, "share ${what.lowercase()}")
            } catch (e: Exception) {
                Log.e("MainActivity", "Could not share $what", e)
                showNotification(what, "Nothing on this phone can take the file")
            }
        }
    }.start()
}

internal fun MainActivity.saveStartStyle() {
    try {
        startStyleExportLauncher.launch(StartStyle.fileName())
    } catch (e: Exception) {
        Log.e("MainActivity", "No document picker to save a Start style with", e)
        showNotification("Start style", "This phone has nowhere to save the file")
    }
}

internal fun MainActivity.loadStartStyle() {
    try {
        startStyleImportLauncher.launch(arrayOf(MainActivity.BACKUP_MIME, "text/plain", "*/*"))
    } catch (e: Exception) {
        Log.e("MainActivity", "No document picker to open a Start style with", e)
        showNotification("Start style", "This phone has nowhere to open the file from")
    }
}

/**
 * Asks before a Start style replaces the tiles, then rebuilds the shell on top of it -
 * the same restart a full restore does, because the tile wall, palette and icons were
 * all built from the settings that have just changed.
 */
internal fun MainActivity.confirmStartStyle(json: String) {
    val shell = wp81Shell ?: run {
        showNotification("Start style", "Try again once the launcher has finished starting")
        return
    }
    shell.inputDialog.confirm(
        "load start style",
        "Your tiles, their layout, colours, accent, background and icons will be " +
            "replaced with the ones in this file. Nothing else changes.",
        "load"
    ) {
        try {
            StartStyle.apply(this, json)
        } catch (e: Exception) {
            Log.e("MainActivity", "Could not apply the Start style", e)
            showNotification("Start style", e.message ?: "That file could not be used")
            return@confirm
        }
        getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(MainActivity.KEY_RESTORE_ANNOUNCE, "that start style")
        }
        recreate()
    }
}

// ---------------------------------------------------------------- hidden apps lock

internal fun MainActivity.refreshWP81HiddenLockRows() {
    val lock = rocks.gorjan.gokixp.wp81.HiddenAppsLock
    wp81Shell?.settingsPage?.setHiddenLock(
        lock.hasPassword(this), lock.biometricOn(this), lock.biometricAvailable(this))
}

/**
 * Puts the lock up in front of the hidden apps, and calls [onUnlocked] once past it.
 *
 * With no password yet, the first time is making one: the words were typed on purpose,
 * and sending the user off to settings first would be a lock with no door in it.
 */
internal fun MainActivity.unlockHiddenApps(onUnlocked: () -> Unit) {
    val lock = rocks.gorjan.gokixp.wp81.HiddenAppsLock
    if (!lock.hasPassword(this)) {
        newHiddenAppsPassword { onUnlocked() }
        return
    }
    if (lock.biometricOn(this) && lock.biometricAvailable(this)) {
        askBiometric(onUnlocked) { askHiddenAppsPassword("hidden apps", onUnlocked) }
    } else {
        askHiddenAppsPassword("hidden apps", onUnlocked)
    }
}

/** The fingerprint or face prompt, with "use password" as the way round it. */
private fun MainActivity.askBiometric(onUnlocked: () -> Unit, fallback: () -> Unit) {
    val executor = mainExecutor
    val prompt = android.hardware.biometrics.BiometricPrompt.Builder(this)
        .setTitle("Hidden apps")
        .setSubtitle("Unlock to see your hidden apps")
        .setNegativeButton("use password", executor) { _, _ -> fallback() }
        .build()
    prompt.authenticate(android.os.CancellationSignal(), executor,
        object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(
                result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?
            ) {
                wp81Shell?.let { rocks.gorjan.gokixp.wp81.Haptics.success(it.startScreen) }
                onUnlocked()
            }

            override fun onAuthenticationFailed() {
                wp81Shell?.let { rocks.gorjan.gokixp.wp81.Haptics.failure(it.startScreen) }
            }

            override fun onAuthenticationError(code: Int, message: CharSequence?) {
                // Backed out of, or locked out after too many tries: the password still works.
                if (code == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT ||
                    code == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT
                ) fallback()
            }
        })
}

private fun MainActivity.askHiddenAppsPassword(title: String, onRight: () -> Unit) {
    val shell = wp81Shell ?: return
    shell.inputDialog.askPassword(title, confirm = false) { typed ->
        if (rocks.gorjan.gokixp.wp81.HiddenAppsLock.check(this, typed)) {
            rocks.gorjan.gokixp.wp81.Haptics.success(shell.startScreen)
            onRight()
        } else {
            rocks.gorjan.gokixp.wp81.Haptics.failure(shell.startScreen)
            showNotification("Hidden apps", "Wrong password")
        }
    }
}

/** Asks for a new password in two boxes; the prompt only lets go once both agree. */
private fun MainActivity.newHiddenAppsPassword(onSet: () -> Unit) {
    val shell = wp81Shell ?: return
    shell.inputDialog.askPassword("new password", confirm = true, minLength = 4) { password ->
        rocks.gorjan.gokixp.wp81.HiddenAppsLock.setPassword(this, password)
        refreshWP81HiddenLockRows()
        showNotification("Hidden apps", "Password set")
        onSet()
    }
}

internal fun MainActivity.changeHiddenAppsPassword() {
    val lock = rocks.gorjan.gokixp.wp81.HiddenAppsLock
    if (!lock.hasPassword(this)) {
        newHiddenAppsPassword {}
        return
    }
    askHiddenAppsPassword("current password") {
        wp81Shell?.post { newHiddenAppsPassword {} }
    }
}

internal fun MainActivity.removeHiddenAppsPassword() {
    val lock = rocks.gorjan.gokixp.wp81.HiddenAppsLock
    if (!lock.hasPassword(this)) return
    askHiddenAppsPassword("current password") {
        lock.clearPassword(this)
        refreshWP81HiddenLockRows()
        showNotification("Hidden apps", "Password removed. You'll make a new one next time.")
    }
}
