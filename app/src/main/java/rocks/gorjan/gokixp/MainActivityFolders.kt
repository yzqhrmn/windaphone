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

// Folders on the Windows Phone Start screen: opening them, filing tiles in and out, resizing.
// Split out of MainActivity, whose members these are.

/**
 * Sends the user to the app list to choose something to put in the open folder.
 *
 * The list doubles as a picker rather than getting a near-identical screen of its own -
 * see AppListView.onPick.
 */
internal fun MainActivity.addAppToOpenWP81Folder() {
    val shell = wp81Shell ?: return
    val folderId = wp81OpenFolderId ?: return
    shell.openAppPicker(onCancel = { reopenWP81Folder(folderId) }) { app ->
        addAppToWP81Folder(app, folderId)
        reopenWP81Folder(folderId)
        showNotification("Added to folder", getCustomOrOriginalName(app.packageName, app.name))
    }
}

/**
 * Files a tile for [app] into the folder [folderId], on the end of it.
 *
 * A copy, wherever else that app already is. Putting something in a folder used to take
 * it out of everywhere else - the tile on Start went dark the moment it was filed - which
 * made a folder somewhere to hide things rather than somewhere to also keep them. See
 * [pinWP81Tile].
 */
internal fun MainActivity.addAppToWP81Folder(app: AppInfo, folderId: String) {
    wp81Shell?.let { rocks.gorjan.gokixp.wp81.Haptics.success(it.startScreen) }
    run {
        desktopIcons.add(
            DesktopIcon(
                name = app.name,
                packageName = app.packageName,
                icon = app.icon,
                x = 0f,
                y = 0f,
                id = newIconId(app.packageName),
                type = IconType.APP,
                parentFolderId = folderId,
                tileSize = rocks.gorjan.gokixp.wp81.TileSize.MEDIUM.name
            )
        )
        saveDesktopIcons()
        refreshWP81Tiles()
    }
}

/**
 * Gives the tiles inside a folder the same behaviour they have on Start.
 *
 * Rewired per folder because the callbacks close over which folder is open - what
 * "unpin" and "reorder" mean depends on it.
 */
internal fun MainActivity.wireWP81FolderContents(shell: rocks.gorjan.gokixp.wp81.WP81Shell, folderId: String) {
    val contents = shell.folderPage.contents
    contents.onLaunch = { child -> launchWP81Tile(child) }
    contents.onEditModeChanged = { shell.refreshNavMode() }
    contents.onTilesChanged = { tiles -> persistWP81FolderTiles(folderId, tiles) }
    contents.onDragBegan = { onWP81DragBegan() }
    contents.onDragEnded = { onWP81DragEnded() }
    // Inside a folder the same handle means "take it out of here", which for a folder
    // is a deletion rather than an unpinning - see removeSelectedFromWP81Folder.
    contents.onTileUnpin = { removeSelectedFromWP81Folder() }
    contents.onTileInfo = { tile ->
        contents.exitEditMode()
        openAppInfo(tile.packageName)
    }
    // Wired before the page is filled, so its tiles are built knowing it too.
    contents.countsEnabled = themeManager.getWP81TileCounts()
    contents.tileColorsHidden = themeManager.getWP81HideTileColors()
    contents.dimAllTiles = themeManager.getWP81DimAllTiles()
    contents.dimAmount = themeManager.getWP81DimAmount()
    contents.picturesHidden = themeManager.getWP81TilesWithoutPicture()
    contents.columns = themeManager.getWP81Columns()
    contents.unfoldedColumns = themeManager.getWP81UnfoldedColumns()
    shell.folderPage.onBack = { shell.closeFolder() }
}

/**
 * Writes size and order back onto the icons filed inside a folder.
 *
 * Kept separate from [persistWP81Tiles] because the two sweep different sets: that one
 * treats an icon missing from the list as unpinned from Start, which for folder
 * contents would delete every icon that merely lives somewhere else.
 */
internal fun MainActivity.persistWP81FolderTiles(
    folderId: String,
    tiles: List<rocks.gorjan.gokixp.wp81.Tile>
) {
    val byId = desktopIcons.associateBy { it.id }
    tiles.sortedBy { it.index }.forEachIndexed { position, tile ->
        byId[tile.id]?.let { icon ->
            icon.wp81TileSize = tile.size.name
            icon.wp81TileIndex = position
        }
    }
    // Removing a tile from inside a folder deletes that icon, matching Start. Scoped to
    // this folder's own children so nothing outside it is touched.
    val keep = tiles.map { it.id }.toSet()
    desktopIcons.removeAll { it.parentFolderId == folderId && it.id !in keep }
    saveDesktopIcons()
    // The folder's tile previews its apps in the order they are arranged inside it, so
    // a rearrangement shows on the closed folder too.
    buildWP81FolderPreviews()
    wp81Shell?.let { shell ->
        shell.startScreen.setFolderPreviews { tile -> wp81FolderPreviewFor(tile) }
        shell.folderPage.setFolderPreviews { tile -> wp81FolderPreviewFor(tile) }
    }
}

/**
 * Deletes the selected tile from the folder it is in.
 *
 * The icon is removed outright rather than relocated to Start - a folder is where the
 * user put it, and quietly moving it somewhere else means having to go and find it.
 */
internal fun MainActivity.removeSelectedFromWP81Folder() {
    val tile = wp81Shell?.selectedTile() ?: return
    removeWP81TileFromFolder(tile)
}

/**
 * Takes one tile out of the folder it is filed in, wherever that folder is open.
 *
 * The folder it belongs to is read off the icon rather than from whichever surface is
 * showing, because the two disagree: a folder opened into the wall never set the page's
 * idea of what is open, so this used to return without doing anything - the reason a
 * tile inside a folder could not be removed at all except from the folder page.
 */
internal fun MainActivity.removeWP81TileFromFolder(tile: rocks.gorjan.gokixp.wp81.Tile) {
    val shell = wp81Shell ?: return
    val icon = desktopIcons.firstOrNull { it.id == tile.id } ?: return
    val folderId = icon.parentFolderId ?: return
    rocks.gorjan.gokixp.wp81.Haptics.remove(shell.startScreen)

    // Which surface the folder is being looked into, read before the rebuild: the wall
    // closes its own gap whenever it is rebuilt, so afterwards there is nothing to ask.
    val onPage = shell.isFolderOpen() && wp81OpenFolderId == folderId
    val inWall = shell.startScreen.openFolderId == folderId

    val before = wp81Arrangement()
    removeIcons(iconIdsWithContents(icon))
    saveDesktopIcons()
    offerWP81Undo(before, "Removed from folder")

    shell.exitEditModeEverywhere()
    refreshWP81Tiles()

    // Back where the user was, minus one tile. A folder with nothing left in it is
    // closed instead: there is nothing to look into any more.
    val empty = desktopIcons.none { it.parentFolderId == folderId }
    when {
        onPage && empty -> shell.closeFolder()
        onPage -> reopenWP81Folder(folderId)
        inWall && !empty -> shell.startScreen.tiles()
            .firstOrNull { it.id == folderId }
            ?.let { openWP81FolderInline(it) }
    }
    // No band announcing it: the tile leaving the folder is on screen as it happens,
    // and a notice for something the user just watched themselves do is noise.
}

/** The sizes a whole folder can be set to at once. */
internal fun MainActivity.showWP81FolderResizeMenu(folderId: String) {
    val shell = wp81Shell ?: return
    val sizes = listOf(
        "mini" to rocks.gorjan.gokixp.wp81.TileSize.MINI,
        "small" to rocks.gorjan.gokixp.wp81.TileSize.SMALL,
        "medium" to rocks.gorjan.gokixp.wp81.TileSize.MEDIUM,
        "wide" to rocks.gorjan.gokixp.wp81.TileSize.WIDE
    )
    shell.contextMenu.show(
        "resize all tiles",
        sizes.map { (label, size) ->
            rocks.gorjan.gokixp.wp81.WP81ContextMenu.Item(label) {
                resizeWP81FolderTiles(folderId, size)
            }
        },
        shell.height * 0.45f
    )
}

/**
 * Sets every tile filed in a folder to one size, and puts the folder back on screen
 * the way it was being looked at - on its page, opened into the wall, or shut.
 */
internal fun MainActivity.resizeWP81FolderTiles(folderId: String, size: rocks.gorjan.gokixp.wp81.TileSize) {
    val shell = wp81Shell ?: return
    val children = desktopIcons.filter { it.parentFolderId == folderId }
    if (children.isEmpty()) return
    val onPage = shell.isFolderOpen() && wp81OpenFolderId == folderId
    val inWall = shell.startScreen.openFolderId == folderId

    children.forEach { it.wp81TileSize = size.name }
    rocks.gorjan.gokixp.wp81.Haptics.tap(shell)
    saveDesktopIcons()

    shell.exitEditModeEverywhere()
    refreshWP81Tiles()
    when {
        onPage -> reopenWP81Folder(folderId)
        inWall -> shell.startScreen.tiles()
            .firstOrNull { it.id == folderId }
            ?.let { openWP81FolderInline(it) }
    }
}

/** Re-shows a folder page after its contents changed. */
internal fun MainActivity.reopenWP81Folder(folderId: String) {
    val icon = desktopIcons.firstOrNull { it.id == folderId } ?: return
    val tile = rocks.gorjan.gokixp.wp81.Tile(
        id = icon.id,
        label = displayNameOf(icon),
        packageName = icon.packageName,
        size = rocks.gorjan.gokixp.wp81.TileSize.fromName(icon.wp81TileSize),
        index = 0,
        kind = rocks.gorjan.gokixp.wp81.Tile.Kind.FOLDER
    )
    openWP81Folder(tile)
}

/**
 * Opens a folder as a Metro page rather than a Vista window.
 *
 * A folder is part of the shell, not a program: Solitaire and Internet Explorer are
 * genuine windowed applications and keep their Vista chrome, but a folder browsing its
 * own contents has no reason to leave the phone UI.
 */
/**
 * Opens a folder into the Start screen, in the gap under its own tile.
 *
 * The contents are built exactly as the folder page built them; what changed is where
 * they are put. Nothing is pushed, nothing is navigated to, and the tile that was
 * tapped stays where it is with the gap hanging off it.
 */
internal fun MainActivity.openWP81FolderInline(folder: rocks.gorjan.gokixp.wp81.Tile) {
    val shell = wp81Shell ?: return
    val contents = wp81FolderContents(folder.id)
    if (contents.isEmpty()) {
        showNotification(folder.label, "This folder is empty")
        return
    }
    shell.startScreen.openFolder(
        folder, contents, { child -> wp81ColorFor(child) }
    ) { child -> wp81GlyphFor(child) }
    refreshWP81Notifications()
    // The band is a set of tiles that did not exist when the runs were last handed
    // out, and a live tile filed in a folder is live: the forecast and the faces are
    // asked for again so the folder opens onto them rather than onto blank squares.
    refreshWP81LiveRuns()
}

/**
 * Moves a tile into a folder, or back out onto Start.
 *
 * One field decides which of the two lists an icon is in, so this is a one-line change
 * followed by a rebuild of everything that reads it. Rebuilding rather than patching:
 * the wall repacks around the hole, the folder repacks around the arrival, and both of
 * those are the packer's job rather than something to reproduce here.
 */
internal fun MainActivity.fileWP81Tile(
    tile: rocks.gorjan.gokixp.wp81.Tile,
    folderId: String?,
    landed: Boolean
) {
    val icon = desktopIcons.firstOrNull { it.id == tile.id } ?: return
    // A folder cannot be put inside itself, and a tile already where it is asked to go
    // is a drop that changed nothing.
    if (folderId == icon.id || icon.parentFolderId == folderId) return

    val leaving = icon.parentFolderId
    icon.parentFolderId = folderId
    // [landed] means the tile is sitting in its new list's grid, in the place the user
    // put it, and that grid writes down the order. A tile posted into a folder that
    // was not open has no place in it yet, so it goes on the end.
    // Put on the end of the list it is joining, in whichever way up the phone is being
    // held: the other arrangement has its own idea of where things go and is not being
    // looked at.
    if (!landed) icon.wp81TileIndex = null
    saveDesktopIcons()

    // Nothing is rebuilt either way. The wall has already closed around the tile that
    // left, and replacing every view on it would undo the movement the user has just
    // watched. Only what reads the icons afresh has to be told.
    refreshWP81Notifications()
    buildWP81FolderPreviews()

    if (leaving != null) discardWP81FolderIfEmpty(leaving)
}

/**
 * Throws away a folder whose last tile has just been taken out of it.
 *
 * An empty folder is a tile that opens onto nothing. It was made by putting two things
 * together, so taking both out again undoes the making - leaving the shell to be tidied
 * up by hand would be asking the user to clear up after a gesture.
 */
internal fun MainActivity.discardWP81FolderIfEmpty(folderId: String) {
    if (desktopIcons.any { it.parentFolderId == folderId }) return
    val folder = desktopIcons.firstOrNull { it.id == folderId } ?: return
    if (folder.type != IconType.FOLDER) return

    // Whatever is on screen of it goes first: the gap belongs to a tile that is about
    // to stop existing.
    val start = wp81Shell?.startScreen
    start?.closeFolder(animated = false)
    desktopIcons.remove(folder)
    saveDesktopIcons()
    // Off the wall one tile at a time where it is on the wall, and the rest close
    // around it. A folder is emptied in the middle of a drop, and rebuilding every
    // tile there replaces the one the user has just watched land. The full pass is
    // kept for a folder with no tile of its own on Start - one filed inside another
    // folder - where there is nothing here to take off.
    if (start?.unpinTile(folder.id) != true) refreshWP81Tiles()
}

/** The tiles filed inside a folder, in the order the folder keeps them. */
internal fun MainActivity.wp81FolderContents(folderId: String): List<rocks.gorjan.gokixp.wp81.Tile> =
    desktopIcons
        .filter { it.parentFolderId == folderId }
        .sortedWith(compareBy({ it.wp81TileIndex ?: Int.MAX_VALUE }, { it.name.lowercase() }))
        .mapIndexed { i, icon ->
            rocks.gorjan.gokixp.wp81.Tile(
                id = icon.id,
                label = displayNameOf(icon),
                packageName = icon.packageName,
                size = rocks.gorjan.gokixp.wp81.TileSize.fromName(icon.wp81TileSize),
                index = i,
                kind = wp81KindFor(icon)
            )
        }

internal fun MainActivity.openWP81Folder(folder: rocks.gorjan.gokixp.wp81.Tile) {
    val shell = wp81Shell ?: return
    val contents = desktopIcons
        .filter { it.parentFolderId == folder.id }
        .sortedWith(compareBy({ it.wp81TileIndex ?: Int.MAX_VALUE }, { it.name.lowercase() }))
        .mapIndexed { i, icon ->
            rocks.gorjan.gokixp.wp81.Tile(
                id = icon.id,
                label = displayNameOf(icon),
                packageName = icon.packageName,
                size = rocks.gorjan.gokixp.wp81.TileSize.fromName(icon.wp81TileSize),
                index = i,
                kind = wp81KindFor(icon)
            )
        }
    wp81OpenFolderId = folder.id
    wireWP81FolderContents(shell, folder.id)
    // Read fresh rather than from the per-rebuild cache: a tile is repainted in place
    // without rebuilding the wall, so the cache can be a colour behind. Empty while
    // colours are being held back for the wallpaper's sake - see wp81ColorFor.
    val colors =
        if (themeManager.getWP81HideTileColors()) emptyMap()
        else themeManager.getWP81TileColors()
    // A folder that was painted a colour hands it to everything inside: the page *is*
    // the folder opened up, and a wall of accent tiles inside a green folder reads as
    // having arrived somewhere else. A tile the user painted individually keeps its
    // own - that was a deliberate choice about that app, and it outranks the folder's.
    val folderColor = colors[folder.id]
    shell.openFolder(
        folder.label,
        contents,
        notifications = { child -> wp81NotificationsFor(child) },
        // The app's own colour wherever it was painted, then the folder's. See
        // WP81TileHost.colorFor.
        tileColors = { child ->
            if (colors.isEmpty()) null else wp81ColorFor(child) ?: folderColor
        },
        // The same four the wall is built from: a program's tile is live on this page
        // as well, and a page is where a folder inside a folder is opened.
        liveWidget = { child -> wp81LiveWidgetContent(child) },
        widgetGlyphs = { child -> wp81WidgetGlyphFor(child) },
        widgetBacks = { child -> wp81LiveWidgetBack(child) },
        alarmMarks = { child -> wp81AlarmMarkFor(child) }
    ) { child -> wp81GlyphFor(child) }
    // A folder inside a folder previews its own contents too, and the page is on
    // screen before the next notification pass comes round.
    shell.folderPage.setFolderPreviews { child -> wp81FolderPreviewFor(child) }
    // And the runs that arrive by kind rather than off the tile, for a page of tiles
    // that did not exist when they were last handed out.
    refreshWP81LiveRuns()
}

/**
 * The folders on Start an app can be filed into from the app list, and a new one.
 *
 * Folders that already hold the app are left off: a second copy of the same tile in
 * one folder is never what was meant.
 */
internal fun MainActivity.wp81FolderChoices(app: AppInfo): List<rocks.gorjan.gokixp.wp81.WP81ContextMenu.Item> {
    val items = mutableListOf<rocks.gorjan.gokixp.wp81.WP81ContextMenu.Item>()
    val holding = desktopIcons
        .filter { it.packageName == app.packageName && it.parentFolderId != null }
        .mapNotNull { it.parentFolderId }
        .toSet()
    desktopIcons
        .filter { it.type == IconType.FOLDER && it.id !in holding }
        .map { it to wp81FolderLabel(it) }
        .sortedBy { it.second.lowercase() }
        .forEach { (folder, name) ->
            items.add(rocks.gorjan.gokixp.wp81.WP81ContextMenu.Item(name.lowercase()) {
                addAppToWP81Folder(app, folder.id)
                showNotification("Added to $name", getCustomOrOriginalName(app.packageName, app.name))
            })
        }
    items.add(rocks.gorjan.gokixp.wp81.WP81ContextMenu.Item("+ new folder") {
        wp81Shell?.inputDialog?.show("new folder", "") { typed ->
            newWP81FolderWith(app, typed.trim().ifEmpty { "New Folder" })
        }
    })
    return items
}

/**
 * What a folder is called in a list of folders: its rename if it has one. One left
 * with the default name says what it holds instead, so several unnamed folders can be
 * told apart.
 */
internal fun MainActivity.wp81FolderLabel(folder: DesktopIcon): String {
    val name = displayNameOf(folder)
    if (name.isNotEmpty() && !name.equals("New Folder", ignoreCase = true)) return name
    val inside = wp81FolderContents(folder.id).map { it.label }
    if (inside.isEmpty()) return "new folder"
    val shown = inside.take(3).joinToString(", ")
    return if (inside.size > 3) "$shown…" else shown
}

/** A new folder at the end of Start, named [name], with [app] in it. */
internal fun MainActivity.newWP81FolderWith(app: AppInfo, name: String) {
    val folderId = "folder_${System.currentTimeMillis()}"
    val folderIcon = androidx.appcompat.content.res.AppCompatResources.getDrawable(this, R.drawable.folder_vista) ?: return
    desktopIcons.add(
        DesktopIcon(
            name = name,
            packageName = folderId,
            icon = folderIcon,
            x = 0f,
            y = 0f,
            id = folderId,
            type = IconType.FOLDER,
            tileSize = rocks.gorjan.gokixp.wp81.TileSize.MEDIUM.name,
            tileSizeLandscape = rocks.gorjan.gokixp.wp81.TileSize.MEDIUM.name
        )
    )
    addAppToWP81Folder(app, folderId)
    showNotification("Added to $name", getCustomOrOriginalName(app.packageName, app.name))
}
