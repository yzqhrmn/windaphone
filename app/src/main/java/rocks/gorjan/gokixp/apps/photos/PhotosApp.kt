package rocks.gorjan.gokixp.apps.photos

import rocks.gorjan.gokixp.wp81.Haptics
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.content.res.ResourcesCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import rocks.gorjan.gokixp.R
import rocks.gorjan.gokixp.apps.files.PhotoViewer
import rocks.gorjan.gokixp.wp81.MetroAppBar
import rocks.gorjan.gokixp.wp81.MetroPanorama
import rocks.gorjan.gokixp.wp81.SvgIcon
import rocks.gorjan.gokixp.wp81.TiltEffect
import rocks.gorjan.gokixp.wp81.WP81InputDialog
import rocks.gorjan.gokixp.wp81.WP81Palette
import rocks.gorjan.gokixp.wp81.WP81Program
import java.io.File
import java.util.concurrent.Executors

/**
 * Photos: the phone's pictures and clips, apart from the files they are kept in.
 *
 * Three sections, as the phone had them - every picture newest first, the ones the user
 * has marked as favourites, and the albums, which are the folders the pictures came from
 * drawn as tiles that turn over through what is in them. An album opens onto its own
 * page with the same grid. Select mode picks pictures out for sharing, marking as a
 * favourite, or deleting.
 *
 * Read from MediaStore rather than by walking folders: the system has already indexed
 * every picture on the phone, with its date and album, and asking it is one query where
 * a walk is thousands of directory reads.
 */
class PhotosApp(
    private val context: Context,
    private var palette: WP81Palette,
    /** Hands a clip, or "open with", to whatever plays or shows it. */
    private val onOpen: (File) -> Unit,
    private val onNotify: (String, String) -> Unit,
    private val onRequestPermissions: () -> Unit,
    private val hasPermission: () -> Boolean
) : WP81Program {

    /** One picture or clip. */
    data class Shot(
        val id: Long,
        val uri: Uri,
        val path: String?,
        val video: Boolean,
        val takenAt: Long,
        val albumId: String,
        val albumName: String,
        val name: String = "",
        val size: Long = 0,
        /** Width over height as it is shown, or 1 when the library does not know. */
        val aspect: Float = 1f
    )

    private data class Album(val id: String, val name: String, val shots: List<Shot>)

    private val handler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val loader = Executors.newSingleThreadExecutor { r ->
        Thread(r, "wp81-photos-load").apply { isDaemon = true }
    }

    private var all: List<Shot> = emptyList()
    private var albums: List<Album> = emptyList()
    private var favourites: MutableSet<Long> = readFavourites()
    private var loading = false
    private var released = false

    private lateinit var root: FrameLayout
    private lateinit var panorama: MetroPanorama
    private lateinit var barSlot: FrameLayout
    private lateinit var viewer: PhotoViewer
    private lateinit var dialog: WP81InputDialog

    private val allGrid = ShotGrid()
    private val favouriteGrid = ShotGrid()
    private val albumGrid = ShotGrid()
    private val albumWall = AlbumWall()

    private lateinit var allNote: TextView
    private lateinit var favouriteNote: TextView
    private lateinit var albumsNote: TextView

    /** The page of one album, over the panorama while it is open. */
    private var albumPage: View? = null
    private var openAlbum: Album? = null

    private var page = PAGE_ALL
    private var selecting = false
    private val selection = LinkedHashSet<Long>()

    // ---------------------------------------------------------------- building

    override fun applyPalette(palette: WP81Palette): View {
        viewer.release()
        this.palette = palette
        return createView()
    }

    fun createView(): View {
        root = FrameLayout(context).apply { setBackgroundColor(palette.background) }
        albumPage = null
        openAlbum = null

        panorama = MetroPanorama(context, palette).apply {
            setPadding(dp(PAGE_MARGIN_DP), 0, 0, 0)
            clipToPadding = false
            clipChildren = false
        }
        panorama.setTitle("photos")
        allNote = note()
        favouriteNote = note()
        albumsNote = note()
        panorama.addPage("all", gridPage(allGrid.list(), allNote))
        panorama.addPage("favorites", gridPage(favouriteGrid.list(), favouriteNote))
        panorama.addPage("albums", gridPage(albumWall.list(), albumsNote))
        panorama.onPageSettled = { at ->
            if (at != page && selecting) endSelecting()
            page = at
            installBar()
        }
        root.addView(panorama, FrameLayout.LayoutParams(MATCH, MATCH).apply {
            bottomMargin = dp(MetroAppBar.HEIGHT_DP)
        })

        barSlot = FrameLayout(context)
        root.addView(barSlot, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))

        viewer = PhotoViewer(
            context = context,
            palette = palette,
            onShare = { file -> shotAt(file)?.let { share(listOf(it)) } },
            onDelete = { file -> shotAt(file)?.let { askToDelete(listOf(it)) } },
            onOpenWith = { file -> onOpen(file) }
        )
        root.addView(viewer.view(), FrameLayout.LayoutParams(MATCH, MATCH))

        dialog = WP81InputDialog(context, palette)
        root.addView(dialog, FrameLayout.LayoutParams(MATCH, MATCH))

        installBar()
        watchLibrary()
        refresh()
        startTurning()
        return root
    }

    private fun note() = TextView(context).apply {
        typeface = font(R.font.segoeui_regular)
        textSize = 16f
        setTextColor(palette.foregroundSubtle)
        setPadding(0, dp(8), dp(PAGE_MARGIN_DP), dp(8))
        visibility = View.GONE
    }

    private fun gridPage(list: RecyclerView, note: TextView): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(note, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(list, LinearLayout.LayoutParams(MATCH, 0, 1f))
        }

    // ---------------------------------------------------------------- reading the library

    /** Reads the library again, off the main thread, and redraws when it is in. */
    fun refresh() {
        if (released) return
        if (!hasPermission()) {
            all = emptyList()
            albums = emptyList()
            redraw()
            for (n in listOf(allNote, favouriteNote, albumsNote)) {
                n.text = "Photos needs access to your pictures. Tap to allow."
                n.setTextColor(palette.accent)
                n.visibility = View.VISIBLE
                n.setOnClickListener { onRequestPermissions() }
            }
            return
        }
        if (loading) return
        loading = true
        val appContext = context.applicationContext
        loader.execute {
            val shots = try {
                query(appContext)
            } catch (e: Exception) {
                Log.w(TAG, "Could not read the library", e)
                emptyList()
            }
            val systemFavourites = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                !prefs.getBoolean(KEY_SEEDED, false)
            ) try {
                queryFavourites(appContext)
            } catch (e: Exception) {
                emptySet()
            } else emptySet()
            handler.post {
                loading = false
                if (released) return@post
                if (systemFavourites.isNotEmpty() || !prefs.getBoolean(KEY_SEEDED, false)) {
                    favourites.addAll(systemFavourites)
                    prefs.edit { putBoolean(KEY_SEEDED, true) }
                    saveFavourites()
                }
                all = shots
                albums = albumsOf(shots)
                val ids = shots.mapTo(HashSet()) { it.id }
                selection.retainAll(ids)
                redraw()
            }
        }
    }

    private fun query(context: Context): List<Shot> {
        val uri = MediaStore.Files.getContentUri("external")
        val columns = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.BUCKET_ID,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.ORIENTATION
        )
        val where = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (" +
            "${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}," +
            "${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"
        val shots = mutableListOf<Shot>()
        context.contentResolver.query(uri, columns, where, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val video = c.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val taken = c.getLong(3).takeIf { it > 0 } ?: (c.getLong(4) * 1000)
                shots += Shot(
                    id = id,
                    uri = ContentUris.withAppendedId(base, id),
                    path = c.getString(2),
                    video = video,
                    takenAt = taken,
                    albumId = c.getString(5) ?: "",
                    albumName = c.getString(6) ?: "pictures",
                    name = c.getString(7) ?: "",
                    size = c.getLong(8),
                    aspect = aspectOf(c.getInt(9), c.getInt(10), c.getInt(11))
                )
            }
        }
        return shots.sortedByDescending { it.takenAt }
    }

    private fun aspectOf(w: Int, h: Int, rotation: Int): Float {
        if (w <= 0 || h <= 0) return 1f
        val turned = rotation == 90 || rotation == 270
        val a = if (turned) h.toFloat() / w else w.toFloat() / h
        return a.coerceIn(0.4f, 3f)
    }

    private fun queryFavourites(context: Context): Set<Long> {
        val found = HashSet<Long>()
        context.contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            arrayOf(MediaStore.Files.FileColumns._ID),
            "${MediaStore.MediaColumns.IS_FAVORITE} = 1", null, null
        )?.use { c -> while (c.moveToNext()) found += c.getLong(0) }
        return found
    }

    /** The camera's own album first, then the rest by their newest picture. */
    private fun albumsOf(shots: List<Shot>): List<Album> {
        // By name rather than by folder: the phone's storage and a memory card each have
        // a Camera folder, and two tiles called Camera is one album drawn twice.
        val grouped = LinkedHashMap<String, MutableList<Shot>>()
        for (s in shots) grouped.getOrPut(s.albumName.lowercase()) { mutableListOf() } += s
        return grouped.map { (id, list) -> Album(id, list.first().albumName, list) }
            .sortedWith(compareBy<Album> { if (it.name.equals("Camera", true)) 0 else 1 })
    }

    /** Redraws when the phone's pictures change - one taken, one deleted elsewhere. */
    private var observer: ContentObserver? = null
    private val reread = Runnable { refresh() }

    private fun watchLibrary() {
        if (observer != null) return
        val o = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.removeCallbacks(reread)
                handler.postDelayed(reread, RELOAD_DELAY_MS)
            }
        }
        try {
            context.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, o)
            context.contentResolver.registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, o)
            observer = o
        } catch (e: Exception) {
            Log.w(TAG, "Could not watch the library", e)
        }
    }

    // ---------------------------------------------------------------- drawing

    private fun redraw() {
        allGrid.items = sorted(all)
        favouriteGrid.items = sorted(all.filter { it.id in favourites })
        albumWall.items = albums
        openAlbum?.let { open ->
            val fresh = albums.firstOrNull { it.id == open.id }
            if (fresh == null) closeAlbum() else {
                openAlbum = fresh
                albumGrid.items = sorted(fresh.shots)
            }
        }
        say(allNote, if (loading && all.isEmpty()) "looking for pictures…"
            else if (all.isEmpty()) "no pictures on this phone" else null)
        say(favouriteNote, if (favouriteGrid.items.isEmpty())
            "no favorites yet. select pictures and tap the heart to add them here." else null)
        say(albumsNote, if (albums.isEmpty()) "no albums" else null)
        installBar()
    }

    private fun say(view: TextView, words: String?) {
        view.setOnClickListener(null)
        view.setTextColor(palette.foregroundSubtle)
        view.text = words
        view.visibility = if (words == null) View.GONE else View.VISIBLE
    }

    // ---------------------------------------------------------------- layouts and sorting

    private enum class Layout(val label: String, val defaultColumns: Int, val minColumns: Int) {
        SQUARE("squares", 4, 2),
        MOSAIC("mosaic", 3, 1),
        DATED("by date", 4, 2),
        FEATURED("featured", 4, 3)
    }

    private enum class Sort(val label: String) {
        NEWEST("newest first"),
        OLDEST("oldest first"),
        NAME("name"),
        SIZE("size")
    }

    private var layout: Layout =
        Layout.entries.firstOrNull { it.name == prefs.getString(KEY_LAYOUT, null) } ?: Layout.SQUARE
    private var sort: Sort =
        Sort.entries.firstOrNull { it.name == prefs.getString(KEY_SORT, null) } ?: Sort.NEWEST

    private fun columns(): Int =
        prefs.getInt(KEY_COLUMNS + layout.name, layout.defaultColumns)
            .coerceIn(layout.minColumns, MAX_COLUMNS)

    private fun setColumns(n: Int) {
        val clamped = n.coerceIn(layout.minColumns, MAX_COLUMNS)
        if (clamped == columns()) return
        prefs.edit { putInt(KEY_COLUMNS + layout.name, clamped) }
        Haptics.tick(root)
        rebuildGrids()
    }

    private fun setLayout(to: Layout) {
        layout = to
        prefs.edit { putString(KEY_LAYOUT, to.name) }
        rebuildGrids()
        installBar()
    }

    private fun setSort(to: Sort) {
        sort = to
        prefs.edit { putString(KEY_SORT, to.name) }
        redraw()
    }

    private fun sorted(list: List<Shot>): List<Shot> = when (sort) {
        Sort.NEWEST -> list.sortedByDescending { it.takenAt }
        Sort.OLDEST -> list.sortedBy { it.takenAt }
        Sort.NAME -> list.sortedBy { it.name.lowercase() }
        Sort.SIZE -> list.sortedByDescending { it.size }
    }

    private fun rebuildGrids() {
        for (g in listOf(allGrid, favouriteGrid, albumGrid)) g.rebuild(keepPlace = true)
    }

    // ---------------------------------------------------------------- the grids

    /** One line of a grid: a date heading, a row of pictures, or a big picture's block. */
    private sealed class Line {
        class Header(val text: String) : Line()
        class Row(val shots: List<Shot>, val weights: List<Float>, val spare: Float, val height: Int) : Line()
        class Feature(val big: Shot, val small: List<Shot>, val bigLeft: Boolean, val columns: Int, val cell: Int) : Line()
    }

    /**
     * The pictures of one page, laid out as [layout] says, a line at a time.
     *
     * Lines rather than cells, because two of the layouts are not a grid: the mosaic
     * gives each picture its own width, and the featured one has a square two rows high.
     */
    private inner class ShotGrid : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        var items: List<Shot> = emptyList()
            set(value) {
                field = value
                rebuild(keepPlace = false)
            }

        private var lines: List<Line> = emptyList()
        private val lineOf = HashMap<Long, Int>()
        private var view: RecyclerView? = null
        private var builtWidth = 0

        fun list(): RecyclerView {
            val rv = RecyclerView(context).apply {
                layoutManager = androidx.recyclerview.widget.LinearLayoutManager(context)
                adapter = this@ShotGrid
                clipToPadding = false
                setPadding(0, dp(4), dp(PAGE_MARGIN_DP), dp(24))
                overScrollMode = View.OVER_SCROLL_NEVER
                itemAnimator = null
            }
            rv.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (widthOf(v as RecyclerView) != builtWidth) v.post { rebuild(keepPlace = true) }
            }
            rv.addOnItemTouchListener(Pinch(rv))
            rv.addOnItemTouchListener(SwipeSelect(rv))
            view = rv
            return rv
        }

        private fun widthOf(rv: RecyclerView?): Int {
            val w = rv?.let { it.width - it.paddingLeft - it.paddingRight } ?: 0
            return if (w > 0) w
            else context.resources.displayMetrics.widthPixels - dp(PAGE_MARGIN_DP) * 2
        }

        fun rebuild(keepPlace: Boolean) {
            val rv = view
            val anchor = if (keepPlace) firstShown(rv) else null
            val width = widthOf(rv)
            builtWidth = if (rv != null && rv.width > 0) width else 0
            lines = layOut(items, width)
            lineOf.clear()
            for ((i, line) in lines.withIndex()) when (line) {
                is Line.Row -> line.shots.forEach { lineOf[it.id] = i }
                is Line.Feature -> { lineOf[line.big.id] = i; line.small.forEach { lineOf[it.id] = i } }
                is Line.Header -> {}
            }
            @Suppress("NotifyDataSetChanged")
            notifyDataSetChanged()
            if (anchor != null) lineOf[anchor]?.let {
                (rv?.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)
                    ?.scrollToPositionWithOffset(it, 0)
            }
        }

        private fun firstShown(rv: RecyclerView?): Long? {
            val lm = rv?.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager ?: return null
            val at = lm.findFirstVisibleItemPosition()
            return when (val line = lines.getOrNull(at)) {
                is Line.Row -> line.shots.firstOrNull()?.id
                is Line.Feature -> line.big.id
                is Line.Header -> (lines.getOrNull(at + 1) as? Line.Row)?.shots?.firstOrNull()?.id
                null -> null
            }
        }

        override fun getItemCount() = lines.size

        override fun getItemViewType(position: Int) = if (lines[position] is Line.Header) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val v: View = if (viewType == 1) TextView(context).apply {
                typeface = font(R.font.segoeui_semilight)
                textSize = 20f
                setPadding(0, dp(12), 0, dp(6))
            } else LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            v.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
            return object : RecyclerView.ViewHolder(v) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val line = lines[position]) {
                is Line.Header -> (holder.itemView as TextView).apply {
                    text = line.text
                    setTextColor(palette.foreground)
                }
                is Line.Row -> bindRow(holder.itemView as LinearLayout, line)
                is Line.Feature -> bindFeature(holder.itemView as LinearLayout, line)
            }
        }

        private fun bindRow(row: LinearLayout, line: Line.Row) {
            row.removeAllViews()
            row.setPadding(0, 0, 0, dp(PHOTO_GAP_DP))
            val gap = dp(PHOTO_GAP_DP)
            for ((i, shot) in line.shots.withIndex()) {
                val last = i == line.shots.lastIndex && line.spare <= 0f
                val px = (line.height * line.weights[i]).toInt().coerceAtLeast(line.height)
                row.addView(cell(shot, px), LinearLayout.LayoutParams(0, line.height, line.weights[i])
                    .apply { if (!last) marginEnd = gap })
            }
            if (line.spare > 0f) row.addView(View(context), LinearLayout.LayoutParams(0, line.height, line.spare))
        }

        private fun bindFeature(row: LinearLayout, line: Line.Feature) {
            row.removeAllViews()
            val gap = dp(PHOTO_GAP_DP)
            row.setPadding(0, 0, 0, gap)
            val bigSide = line.cell * 2 + gap
            val big = cell(line.big, bigSide)
            val smallCols = line.columns - 2
            val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            for (r in 0 until 2) {
                val strip = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0 until smallCols) {
                    val shot = line.small.getOrNull(r * smallCols + c)
                    val v = if (shot != null) cell(shot, line.cell) else View(context)
                    strip.addView(v, LinearLayout.LayoutParams(0, line.cell, 1f)
                        .apply { if (c < smallCols - 1) marginEnd = gap })
                }
                grid.addView(strip, LinearLayout.LayoutParams(MATCH, WRAP)
                    .apply { if (r == 0) bottomMargin = gap })
            }
            val bigParams = LinearLayout.LayoutParams(bigSide, bigSide)
            val gridParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            if (line.bigLeft) {
                bigParams.marginEnd = gap
                row.addView(big, bigParams)
                row.addView(grid, gridParams)
            } else {
                gridParams.marginEnd = gap
                row.addView(grid, gridParams)
                row.addView(big, bigParams)
            }
        }

        fun refreshShot(id: Long) {
            lineOf[id]?.let { notifyItemChanged(it) }
        }

        fun refreshAll() = notifyItemRangeChanged(0, lines.size)
    }

    /** Lays [shots] out as the current layout, [width] pixels across. */
    private fun layOut(shots: List<Shot>, width: Int): List<Line> {
        if (shots.isEmpty()) return emptyList()
        val cols = columns()
        val gap = dp(PHOTO_GAP_DP)
        val cell = ((width - gap * (cols - 1)) / cols).coerceAtLeast(dp(24))
        fun squares(list: List<Shot>, into: MutableList<Line>) {
            for (chunk in list.chunked(cols)) {
                into += Line.Row(chunk, List(chunk.size) { 1f }, (cols - chunk.size).toFloat(), cell)
            }
        }
        val out = mutableListOf<Line>()
        when (layout) {
            Layout.SQUARE -> squares(shots, out)
            Layout.DATED -> if (sort == Sort.NEWEST || sort == Sort.OLDEST) {
                var day = ""
                val group = mutableListOf<Shot>()
                for (s in shots) {
                    val d = dayOf(s.takenAt)
                    if (d != day && group.isNotEmpty()) {
                        out += Line.Header(dayLabel(group.first().takenAt))
                        squares(group, out)
                        group.clear()
                    }
                    day = d
                    group += s
                }
                if (group.isNotEmpty()) {
                    out += Line.Header(dayLabel(group.first().takenAt))
                    squares(group, out)
                }
            } else squares(shots, out)
            Layout.MOSAIC -> {
                val target = (width / cols.toFloat()) * 0.9f
                var row = mutableListOf<Shot>()
                var sum = 0f
                for (s in shots) {
                    row += s
                    sum += s.aspect
                    val gaps = gap * (row.size - 1)
                    if (sum * target + gaps >= width) {
                        val h = ((width - gaps) / sum).toInt()
                        out += Line.Row(row, row.map { it.aspect }, 0f, h)
                        row = mutableListOf()
                        sum = 0f
                    }
                }
                if (row.isNotEmpty()) {
                    val h = target.toInt()
                    val gaps = gap * (row.size - 1)
                    val spare = ((width - gaps) / target - sum).coerceAtLeast(0f)
                    out += Line.Row(row, row.map { it.aspect }, spare, h)
                }
            }
            Layout.FEATURED -> {
                val perBlock = 1 + (cols - 2) * 2
                var i = 0
                var left = true
                while (i < shots.size) {
                    if (shots.size - i >= perBlock) {
                        out += Line.Feature(shots[i], shots.subList(i + 1, i + perBlock), left, cols, cell)
                        i += perBlock
                        left = !left
                    }
                    val take = minOf(cols, shots.size - i)
                    if (take > 0) {
                        squares(shots.subList(i, i + take), out)
                        i += take
                    }
                }
            }
        }
        return out
    }

    private val dayFormat = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)

    private fun dayOf(at: Long): String = dayFormat.format(java.util.Date(at))

    private fun dayLabel(at: Long): String {
        val now = java.util.Calendar.getInstance()
        val then = java.util.Calendar.getInstance().apply { timeInMillis = at }
        val days = ((startOfDay(now) - startOfDay(then)) / 86_400_000L).toInt()
        val sameYear = now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR)
        return when {
            days == 0 -> "today"
            days == 1 -> "yesterday"
            days in 2..6 -> java.text.SimpleDateFormat("EEEE", java.util.Locale.getDefault()).format(then.time).lowercase()
            sameYear -> java.text.SimpleDateFormat("d MMMM", java.util.Locale.getDefault()).format(then.time).lowercase()
            else -> java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale.getDefault()).format(then.time).lowercase()
        }
    }

    private fun startOfDay(c: java.util.Calendar): Long = (c.clone() as java.util.Calendar).apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis

    /**
     * Two fingers on a grid: apart for bigger pictures, together for more of them.
     *
     * Claims the gesture from the panorama as soon as the second finger lands, so a pinch
     * is never read as a swipe to the next section.
     */
    private inner class Pinch(private val rv: RecyclerView) : RecyclerView.OnItemTouchListener {
        private var factor = 1f
        private val detector = android.view.ScaleGestureDetector(context,
            object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean {
                    factor = 1f
                    return true
                }
                override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                    factor *= d.scaleFactor
                    if (factor > PINCH_STEP) {
                        factor = 1f
                        setColumns(columns() - 1)
                    } else if (factor < 1f / PINCH_STEP) {
                        factor = 1f
                        setColumns(columns() + 1)
                    }
                    return true
                }
            })

        override fun onInterceptTouchEvent(rv: RecyclerView, e: android.view.MotionEvent): Boolean {
            if (e.actionMasked == android.view.MotionEvent.ACTION_POINTER_DOWN) {
                var p = rv.parent
                while (p != null) { p.requestDisallowInterceptTouchEvent(true); p = p.parent }
            }
            detector.onTouchEvent(e)
            return e.pointerCount > 1 || detector.isInProgress
        }

        override fun onTouchEvent(rv: RecyclerView, e: android.view.MotionEvent) {
            detector.onTouchEvent(e)
        }

        override fun onRequestDisallowInterceptTouchEvent(disallow: Boolean) {}
    }

    /** The id of the picture under ([x], [y]) in [rv]'s own coordinates, if there is one. */
    private fun shotUnder(rv: RecyclerView, x: Float, y: Float): Long? {
        var v: View = rv.findChildViewUnder(x, y) ?: return null
        var lx = x - v.left - v.translationX
        var ly = y - v.top - v.translationY
        while (true) {
            (v.tag as? Long)?.let { return it }
            val group = v as? ViewGroup ?: return null
            var next: View? = null
            for (i in group.childCount - 1 downTo 0) {
                val c = group.getChildAt(i)
                if (c.visibility == View.VISIBLE &&
                    lx >= c.left && lx < c.right && ly >= c.top && ly < c.bottom
                ) { next = c; break }
            }
            next ?: return null
            lx -= next.left
            ly -= next.top
            v = next
        }
    }

    /**
     * In select mode, a finger drawn across pictures picks (or drops) each one it passes.
     *
     * The first picture decides which: drawn from an unpicked one it picks, from a picked
     * one it drops. A sideways start claims the drag; an up or down start still scrolls,
     * unless it began with the long press that opened select mode. Near the top or bottom
     * edge the grid scrolls on by itself so the drag can reach further.
     */
    private inner class SwipeSelect(private val rv: RecyclerView) : RecyclerView.OnItemTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var active = false
        private var picking = true
        private var lastX = 0f
        private var lastY = 0f
        private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        private val crossed = HashSet<Long>()
        private val edgeScroll = object : Runnable {
            override fun run() {
                if (!active) return
                val edge = dp(56)
                val step = when {
                    lastY < edge -> -dp(14)
                    lastY > rv.height - edge -> dp(14)
                    else -> 0
                }
                if (step != 0) {
                    rv.scrollBy(0, step)
                    cross(lastX, lastY)
                }
                rv.postOnAnimation(this)
            }
        }

        override fun onInterceptTouchEvent(rv: RecyclerView, e: android.view.MotionEvent): Boolean {
            if (!selecting || e.pointerCount > 1) { active = false; return false }
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = e.x; downY = e.y
                    active = false
                    heldInThisTouch = null
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = kotlin.math.abs(e.x - downX)
                    val dy = kotlin.math.abs(e.y - downY)
                    val fromHold = heldInThisTouch != null
                    if (!active && (dx > slop || (fromHold && dy > slop)) && (fromHold || dx > dy)) {
                        start(e)
                        return true
                    }
                }
            }
            return false
        }

        private fun start(e: android.view.MotionEvent) {
            val first = shotUnder(rv, downX, downY) ?: return
            active = true
            crossed.clear()
            picking = if (heldInThisTouch == first) first in selection else first !in selection
            crossed += first
            if ((first in selection) != picking) toggle(first)
            rv.parent?.requestDisallowInterceptTouchEvent(true)
            lastX = e.x; lastY = e.y
            cross(e.x, e.y)
            rv.postOnAnimation(edgeScroll)
        }

        private fun cross(x: Float, y: Float) {
            val id = shotUnder(rv, x, y) ?: return
            if (!crossed.add(id)) return
            if ((id in selection) != picking) toggle(id)
        }

        override fun onTouchEvent(rv: RecyclerView, e: android.view.MotionEvent) {
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_MOVE -> {
                    lastX = e.x; lastY = e.y
                    cross(e.x, e.y)
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    active = false
                    heldInThisTouch = null
                }
            }
        }

        override fun onRequestDisallowInterceptTouchEvent(disallow: Boolean) {}
    }

    /** The picture whose long press opened select mode, while that finger is still down. */
    private var heldInThisTouch: Long? = null

    /** One picture in a grid, [sizePx] wide or tall, with its marks. */
    private fun cell(s: Shot, sizePx: Int): View {
        val frame = FrameLayout(context)
        val image = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(image, FrameLayout.LayoutParams(MATCH, MATCH))
        val picked = selecting && s.id in selection
        if (picked) frame.addView(View(context).apply { setBackgroundColor(0x55000000) },
            FrameLayout.LayoutParams(MATCH, MATCH))
        if (s.video) frame.addView(ImageView(context).apply {
            setImageDrawable(SvgIcon.fromAsset(context, PLAY_ICON)?.apply { setTint(Color.WHITE) })
        }, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        if (s.id in favourites && page != PAGE_FAVOURITES) frame.addView(ImageView(context).apply {
            setImageDrawable(SvgIcon.fromAsset(context, HEART_ICON)?.apply { setTint(Color.WHITE) })
        }, FrameLayout.LayoutParams(dp(18), dp(18),
            Gravity.BOTTOM or if (selecting) Gravity.START else Gravity.END)
            .apply { setMargins(dp(4), 0, dp(4), dp(4)) })
        if (picked) frame.addView(CheckBadge(context, palette.accent),
            FrameLayout.LayoutParams(dp(20), dp(20), Gravity.BOTTOM or Gravity.END)
                .apply { setMargins(0, 0, dp(4), dp(4)) })
        frame.tag = s.id
        dress(frame, selecting, picked)
        frame.isClickable = true
        frame.setOnClickListener { tapped(s, image) }
        frame.setOnLongClickListener { held(s); true }
        TiltEffect.apply(frame)
        Thumbs.into(context, image, s, sizePx.coerceIn(dp(48), MAX_THUMB_PX))
        return frame
    }

    /** The albums, two across, each turning over through its own pictures. */
    private inner class AlbumWall : RecyclerView.Adapter<AlbumWall.Tile>() {

        var items: List<Album> = emptyList()
            set(value) {
                field = value
                @Suppress("NotifyDataSetChanged")
                notifyDataSetChanged()
            }

        val tiles = mutableSetOf<Tile>()

        fun list(): RecyclerView = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, ALBUM_COLUMNS)
            adapter = this@AlbumWall
            clipToPadding = false
            setPadding(0, dp(4), dp(PAGE_MARGIN_DP), dp(24))
            addItemDecoration(Gaps(ALBUM_COLUMNS, dp(TILE_GAP_DP)))
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Tile(Square(context)).also { tiles += it }

        override fun onBindViewHolder(holder: Tile, position: Int) = holder.bind(items[position])

        inner class Tile(private val square: Square) : RecyclerView.ViewHolder(square) {
            private val back = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            private val front = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            private val name = TextView(context).apply {
                typeface = font(R.font.segoeui_semilight)
                textSize = 14f
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setShadowLayer(dp(3).toFloat(), 0f, 0f, 0x99000000.toInt())
            }
            var album: Album? = null
                private set
            private var showing = 0

            init {
                square.setBackgroundColor(emptyCell())
                square.addView(back, FrameLayout.LayoutParams(MATCH, MATCH))
                square.addView(front, FrameLayout.LayoutParams(MATCH, MATCH))
                square.addView(FrameLayout(context).apply {
                    background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(Color.TRANSPARENT, 0x88000000.toInt()))
                }, FrameLayout.LayoutParams(MATCH, dp(48), Gravity.BOTTOM))
                square.addView(name, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply {
                    setMargins(dp(8), 0, dp(8), dp(6))
                })
                square.isClickable = true
                square.setOnClickListener { album?.let { showAlbum(it) } }
                TiltEffect.apply(square)
            }

            fun bind(a: Album) {
                val same = album?.id == a.id
                album = a
                name.text = a.name
                if (!same) {
                    showing = 0
                    front.alpha = 1f
                    Thumbs.into(context, front, a.shots.first(), tilePx())
                }
            }

            /** Turns to the album's next picture, fading it in over the one showing. */
            fun turn() {
                val a = album ?: return
                if (a.shots.size < 2) return
                showing = (showing + 1) % a.shots.size.coerceAtMost(TURN_MAX)
                back.setImageDrawable(front.drawable)
                front.alpha = 0f
                Thumbs.into(context, front, a.shots[showing], tilePx()) {
                    front.animate().alpha(1f).setDuration(TURN_FADE_MS).start()
                }
            }
        }
    }

    /** The space between cells, with nothing after the last column. */
    private class Gaps(val columns: Int, val gap: Int) : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(
            out: android.graphics.Rect, view: View, parent: RecyclerView, state: RecyclerView.State
        ) {
            val at = parent.getChildAdapterPosition(view)
            if (at < 0) return
            val column = at % columns
            out.left = column * gap / columns
            out.right = gap - (column + 1) * gap / columns
            out.bottom = gap
        }
    }

    /**
     * The small tick in a picked picture's bottom right corner.
     *
     * An accent disc with a white tick, ringed in white so it still stands off a dark
     * picture when the accent is dark too.
     */
    private class CheckBadge(context: Context, private val accent: Int) : View(context) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val tick = android.graphics.Path()

        override fun onDraw(canvas: android.graphics.Canvas) {
            val r = minOf(width, height) / 2f
            val cx = width / 2f
            val cy = height / 2f
            val ring = r * 0.14f
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = Color.WHITE
            canvas.drawCircle(cx, cy, r, paint)
            paint.color = accent
            canvas.drawCircle(cx, cy, r - ring, paint)
            tick.reset()
            tick.moveTo(cx - r * 0.42f, cy + r * 0.02f)
            tick.lineTo(cx - r * 0.12f, cy + r * 0.32f)
            tick.lineTo(cx + r * 0.44f, cy - r * 0.30f)
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = r * 0.2f
            paint.strokeCap = android.graphics.Paint.Cap.ROUND
            paint.strokeJoin = android.graphics.Paint.Join.ROUND
            paint.color = Color.WHITE
            canvas.drawPath(tick, paint)
        }
    }

    private class Square(context: Context) : FrameLayout(context) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) = super.onMeasure(widthSpec, widthSpec)
    }

    // ---------------------------------------------------------------- live album tiles

    private val turner = object : Runnable {
        override fun run() {
            if (released) return
            val showing = albumWall.tiles.filter {
                it.itemView.isAttachedToWindow && (it.album?.shots?.size ?: 0) > 1
            }
            if (showing.isNotEmpty() && page == PAGE_ALBUMS && openAlbum == null) {
                showing.random().turn()
            }
            handler.postDelayed(this, TURN_EVERY_MS)
        }
    }

    private fun startTurning() {
        handler.removeCallbacks(turner)
        handler.postDelayed(turner, TURN_EVERY_MS)
    }

    // ---------------------------------------------------------------- an album

    private fun showAlbum(a: Album) {
        if (selecting) endSelecting()
        openAlbum = a
        albumGrid.items = sorted(a.shots)
        val pageView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
            isClickable = true
            setPadding(dp(PAGE_MARGIN_DP), dp(28), 0, 0)
        }
        pageView.addView(TextView(context).apply {
            text = "ALBUMS"
            typeface = font(R.font.segoeui_semibold)
            textSize = 14f
            setTextColor(palette.foreground)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        pageView.addView(TextView(context).apply {
            text = a.name.lowercase()
            typeface = font(R.font.segoeui_light)
            textSize = 46f
            setTextColor(palette.foreground)
            maxLines = 1
            includeFontPadding = false
            setPadding(0, dp(2), 0, dp(14))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        pageView.addView(albumGrid.list(), LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(pageView, 1, FrameLayout.LayoutParams(MATCH, MATCH).apply {
            bottomMargin = dp(MetroAppBar.HEIGHT_DP)
        })
        pageView.alpha = 0f
        pageView.translationY = dp(40).toFloat()
        pageView.animate().alpha(1f).translationY(0f).setDuration(220).start()
        albumPage = pageView
        installBar()
    }

    private fun closeAlbum() {
        val view = albumPage ?: return
        albumPage = null
        openAlbum = null
        if (selecting) endSelecting()
        view.animate().alpha(0f).setDuration(150).withEndAction { root.removeView(view) }.start()
        installBar()
    }

    // ---------------------------------------------------------------- taps

    private fun tapped(shot: Shot, image: ImageView) {
        if (selecting) {
            toggle(shot.id)
            return
        }
        if (shot.video) {
            playVideo(shot)
            return
        }
        val file = shot.path?.let { File(it) }
        if (file == null || !file.canRead()) {
            openUri(shot)
            return
        }
        if (shot.video) {
            playVideo(shot)
            return
        }
        // The pictures on the page the tap came from, in its order, for swiping through.
        // Clips are left out: they open in their own player, not here.
        val siblings = (activeGrid()?.items ?: all)
            .filter { !it.video && it.path != null }
            .map { File(it.path!!) }
        viewer.show(file, (image.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap, siblings)
    }

    private fun openUri(shot: Shot) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(shot.uri, if (shot.video) "video/*" else "image/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            onNotify("Photos", "Nothing on this phone opens this")
        }
    }

    private fun held(shot: Shot) {
        if (!selecting) beginSelecting()
        toggle(shot.id)
        heldInThisTouch = shot.id
    }

    private fun shotAt(file: File): Shot? = all.firstOrNull { it.path == file.path }

    // ---------------------------------------------------------------- select mode

    private fun activeGrid(): ShotGrid? = when {
        openAlbum != null -> albumGrid
        page == PAGE_ALL -> allGrid
        page == PAGE_FAVOURITES -> favouriteGrid
        else -> null
    }

    private fun beginSelecting() {
        if (activeGrid() == null) return
        selecting = true
        panorama.swipeLocked = true
        selection.clear()
        activeGrid()?.refreshAll()
        installBar()
    }

    private fun endSelecting() {
        val grid = activeGrid()
        selecting = false
        panorama.swipeLocked = false
        selection.clear()
        for (g in listOf(allGrid, favouriteGrid, albumGrid)) if (g === grid) g.refreshAll()
        installBar()
    }

    private fun toggle(id: Long) {
        if (!selection.add(id)) selection.remove(id)
        Haptics.tick(root)
        activeGrid()?.refreshShot(id)
        syncSelectBar?.invoke()
    }

    /** In select mode every picture is framed in the accent; a picked one sinks into it. */
    private fun dress(tile: FrameLayout, marking: Boolean, picked: Boolean) {
        when {
            marking && picked -> {
                tile.setBackgroundColor(palette.accent)
                val inset = dp(SELECT_INSET_DP)
                tile.setPadding(inset, inset, inset, inset)
            }
            marking -> {
                tile.setBackgroundColor(palette.accent)
                val edge = dp(2)
                tile.setPadding(edge, edge, edge, edge)
            }
            else -> {
                tile.setBackgroundColor(emptyCell())
                tile.setPadding(0, 0, 0, 0)
            }
        }
    }

    private fun picked(): List<Shot> = all.filter { it.id in selection }

    // ---------------------------------------------------------------- the strip

    private var syncSelectBar: (() -> Unit)? = null

    private fun installBar() {
        if (!::barSlot.isInitialized) return
        barSlot.removeAllViews()
        syncSelectBar = null
        val bar = MetroAppBar(context, palette)
        if (selecting) fillSelectBar(bar) else fillBar(bar)
        barSlot.addView(bar, FrameLayout.LayoutParams(MATCH, WRAP))
    }

    private fun fillBar(bar: MetroAppBar) {
        val select = bar.addCommand(SELECT_ICON) { beginSelecting() }
        bar.setCommandEnabled(select, activeGrid()?.items?.isNotEmpty() == true)
        bar.addCommand(CAMERA_ICON) { openCamera() }
        bar.menu = {
            buildList {
                for (l in Layout.entries) if (l != layout)
                    add(MetroAppBar.Item("show as ${l.label}") { setLayout(l) })
                for (o in Sort.entries) if (o != sort)
                    add(MetroAppBar.Item("sort by ${o.label}") { setSort(o) })
                add(MetroAppBar.Item("refresh") { refresh() })
            }
        }
    }

    private fun fillSelectBar(bar: MetroAppBar) {
        val share = bar.addCommand(SHARE_ICON) { share(picked()) }
        val heart = bar.addCommand(HEART_ICON) { toggleFavourites(picked()) }
        val remove = bar.addCommand(DELETE_ICON) { askToDelete(picked()) }
        val sync = {
            val any = selection.isNotEmpty()
            bar.setCommandEnabled(share, any)
            bar.setCommandEnabled(heart, any)
            bar.setCommandEnabled(remove, any)
        }
        sync()
        syncSelectBar = sync
        bar.menu = {
            buildList {
                val shown = activeGrid()?.items.orEmpty()
                if (selection.size < shown.size) add(MetroAppBar.Item("select all") {
                    shown.forEach { selection += it.id }
                    activeGrid()?.refreshAll()
                    syncSelectBar?.invoke()
                })
                add(MetroAppBar.Item("done") { endSelecting() })
            }
        }
    }

    private fun openCamera() {
        try {
            context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            onNotify("Photos", "There is no camera app on this phone")
        }
    }

    // ---------------------------------------------------------------- favourites

    /** Hearts the picked pictures, or takes the heart off if they all had one already. */
    private fun toggleFavourites(what: List<Shot>) {
        if (what.isEmpty()) return
        val unheart = what.all { it.id in favourites }
        Haptics.toggle(root, on = !unheart)
        for (s in what) if (unheart) favourites.remove(s.id) else favourites.add(s.id)
        saveFavourites()
        endSelecting()
        redraw()
        onNotify("Photos", when {
            unheart && what.size == 1 -> "Removed from favorites"
            unheart -> "${what.size} removed from favorites"
            what.size == 1 -> "Added to favorites"
            else -> "${what.size} added to favorites"
        })
    }

    private fun readFavourites(): MutableSet<Long> =
        prefs.getStringSet(KEY_FAVOURITES, emptySet()).orEmpty()
            .mapNotNullTo(HashSet()) { it.toLongOrNull() }

    private fun saveFavourites() =
        prefs.edit { putStringSet(KEY_FAVOURITES, favourites.mapTo(HashSet()) { it.toString() }) }

    // ---------------------------------------------------------------- share and delete

    private fun share(what: List<Shot>) {
        if (what.isEmpty()) return
        try {
            val uris = ArrayList(what.map { it.uri })
            val intent = if (uris.size == 1) Intent(Intent.ACTION_SEND).apply {
                type = if (what.first().video) "video/*" else "image/*"
                putExtra(Intent.EXTRA_STREAM, uris.first())
            } else Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = if (what.all { !it.video }) "image/*" else "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(intent, "Share")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (selecting) endSelecting()
        } catch (e: Exception) {
            Log.w(TAG, "Could not share", e)
            onNotify("Photos", "This cannot be shared from here")
        }
    }

    private fun askToDelete(what: List<Shot>) {
        if (what.isEmpty()) return
        val subject = if (what.size == 1) (if (what.first().video) "this video" else "this picture")
        else "${what.size} items"
        dialog.confirm("delete", "Delete $subject? This cannot be undone.", "delete") {
            if (selecting) endSelecting()
            if (viewer.isShowing()) viewer.hide()
            closeVideo()
            delete(what)
        }
    }

    /**
     * Deletes what it can itself and asks the system for the rest.
     *
     * The launcher may delete a picture outright only with access to all files; without
     * it Android wants the user's say-so in its own dialog, which is one dialog for the
     * whole batch.
     */
    private fun delete(what: List<Shot>) {
        val appContext = context.applicationContext
        loader.execute {
            val refused = mutableListOf<Uri>()
            var gone = 0
            for (s in what) {
                val done = try {
                    appContext.contentResolver.delete(s.uri, null, null) > 0
                } catch (e: SecurityException) {
                    false
                }
                if (done) gone++ else refused += s.uri
            }
            handler.post {
                if (refused.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val activity = context as? Activity
                    try {
                        val ask = MediaStore.createDeleteRequest(appContext.contentResolver, refused)
                        activity?.startIntentSenderForResult(ask.intentSender, DELETE_REQUEST, null, 0, 0, 0)
                            ?: onNotify("Photos", "These could not be deleted")
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not ask to delete", e)
                        onNotify("Photos", "These could not be deleted")
                    }
                } else if (gone > 0) {
                    Haptics.remove(root)
                    onNotify("Photos", if (gone == 1) "Deleted" else "$gone deleted")
                }
                refresh()
            }
        }
    }

    // ---------------------------------------------------------------- video

    private var videoLayer: FrameLayout? = null
    private var videoView: android.widget.VideoView? = null
    private val videoTick = object : Runnable {
        override fun run() {
            val v = videoView ?: return
            videoSeek?.let { bar ->
                if (v.duration > 0) {
                    bar.max = v.duration
                    if (!seeking) bar.progress = v.currentPosition
                }
            }
            videoTime?.text = "${clock(v.currentPosition)} / ${clock(v.duration.coerceAtLeast(0))}"
            handler.postDelayed(this, 250)
        }
    }
    private var videoSeek: android.widget.SeekBar? = null
    private var videoTime: TextView? = null
    private var videoControls: View? = null
    private var playButton: ImageView? = null
    private var seeking = false

    /**
     * Plays a clip here, full screen on black, rather than sending it to another app.
     *
     * A tap on the picture shows or hides the controls: the strip with play and pause,
     * share and delete, and a bar to move through the clip.
     */
    private fun playVideo(shot: Shot) {
        closeVideo()
        val layer = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
        }
        val video = android.widget.VideoView(context)
        layer.addView(video, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))

        val dark = WP81Palette.of(palette.accent, isDark = true)
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
        }
        val timeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(18), 0)
        }
        val seek = android.widget.SeekBar(context).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) video.seekTo(p)
                }
                override fun onStartTrackingTouch(b: android.widget.SeekBar?) { seeking = true }
                override fun onStopTrackingTouch(b: android.widget.SeekBar?) { seeking = false }
            })
        }
        val time = TextView(context).apply {
            typeface = font(R.font.segoeui_regular)
            textSize = 13f
            setTextColor(Color.WHITE)
        }
        timeRow.addView(seek, LinearLayout.LayoutParams(0, WRAP, 1f))
        timeRow.addView(time, LinearLayout.LayoutParams(WRAP, WRAP))
        controls.addView(timeRow, LinearLayout.LayoutParams(MATCH, WRAP))

        val bar = MetroAppBar(context, dark)
        val play = bar.addCommand(PAUSE_ICON) {
            if (video.isPlaying) video.pause() else video.start()
            syncPlayIcon()
        }
        bar.addCommand(SHARE_ICON) { share(listOf(shot)) }
        bar.addCommand(DELETE_ICON) { askToDelete(listOf(shot)) }
        bar.menu = {
            listOf(MetroAppBar.Item("open with") {
                val file = shot.path?.let { File(it) }
                if (file != null && file.canRead()) onOpen(file) else openUri(shot)
            })
        }
        controls.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
        layer.addView(controls, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))

        layer.setOnClickListener {
            controls.visibility = if (controls.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        video.setOnTouchListener { _, e ->
            if (e.action == android.view.MotionEvent.ACTION_UP) layer.performClick()
            true
        }
        video.setOnPreparedListener { mp ->
            mp.isLooping = false
            video.start()
            syncPlayIcon()
        }
        video.setOnCompletionListener {
            controls.visibility = View.VISIBLE
            syncPlayIcon()
        }
        video.setOnErrorListener { _, _, _ ->
            onNotify("Photos", "This video can't be played here")
            closeVideo()
            openUri(shot)
            true
        }
        video.setVideoURI(shot.uri)

        root.addView(layer, root.indexOfChild(dialog), FrameLayout.LayoutParams(MATCH, MATCH))
        layer.alpha = 0f
        layer.animate().alpha(1f).setDuration(180).start()
        videoLayer = layer
        videoView = video
        videoSeek = seek
        videoTime = time
        videoControls = controls
        playButton = play
        handler.post(videoTick)
    }

    private fun syncPlayIcon() {
        val playing = videoView?.isPlaying == true
        playButton?.setImageDrawable(SvgIcon.fromAsset(context, if (playing) PAUSE_ICON else PLAY_ICON)
            ?.apply { setTint(Color.WHITE) })
    }

    private fun closeVideo() {
        val layer = videoLayer ?: return
        handler.removeCallbacks(videoTick)
        videoView?.stopPlayback()
        videoLayer = null
        videoView = null
        videoSeek = null
        videoTime = null
        videoControls = null
        playButton = null
        if (released) root.removeView(layer)
        else layer.animate().alpha(0f).setDuration(150).withEndAction { root.removeView(layer) }.start()
    }

    private fun clock(ms: Int): String {
        val total = ms / 1000
        return "%d:%02d".format(total / 60, total % 60)
    }

    // ---------------------------------------------------------------- back and closing

    fun handleBack(): Boolean {
        if (dialog.isShowing()) { dialog.dismiss(); return true }
        if (videoLayer != null) { closeVideo(); return true }
        if (viewer.handleBack()) return true
        if (selecting) { endSelecting(); return true }
        if (albumPage != null) { closeAlbum(); return true }
        if (page != PAGE_ALL) { panorama.goTo(PAGE_ALL, animated = true); return true }
        return false
    }

    fun cleanup() {
        released = true
        closeVideo()
        handler.removeCallbacksAndMessages(null)
        observer?.let { context.contentResolver.unregisterContentObserver(it) }
        observer = null
        if (::viewer.isInitialized) viewer.release()
        loader.shutdownNow()
    }

    // ---------------------------------------------------------------- helpers

    private fun tilePx(): Int {
        val w = context.resources.displayMetrics.widthPixels - dp(PAGE_MARGIN_DP) * 2
        return (w / ALBUM_COLUMNS).coerceAtLeast(dp(96))
    }

    private fun emptyCell(): Int = if (palette.isDark) 0xFF242424.toInt() else 0xFFDEDEDE.toInt()

    private fun font(res: Int) = ResourcesCompat.getFont(context, res)

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    /**
     * Thumbnails, read by the system's own thumbnailer and kept for the session.
     *
     * Shared by every Photos window, so turning back to a section shows what was already
     * read rather than reading it again.
     */
    private object Thumbs {
        private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        }
        private val pool = Executors.newFixedThreadPool(3) { r ->
            Thread(r, "wp81-photos-thumbs").apply { isDaemon = true }
        }
        private val main = Handler(Looper.getMainLooper())

        fun into(context: Context, image: ImageView, shot: Shot, px: Int, onShown: (() -> Unit)? = null) {
            val key = "${shot.id}:$px"
            image.tag = key
            cache.get(key)?.let {
                image.setImageBitmap(it)
                onShown?.invoke()
                return
            }
            if (onShown == null) image.setImageDrawable(null)
            val resolver = context.applicationContext.contentResolver
            pool.execute {
                val bitmap = try {
                    resolver.loadThumbnail(shot.uri, Size(px, px), null)
                } catch (e: Exception) {
                    null
                }
                if (bitmap != null) cache.put(key, bitmap)
                main.post {
                    if (image.tag != key) return@post
                    if (bitmap != null) image.setImageBitmap(bitmap)
                    onShown?.invoke()
                }
            }
        }
    }

    companion object {
        private const val TAG = "PhotosApp"
        private const val MATCH = FrameLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = FrameLayout.LayoutParams.WRAP_CONTENT

        private const val PREFS = "wp81_photos"
        private const val KEY_FAVOURITES = "favourites"
        private const val KEY_SEEDED = "favourites_seeded"

        const val DELETE_REQUEST = 4711

        private const val PAGE_ALL = 0
        private const val PAGE_FAVOURITES = 1
        private const val PAGE_ALBUMS = 2

        private const val PAGE_MARGIN_DP = 22
        private const val MAX_COLUMNS = 8
        private const val PINCH_STEP = 1.35f
        private const val MAX_THUMB_PX = 640
        private const val KEY_LAYOUT = "layout"
        private const val KEY_SORT = "sort"
        private const val KEY_COLUMNS = "columns_"
        private const val ALBUM_COLUMNS = 2
        private const val PHOTO_GAP_DP = 3
        private const val TILE_GAP_DP = 6
        private const val SELECT_INSET_DP = 6

        private const val TURN_EVERY_MS = 2_200L
        private const val TURN_FADE_MS = 450L
        private const val TURN_MAX = 30
        private const val RELOAD_DELAY_MS = 800L

        private const val ICON_DIR = "custom_icons_8"
        private const val SELECT_ICON = "$ICON_DIR/appbar.list.select.svg"
        private const val CAMERA_ICON = "$ICON_DIR/appbar.camera.svg"
        private const val SHARE_ICON = "$ICON_DIR/appbar.share.svg"
        private const val HEART_ICON = "$ICON_DIR/appbar.heart.svg"
        private const val DELETE_ICON = "$ICON_DIR/appbar.delete.svg"
        private const val PLAY_ICON = "$ICON_DIR/appbar.control.play.svg"
        private const val PAUSE_ICON = "$ICON_DIR/appbar.control.pause.svg"
    }
}
